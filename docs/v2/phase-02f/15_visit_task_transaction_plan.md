# Phase 02F-4：Visit／Task DTO、交易與驗證計畫

日期：2026-11-08（Asia/Taipei）。全部為待核定草案，未新增 API、表或執行 SQL。需求政策見 [14](14_visit_registration_design.md)，writer fence 見 [16](16_v1_v2_writer_isolation.md)，決策分類見 [17](17_visit_registration_pending_decisions.md)。

## 1. 端點與授權

| 命令 | HTTP／path（均以 /api/v2 為前綴） | 成功回應／限制 |
|---|---|---|
| W03 建立 | POST /sessions/{sessionId}/visits | 201，1 Visit + 完整需求；初版不發 Location，建立的 visitId 在 body。舊02E的Location提案需等單筆Visit資源契約核定，不以既有集合URI冒充新建資源URI |
| W04 增補 | POST /visits/{visitId}/tasks | 201，整批增補 PENDING Task，回該 Visit 的完整有界快照 |
| W05 更正整份需求 | PUT /visits/{visitId}/requirements | 200，比較完整有效需求集，新增／更正／撤回同交易；**B04 未核定，不列第一個寫入 MVP** |
| 查結果 | GET /visit-commands/{requestKey} | 200，限目前 actor 與 target scope；不存在／非本人 404，已失去角色 403；可解決網路斷線不知提交結果 |
| 登記 context | GET /sessions/{sessionId}/visit-registration-context?patientId=... | 新支援 route，提供該授權 pair 的 RS/SE revisions、CS generation、blockers；不修改 F2 GET 的 query 白名單 |
| 更正 context | GET /visits/{visitId}/requirement-context | 新支援 route，提供 current demandRevision、Visit／Task rowVersions 與同場 revisions；READ_SOURCE 授權，不公開全域名冊 |

W03/W04/W05 需 V2_READ + V2_VISIT_READ + **擬新增 V2_VISIT_WRITE**，並要求可信 server-side actor、該 actor/session/patient 的 REGISTER 或 EDIT write grant，DRAFT Session 再需 V2_PREVIEW。READ_SOURCE 為 write-grant 操作能力，不是既有角色。GET command/context 同時驗讀取與所屬 pair，不以知道 requestKey 就授權。

現有角色白名單不接受 V2_VISIT_WRITE，F3 只授 READ pair，均不能直接用來寫。未來須獨立 Visit command security chain、精確 method/path matcher、同來源 Origin／CSRF 與專用 feature flag（擬名 V2_VISIT_WRITE_ENABLED，預設 false）。另規劃 GET /visit-security/csrf；不重用啟用 DRAFT Session 寫入的 flag，不全域關 CSRF。這些名稱目前都未實作，不能透過設環境變數假裝開通。

Android 的正式認證另案；不能把 loopback Basic 換成 0.0.0.0 供實機使用。request body 不接受 actor、role、scope 或「已核可」旗標。

### context 回應草案

```json
{
  "sessionId": "9007199254740993",
  "patientId": "SYNTHETIC-A",
  "rulesetId": "9007199254740994",
  "rulesetStatus": "APPROVED",
  "sessionStatus": "DRAFT",
  "expectedRulesetRowVersion": "3",
  "expectedSessionRowVersion": "4",
  "expectedStateRev": "8",
  "expectedScopeGeneration": "0",
  "canSubmit": false,
  "blockers": ["WRITE_FEATURE_DISABLED"]
}
```

所有例子為合成；APPROVED 並非修改現有老師 Ruleset。context 是可過期的唯讀快照，不預留所有權、不作寫入許可。更正 context 另含 visitId、expectedVisitRowVersion、expectedDemandRevision、expectedTaskVersions；不把 generation/版本硬編碼為固定值。

## 2. W03 request 與欄位限制

```json
{
  "requestKey": "f4-synthetic-create-001",
  "patientId": "SYNTHETIC-A",
  "occurrenceNo": "1",
  "expectedRulesetRowVersion": "3",
  "expectedSessionRowVersion": "4",
  "expectedStateRev": "8",
  "expectedScopeGeneration": "0",
  "releaseAt": null,
  "dueAt": null,
  "mobilityProfile": null,
  "demandSourceRef": "synthetic:manifest-001/revision-1/row-A",
  "examRequirements": [
    {
      "examCode": "SYN-ECG",
      "occurrenceNo": "1",
      "variantCode": "UNKNOWN",
      "required": true,
      "earliestStartAt": null,
      "latestEndAt": null
    }
  ]
}
```

| 欄位 | 型別／必填與驗證 |
|---|---|
| path sessionId／visitId、回應 ID | string；正十進位無前導零，1～19 位；NUMBER(19,0) 不轉 Java long／JS number／Kotlin Long |
| requestKey | 必填 string，1～64 ASCII 英數及 . _ : -；client 為一次使用者意圖生成，retry 沿用；不得放病歷號／密碼 |
| patientId | 必填 opaque string，對 PATIENT ID 原值精確比對，無前後空白／控制字元；資料庫字元集 LENGTHB <=20，不能以 Unicode 字數代替 BYTE |
| occurrenceNo（Visit 與每個 Task） | 必填正十進位 string，1～9999999999，對應 NUMBER(10,0)；兩者是不同業務次數，不是同一 counter |
| expected*RowVersion／StateRev／ScopeGeneration／DemandRevision | 必填非負十進位 string、最多 19 位；W03 沒有 expectedVisitRowVersion／DemandRevision，因尚未存在 |
| releaseAt／dueAt | key 必須存在，可 null，否則 ISO offset timestamp，最多 6 位小數；due>=release，未知不補現在或當天 |
| mobilityProfile | key 存在，可 null，非 null 最多 64 CHAR；有效詞彙待 C01，未核定非空詞彙回 422 |
| demandSourceRef | 必填非空 string，<=1000 CHAR；本草案新要求不可 null。由可信來源 registry 解析並驗 pair／版本／核可狀態；不 fetch 使用者提供的 URL |
| examRequirements | 必填 array，1～256；最終含首末有效需求也 <=256（本輪工程上限，不代表 256 項臨床需求） |
| examCode | 必填 string，1～64 CHAR，同 RS 唯一解析 EXAM_DEF_ID；不可從另一 RS 或 V1 EXAM_ID 猜映射 |
| variantCode | 必填 UNKNOWN／GENERAL／ABDOMEN；另驗每個 exam 的個人來源適用性 |
| required | 必填 boolean，不能缺省或用字串／0/1；映射 Y/N |
| earliestStartAt／latestEndAt | keys 存在、可 null，offset timestamp、微秒精度，非空 latest>=earliest；需求硬窗與教師 SOFT 偏好分開 |

未知／重複 JSON keys、錯型別、numeric ID、超長或時區格式等回 400；合法型別但與需求／政策不一致回 422。首次上線最大 HTTP body 建議 256 KiB（B08 需確認）；拒絕超限不部分接收。source/response JSON 另有儲存上限，不無限保存大附件。

同自然鍵的 request 項目重複拒絕；只有經核可政策的首末重列可一致合併。來源臨床項目被漏列、偽新增或變更 required/variant 須拒絕；不能只驗 examCode 在目錄就允許。

## 3. 成功 response（W03／W04／W05 共用形狀）

保留既有 VisitDetail 的扁平 Visit + tasks，再加 command metadata；新增來源資訊不塞進 F2 Task.sourceKind。以下示範 C02 首末政策已核定、合成定義有首末的情況，不能拿此例宣稱真 Ruleset 已核可：

```json
{
  "visitId": "9007199254740995",
  "sessionId": "9007199254740993",
  "rulesetId": "9007199254740994",
  "patientId": "SYNTHETIC-A",
  "occurrenceNo": "1",
  "flowMode": "ADVANCED",
  "status": "PLANNED",
  "arrivalSeq": null,
  "checkedInAt": null,
  "releaseAt": null,
  "dueAt": null,
  "mobilityProfile": null,
  "rowVersion": "0",
  "tasks": [
    {
      "taskId": "9007199254741001",
      "visitId": "9007199254740995",
      "sessionId": "9007199254740993",
      "rulesetId": "9007199254740994",
      "examDefId": "101",
      "examCode": "SYN-FIRST",
      "examName": "合成首服務",
      "occurrenceNo": "1",
      "variantCode": "UNKNOWN",
      "required": true,
      "status": "PENDING",
      "earliestStartAt": null,
      "latestEndAt": null,
      "completedAt": null,
      "sourceKind": "LIVE",
      "rowVersion": "0"
    },
    {
      "taskId": "9007199254741002",
      "visitId": "9007199254740995",
      "sessionId": "9007199254740993",
      "rulesetId": "9007199254740994",
      "examDefId": "102",
      "examCode": "SYN-ECG",
      "examName": "合成心電圖",
      "occurrenceNo": "1",
      "variantCode": "UNKNOWN",
      "required": true,
      "status": "PENDING",
      "earliestStartAt": null,
      "latestEndAt": null,
      "completedAt": null,
      "sourceKind": "LIVE",
      "rowVersion": "0"
    },
    {
      "taskId": "9007199254741003",
      "visitId": "9007199254740995",
      "sessionId": "9007199254740993",
      "rulesetId": "9007199254740994",
      "examDefId": "103",
      "examCode": "SYN-LAST",
      "examName": "合成末服務",
      "occurrenceNo": "1",
      "variantCode": "UNKNOWN",
      "required": true,
      "status": "PENDING",
      "earliestStartAt": null,
      "latestEndAt": null,
      "completedAt": null,
      "sourceKind": "LIVE",
      "rowVersion": "0"
    }
  ],
  "command": {
    "requestKey": "f4-synthetic-create-001",
    "stateRev": "9",
    "sessionRowVersion": "5",
    "demandRevision": "1",
    "scopeGeneration": "1",
    "demandSourceRef": "synthetic:manifest-001/revision-1/row-A",
    "sourceSnapshotHash": "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa"
  }
}
```

sourceSnapshotHash 此處為 64-hex 合成佔位，實際由 server 計算，不採 client 佔位。所有 tasks 須按 Task ID 固定排序且是提交時 <=256 的完整快照；兩個 F2 GET 仍維持獨立的 items/total/page/size/context，不增加 command 欄。網路回應必在 transaction commit 成功之後送出，Cache-Control:no-store。

Web command adapter 可將此結構映成 VisitDetail；新 metadata 用來刷新 versions，不丟給舊 GET reader。Android 如新增 CreateVisit DTO，也須保留 ID/revision/occurrence string 與 nullable 時間。新增的 requestKey/revisions、非 null source、PREVIEW／DRAFT 政策目前皆不在既有正式登記 client 中。

## 4. W04 增補與 W05 更正

W04 合成 request：

```json
{
  "requestKey": "f4-synthetic-add-002",
  "expectedRulesetRowVersion": "3",
  "expectedSessionRowVersion": "5",
  "expectedStateRev": "9",
  "expectedVisitRowVersion": "0",
  "expectedDemandRevision": "1",
  "expectedScopeGeneration": "1",
  "demandSourceRef": "synthetic:manifest-001/revision-2/row-A",
  "examRequirements": [
    {"examCode":"SYN-US","occurrenceNo":"1","variantCode":"ABDOMEN","required":true,"earliestStartAt":null,"latestEndAt":null}
  ]
}
```

全批必須是新增 natural keys，既有同 key 409；來源 registry revision-2 保存完整新需求，server 比較舊有效需求只能增加，不能藉 W04 改舊 required/variant。首末不重建。每成功命令只將 SE.STATE_REV/ROW_VERSION、VI.ROW_VERSION 加 1，新增 Task.ROW_VERSION=0；需求 revision 由 1→2，CS generation 不因改需求而增加。回應沿第 3 節，Visit rowVersion="1"、metadata.stateRev="10"/sessionRowVersion="6"/demandRevision="2"，包含舊項與新項完整 tasks。

W05 建議為完整有效需求集、僅 PLANNED，例：

```json
{
  "requestKey": "f4-synthetic-replace-003",
  "expectedRulesetRowVersion": "3",
  "expectedSessionRowVersion": "6",
  "expectedStateRev": "10",
  "expectedVisitRowVersion": "1",
  "expectedDemandRevision": "2",
  "expectedScopeGeneration": "1",
  "demandSourceRef": "synthetic:manifest-001/revision-3/row-A",
  "changeReason": "合成來源更正",
  "expectedTaskVersions": [
    {"taskId":"9007199254741001","rowVersion":"0"},
    {"taskId":"9007199254741002","rowVersion":"0"},
    {"taskId":"9007199254741003","rowVersion":"0"},
    {"taskId":"9007199254741004","rowVersion":"0"}
  ],
  "examRequirements": [
    {"examCode":"SYN-FIRST","occurrenceNo":"1","variantCode":"UNKNOWN","required":true,"earliestStartAt":null,"latestEndAt":null},
    {"examCode":"SYN-ECG","occurrenceNo":"1","variantCode":"UNKNOWN","required":true,"earliestStartAt":null,"latestEndAt":null},
    {"examCode":"SYN-LAST","occurrenceNo":"1","variantCode":"UNKNOWN","required":true,"earliestStartAt":null,"latestEndAt":null}
  ]
}
```

expectedTaskVersions 必須精確涵蓋交易開始時該 Visit 的所有 Task（包含歷史取消列），去重且無多／漏列；每個 rowVersion 精確相等。changeReason 必填 1～1000 CHAR。最終集合與新 source snapshot 比對，不以「沒列」就直接刪庫。

- 保留項：僅可變更 required/variant/硬窗；不得變 Task ID、examDef、occurrence、Visit／Ruleset。完全相同項不增加 Task rowVersion。
- 新項：同 W04；曾取消 natural key 不復用。
- 撤回項：只可原 PENDING 且無 Execution、Token、事件歷史；保留 Task，STATUS=CANCELLED、COMPLETED_AT=null。**建議同步將 REQUIRED=N 表示來源已正式撤回該需求**，原 required 值完整存於不可變 demand item before snapshot；不是把取消偽裝完成，取消數仍單列。此 read model 語意需 B04/C01 核定，否則 W05 不開放。
- 首末不可撤回或變為 optional；QUEUED／IN_PROGRESS／COMPLETED／SKIPPED 或任何已報到 Visit 拒絕整批更正。不得物理 DELETE Task 或覆寫執行事實。
- 成功回應同第 3 節，包括保留的取消歷史列；SE.stateRev="11"/rowVersion="7"、VI.rowVersion="2"、demandRevision="3"；受影響 Task rowVersion 各 +1。來源改版但值全相同仍是有稽核的新 revision／版本；retry 同 key 不再增加任何版本。

## 5. 擬新增資料持久化細節

以下型別／鍵為 Migration 設計輸入，不是已存在結構。沿用 NUMBER(19,0) 正 ID、TIMESTAMP(6) WITH TIME ZONE、actor 100 CHAR、hash 64 BYTE；精確 SQL、CLOB JSON 驗證與 Oracle 版本相容需另輪驗證。

| 表草案 | 欄位與鍵／關聯 |
|---|---|
| HC_VISIT_COMMAND | COMMAND_ID PK；ACTOR_REF、REQUEST_KEY UQ(actor,key)；COMMAND_TYPE、SESSION_ID、PATIENT_ID、VISIT_ID nullable（建立前）；REQUEST_HASH、CANONICAL_REQUEST CLOB、RESPONSE_JSON CLOB、OWNERSHIP_BEFORE_JSON／OWNERSHIP_AFTER_JSON（含mode/visit/generation/rowVersion）、HTTP_STATUS、RESULT_STATE_REV、CREATED_AT、COMPLETED_AT、STATUS(PROCESSING/SUCCEEDED)。成功後 VISIT_ID 必非 null並FK，record immutable；不同 command type/target 共用 key 視衝突 |
| HC_DEMAND_REV | DEMAND_REV_ID PK；VISIT_ID/SESSION_ID/RULESET_ID composite FK→VI；REVISION_NO，UQ(visit,revision)；PREVIOUS_REV_ID nullable；COMMAND_ID UQ/FK→command；SOURCE_REF(1000CHAR)、SOURCE_HASH、SOURCE_SNAPSHOT CLOB、POLICY_REF/POLICY_HASH、NORMALIZATION_VERSION、ACTOR_REF、CREATED_AT。append-only，來源快照完整且可還原，不只 hash |
| HC_DEMAND_ITEM | DEMAND_REV_ID + TASK_ID composite PK/FK；同 Visit/RS/EXAM/occurrence 關聯必一致；ACTION(ADD/KEEP/CHANGE/WITHDRAW)、BEFORE_JSON nullable、AFTER_JSON、SOURCE_ITEM_REF(1000CHAR)、SOURCE_ITEM_HASH、ORIGIN(SOURCE/POLICY)。每 revision 覆蓋全部 Task 的有效／已撤回狀態，保留 item snapshot；同 Task 的來源變動可用不同 revision 表達 |
| HC_VISIT_WRITE_GRANT | GRANT_ID PK；ACTOR_REF/SESSION_ID/PATIENT_ID UQ；CAN_REGISTER/CAN_EDIT/CAN_READ_SOURCE Y/N，VALID_FROM/VALID_UNTIL、REVOKED_AT、ROW_VERSION。缺列/過期/撤銷/能力=N 拒絕；grant 管理不得由本命令自行新增 |

需求來源 registry 是可信、具版本且只讀的 provider：可先由核可 manifest 的受控匯入建立，不另假設已有醫囑系統；provider interface、來源核定資料與可解析 reference 規則必須一起交付。snapshot 可能含個人需求，僅持久化最少必要內容與來源定位，不保存 token／密碼，存取與保留期限 B08 決定。大量附件放核可外部儲存，DB 保存不可變引用與摘要；不能只指到可被覆寫的檔名。

不使用 HC_VISIT_EVENT 的 SCOPE_CHANGED 假裝 TASK_ADDED／VISIT_CREATED；它只有既定 enum 與 Visit FK，不能保存建立前的命令。RS.SOURCE_REF 是規則來源，TA.SOURCE_KIND=LIVE 是資料類型，均不是個人需求來源。

## 6. 交易、鎖與版本

實作形式建議：Java command service 單一 @Transactional，呼叫無 COMMIT/ROLLBACK/autonomous transaction 的受控 DB writer package；repository／package 不另開交易。DB fence 與 runtime EXECUTE 權限見 16。所有 writer、grant 撤銷與狀態切換必須採一致鎖約定。

固定取得順序：
1. command (actor,key) 唯一列保留：在任何業務鎖之前，避免同 key 兩程序互等業務資源。
2. 該 pair 的 write-grant row（撤權只更新此列，不反向取得業務鎖）。
3. RS → SE（跨場操作時按 Session ID 排序）→ PATIENT（按 ID 排序）→ VI → TA（Task ID 排序）→ PATIENT_EXAM（EXAM_ID 排序）→ TK／CHECK_CONFIRMATION → CS。
4. 來源 registry revision 若可變須在 grant 之後、RS 之前取得其版本鎖；首選不可變已核可內容，以 hash 精確釘選，避免交易中跨網路呼叫。

W03 的一步步行為：
- HTTP 先認證／角色／CSRF／Origin／feature gate／body 純格式；actor 從可信認證取得。
- 驗 write grant／target 可見性，查 command 同 key 已成功時按下一節重送規則處理。新 key 插入 PROCESSING 列後才進入業務鎖；grant 需在 DB 持鎖重新檢查，前面的快照不能替代它。
- 鎖 RS／SE／PATIENT，精確核對 expectedRulesetRowVersion、expectedSessionRowVersion、expectedStateRev；RS 必 APPROVED、Session LIVE且狀態符合 B01。
- 在 PATIENT 根鎖保護下讀現行所有權、V1 安排／未用碼／其他非終態 ADVANCED Visit；採 16 的初版保守進入政策。檢查 CS generation 與預期相同，CS 缺列不自動當 LEGACY。
- 驗來源與需求政策，解析所有同版 EXAM_DEF；首末／硬前置／variant／時間缺件全部驗完再 DML；驗 target patient 仍同授權 pair。
- SQ_VI／SQ_TA 分配 ID，VI 初始 ADVANCED/PLANNED、rowVersion=0，TA LIVE/PENDING、rowVersion=0；不寫 ARRIVAL_SEQ、checkedIn/completed 時間、Token、Execution 或 V1 投影。
- 插入 demand revision=1 與 items；最後鎖 CS 重驗（PATIENT 鎖防其他合規 writer 插隊），設 ADVANCED、VISIT_ID=new id、GENERATION+1／ROW_VERSION+1。同交易 ownership 原子生效，不能先 commit 一個無 Visit 的 FROZEN 佔位。
- SE.STATE_REV+1；SE.ROW_VERSION+1；根據 writer fencing 与授權新鮮度做提交前查核。command 記完整結果／HTTP201／SUCCEEDED，外層交易一次 commit。
- 任一錯誤（含最後一個 Task、來源、CS、版本或 journal 寫入）全部 rollback，不能留下半套 VI／TA／ownership／audit；sequence 間隙正常，不重設 sequence。

W04/W05 同鎖序；target 先做無鎖且授權的 parent lookup，再按序持鎖重新驗同 session/patient/ruleset，不以初查當證據。現有 CS 必 ADVANCED且指向同 Visit/generation。需相同 expected Visit／Demand revisions；W05 還比全部 Task versions，任何差異 409。狀態／來源違反是 422或狀態競爭409；全部 DML 同交易，Session 版本每命令只加一次。

DB grant row 由 command 持鎖至 commit，撤銷交易也鎖同一列：撤銷先 commit，後續 command 必拒絕；command 已先取得鎖，撤銷會等它完成，這是排序而非強制中斷已接受命令。期限在取得 grant 與提交前以 DB clock 查核；不宣稱時間檢查到 COMMIT 指令之間具有零競態。正式權限服務及此排序語意需 B03 核定；F3 檔案二次檢查不能直接承擔寫入原子撤權。

## 7. 冪等、唯一鍵與回滾

- 既有 U_VI_01=(session,patient,occurrence)、U_TA_01=(visit,examDef,occurrence) 只防重複列，不提供 payload 比對或原回應回放。
- 建議 canonical request 演算法 V2-CANON-1：固定 key 次序、補明示 null、精確字串 ID／版本、bool、不依 locale；需求陣列以 examCode/occurrence 排序，時間正規化到 UTC 微秒表示。先拒絕重複 key／不合法需求；hash 包含 actor、commandType、path target、完整 client payload（含 expected revisions），不含 requestKey 本身。來源 hash 與 server 補齊後的 plan hash 另外保存，不用現行政策重算舊 client request。
- 同 actor+key、同 request hash、既有成功結果：先重新驗目前認證、讀取 scope／來源讀取能力，再回原 201/200 body，加 Idempotent-Replayed:true header。**先判 replay，再比對舊 expected revisions**，否則自己的第一次提交會讓 retry 錯誤 409。replay 不寫 rowVersion／stateRev，也不重新跑來源匯入／首末補齊。失去權限回 403／安全404，不洩漏舊 response。
- 同 key 不同 payload／target/type：409 REQUEST_KEY_REUSED，不回原內容。改 payload 或刷新 expected revisions 是新意圖，需新 key。
- 並行同 key：唯一索引序列化，一方 commit 後另一方比 hash 回放；首方 rollback 則另一方可正常建立。唯一 INSERT 的等待要有經測試的 JDBC/DB timeout；不能假設 SELECT NOWAIT 也作用於 INSERT。超時整筆 rollback，回 409 COMMAND_IN_PROGRESS，可同 key 重試。
- journal 的 PROCESSING 列不單獨 commit；失敗交易連 journal 一併消失。沒有 durable FAILED 或「先記成功後補 Task」；無跨 DB 分散式 side effect。
- 不同 key 同 natural key：409 VISIT_ALREADY_REGISTERED／TASK_ALREADY_EXISTS，不自動換 occurrence 或回 201。回覆中只有已授權的目標識別，不替未授權者確認病人存在。
- crash／網路斷線：同 key POST retry 或查本人 command 結果；不藉現有 F2 GET 加 patientId 篩選（它目前拒絕此 query）。命令保留期限及之後重送的拒絕策略 B08 核定，不能清掉冪等證據卻宣稱永久 exactly-once。

## 8. 錯誤契約

```json
{
  "code": "STATE_REV_CONFLICT",
  "message": "場次資料已變更，請重新查詢",
  "requestId": "00000000-0000-4000-8000-000000000004",
  "details": ["expectedStateRev"]
}
```

details 必須是既有 List<String>，不能改成任意物件；requestId 是合成示例，實際 server 產生。不得附 Oracle 原文、來源快照、姓名、未授權 revisions 或其他病人 ID。

| HTTP | code 草案與處理 |
|---|---|
| 400 | INVALID_REQUEST：欄位／JSON／ID／時間格式、未知／重複 keys；無 DML |
| 401 | UNAUTHENTICATED；匿名或失效認證 |
| 403 | FORBIDDEN／CSRF_ORIGIN_REJECTED：缺角色、無 write grant、撤銷／到期；DRAFT缺PREVIEW |
| 404 | SESSION_NOT_FOUND／PATIENT_NOT_FOUND（僅已具查核權者）／VISIT_NOT_FOUND；scope 外 direct Visit 同不存在；command 非本人也404 |
| 409 | STATE_REV_CONFLICT、ROW_VERSION_CONFLICT、SCOPE_GENERATION_CONFLICT、WRITER_MODE_CONFLICT、VISIT_ALREADY_REGISTERED、TASK_ALREADY_EXISTS、REQUEST_KEY_REUSED、COMMAND_IN_PROGRESS、LOCK_CONFLICT |
| 422 | RULESET_NOT_APPROVED、SESSION_REGISTRATION_NOT_ALLOWED、VISIT_REQUIREMENTS_LOCKED、DEMAND_SOURCE_UNRESOLVED/MISMATCH、FIRST_LAST_POLICY_UNCONFIRMED、REQUIRED_DEPENDENCY_MISSING、VARIANT_UNCONFIRMED、INVALID_REQUIREMENT_WINDOW |
| 503 | FEATURE_DISABLED／WRITER_ISOLATION_UNAVAILABLE／WRITE_AUTH_UNAVAILABLE：未具備安全寫入路徑時拒絕；無 DML |
| 500 | INTERNAL_ERROR：非預期失敗；rollback，僅安全 requestId |

尚未實作 route 的實際回應仍依目前 security matcher（可能403／404），不能把本表當已運作功能。新 controller 未來應先認證／角色、再 gate，關閉狀態不測試 DML；只將精確已知 constraint collision 映射409，不把所有 SQL錯誤當重送成功。

## 9. 分層測試計畫（未在本輪執行）

| 測試 | 必須觀察 |
|---|---|
| 純需求驗證器 | 少數臨床項目不擴張28類；首末一致合併／矛盾拒絕；HARD前置缺件；UNKNOWN政策；跨RS、null、20BYTE、NUMBER10/19邊界、SOFT不是硬窗 |
| 來源與授權 | 空來源、錯patient/session/ruleset、被覆寫reference、錯hash、來源失效；READ scope不能write；角色／grant／DRAFT PREVIEW與正式預設拒絕 |
| command MVC | 201／200完整DTO、400/401/403/404/409/422/503、CSRF/Origin、no-store、沒有臨床個資錯誤洩漏 |
| 交易 mock | 最後一項／journal／CS失敗不宣稱成功；沒有 controller/repository 私自commit；預設關閉時零DML／零NEXTVAL |
| 隔離 Oracle 整合（另輪核准） | 多連線同 natural key／同 requestKey／不同hash；grant revoke與command排序；WS1/WS2競爭；權限拒絕舊帳號；真 rollback 後 VI/TA/source/command/CS/SE 前後一致 |
| V1／V2 回歸 | V1合法legacy安排、WS2原碼重送／雙碼競爭回滾，已完成或有碼不移除；F1/readiness/F2/F3與前端契約保留 |

mock 無法證明 Oracle locks／grant撤銷／DDL或commit原子性；需獨立隔離測試資料庫與合成資料，絕不能用目前正式場次試寫。本輪文件檢查不冒稱已通過上述新測試。

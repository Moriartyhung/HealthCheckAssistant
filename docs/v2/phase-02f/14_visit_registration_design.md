# Phase 02F-4：Visit 登記與個人檢查需求設計

日期：2026-11-08（Asia/Taipei）。基底 a34e3bbccb6bbadde303f65a018aaf7f8f4b4060，分支 feature/v2-phase02f3-trusted-scope。本輪只有 14～17 設計文件，不是寫入授權；未查正式 Oracle。本文件所有新 route、表、角色與政策均為草案，決策編號見 [17](17_visit_registration_pending_decisions.md)。

## 1. 已確認的事實及證據

| 事實 | 檔案證據 |
|---|---|
| 共用 PATIENT 是既有受檢者主檔，PATIENT_ID 為 VARCHAR2(20 BYTE)，不是新 Visit 的姓名快照 | health_check_schema.sql；backend/.../admin/PatientManagementRepository.java |
| V1 新增同時可建立 PATIENT_EXAM；更新可更改姓名／安排，並驗同站與前置 | PatientManagementService.create/update/validateArrangement |
| F2 已有兩個 SELECT-only GET，沒有 Visit／Task command controller | v2/visit/VisitReadController、08_visit_task_shared_api_contract.md |
| F3 只提供明確啟用的本機合成 READ scope；正式、無／混合 profile 仍 deny-all | v2/security/V2VisitScopeConfiguration、LocalVisitScopeResolver；11 文件 |
| canRegisterVisit 目前固定 false；現有寫入閘門只處理 DRAFT Session 容器 | v2/session/SessionQueryService.assess；security/SessionPreparationPolicy |
| Web 登記按鈕實際只接受 APPROVED + OPEN + readiness.canRegisterVisit | frontend/src/api/v2/sessionGates.ts |
| 舊設計允許 APPROVED Ruleset 下，在 DRAFT／OPEN Session 建 PLANNED Visit | phase-02e/03 第 5 節；04 W03，尚未實作，與 Web 存在政策差異 |
| VI/TA 沒有 demandSourceRef、需求修訂號或建立命令 requestKey | phase-02b/production/V2000_001_tables.sql |
| CS 只有 LEGACY／ADAPTER／FROZEN，沒有 ADVANCED writer 模式 | production/V2000_003_checks.sql C_CS_04／05 |

production SQL 是版本庫交付結構證據，不能冒稱本輪重新查核真庫 constraint、trigger 或 runtime grants。歷史老師版本仍 DRAFT 的紀錄不等於本輪讀到的即時狀態；未重新核可。28 類／43 站是定義目錄，不是每人健檢套組。

## 2. 建議的登記流程

1. 在核可的場次選取既有 patientId；服務端用 PATIENT 查核與鎖定主檔。新受檢者走原獨立核可的主檔流程，不在 CreateVisit 內偷偷建 PATIENT 或 PATIENT_EXAM。
2. 使用者選擇具版本的「該人需求來源」，例如已核對名冊某列或核可的個人醫囑清單。demandSourceRef 是伺服器來源登錄表可解析的不可變 reference，不接受任意 URL、磁碟路徑或前端自報「已核可」。
3. 從該 Ruleset 的 HC_EXAM_DEF 選實際需要的類別及 occurrence、required、variant、已知硬窗。來源需同 patient/session/ruleset；來源清單與輸入逐項核對。預設沒有全部勾選，不由 Offering 數量展開 Task，也不從 V1 全站安排推論新需求。
4. 純驗證器計算具來源的有效需求；首末政策若獲 B02/C02 核定才補齊 FIRST/LAST。硬前置缺件回 422 並列出缺少的 examCode，不自行新增臨床檢查。
5. 預覽給操作者確認：實際檢查、首末政策加項、來源、UNKNOWN variant、時間未知、當前 revisions、writer 所有權與 blockers。預覽只是計畫，不能取得鎖或表示可 commit。
6. 帶 requestKey、expected revisions 與 expectedScopeGeneration 提交。後端同一交易重新驗權、來源與所有權，建立 1 VI + N TA + 完整需求修訂／項目與命令結果，更新 SE.STATE_REV 與 writer 世代。全部成功才 201；失敗整批回滾，詳見 [15](15_visit_task_transaction_plan.md)。
7. 回傳 PLANNED、PENDING，ARRIVAL_SEQ／CHECKED_IN_AT／COMPLETED_AT 為 null。不建立 Execution、Token、不報到、不開場、不核可 Ruleset、不投影到 V1。
8. 後續首先只提供 PLANNED 的整批增補；更正／撤回另用有稽核的完整需求修訂命令，不提供任意 status PATCH 或實體 DELETE。

### 受檢者名冊與存取

不得讓 V2 UI 直接使用 V1 全域 /api/admin/patients 名冊當成授權名冊。初版可手動輸入 ID，後端仍必須驗可信授權。建議另規劃 GET /api/v2/sessions/{sessionId}/registration-patients/{patientId} 單筆查核，要求 READ、VISIT_READ、VISIT_WRITE 與該 pair 的 REGISTER grant；只回 {sessionId,patientId,patientName}，不回 V1 安排／病史。存在性超出範圍統一 404，缺角色 403；此 route 尚不存在。是否顯示姓名由 B05 決定。patientId 不是身分證明，F3 的 SYNTHETIC-* read grant 不能當 write grant。

## 3. 個人需求政策

| 問題 | 建議規則／未決事項 |
|---|---|
| 28 類檢查 | 只建立來源明列的類別／次數；FIRST/LAST 若核可為全員流程服務，只加這兩個服務，不加其餘臨床檢查 |
| 同類多站 | Task 指向 EXAM_DEF，不含已選 Offering；候選站多個仍是同一 Task |
| 首末 | 從同版 FLOW_ROLE=FIRST/LAST 定義查各一；需與核可規則一致。建議各一 required=true、occurrenceNo="1"，政策版本列入需求來源。此為待確認 B02/C02，不能當已核定 |
| 客戶端也列首末 | 與政策生成內容完全一致時合併一筆、保留雙來源；variant／required／次數或窗矛盾回 422。非首末重複 natural key 拒絕，不靜默去重 |
| 硬前置 | 依同版核可的 HARD 規則檢查所需前置也有具來源需求；不把 SOFT 偏好當硬窗，也不憑依賴自動下醫囑。缺件交操作者／老師補來源 |
| MRI variant | 只能用個人來源決定 GENERAL／ABDOMEN；資料不明維持 UNKNOWN，不能預設 ABDOMEN 或全人套用腹部規則。建議允許 UNKNOWN 的 PLANNED 登記，但阻擋受影響執行／排程，待 C03 確認 |
| 非 MRI variant | 依該類別的核可 variant 適用政策；不適用可明確 UNKNOWN，不推定 GENERAL；目前 Schema 只有 enum，沒有每個 exam 的 variant 適用表，需來源政策解決 |
| required | 必填 boolean，來自需求／已核定流程政策；optional 不表示自動安排全部選做項。取消／跳過不等於完成 |
| 硬時間窗 | 僅輸入來源確認的 earliest/latest、release/due；null 保留未知。09:30／中午等 SOFT 建議不轉硬 deadline |
| mobilityProfile | 64 CHAR 可 null；正式詞彙與來源 C01 未定，不從病人姓名／年齡猜測 |
| 再次到訪／重做 | occurrenceNo 為業務明確的次數，不是 HTTP retry 計數；不在衝突後自動 +1；同類重做須新來源與政策 |
| 已取消項重加 | 不復用舊 Task 或原 natural key；須明確的新 occurrence 與來源，否則 409，防洗掉歷史 |

## 4. 狀態允許矩陣

以下「擬允許」只在寫入授權、來源、writer fence 與必要 Migration 都完成後成立。**目前程式沒有這些寫入 API，任何組合都不會建立 VI/TA。** Schema CHECK 容許列狀態不代表允許對外操作。

| Ruleset | Session | Visit | 登記／需求操作草案 | 分類 |
|---|---|---|---|---|
| DRAFT | DRAFT | 尚未建立 | 只容器／預覽，不建 LIVE VI/TA | 舊設計已有規則；本輪沿用建議，真正 command 尚未實作 |
| DRAFT | OPEN／CLOSED | 任意 | 不得以不一致狀態放行；拒絕並查核，不自動改 RS | 跨表業務守衛，非現有單列 CHECK 保證 |
| APPROVED | DRAFT | 新建／PLANNED | 建議可預登記／增補；需 PREVIEW，不依賴 active calendar 或 solver | **B01 待決策**；02E 設計支持，現有 Web 明確阻擋 |
| APPROVED | OPEN | 新建／PLANNED | 可登記／增補，具全部守衛；不等於報到或執行 | 尚未實作的設計 |
| APPROVED | CLOSED | 任意 | 不新增或改需求，只讀／另案事後更正 | B01 建議保守政策 |
| APPROVED | DRAFT／OPEN | CHECKED_IN | 本期凍結個人需求；若確需追加走未來例外流程 | B04 待確認；不修改執行中的 Task |
| APPROVED | 任意 | FINISHED／CANCELLED | 不改需求、不復活 Visit；重訪用新 occurrence 並重新取得 ownership | B04/B07；取消 Visit 本身也不在本期 |
| 任意 | 任意 | ARCHIVED／ARCHIVE mode | 唯讀，不由登記流程轉 LIVE | 現有設計與 read scope 保留 |

APPROVED 是必要條件但不足以寫入。Session DRAFT 的預登記不要求捏造當天結束、容量或交通資料；開場則仍需真實起訖、active PUBLISHED calendar 與 G02/G03 等守衛。若使用者選 OPEN-only，與現有 Web 一致，但會把純登記耦合到目前尚未完成的開場流程。不能藉開場繞過決策。

readiness.canRegisterVisit 未來應依 B01 與真實前置計算；不能從 F3 scope 存在就改 true。本輪不修改 readiness 或 UI。

## 5. 是否需要修改資料庫

**單純 INSERT VI/TA 現有欄位足夠，但要交付可追溯、可重送且防雙寫的正式功能，建議需要獨立核可的資料庫擴充。** 不建議只加 VI.DEMAND_SOURCE_REF 一欄：無法保存逐項來源、修訂與原回應。

建議新增的結構名稱均暫定，非已存在表：

| 草案結構 | 保存內容 | 必要性 |
|---|---|---|
| HC_VISIT_COMMAND | actor + requestKey、命令／目標、canonical request hash、提交結果／原回應 | 建立時沒有 Visit ID；不能借 VE 的 request key 宣稱一般建立冪等 |
| HC_DEMAND_REV | 每個 Visit 的不可變需求 revision、來源 reference／hash／快照、政策版本、操作者與時間 | 完整保存 demandSourceRef 及其已解析內容 |
| HC_DEMAND_ITEM | revision 與 Task 關聯、增改撤動作、前後需求值、逐項來源定位 | 同一來源改版仍可還原當時選項；Task 只存最新業務值 |
| HC_VISIT_WRITE_GRANT | 可信 actor/session/patient、REGISTER／EDIT／READ_SOURCE、期限／撤銷與版本 | 建議交易式 write grant；不能直接重用 F3 檔案的非原子撤權機制 |
| HC_COMPAT_SCOPE CHECK 擴充 | 建議新增 ADVANCED 模式及合法 context，不另設第二個平行所有權真相 | 現有 LEGACY/ADAPTER/FROZEN 無法明確表示 ADVANCED writer |

另需新增表的 keys/index/sequence、受控 writer package 與 runtime DB grants（[16](16_v1_v2_writer_isolation.md)）。不改 VI/TA 或既有 GET 欄位；新增 FK 與 source/command JSON 檢核等精確 DDL 必須先做版本／命名／權限檢查，再另輪審核 Migration。本輪不產生或執行 SQL。

若不允許 schema 擴充：可做純驗證／計畫與 mock command，真實寫入繼續關閉；不以日誌、HC_MIG_ISSUE、RS.SOURCE_REF、CREATED_BY 或偽造 VE.EVENT_TYPE 代存個人需求／冪等。

## 6. API 草案與前端契約差異

完整 request／response／交易定義見 [15](15_visit_task_transaction_plan.md)。保持 F2 VisitResponse／TaskResponse 型別及兩個 GET 不變，新的寫入回應為既有 VisitDetail（Visit 欄位加 tasks）再加 command metadata。

Web CreateVisitInput 已有 patientId/occurrenceNo/releaseAt/dueAt/mobilityProfile/demandSourceRef/examRequirements；但 demandSourceRef 可 null、缺 requestKey 與 expected revisions／generation。正式 command adapter 必須補齊，null 來源不能原樣送出。Web 目前沒有獨立 listTasks，與 F2 分頁契約需後續整合，不假裝已有完整真 API。

Android Staff 目前只有 check-in／execution 的草案命令，沒有 CreateVisit API；其 requestKey、expectedStateRev、expectedRowVersion 名稱沿用；本設計另外明確區分 Session 與 Visit rowVersion。Android 的可信網路認證仍未提供。所有這些都是後續工作，本輪不改前端。

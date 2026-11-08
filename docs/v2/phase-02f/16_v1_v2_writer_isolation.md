# Phase 02F-4：V1／V2 writer 隔離方案

日期：2026-11-08（Asia/Taipei）。本文件是待核定設計，不是已完成防雙寫；未改 Java／SQL、DB 權限、帳號、服務或流量。保留 F3 a34e3bb，本輪不切分支。

## 1. 現有 writer 盤點

| 入口／實作 | 真正寫入 | 現有保護 | 缺口 |
|---|---|---|---|
| POST /api/admin/patients；PatientManagementService.create | PATIENT INSERT + 選取的 PATIENT_EXAM INSERT，同交易 | ID/姓名 BYTE 驗證、同站限制、前置完整與無環、UK/FK | 不讀 CS、不知 V2 ownership；不能把新主檔自動視為可建 V2 visit |
| PUT /api/admin/patients/{id}；update | PATIENT 改名、PATIENT_EXAM 新增／合法移除 | 鎖 PATIENT，再 lockAssignments；已完成／任何確認碼都不能移除；null examIds 保留，[]要求移除 | 仍能對未來 ADVANCED 病人新增 V1安排；姓名與安排目前在同一入口，隔離時必須分清能力 |
| DELETE /api/admin/patients/{id}；deleteUnreferenced | 條件 DELETE PATIENT | 單句 SQL + FK；有V1關聯則阻擋，新增VI FK也會阻擋 | 沒有跨V2模式政策；service delete 本身沒有 @Transactional 根鎖流程 |
| POST /api/ws1/check；Ws1Service.check | INSERT CHECK_CONFIRMATION（同一 patient/exam 可多個未用碼） | @Transactional、站點／安排／時窗／前置／狀態檢查 | 無 PATIENT 根鎖、無 CS、無可信 V2站點身分；查無V2資料不代表稍後不競爭 |
| POST /api/ws2/complete；Ws2Service.complete | claim CHECK_CONFIRMATION.USED_AT，再條件更新 PATIENT_EXAM 至COMPLETED | @Transactional；碼已用／檢查完成競爭回409，失敗rollback本次claim | 不讀CS；目前先claim碼後改PE，與新全域鎖序不一致，不能原封不動並行切流 |
| V1 progress／patient／next queries | 唯讀 SELECT | 現有查詢 | 非writer，不應因V2改造變成投影更新入口 |
| V2 POST /api/v2/sessions | 僅建立 DRAFT HC_SESSION 容器 | 專用 local feature flag、CSRF/Origin、principal與RS版本 | 不代表 Visit／Execution 寫入已開放 |
| 未來 V2 Visit commands | VI/TA、需求／command journal、SE revisions、CS | 尚不存在 | 必須在正式開放前同時補來源、授權、DB fence及所有writer改造 |

證據：backend/src/main/java/com/healthcheckassistant/{admin,ws1,ws2,v2/session} 的 Service／Repository／Controller；phase-02a/03-migration-and-compatibility.md。V1 SecurityFilterChain 的 servlet registration 刻意只套 /api/v2/*，不能靠新增 V2 route 授權保護 V1或舊 JAR 的 JDBC 寫入。

## 2. HC_COMPAT_SCOPE 的實際能力與缺口

現有欄位：PATIENT_ID PK/FK→PATIENT、VISIT_ID nullable且 UNIQUE、MODE、GENERATION、SWITCHED_AT、CREATED_AT/BY、UPDATED_AT、ROW_VERSION。複合 FK (VISIT_ID,PATIENT_ID)→VI 同病人。現有 C_CS_04 僅 LEGACY/ADAPTER/FROZEN；C_CS_05 要 ADAPTER 有 Visit 且generation>0、FROZEN有Visit，LEGACY無此額外限制。

重要後果：
- CS 是 **patient 級唯一列**，不是 session/patient 雙主鍵。首版無法承諾同人多場同時由不同writer管理。
- CS 現有 MODE 沒有 ADVANCED。VI.FLOW_MODE=ADVANCED 與 CS.MODE 是不同概念，不能直接寫同值或假稱ADAPTER代表進階流程。
- FROZEN 是停寫，不是「只禁止V1、允許V2」；沒有Visit時也不能先INSERT一個FROZEN佔位（違反C_CS_05）。
- CS 缺列在現有程式中不影響V1；未來受控writer必須 fail closed，不能查無列就永久默認LEGACY，否則漏列即繞過隔離。
- GENERATION 是所有權切換世代，不等於授權角色、F3 read grant、Task occurrence、SE.STATE_REV或任一ROW_VERSION。

### 建議：擴充 CS，不另立相衝突的 ownership 表（B03）

只提議新增 ADVANCED enum/context 分支；ADVANCED 必須 VISIT_ID 非null、GENERATION>0、同patient Visit，且由受控package驗 VI.FLOW_MODE=ADVANCED。C_CS_04／05需另輪Migration更新，不在本輪執行。保留既有模式與歷史含義。

| CS 模式 | 唯一業務真相與允許 writer |
|---|---|
| LEGACY | 受控 Legacy writer 操作 V1；V2 只讀。新建ADVANCED須通過獨立移交命令／CreateVisit全交易 |
| ADAPTER | 只有核可 adapter，V2 TA為真相，同交易維護合法V1兩態投影；本期不開放 |
| ADVANCED（擬新增） | 只有V2 command package，禁止原V1安排、WS1/WS2，且不將V2狀態投影為V1 PENDING |
| FROZEN | 業務寫入全部拒絕，只容管理者核可的診斷／恢復流程；不能被普通command拿來自動解凍 |

替代方案是新設單一 writer registry，讓CS只處理legacy adapter；但會新增所有權同步與搬移規則，不能兩表各自判斷誰能寫。若使用者不接受CS CHECK擴充，本期維持只讀／純計畫，不能借FROZEN或LEGACY繞過。

首版建議一病人最多一個 PLANNED／CHECKED_IN ADVANCED Visit（跨場皆檢查）；terminal Visit 也不自動釋放 CS。下一次到訪要另經檢查與明確世代切換，不因換 occurrenceNo 就重奪ownership。此是 B06/B07 的保守初期政策，不是現有UK保證。

## 3. 不讓舊版服務繞過的必要邊界

**只在新版 Java 加 if／只改網關／只鎖CS都不夠。** 舊程式不遵守鎖約定，且若仍有owner或直接DML憑證，就可跳過新的條件。

建議的可落地正式方案（B03，需使用者安排 DBA）：
1. Schema owner HEALTH_CHECK 僅部署用途，不供任何 runtime 使用。為 Legacy、V2 command、grant管理建立不同低權限 runtime 身分；名稱暫定 HC_V1_RUNTIME、HC_V2_RUNTIME、HC_GRANT_ADMIN。
2. Legacy runtime 只有必要SELECT與 EXECUTE PKG_HC_LEGACY_WRITER；V2 runtime 只有必要SELECT與 EXECUTE PKG_HC_VISIT_COMMAND；grant管理另有核可package。runtime 對 PATIENT／PE／CC／VI／TA／CS／command／demand／write-grant **沒有直接INSERT/UPDATE/DELETE，也沒有DDL／ANY類權限或任意代理owner途徑**。
3. definer-rights package 提供窄命令，不接受自由SQL、表名、任意狀態或client actor。Legacy package只允許LEGACY scope；V2 package只允許指定ADVANCED移交／同Visit修改，內部同樣驗CS與generation，不把Java已驗當授權證明。
4. 舊 JAR 的直接 jdbc.update 即使打到相同DB也會權限拒絕；其原有owner／直接DML憑證必須撤換並使舊連線池／既有DB session失效。若仍有未盤點批次、同權限帳號或舊服務可寫，**不得開V2 writer**。禁止僅在HTTP網關擋路由後宣稱安全。
5. package caller 的 Session User 必須在允許清單，不能用definer下的CURRENT_USER誤判原始caller。V2 actor須由核可認證broker／可驗證簽章與受控application context建立，再查DB write grant；單純讓runtime傳actor字串或header不算可信。正式identity/context通路未接上前，package不對正式請求開放。
6. package不COMMIT、不autonomous transaction；與Java外層交易共用連線，確保VI/TA／command／CS一次commit或rollback。表owner/DBA的救援操作屬額外稽核的維運權限，不宣稱可防惡意DBA。

替代：在共享raw-DML環境加DB triggers驗安全context與CS；但要面對statement/row trigger鎖序、mutating-table問題、批次／owner繞過及舊客戶端錯誤語意，不能寫一個row trigger就宣稱完成。本輪推薦受控package + credentials隔離，不交付未驗證trigger。若無法撤直接DML權限，選維持V1唯一writer，不新增V2正式寫入。

## 4. 共同交易鎖與各入口改造

全域順序沿15：command key → write grant（如需）→不可變來源釘選→RS→SE排序→PATIENT排序→VI→TA排序→PE排序→TK/CC→CS。原legacy不持SE即可，但不允許先取得PATIENT後才升級取得SE。

- CreateVisit：SE→PATIENT根鎖保護「查無其他active Visit／V1工作」與後續VI/TA建立。CS最後持鎖並核對預期generation；所有ownership切換也必先鎖PATIENT，不能直接更新CS。僅鎖查無列的CS沒有互斥作用。
- Legacy管理：更新／安排／刪除全部先鎖PATIENT，查CS必LEGACY，再按PE/CC/CS順序修改。只改姓名也走統一主檔能力政策，不能由名稱變更入口夾帶examIds繞過。
- 新PATIENT：主檔命令在同交易INSERT PATIENT＋CS(LEGACY,generation=0,visitId=null)，唯一鍵處理並行重複；非新PATIENT必已有CS，不在寫入時自動補漏列。
- WS1：在任何碼INSERT前先鎖PATIENT→PE→CC→CS並驗仍LEGACY。原多個unused code語意可保留，但不可在已ADVANCED後發碼。
- WS2：可先無鎖讀code找patient；之後重新從PATIENT根鎖開始，依序鎖PE／CC／CS，重查code尚未用及模式／世代，再claim與完成。不能拿無鎖初查當最後證據，不能維持先CC後PE的舊鎖序。
- scope已是ADAPTER的舊WS呼叫不走legacy package；若另案實作adapter，必先解析SE／Visit context，再按全序重新驗，禁止持PATIENT鎖再取SE。
- SQL update 必有expected版本／狀態／generation條件且affectedRows=1。有限鎖等待／deadlock作整筆rollback，回409 LOCK_CONFLICT，不局部重試已取一半鎖的命令。retry由client同requestKey重送全交易。
- CS generation/rowVersion在所有權切換+1；一般需求變更只驗generation、不增加它。SE.stateRev是場次計畫快照失效指標；Visit.rowVersion保護整批需求；Task.rowVersion保護各列。不能只比GET readiness布林值。

PATIENT是共用序列化根，即使不同Session的兩個CreateVisit也不能同時讓同一人取得兩份active ownership。新package必在DB內實施，不能只依賴HTTP service鎖。現有V1與V2程式目前沒有全部遵守本節，這是實作待辦。

## 5. 安全啟用／移交次序（未執行）

1. 盤點所有帳號、JDBC連線池、批次與寫入入口、當前交易；記錄可回復的權限／版本清單，不讀出或提交密碼。
2. 核准停寫窗口；阻止新V1/V2 command並drain既有交易。確認無舊writer繼續持鎖／執行。不能在未停寫時偷偷backfill ownership。
3. 隔離DB先驗DDL／package／grants與rollback；正式Migration另輪批准。為既有PATIENT建明確CS LEGACY基線及核對筆數，generation依核可migration清單，不以漏列默認。
4. 部署所有受控writer與低權限憑證；撤原owner/direct-DML runtime權限，處理舊DB sessions。先只恢復LEGACY寫入，驗V1合法操作與舊服務直寫被拒絕，V2 flag仍false。
5. 選擇經授權、已確認需求與APPROVED Ruleset的patient。初版建議 **只接受完全沒有PATIENT_EXAM及CHECK_CONFIRMATION的patient**；歷史COMPLETED也不自動當可移交，因V1沒有場次／generation足以判明目前與歷史。不得刪舊資料以通關。
6. CreateVisit在同一transaction建立VI/TA與來源後，CS LEGACY→ADVANCED、綁newVisit並generation+1，同時記command與新需求來源／ownership前後快照。第一筆建立不偽造VE.SCOPE_CHANGED(from LEGACY to ADVANCED)：現有VE enum/context不支持ADVANCED，應由新command journal保存。
7. 此後legacy package對該patient改安排／WS1／WS2均拒絕，不投影新任務到V1。其他LEGACY病人仍可由唯一legacywriter操作。
8. 觀察指標：ownership衝突、非法直接DML、鎖等待、requestKey衝突、版本衝突與寫入前後帳。只有所有前置驗收完成且B/C核定後，另案逐步核准真實write flag。

「新病人／新ID」本身不是防雙寫；必須同樣有CS、根鎖與DB權限隔離。當V1有歷史資料或尚未核對source時維持LEGACY，不自動建LEGACY_COMPAT／ADAPTER、不自動匯入或投影。

## 6. 出錯、回滾與恢復

- 同一命令中任何Task／source／journal／CS失敗，VI/TA／CS／SE／source／command全回滾；V1 WS2失敗也必回滾該碼的claim，保留既有語意。
- 網路失敗用已核定requestKey回放，不再登記新occurrence；鎖超時不手動解鎖／重設sequence。
- 權限配置／舊服務隔離未驗證：維持feature off並回503，不以「目前沒看到舊請求」當保證。
- 發現新舊來源不一致：停止該scope寫入；有Visit時才可經受控管理流程轉FROZEN並generation+1／保留稽核。無Visit的異常legacy使用全域或獨立維運閘門停寫，不能違反現有FROZEN CHECK。
- ADVANCED產生後不自動改回LEGACY，也不靠回舊JAR或把Task改回PENDING恢復。保存來源／事件與DB fence，修復前進；若要移交新Visit或回退另做核對方案。terminal Visit不自動清CS讓舊碼復活。
- PATIENT刪除因VI/CS FK受阻是必要歷史保護；不加CASCADE、不砍V2紀錄來讓舊刪除成功。

## 7. 必要的隔離驗收（未在本輪執行）

| 競爭／攻擊場景 | 預期 |
|---|---|
| 同patient兩個Session並行CreateVisit | PATIENT根鎖序列化，一個取得ownership，另一個409，無雙active |
| 管理新增V1安排 vs CreateVisit | 鎖後重查：其一先完成，另一方依當前CS／PE拒絕；沒有兩套待辦 |
| WS1發碼 vs移交；舊WS2碼在移交後回來 | 同根鎖；已ADVANCED不發V1碼／不更新V1完成，不因CODE1有效就放行 |
| 有完成紀錄／未用碼／CS缺列／FROZEN／ADAPTER | 初版CreateVisit拒絕，不清資料、不默認LEGACY |
| 舊JAR／批次用原帳號直寫PE/CC/VI/CS | 權限拒絕，即使省略HTTP及新版Java檢查也不成功；若可成功，驗收失敗 |
| 新runtime任意tableDML／自己改write grant／DDL | 權限拒絕；只有窄package命令 |
| 需求更正與報到／grant revoke並行 | 同序鎖、版本／世代／能力核對，一個合法排序結果，沒有部分成功 |
| package最後一步故意失敗 | 查核所有關聯表與版本均回到交易前，sequence間隙不作失敗 |

必須由隔離 Oracle 多連線驗證，mock只能驗呼叫順序與拒絕路徑。正式DB版本／既有權限／trigger現況本輪未查；本方案要通過後續實證，不能用這份文件宣稱已防止真庫雙寫。

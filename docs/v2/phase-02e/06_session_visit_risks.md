# Phase 02E-2：阻礙、相容性與決策風險

日期：2026-10-19（Asia/Taipei）。以下是依檔案／程式與使用者現況確認的缺口，不是Oracle故障診斷。本輪不連庫、不改資料、不建立正式帳號／場次。

## 1. 必須先解決的阻礙

|編號／優先度|證據與影響|解法／未解決時替代|
|---|---|---|
|R01 BLOCKER：DRAFT規則|老師RS仍DRAFT；G01發布服務未見實作，現在PREVIEW不等於核可|先實作並驗G01來源／首末／軟硬／變體與核可人；現況只可規劃DRAFT場次容器及預覽，不能建LIVE visit|
|R02 BLOCKER：寫入認證／CSRF|V2LocalIdentitySource只允許READ/PREVIEW；chain只GET＋denyAll其他method|另核准本機命令權限、精確matcher、資源scope及CSRF流程；不能只加環境角色、改permitAll或disable CSRF。未齊時所有POST維持關閉|
|R03 BLOCKER：需求來源保存|HC_VISIT／HC_VISIT_EXAM沒有需求SOURCE_REF/HASH；EE/VE沒有建立／增項事件|核可Schema修訂或真正持久不可變的外部來源索引及task關聯；沒有既成可直接採用機制，W03/W04不開。前端可整理未提交草稿，但不得顯示已登記|
|R04 BLOCKER：V1／V2 writer競爭|原WS1／WS2及主檔安排不讀compat scope／ADVANCED；V1隨時可為同人發碼／改安排|若要LIVE visit，另核准所有入口互斥與統一鎖序／部署drain，或能強制執行的隔離策略。只挑新病人、先查無待辦、寫scope列都不足；未能授權改造原入口時維持場次草稿與查詢|
|R05 BLOCKER（OPEN）：end／日曆／容量未知|C_SE_09要求OPEN/CLOSED有start、end、active rev；CW要求capacity正且起訖必填|由現場提供來源，日曆G03核可；不預設1、16:00、不用中午建議替代結束。缺件可保存DRAFT；核可RS後純PLANNED登記可先於OPEN|
|R06 HIGH：命令稽核／重送|SESSION/VI/TA沒有command ledger；EE/VE事件類型不含SESSION_CREATED等|初建以自然UK防重、409＋GET確認；不要承諾Idempotency-Key回放。日期變更／取消等要另核可稽核來源；不塞假event或HTTP log替代|
|R07 BLOCKER（實際執行）：站點授權及TTL|Basic只有全頁READ/PREVIEW，無可信workstation context；TOKEN_TTL_SEC未核可|執行命令逐offering授權、核可TTL、token hash與原子claim；不信body自報station，不沿用舊碼於新流程|
|R08 BLOCKER（相關排程）：路徑／變體／共享資源|四TR是HINT，PET位置未知；個人MRI變體、mobility、共享占用未知|保留未知，依真需求補齊有向EDGE等；一般MRI不套腹部規則，不把跨場資源當隔離。純登記不以完整矩陣當前提，但solver與相關現場判斷不假裝完整|
|R09 HIGH：跨表守衛未落地|FK/CHECK不保證RS核可、active CA發布、FIRST/LAST、required完成或task/attempt一致|CommandService鎖序、CAS及交易；失敗全rollback。SQL能INSERT不代表業務允許，不能繞過G01～G08|
|R10 HIGH：現場時間與歷史|V1發碼只有確認時間／完成，不能推實際開始|LIVE attempt真實開始／完成；legacy完成可無attempt。ARCHIVE保真只讀，不把歷史轉現場或補現在時間|
|R11 HIGH：共用PATIENT刪除|F_VI_02引用V1 PATIENT，無cascade；新增visit將使原本無V1安排的病人也不可刪|既有PatientManagementService.delete已將DataIntegrityViolation轉409；新增歷史造成刪除可行集合改變仍須人工接受，不宣稱所有舊刪除都維持成功。不得刪visit解除FK|
|R12 HIGH：版本一致性|STATE_REV／ROW_VERSION只是欄位，舊程式不更新；GET多次SELECT無自動一致快照|新命令原子更新；readiness持一致讀策略或revision前後核對；未評估false，stale409，不能前端看到ready就直接更新|
|R13 HIGH：Schema實體與檔案差異|本輪只讀production SQL；使用者確認建表與定義資料，但未逐一查本輪11表constraint／並行行為|後續另授權只讀metadata核對；Oracle寫入／鎖測試必在另核准可寫隔離副本。不能直接跑有DML的OracleIT於正式庫|
|R14 HIGH：個資／本機身份|現有V2_READ屬定義查閱，不可擴張為全場病人；場次／visit資料含身分、位置、飲食資訊|新增最小scope、欄位遮罩與稽核；帳密只記憶體，沒有URL/storage/log。不得為本機方便建正式網路登入或把Basic暴露到外網|
|R15 HIGH：收場／取消政策未核可|SE沒有CANCELLED，LIVE不能ARCHIVED；VE沒有VISIT_CANCELLED；required skip不等completed|初期不開泛用status修改／刪除，CLOSED留史。收場前active attempts／未用token／未完成visit的政策需人工確認，不自造enum|

## 2. Schema足夠與不足的範圍

|目標|資料模型判定|目前能否直接實作開放|
|---|---|---|
|DRAFT場次容器／查詢|SE、RS與現有sequence足夠，無需新表|可作下一個最小包，但POST需R02先完成；本輪沒有寫入|
|日期／開始／狀態管理|可表達STARTS_AT＋region；無獨立日期，無CANCELLED；修改歷史未完整|建立時可保存已確認起訖；修改／OPEN另守衛，不能直接開所有狀態|
|本次visit＋需求|FK／UK／基本狀態足夠；來源稽核缺口與writer互斥不在DB自動完成|目前不具備；等R01～R04，不能以DRAFT測試身份通過|
|現場執行／事件|EX/EE/VE/TK可表達真實事實與授權|等OPEN、營運資料、可信站及token政策；不是本地CRUD就能安全執行|
|V2.1求解／完整叫號|現有輸入預留，plan三表未建、叫號欄位不足|不具備且本輪禁止提前實作|

## 3. 待人工決策清單

1. 規則核可人與G01證據；不要求為核可而虛構容量／PET地點，但必須有真正發布程序。
2. 本機命令身份的能力及場次／病人scope；CSRF取得／傳送策略；不能以修改環境變數當成已支援新權限。
3. 需求來源最小保存方案：若外部檔案／上游庫，必須有不可變ID、內容hash、task／visit可追溯索引、存取權限、留存與失敗一致性證據；檔案與Oracle並非同一transaction，不能宣稱原子提交。若做不到，另提Schema設計修訂，本輪不執行。
4. V1 writer的統一部署／互斥、病人適用範圍、未用legacy碼與同時安排的處理。若要求V1原程式完全不變又要同人同時ADVANCED，現況不可安全保證；不得隱藏此衝突。
5. 真實日期、end、站點容量、resource demand、開放／休息窗口；共享資源跨場隔離；token時效；MRI變體與必要路徑來源。
6. 首末服務自動補齊、需求重複occurrence、required增補／取消、收場與歷史保留政策；新增V2歷史造成PATIENT不可刪的影響。

## 4. 失敗與回復原則

場次／visit／task建立是DML交易，不摻DDL。中途失敗rollback全批，sequence跳號不修；網路回應遺失先GET自然鍵，不自動重送造成另一筆。日曆發布失敗保留原active，CAS衝突不覆寫。命令功能停用可停止新操作，但已登記資料／事件保留，不drop表、不刪V1或回寫舊狀態。

LIVE執行後不能保證無損回V1；ADAPTER要FROZEN／drain／0差異對帳，ADVANCED不壓成PENDING。前階段使用者接受略過額外備份的部署風險，不是本輪後續寫入／測試的授權，也不消除恢復策略需要。本輪不產生Migration、部署或清理腳本。

# Phase 02E-2：分階段實作與驗收計畫

日期：2026-10-19（Asia/Taipei）。**本輪只有文件檢查，沒有執行新的應用、API、Oracle或寫入測試。** 下列測試全部是未來授權後的驗收條件；不能將勾選清單或舊53例前端／239例後端當成新場次流程已通過。

## 1. 建議實作順序與停止點

|順序|交付範圍|進入條件／停止點|
|---|---|---|
|0|人工審核03～07、確認需求來源／writer／命令身份政策|本輪停在文件；不自動開發寫入|
|1|S01～S03場次查詢、readiness與空資料畫面|可先唯讀，新增scope；保持8GET與V1原功能，未評估就緒一律false|
|2|本機命令授權／CSRF＋W01 DRAFT容器及建立畫面|只能LIVE/DRAFT，RS為DRAFT時僅準備容器；缺end／capacity不補值。此是建議最小下一包，完成後停下審核|
|3|G01規則核可（P01）、需求來源持久化／命令審計決策、V1 writer互斥|可與查詢設計並行；P01雖列API的M3管理群，**必須在M2的W03/W04寫入前完成**。未解阻礙時保持場次草稿，不建LIVE visit|
|4|V01～V03＋W03/W04、單頁受檢者／需求精靈|只建APPROVED規則的ADVANCED/PLANNED及真實所需task，可在SE仍DRAFT時先登記；不要求先完成solver／完整移動矩陣。來源／單writer／權限缺任一即停止|
|5|真實日期與end、CP容量／demand、完整日曆revision、P02～P06|G03與OPEN門檻通過才開場；不因人工需要演練就塞1容量或假end|
|6|check-in、EX／EE／VE／TK現場命令及E01～E03|可信工作站、TTL、全交易狀態與事件守衛、營運政策皆具備；不實作叫號或OR-Tools|
|7|另案WS1／WS2 adapter與V2.1輸入銜接|核可映射、drain、單writer、對帳；V2.1三表與solver另案，不自動延伸本階段|

因目前RS DRAFT與其他BLOCKER存在，**不能承諾下一包同時完成真實受檢者登記**。當下可驗收的最小範圍是查詢＋安全DRAFT容器；「在記憶體整理未送出需求」只能標示草稿，不替代資料庫登記。任何另案Schema修訂／V1入口修改都須新的具體範圍核准。

## 2. Schema與共通契約驗收（未執行）

- 以production部署SQL對照十一表全部欄位、NN、FK及狀態；未來另授權唯讀metadata確認實體一致，不能只因152筆查得到就推定各表constraint有效。
- "MODE"需正確引用；SESSION_DATE、ACTIVE_PLAN_RUN_ID、CALLED等不存在欄位不出現在SQL。TIMEZONE_REGION／offset驗證，NUMBER(19,0)與revision JSON字串完整，nullable值不轉0。
- SQ_SE／SQ_VI／SQ_TA／SQ_EX／SQ_EE／SQ_TK／SQ_VE等既有sequence正確使用；CAL_REV是同場複合revision，在SE鎖下分配，沒有假造SQ_CA。GET不NEXTVAL或自動建立資料。
- PK／UK只防結構重複；補測跨表G01～G08。所有更新須重驗父同場／同版，不能透過可空FK繞過授權與完整性。

## 3. M1場次與本機安全驗收

|案例|預期|
|---|---|
|列表空／父不存在|200空items；不存在id404，不造當日場次|
|建立DRAFT容器|可信actor、合法code/version/時區；只寫SE，active NULL、stateRev=0，201；V1資料及RS狀態不變|
|老師RS DRAFT|有PREVIEW及命令權可存容器，但canRegisterVisit/canOpen/canExecute=false；無PREVIEW403|
|未知end／日期|容器保留NULL；無SESSION_DATE欄，日期不以今天替代；OPEN拒絕而非補值|
|時間格式／region|錯offset／無效region／非08:00老師開始／end≤start拒絕400或422；不依瀏覽器時區暗改|
|重複sessionCode／CAS|409且不新增第二筆；日期變更若未具審計功能則保持關閉|
|權限／CSRF|現有READ/PREVIEW不能自動POST；未登入401、能力不足403、缺CSRF／不允許Origin拒絕，合法本機流程才成功|
|V1隔離|security proxy／新token取得入口限V2，原V1十一API路徑、body、JSON、HTTP與認證不變；沒有全域CSRF或Basic規則污染|
|未知／未評估|readiness按feature列出缺件；不能因Schema有列就true|

新增命令權限的環境allowlist／精確matcher須先測；本機秘密仍不進Git、Vite變數、URL、storage或console。上述不是允許代理現在要求密碼／啟動服務。

## 4. 受檢者與需求驗收

- R01～R04未解時W03/W04不寫任何列；DRAFT_RS嘗試登記422，不能以LEGACY_COMPAT／ARCHIVE假裝新LIVE visit。
- PATIENT只引用既有身分；不存在404。新visit影響既有PATIENT刪除時回既有409，保留歷史；需人工接受新增歷史保留效果，不連帶新增V1安排。
- 同場同人occurrence唯一；異版exam、跨人／場參數、違反scope、來源缺漏、非法variant／required、重複／矛盾首末拒絕。MRI未知不套腹部SOFT；同類替代站只有一task，不自動全28類。
- 原子交易：故意使第2個task失敗，確認VI、第1個TA、stateRev更新皆rollback；序列跳號可接受。成功才一次性完成所有需求。
- VI PLANNED；報到與到達序NULL；TA PENDING且completedAt=NULL。FIRST/LAST明示補齊各一required，來源關聯可追溯，不是只驗CREATED_BY有值。
- W04只在PLANNED增補；stale visit/state rev409，不覆蓋他人需求；重送自然鍵409並GET確認，不承諾不存在的冪等回放。
- 同人跨兩session競爭、V1安排／發碼／完成與V2登記競爭，需所有writer互斥。單純「先查無舊資料」的測試不能算通過；所有舊instance／批次都要列入。
- progress六態分開，required cancelled/skipped不能當completed，零需求不顯示100%。跨場不合併；沒有attempt時startedAt／站點未知，不倒推。

## 5. 日曆／現場／未來銜接驗收

- SE先active=NULL→CA→windows→active切換的資料順序正確，不重跑DDL。CAL_REV同場同RS、parent較小；published／retired歷史保留。
- 同CP同revision重疊拒絕、相鄰允許；UTC同瞬間UK正確，虛擬欄不INSERT。ALLOW交集再扣BLOCK，容量變化可跨連續區間，關閉缺口不可跨。
- 無真實end／capacity／demand／有效日曆不OPEN／不執行；09:30／中午是SOFT，不能因超建議而拒絕完成。
- 報到真實寫CHECKED_IN_AT／ARRIVAL_SEQ及ARRIVED；check-in不自動完成首櫃檯。ATTEMPT_NO及ARRIVAL_SEQ不是正式叫號號碼。
- 開始／完成真實時間，LIVE完成必有offering與startedAt；發碼不造開始；legacy完成可EE無attempt。TOKEN不能跨人／場／站，原子claim及task一次成功，失敗不能留USED_AT。
- EE/VE同requestKey同payload只一次，不同hash409；不新增不存在的事件型別，不將token明碼放DETAIL_JSON／log。
- 未來solver讀取固定ruleset、active CAL_REV及STATE_REV快照；缺必要EDGE／位置／共享資源政策阻擋相應求解。驗收不要求本輪建plan表或跑OR-Tools。

## 6. 前端與真庫驗證分層

前端：沿用Vitest／Testing Library，Mock狀態與權限，不連正式Oracle。新增測試場次空／載入／401／403／409／422／500、DRAFT禁登記／OPEN、未知欄位、整批提交、禁止自動POST重試、離頁清秘密／個資及abort、首末／變體與進度。原31例V1及22例V2唯讀回歸繼續保留，不能刪改斷言求過。

後端：Controller／Query／Command／Repository分層mock測試先於實作；普通測試排除真DataSource。Oracle constraint、TIMESTAMP、rollback、鎖競爭／隔離級別不能以Mock替代。正式環境僅在另授權後做唯讀核對；具DML副作用的競爭與故障注入只能在另核准的可寫隔離環境。現有*OracleIT不因本文件而取得執行授權。

人工端到端：每階段先確認合法身份／資料來源／對應scope，以真正查詢與commit後對帳驗證，記錄HTTP及不含個資的彙總；不回報密碼、Authorization、token明碼或病人JSON。記錄V1未變資料範圍及多instance部署狀態；GET成功不代表命令交易通過。

## 7. 本輪文件交付驗證

03～07完整回答Schema、API、UI、阻礙與順序。03附錄直接抽取production的11個CREATE TABLE、全部對應PK/UK/FK/CHECK及條件唯一索引，保留欄位與約束原文；本輪只做文字一致性檢查，不解析／執行Oracle SQL，也沒有測試新功能。

基線於新增文件前存於代理記憶體，覆蓋374個既存檔（排除node_modules／target／dist／build／.git／.gradle／.tools／.npm-cache）。結束時比對必須0修改／0刪除，新增限本目錄03～07；不得藉文件任務改Java、React或SQL。Markdown圍欄、五檔存在、十一表附錄、來源DDL／PK／FK文字及檔案連結另外靜態核對；最終結果以本次實際檢查輸出為準，不填入應用或Oracle已通過。

相關文件：[03資料設計](03_session_visit_design.md)、[04 API](04_session_visit_api_plan.md)、[05 UI](05_session_visit_ui_plan.md)、[06風險](06_session_visit_risks.md)。後續實作需人工確認具體下一包，不自動進入場次／受檢者寫入、正式登入或智慧排程。

本輪最終靜態檢查結果：11個CREATE TABLE、31組PK/UK、22組FK原文與117條CHECK條件均與production SQL逐項相符，0來源差異；五檔Markdown圍欄及本機.md連結0錯誤、0編碼替代字元。記憶體基線比對374個既存檔為0修改／0刪除，新增僅03～07五份文件。此結果只證明文件與來源SQL及作業範圍一致，不代表Oracle或未實作流程已驗收。

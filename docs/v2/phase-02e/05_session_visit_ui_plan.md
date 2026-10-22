# Phase 02E-2：場次與受檢者 React 操作規劃

日期：2026-10-19（Asia/Taipei）。本輪只規劃，以下畫面／route尚未新增。既有/staff、/patient、/admin及/admin/v2保持原用途，已成功顯示的老師資料不受本輪影響。

## 1. 建議資訊架構

|階段|擬議route／畫面|內容|可操作界線|
|---|---|---|---|
|M1|/admin/v2/sessions「場次管理」|版本／日期／狀態篩選、分頁列表、明確空狀態、場次詳情面板|先讀取，再核准本機命令權限後建立DRAFT容器|
|M1|同頁「建立場次草稿」表單|sessionCode、規則版本、日期、開始／結束、時區；確認摘要|不接受mode/status、不可點一下自動OPEN；缺end可存DRAFT|
|M2|同頁選定場次的「受檢者」面板|本場visit列表、登記／未報到／已報到／結束／取消分組|讀取需個資scope；不從V1彙總進度混入|
|M2|同頁「登記受檢者＋檢查需求」精靈|選既有patientId、來源參照、實際項目／MRI變體、首末服務確認、整批提交|只在server canRegisterVisit=true及命令角色足夠時開放|
|M2|同頁visit詳情／需求表|task六態、required完成數、來源可追溯性、真實attempt連結|未有執行不得顯示假的開始／站點；不提供改完成狀態按鈕|
|M3|/admin/v2/sessions/{sessionId}/calendar（待核准）|revision、原始窗口來源、CP容量、ALLOW/BLOCK與時間線|只編DRAFT新revision；發布與OPEN分開且二次確認|
|M4|visit執行／事件面板（後續）|attempt與append-only事件、實站、真實時間|新增可信站能力後才開開始／完成／token；沒有叫號或solver頁|

M1/M2先用單頁master-detail避免過早擴張導航／登入系統。sessionId／visitId可作選取狀態或非秘密route識別，帳密、病人姓名、token不得進URL。既有/admin/v2保留獨立的老師資料檢視；離開該頁仍清除其帳密。

## 2. 最小本機流程與目前可走到哪裡

1. 進場次工作區，以獨立本機Basic身分登入。現有READ/PREVIEW只足以預覽，不假設可寫；新命令授權與CSRF未落地時顯示「唯讀／建立功能尚未啟用」。
2. 查版本與場次；若無資料顯示「尚無場次」，不預建當日場次。選老師DRAFT版本時明示「僅可建立準備容器，不能登記現場／開場」。
3. 人工填場次代碼、確認日期／開始與時區；老師08:00可由RS提示，不能自動取今天。未知結束留空；日期需轉成帶offset的STARTS_AT，沒有獨立SESSION_DATE可存。
4. server整體驗證後才201；顯示資料庫回應之DRAFT、rowVersion/stateRev與blockers。若命令未實作或未授權，不以local mock假裝已保存。
5. 目前RS DRAFT下停在此；可查看／整理**未送出、未保存**的需求草稿，但不能產生真正HC_VISIT。頁面離開／重新整理即丟棄，不能顯示「登記成功」。不提供正式庫假資料演練。
6. 未來G01核可、來源／互斥／授權齊備後，才在選定場次登記PLANNED visit及需求。此時可先登記而尚未OPEN；end／容量未齊仍禁止開場及執行。
7. 日曆與營運資料齊備、發布且OPEN後才報到與執行；完成所有required及後櫃檯核對才FINISHED。沒有自動智慧順序或叫號。

若使用者要「現在就用DRAFT在正式庫登記並開始」，畫面必須明示不可行；可行替代是等待核可／互斥，或另案核准隔離環境的合成資料演練，不改本輪生產資料。

## 3. 場次表單與readiness

版本列同時顯示code、狀態與來源，預設APPROVED，DRAFT須有PREVIEW且明確選擇。DRAFT容器建立權不等於發布權。場次日期／時間採當地輸入、明示Asia/Taipei等人工確認的region，不用瀏覽器系統時區默轉；提交前展示ISO-offset與當地日期供核對。endsAt空時顯示「結束時間未提供，不能開場」，不補預設。

readiness逐功能呈現：可保存草稿、可登記、可開場、可執行、排程未實作；每一禁用按鈕旁顯示缺件碼的繁中解釋。查詢失敗不沿用舊的綠色就緒狀態。server是最終裁決，前端禁用不等於完整授權。

日期編輯只在未發布／未使用DRAFT及命令審計方案具備時規劃開放；有visit或calendar不得自行換規則版本。LIVE/CLOSED不提供「封存」直接改ARCHIVED，Schema該值屬ARCHIVE模式；初期以CLOSED唯讀保存，不做刪除。

## 4. 登記與檢查需求精靈

- 受檢者由既有PATIENT授權搜尋，不一次下載全庫姓名，也不透過此精靈建立V1安排。舊主檔新增流程仍由V1負責，不能自動把新身分視為已隔離writer。
- 需求來源必填可信參照，顯示「來源保存機制待確認」阻擋訊息，不能只輸入一個任意文字就通過G02。來源制度未核准時提交按鈕不開。
- 類別從同RS的28類中選實際所需項目；不預勾全部。老師櫃檯／後櫃檯以required服務各一明示，補齊政策待人工核可；同類擇一站點為提示，不讓使用者勾選三個櫃檯產生三task。
- MRI顯示UNKNOWN／GENERAL／ABDOMEN與適用差別；未核實不預設腹部，缺變體只列資料缺件／不套腹部SOFT，不假造臨床事實。PET位置顯示未提供。
- 可選個人硬窗必須有真實來源，不能以老師09:30／中午建議自動填入。容量、結束、移動未知不補值；純登記不要求全矩陣，執行／排程缺件另列。
- 最後確認畫面顯示病人識別、場次／RS、來源、各類occurrence／required／variant及server將補的首末服務；一次POST整批建立。禁止前端逐行POST，任何一項錯誤均不顯示部分成功。

## 5. 現場狀態與事件呈現

Visit與task狀態分欄。PLANNED是本次已登記未報到，CHECKED_IN需要真實報到事件；報到不等於第一關檢查已完成。Task的PENDING=尚未完成、QUEUED=已入隊、IN_PROGRESS=進行中、COMPLETED=已完成，CANCELLED與SKIPPED單獨顯示，必做取消／跳過不可變成綠色完成。

進度分母為required需求，不把43站當每人總項目；零需求顯示「尚無需求」，不是100%。首末關次序由命令Service驗證，不靠UI排序保證。若尚無EX，開始／實站顯示未提供，不從發碼／完成時間估算。attempt中止與新attempt保留時間線。

事件只展示已存在的事件，按實際時間／recorded時間區分；LEGACY_IMPORT未知occurredAt顯示未知，不補現在。FOOD_INTAKE不因領早餐自動出現；位置與空腹屬授權資料。HC_TOKEN明碼不出現在列表、URL、事件JSON或console，不將token登入機制混用。

## 6. 認證、競爭與錯誤互動

新工作區可規劃單一mounted component持有本機Basic reader，提交後清輸入，登出／離開工作區／pagehide／重新整理清除並abort；不把既有/admin/v2帳密搬到全域或storage。若未來擴成多頁，工作區級記憶體身份生命週期需另核可，不能悄悄改成整站永久登入。讀取與命令client分開；既有v2ReadonlyApi保持GET-only。

- 401：清身分與個人資料，重新登入。
- 403：說明角色／scope或PREVIEW不足，不自動提升權限。
- 409：提示資料已變更，重新GET最新rowVersion/stateRev，人工核對後再提交；不背景覆蓋。
- 422：逐欄缺件／阻礙；保留目前記憶體輸入供修正，但不稱已保存。
- 500／網路中斷：只顯示淨化訊息及requestId。GET可重試；POST不得自動重試，先依自然鍵查是否已建立。
- feature未開：明確顯示尚未啟用，不以空清單／假成功替代。

未正式規劃完整登入、角色管理頁或網路部署。所有新的畫面、API與client都要另經人工核准實作；本輪沒有改React。

# Phase 02D-1：分階段驗收與本輪文件驗證

本輪只做檔案靜態盤點，不執行下面的測試命令、HTTP或Oracle操作。每個階段的實際測試須後續獲准再做；普通mock驗證、Oracle唯讀對讀、可寫副本競爭驗證分開留證，不能互相替代。

## 1. D2唯讀定義驗收

|案例|預期結果／證據|
|---|---|
|V1路徑與回應|七Controller的11個method/path保留；DTO欄位、WS1省略/null、各HTTP/message、排序、LocalDateTime與原測試契約一致|
|DRAFT預覽|有預覽權限明查當前versionCode可讀；預設APPROVED列表不能fallback DRAFT，沒有核可版本則[]|
|來源與資料筆數|以**同一versionCode**核對RS1／ED28／LO5／CP43／OF43／ER28／TR4，不把全庫其他版本列混算；152總數依人工回報作預期，不在本輪查庫|
|內容保真|43站原名／原碼／分鐘、分鐘×60；28類不變；HARD2＋SOFT26；MRI空腹只ABDOMEN；PET位置null，四列HINT非EDGE；RESOURCE_DEMAND／penalty等null保留|
|同版FK／JOIN|惡意帶其他版examCode或id不漏跨版資料；LEFT JOIN不丟PET；JOIN重複不讓43站變更多列|
|數值與時區|超JS安全範圍及接近19位上限ID完全保真、null數值非0、秒數超int仍可表示；CLOB／OffsetDateTime／HH:mm正確，V1不加Z|
|權限與錯誤|無身份401、無預覽權403、父不存在404、非法enum400；V2錯誤不回WS1訊息／SQL，V1仍原message-only格式|
|副作用|mock verify所有GET無jdbc.update、NEXTVAL、COMMIT或發碼；將來Oracle唯讀對讀前後新表及V1對帳無本API寫入，應避免把其他程式並行寫入算成本API變更|

第一階段資料SQL預期不直接使用SELECT *；以02 DTO逐欄投影和02B production DDL作映射測試。資料庫驗證可沿用02C/30的來源預期作獨立參考，但它要求專用session及原匯入者設定，**不得當作應用啟動／每個GET自動執行**，也不要重跑其匯入入口。

## 2. D3場次／規則／日曆驗收

- G01不合法來源、首末不一致、HARD循環、MRI泛化、HINT假EDGE都核可失敗且保留DRAFT。老師SOFT不能升HARD。合法核可與缺容量／PET位置要分別回結果，不要求造資料才能核可規則。版本已核可內容不可原地修改。
- CreateSession只有LIVE/DRAFT；已知日期時當地08:00、未知ends保持null；不可讓client設定OPEN、active revision、actor／rowVersion。重複SESSION_CODE409，不吞UNIQUE錯誤假成功。含時區輸入／TIMEZONE_REGION矛盾400/422。
- SESSION→CAL_REV→window→active指標的DML依賴正確；不再執行建表DDL。日曆空白不視為24小時，無容量、無ends或CA未發布不得OPEN。
- 同CP同rev重疊拒絕；相鄰區間允許，任務可跨連續容量變化但不得跨關閉缺口；ALLOW先交集再扣BLOCK，兩者不混為容量。跨offset同瞬間UTC虛擬UK正確，INSERT不寫虛擬欄。
- 日曆發布／切active同交易，失敗不改舊active；parent revision／hash保留，STATE_REV與ROW_VERSION CAS衝突409。需真Oracle另驗兩人同時發布、鎖等待與rollback，mock不足以證明。

## 3. D4受檢者需求驗收

- 開放寫入前先完成需求來源不可變保存與關聯審核、PATIENT授權、APPROVED規則及單一writer證據；未解決則C01/C05關閉，不能以文件完成跳過。
- 病人引用既有PATIENT；不存在404，不能新增第二姓名主檔。跨session／ruleset／patient的FK或API參數矛盾拒絕；V1現行待辦／未用碼與scope未知者不能直接複製為ADVANCED。
- 同類替代站只一task；實際需求＋首末各一required，不強迫全28類。拒絕矛盾首末、多個首末、重複occurrence、未核可追加次數；MRI UNKNOWN不視為ABDOMEN。
- 新建VI PLANNED、TA PENDING；CHECKED_IN_AT／ARRIVAL_SEQ／COMPLETED_AT不補現在值。sourceKind LIVE不表示已進站；hard窗不填SOFT時間。缺release／due／mobility等只保留未知，不捏造。
- 同交易插入VI與全部TA，第二項失敗不得留下第一項／visit；STATE_REV+1且rowVersion正確。C05只增補PLANNED visit，stale state/visit rev409、重複業務鍵409；重送後以查詢確認，不宣稱通用exactly-once回放。
- 跨場同人查詢不混進度；兩位使用者／兩session同時新增或增補的鎖與UNIQUE競爭在另行核可副本驗。Source provenance不能只檢查CREATED_BY非空就宣稱需求來源完整。

## 4. D5執行與事件驗收

|案例|預期結果|
|---|---|
|DRAFT／無可用日曆／缺capacity或demand|禁止排隊／開始等受影響命令，安全缺件422，不造假補值|
|首末／建議|首櫃檯前不能開始其他、末櫃檯前required完成；超09:30／中午是SOFT偏離，不能單憑建議拒絕完成|
|發碼與開始|新token綁同task/visit/session/ruleset/exam/offering、有效TTL；不因發碼就寫STARTED_AT；隊列號不冒稱正式叫號號碼|
|授權|可信工作站不符、跨站／跨場、新端點用LEGACY碼均拒絕；token明碼不寫log／event／一般查詢|
|狀態轉移|QUEUE→START→COMPLETE真實時間單調，LIVE完成必有offering與startedAt；不提供任意PATCH狀態；abort不直接滿足必做|
|token競爭|同碼雙送、不同碼同task只一成功；失敗方不能留下USED_AT、成功attempt或半筆task／event|
|事件冪等|同request+task+type同hash回原事件關聯結果，不重寫；不同hash409；發碼無持久化request-key回放能力需明示，不反覆發新碼假重送|
|真實歷史|legacy僅完成且無開始可記無attempt完成事件，不將CREATED_AT或預估時間倒推開始；recordedAt與occurredAt分開|
|日曆／需求並改|固定鎖序、STATE_REV衝突拒絕舊輸入，成功變更increment；不覆蓋已發布版本／已完成實際紀錄|
|共享資源|跨場隔離／共享占用政策未核可前，不宣稱多場資源安全；無完整路徑不宣稱排程可行|

D01～D03只讀可先回空集合；command驗收需G02～G06完備。現有Schema沒有CALLED／ticket，不以新增enum或臨時記憶體編號混充正式叫號驗收。OR-Tools與V2.1三表完全不在本階段測試／實作。

## 5. D6 adapter獨立驗收

保留V1十一API完整HTTP／JSON／null／訊息／排序／含end邊界；驗證unused多碼、安排PUT omitted/null/[]、前置AND、同站多項拒絕、完成／任意碼不可移除。映射資料要有人工核可來源、現行／歷史／未知分類；現行current僅一世代，archive只讀。

所有原writer停寫drain、最後快照對帳0差異後，才測統一adapter交易：task/token/event及V1投影失敗全回滾。合法移除撤current、保留取消task；重加新世代。FROZEN時所有入口停寫，不用較新時間決勝。完成ADVANCED或存在不可投影資料後不能直接回舊JAR。此階段另行核准，不是唯讀API交付附帶切流。

## 6. 執行與證據分類

後續一般測試命令（**本輪未執行**）：在backend執行 `.\mvnw.cmd test`、`.\mvnw.cmd clean package`；新v2 *Test需mock Repository／JdbcTemplate並隔離真實DataSource，保留既有20個普通測試類別回歸。三個*OracleIT預設不跑，也不能為了「測試通過」直接指定它們連正式庫。

未來Oracle驗收分：獲准唯讀查詢驗映射／152筆／權限；另獲准的可寫隔離副本驗事務、約束、並行與中斷。不可連正式庫執行新增fixture或清理。測試報告須記錄環境、程式版本、規則版本、指令、通過／失敗／skipped、實際副作用；mock、靜態、人工回報與本次實測四種證據分列。

## 7. 本輪文件驗收

交付僅本目錄五份Markdown。靜態檢查應確認：7個Controller的11個method/path；48個main Java、6 Service、5 Repository、23測試類別（20Test/3IT）；SQL實體22表含291欄、20 sequences；02所引用的表欄確實存在，24個建議method/path沒有與V1混淆；Markdown本機連結及圍欄完整。不得以這些項目宣稱Java測試或Oracle驗收通過。

保護範圍採作業前後檔案SHA256彙總比對：排除本phase-02d目錄與node_modules／target／build／dist／.gradle／.tools／.git後，874個檔案的排序相對路徑＋hash JSON摘要預期不變：`46a8d9868ea3e2821711679544d3b1ef080b668ad674495e54666ab71477cb99`。實際完成核對結果隨交付報告記錄；它證明納入範圍的原檔未改，不代表外部DB狀態未變。

2026-10-18已執行本機Python靜態檢查：五份交付檔案齊全、11個既有method/path、24個規劃method/path、正式DDL解析22表291欄、文件明列的HC_表.欄位引用皆存在、SQL／文件參照及Markdown圍欄核對0錯誤。874檔摘要與上列基線一致。此檢查未執行Java、Maven、SQL、HTTP、Mermaid或Oracle驗收；類別／測試數由原始檔掃描，不是測試成功數。

本階段完成後停止等待人工審核，不自動啟動D2、發布規則、建場次或執行任何資料庫測試。

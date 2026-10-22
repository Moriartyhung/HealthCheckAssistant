# Phase 02E-6：DRAFT場次寫入安全驗收準備

> 最新狀態（2026-10-20）：使用者已人工完成指定單筆受控寫入驗收，保留 `E6-SAFETY-20261020-01`／SessionId=`"1"`，正式Submit回201、PostAttempts=1；Oracle目標1筆、V1六表3／5／5／4／12／9及相關營運子資料0筆。驗收後已恢復唯讀，CheckDisabled再次503。詳見 [最終驗收第8節](16_controlled_write_acceptance.md#8-最終受控寫入驗收結果人工執行回報)。本文件以下保留「準備當時」的證據與NO-GO，不是當前仍未核准首次寫入，也不是再次寫入授權。本次僅更新文件，未重連API或Oracle。

日期：2026-10-20（Asia/Taipei）。本輪只核對來源、執行不帶憑證的GET及新增本文件；沒有POST、其他寫入請求、Oracle連線／SQL、程式或設定變更，也沒有啟用開關、重啟或停止服務。老師版本仍依既有確認為TCHR2026_608BA873D2379FB0B04A／DRAFT，本輪未重新讀取其資料列。

## 1. 結論與本輪證據

**驗收準備與唯讀確認：GO。實際寫入、開啟開關、資料清理：NO-GO，均待人工另行核准。**

|事項|本輪實際結果|不能由此推論|
|---|---|---|
|程式預設|V2DraftSessionSettings.load從OS來源讀旗標，未設即false；main/resources未提供啟用值|不能只憑來源預設推論另一個JVM實際設定|
|目前實例|2026-10-20 13:50:22 +08:00，GET `http://127.0.0.1:8080/api/v2/security/csrf` → **503／FEATURE_DISABLED**|只證明當次該實例settings.enabled=false；不區分OS變數未設或明設false，也不保證未來重啟後仍相同|
|請求方式|不帶Authorization、Cookie、Origin及預設系統憑證；不使用proxy、不跟隨redirect|沒有取得合法身份、CSRF token或驗證權限成功|
|拒絕位置|SessionPreparationPolicy先驗開關，關閉即返回；helper沒有Repository依賴|503不是Oracle健康檢查，不代表資料庫異常或JDBC已驗證|
|既有隔離測試|14文件記錄401例通過；本輪只讀報告及測試來源|本輪沒有重跑測試，也未實測正式POST、UNIQUE競爭或Oracle回滾|

沙箱內的兩次GET連線嘗試未取得HTTP回應，診斷為Socket AccessDenied／10013；依工具權限流程以沙箱外同一個無憑證GET取得上述結果。這不是服務啟動失敗，沒有因此操作服務。沒有讀取另一程序環境、啟動命令列、密碼或憑證檔。

來源入口已註冊POST不等於開放寫入。現況符合「API存在、寫入預設且實際關閉」；後續安全驗收必須先決定測試目標與授權範圍，不能為了驗201自行改旗標。

## 2. 逐項核對實際條件

來源根目錄為backend/src/main/java/com/healthcheckassistant。

|防護／來源|實際條件與先後順序|
|---|---|
|`v2/security/V2DraftSessionSettings.java`|V2_DRAFT_SESSION_WRITE_ENABLED只讀名為systemEnvironment的SystemEnvironmentPropertySource。未設／精確false→disabled且有效Origin集合空；精確true才續驗，其他字面拒絕啟動。application property／命令列property不能替代該OS來源|
|啟用前提|active profiles包含v2-local-dev、既有identity.enabled=true、server.address為127.0.0.1／::1／[::1]，forward-headers-strategy為none（不分大小寫）。本機profile檔只有127.0.0.1及none，沒有寫入啟用值|
|Origin設定|旗標true時必須有OS V2_DRAFT_SESSION_ALLOWED_ORIGINS。逗號逐項精確匹配、不得空項／重複／額外空白；僅容許下列四候選的人工選定子集。旗標false時有效集合空不表示已讀出使用者原始環境值|
|候選Origin|http://127.0.0.1:5173、http://localhost:5173、http://127.0.0.1:8080、http://localhost:8080；不是預設四者皆允許，不接受任意localhost port／suffix／scheme|
|`V2LocalIdentitySource.java`|沿用OS來源本機Basic、明確AUTH啟用及PBKDF2；allowlist僅V2_READ、V2_PREVIEW、V2_SESSION_MANAGE，無自動MANAGE。只核對來源邏輯，沒有讀取任何實際密碼|
|`V2DraftSessionSecurityConfiguration.java`|Order(0)鏈只匹配GET /api/v2/security/csrf與POST /api/v2/sessions。共用原AuthenticationManager、stateless；角色必須READ＋PREVIEW＋MANAGE三者交集|
|`SessionPreparationPolicy.checkRequest`|在CsrfFilter前：先開關→實際remoteAddr為loopback→Origin。POST必有單一精確已配置Origin；GET helper可缺Origin，有值則也必須單一合法。Host／Forwarded／Referer不能代替|
|CSRF|CookieCsrfTokenRepository＋預設XOR handler；HC_V2_CSRF為host-only、HttpOnly、Path=/api/v2、SameSite=Strict、session cookie。本機HTTP限定；合法GET helper回X-HC-V2-CSRF的masked token，POST須同時帶對應cookie及masked header，不能拿raw cookie當header|
|命令私有標記|在CSRF及AuthorizationFilter通過後，局部filter才設私有request marker。Service再次驗可信Authentication、三角色、開關、loopback／Origin、精確POST path及同一marker；只有角色或偽造header不能繞路呼叫|
|`SessionCommandController.java`|只接受application/json與嚴格Request；POST不接受query參數。沒有PUT／PATCH／DELETE或OPEN入口|
|`CreateDraftSessionRequest.java`|六欄白名單、拒未知／重複欄位與尾端JSON；文字／revision型別嚴格；代碼最多64字元且無空白／控制字元；revision為0或1～19位正整數字串；region有效，時間須offset一致及最多微秒|
|`SessionCommandService.java`|公開create的@Transactional邊界，父RS以versionCode參數FOR UPDATE鎖住；只DRAFT／APPROVED、expectedRulesetRowVersion相符；有開始時間時須符合父DEFAULT_START_LOCAL，兩端已知end>start|
|`SessionWriteRepository.java`|只取現有SQ_SE並INSERT一筆HC_SESSION，固定MODE LIVE、STATUS DRAFT、active NULL、兩revision 0；兩個DB時間沿用預設，actor取可信principal；不寫RS、CA、Visit、Execution、Token或V1|
|錯誤與提交|讀回在同交易且重驗LIVE/DRAFT/NULL/0，成功commit後才201。Runtime錯誤往外拋使rollback。只有Oracle code1及精確U_SE_01才轉409，不吞掉其他constraint／DB異常|
|其他路由|原V2鏈GET需READ，其餘denyAll；新增MANAGE不開放其他營運命令。Servlet proxy仍限/api/v2/*，本輪不變更V1|

設定是在建立Spring bean時載入的不可變快照，不是熱切換。事後在另一個或原PowerShell視窗改環境變數，不會改變正在運行的JVM；若將來核准切換，須由使用者另排載入／重啟與重新確認。本輪不提供或執行啟用指令。

## 3. 不POST的確認方式與判讀

首選是本輪已使用的無憑證CSRF helper GET，它不存取Oracle、不需先有場次。可由使用者在自己的PowerShell再次執行下列**僅GET**指令；無需讀取帳密。只輸出狀態及白名單錯誤碼，不dump完整回應、token或Header。

```powershell
Add-Type -AssemblyName System.Net.Http
$guardHandler = [System.Net.Http.HttpClientHandler]::new()
$guardHandler.AllowAutoRedirect = $false
$guardHandler.UseCookies = $false
$guardHandler.UseDefaultCredentials = $false
$guardHandler.UseProxy = $false
$guardClient = [System.Net.Http.HttpClient]::new($guardHandler)
$guardClient.Timeout = [TimeSpan]::FromSeconds(5)
try {
    $guardResponse = $guardClient.GetAsync(
        'http://127.0.0.1:8080/api/v2/security/csrf').GetAwaiter().GetResult()
    try {
        $guardCode = 'unrecognized'
        try {
            $guardBody = $guardResponse.Content.ReadAsStringAsync().GetAwaiter().GetResult() |
                ConvertFrom-Json
            if ($guardBody.code -in @('FEATURE_DISABLED','UNAUTHENTICATED','FORBIDDEN','INTERNAL_ERROR')) {
                $guardCode = $guardBody.code
            }
        } catch {}
        [pscustomobject]@{ HTTP = [int]$guardResponse.StatusCode; Code = $guardCode }
    } finally { $guardResponse.Dispose() }
} catch {
    [pscustomobject]@{ Result = 'GET檢查失敗，狀態未知'; Type = $_.Exception.GetType().FullName }
} finally {
    $guardClient.Dispose()
    $guardHandler.Dispose()
    Remove-Variable guardBody -ErrorAction SilentlyContinue
}
```

|回應|合法判讀|
|---|---|
|503＋FEATURE_DISABLED|在目前這版guard契約下，該次實例寫入功能關閉；不是POST驗收結果|
|401＋UNAUTHENTICATED|已越過功能檢查而被認證拒絕，不能再宣稱開關關閉；立即保留唯讀並確認人工授權／部署設定，不能改用POST探測|
|200|匿名請求出現非預期結果；不輸出token、不繼續，NO-GO並調查安全鏈／部署版本|
|403、其他503、404、500、redirect或連線失敗|不能當作「開關關閉」；紀錄狀態，核對路徑／來源／部署，不自動重送到其他位址或停服務|

其他方法：既有場次詳情／readiness的canSaveDraft=true代表已啟用＋該身份三權限＋loopback的建立資格提示，仍不保證Origin／CSRF／本次Request通過。false也可能只是缺權限，**不能用false單獨證明開關關閉**；空列表沒有逐場readiness，無需為了查開關先造場次。Swagger顯示POST只證明mapping；不開啟Actuator/env端點、不讀取程序環境或輸出秘密來查旗標。

## 4. 分階段驗收與GO／NO-GO閘門

下表B～F均為**未執行的後續計畫**。目前只完成A的檔案核對及無憑證GET。

|階段|人工步驟與成功證據|GO／NO-GO|
|---|---|---|
|A 現況／唯讀|確認目標127.0.0.1:8080及這版程式；helper GET 503 FEATURE_DISABLED；保留狀態、時間、錯誤碼|本輪GO已完成。不代表其他防護通過|
|B 隔離拒絕測試|另核准Mock／隔離驗收。先旗標關閉503且零Repository寫入，再啟用隔離測試配置；逐一測401、缺角色403、Origin／CSRF403及DTO400|角色或token無可信來源、無隔離／測試授權即NO-GO；不能對正式URL試錯|
|C 授權流程|人工選定精確Origin、合法三權限身份；在已核准目標GET helper取cookie及masked token，保留於測試工作階段記憶體，不輸出／存檔|token helper成功只讓後續POST具備CSRF材料，不授權真正寫入|
|D 首筆成功|取得明確「目標Schema、唯一代碼、payload、最多一筆新增」核准後，人工單次POST；預期201／Location，核對新SE與來源、V1及子資料未變|沒有目標、父revision、代碼唯一性、資料對帳或人工新增核准任一項即NO-GO|
|E 重複提交|另在核准範圍內以同code重送相同／不同payload；均409，不新增第二筆、不覆寫。只允許使用原code查回|若code已由其他流程占用，不換碼繼續；查明後重新核准|
|F 回滾／清理|回滾先隔離故障測試；如需真Oracle，另核准可寫隔離Schema及測試hook；成功資料清理再依第7節獨立核准|不以正式環境故障注入、關DB／改權限／改Schema取得證據；清理未核准則保留資料|

拒絕案例的最小矩陣：

|案例|其他條件保持有效|預期與核對|
|---|---|---|
|旗標未設／false|精確兩個新入口|503 FEATURE_DISABLED；不取號、不INSERT；本輪GET只確認入口守衛，沒有實測POST|
|未登入／錯Basic|旗標啟用、合法Origin及有效CSRF材料|401；不能用缺CSRF時先403當作認證驗證|
|合法身份缺MANAGE|READ、PREVIEW及其餘防護有效|403；READ/PREVIEW不升權|
|缺READ或PREVIEW|其餘角色及防護有效|403；MANAGE不能替代其他權限|
|Origin缺少／null／多值／非精確白名單|合法三權限與CSRF|403；不靠Forwarded／Referer補過|
|缺cookie、缺masked header、錯配或raw cookie當header|合法身份／Origin|403；每次只改待測條件|
|未知mode/status/actor/active欄位、重複key、JSON型別或時間不合法|安全條件全部有效|400或時間業務422，不新增列|
|父不存在／退役／revision已變|其餘輸入合法|404／422／409，無新SE；不建立假規則來湊案例|
|其他寫入路徑／methods|即使有MANAGE及CSRF|維持拒絕；不以正式POST／PUT／DELETE驗收，本輪不發送|

目前本機provider只建立一個環境指定身份；若沒有可信的缺MANAGE測試身份，就使用既有隔離測試fixture，或另核准測試身份配置。不能偽造角色Header、新增Oracle帳號或臨時關閉安全來完成負例。身份／權限設定改動可能需人工安排新測試實例，本文件不授權變更現行服務。

## 5. 首筆DRAFT資料提案（未建立）

提議代碼為 **E6-SAFETY-20261020-01**，僅為待人工核准的測試識別，不宣稱當日實際健檢；未檢查唯一性，若已存在先查回，不自動改尾碼。目標仍以人工明確核准為準；本輪未核准HEALTH_CHECK任何寫入。

|欄位|提案／取得方式|理由與閘門|
|---|---|---|
|sessionCode|E6-SAFETY-20261020-01|符合64字元及無空白限制；GET精確查回或人工SELECT必須先確認0筆|
|versionCode|TCHR2026_608BA873D2379FB0B04A|只引用既有老師DRAFT版本，不發布、不複製|
|expectedRulesetRowVersion|人工以合法READ＋PREVIEW呼叫既有規則詳情GET，取當下rowVersion字串|本輪未取得；不假定0，不以舊匯入SQL值代替即時值|
|startsAt／endsAt|null／null|尚無核准真實日期或結束，準備容器可保留未知；沒有SESSION_DATE，代碼日期也不當作持久化健檢日期|
|timezoneRegion|Asia/Taipei，待人工確認|為此測試容器明示時區，不推算未提供的時間；已在程式可用region規則內|
|MODE／STATUS／ACTIVE_CAL_REV等|不送body，由server固定LIVE／DRAFT／NULL及revision0|不可讓測試人員以OPEN或active值覆寫|

Request **模板**如下。`<從詳情GET取得>`不是合法revision，必須先替換成0或1～19位標準十進位字串；在未取得及核對前，這不是可執行payload，判定NO-GO。

```json
{
  "sessionCode": "E6-SAFETY-20261020-01",
  "versionCode": "TCHR2026_608BA873D2379FB0B04A",
  "expectedRulesetRowVersion": "<從詳情GET取得>",
  "startsAt": null,
  "endsAt": null,
  "timezoneRegion": "Asia/Taipei"
}
```

核准後人工操作順序：

1. 以合法既有身份GET `/api/v2/rulesets/TCHR2026_608BA873D2379FB0B04A`，確認仍DRAFT、讀出rowVersion及rulesetId；不輸出完整來源／身份資料。
2. GET `/api/v2/sessions?sessionCode=E6-SAFETY-20261020-01`，需PREVIEW以免DRAFT被隱藏。確認total=0；如有資料先記錄並停止，不進POST。
3. 指定目標資料庫／Schema、確認部署版本、必要metadata與SQ_SE、核准單筆payload及日後保留／清理政策。紀錄本次目標查詢與相關表基線；不使用SYS，不授廣泛系統權限。
4. 只有另獲開關變更與測試執行核准後，使用者才安排測試配置及必要載入；本輪不修改環境、不重啟。開關關閉就停在NO-GO，不因驗收要求擅自true。
5. 用固定同一個主機入口及cookie容器取得合法helper GET的masked token；POST加精確Origin、合法Basic與masked header／cookie。密碼、Authorization、token不進URL、storage、console、歷程、HAR或報告。使用者在自己的合法工作階段處理，不能把密碼交給代理。
6. 人工單次提交，不啟用工具自動重試。201後記錄Location／sessionId及非敏感彙總；用詳情／readiness核對LIVE、DRAFT、active NULL、兩rev0、start/end/localDate皆NULL、RS仍DRAFT；四項營運能力false，canSaveDraft僅為另建資格。
7. 人工對帳：目標code恰1筆SE；來源七表152筆的來源紀錄不被本命令改動，無CA／Visit／Execution／Token或V1寫入。若V1仍有其他合法請求，不能把全表筆數變動全部歸因本命令；核對目標、變更範圍及實際操作時窗。
8. 結果未知／網路錯誤先以原code GET查回並比對內容，未查明前不重送、不換碼。只有另核准後才做第E階段重送驗證或清理；每階段完成停下記錄。

即使201成功也不代表可登記Visit、發布日曆或開場，不修改老師DRAFT狀態以求過。

## 6. 回滾證據怎麼取得

以下三種結果要分開，不得互相替代：

1. **驗證拒絕**：Origin／CSRF／DTO失敗且無INSERT，是前置拒絕，不證明「已INSERT後回滾」。
2. **重複衝突**：第二次INSERT因U_SE_01失敗，舊列不變，可能消耗sequence；也不能單獨證明讀回失敗後的回滾。
3. **INSERT後失敗**：先用既有SessionCommandServiceTest的真交易代理＋Mock Connection及DraftSessionApiTest的交易配置，故意讀回拋Runtime例外，核對rollback且無commit。14已有歷史證據，本輪未執行任何含MockMvc POST的測試。

若人工要求真Oracle證據，只能另核准可寫隔離Schema與測試專用配置：同交易真INSERT後，在測試限定的readback替身拋例外，讓真交易管理器rollback，再由獨立連線SELECT確認目標code0筆；來源／子表不變，sequence間隙允許。此需另案測試實作／環境授權，不能在正式API加入forceFail參數、故意改正式表／權限、斷DB或停止服務。

HTTP 201已經是應用交易commit後的結果；在SQL Developer另一個連線按ROLLBACK不能撤銷它。commit後HTTP失敗也不保證已回滾，必須查回對帳。清理成功資料是新的DML，與原命令回滾不同。

## 7. 清理／保留方案（本輪不執行）

首選在另核准隔離環境測試；正式Schema若日後明確核准單筆測試，提交前須同時決定是否保留。現有API**沒有DELETE／取消／封存命令**；不發DELETE探路，不把DRAFT改成不存在的CANCELLED，也不冒用ARCHIVE／ARCHIVED偽裝測試資料。

方案A：保留這一筆明確代碼的DRAFT準備容器，將sessionId／code及驗收用途記入非敏感驗收紀錄，不新增資料欄位或操作子資料。保持沒有營運能力，不宣稱已清理；若不接受正式庫留下測試列，必須在首筆提交前轉用隔離目標或暫停。

方案B：另獲明確單列刪除授權後，由人工／DBA以獨立審核的精確DML交易處理；本文件不提供可直接誤執行的DELETE腳本，也不因此取得刪除授權。必要檢查與順序：

1. 核對實際Schema、唯一sessionId＋sessionCode＋rulesetId及建立證據；必須仍LIVE/DRAFT、active NULL、stateRev=rowVersion=0，無後續修改／營運使用，且確定是本次測試列。
2. 重新查實際入向FK及referencing rows。部署DDL直接指向SE者為F_CA_01（HC_CAL_REV）與F_VI_01（HC_VISIT），均須0筆；FK無ON DELETE CASCADE。透過其父鏈的子資料亦不應存在。以一般USER_CONSTRAINTS／USER_CONS_COLUMNS核對本Schema；如涉及他Schema參照／外部程序，由DBA確認完整範圍，未知即不刪，不能只信舊檔案兩個FK。
3. 另核准作業時窗內，於同一交易鎖定目標列、重驗狀態／revision及全部參照，只刪這一列；影響筆數必須恰1，否則ROLLBACK並停止。不得按code前綴／日期刪整批，不順便刪子表或停用FK。
4. COMMIT前後人工對帳；確認目標0筆，原有SE、規則、其他V2及V1資料未受本清理命令變動。若出現任何子資料／新增FK／狀態改變，停止轉為新的資料生命週期審查。
5. 不reset／倒退SQ_SE，不刪父RS或152筆來源資料，不改Schema／重跑02B、02C；不要用DDL隱含COMMIT代替DML交易控制。

僅關閉寫入功能不會撤銷已提交資料；若需後續關閉／重載，也須由使用者另行安排，不能宣稱目前服務已被停寫或測試列已移除。

## 8. 最終GO／NO-GO與交付界線

|決策|條件／現況|
|---|---|
|GO：本輪準備交付|來源核對完成；實際無憑證GET為503 FEATURE_DISABLED；本文件與人工步驟完成|
|NO-GO：現在任何POST／寫入啟用|本輪明確禁止、目前實例功能關閉；沒有額外寫入或重啟授權|
|NO-GO：首筆真庫測試|rowVersion、代碼唯一性、實際DB metadata／driver、Origin／身份設定及保留／清理決策仍未實測或核准|
|NO-GO：正式回滾故障注入／清理|未核准隔離目標／測試hook或精確單筆刪除，且不能破壞正式服務來取得證據|
|永久不在本次範圍|OPEN、CA發布、Visit／Execution／Token、V1接管、叫號、OR-Tools|

參考：[10建立設計](10_draft_session_write_design.md)、[11安全審查](11_draft_session_security_review.md)、[12驗收計畫](12_draft_session_acceptance_plan.md)、[13實作](13_draft_session_implementation.md)、[14既有測試結果](14_draft_session_test_results.md)。本輪不將既有401例、使用者的服務啟動確認或這次503，寫成正式寫入驗收通過。完成文件後停止，等待下一次人工確認。


本輪文件驗證：Markdown圍欄／本機連結／編碼0錯誤；內嵌PowerShell只做AST語法檢查，0解析錯誤，未執行該內嵌腳本。412檔作業前基線比對為0修改／0刪除，新增僅本15文件（排除node_modules／target／dist／build／.git／.gradle／.tools／.npm-cache）。本輪沒有執行應用測試或SQL；上述實際HTTP證據僅為無憑證GET的503／FEATURE_DISABLED。

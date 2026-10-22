# Phase 02D-5：V2 API 正式整合驗證結果

日期：2026-10-18（Asia/Taipei），觀察時間約20:04～20:06。**本輪尚未通過實際整合驗證**：目前可見的主機未發現Java／javaw程序或8080監聽，指定URL的HTTP GET無回應；Codex也沒有繼承合法測試帳密。已準備由使用者在自己的PowerShell工作階段執行的驗證指令，等待人工結果。

## 1. 實際服務與監聽查核

使用者提供的預期位址為 `http://localhost:8080`。先唯讀執行 Get-NetTCPConnection／Get-Process，初次受沙箱CIM存取限制；取得工具權限後再次查詢成功。20:04:14的監聽清單沒有8080，Java／javaw程序清單為空，netstat亦未發現8080。未猜測其他Port、未將其他程序的監聽埠當作API。這是當時Codex可見主機的觀察，不把使用者先前「已重啟」敘述當作當下實測證據。

對使用者指定URL先嘗試匿名GET，得到HttpRequestException／SocketException，沒有HTTP狀態碼。為排除沙箱網路限制，取得工具權限後重試以下13個GET，均未取得HTTP回應。**無回應不是401、403或200，也不能單憑此判定為Oracle或密碼錯誤。** 若服務在另一台主機／VM／容器，該環境localhost與Codex目前主機是否一致，仍待人工確認；沒有自行掃描或存取其他主機。

## 2. 本輪API實測

以下使用 `http://localhost:8080`；`{v}`=`TCHR2026_608BA873D2379FB0B04A`。全為匿名GET，沒有送出憑證或身份header。

|路徑|HTTP狀態碼|本輪判定|
|---|---|---|
|/swagger-ui/index.html|無|未取得HTTP回應，健康狀態未確認|
|/v3/api-docs|無|未確認目前註冊路由|
|/api/v2/rulesets|無|未確認401或預設APPROVED行為|
|/api/v2/rulesets?status=DRAFT|無|未確認匿名401或授權後DRAFT|
|/api/v2/rulesets/{v}|無|未取得版本詳情|
|/api/v2/rulesets/{v}/exam-definitions|無|未驗證|
|/api/v2/rulesets/{v}/locations|無|未驗證|
|/api/v2/rulesets/{v}/checkpoints|無|未驗證|
|/api/v2/rulesets/{v}/offerings|無|未驗證|
|/api/v2/rulesets/{v}/exam-rules|無|未驗證|
|/api/v2/rulesets/{v}/travel-times|無|未驗證|
|/api/admin/exams|無|本輪V1資料讀取未驗證|
|/api/admin/progress|無|本輪V1資料讀取未驗證|

取得200後才可以核對JSON、筆數與資料語意；本次沒有任何有效API資料。08先前V1唯讀成功及10的235例隔離測試仍是歷史證據，不可填成本輪正式HTTP通過。

## 3. 合法身份來源與授權結果

僅檢查Codex自身Process環境是否存在V2_TEST_USERNAME／V2_TEST_PASSWORD，兩者皆False，沒有列印值；未讀取其他程序環境、記憶體、終端歷史、秘密檔案或DB_PASSWORD。使用者已在其PowerShell設定的環境不會自動出現在Codex，不能假設可直接代用。

現有合法方式為09所實作的本機HTTP Basic；沒有可用的現成跨工作階段憑證橋接機制，本輪也不新增。未嘗試猜測密碼、萬用Token、假角色header、改Principal或停用安全檢查。

|驗證項目|結果|
|---|---|
|未登入401|尚未驗證；HTTP傳輸未成功|
|合法READ+PREVIEW登入／八路由200|尚未驗證；無可用身分且無監聽|
|認證失敗401|尚未取得正式HTTP拒絕證據；未猜密碼|
|缺V2_PREVIEW讀DRAFT403|尚未驗證；目前指定身分有PREVIEW，沒有獨立READ-only身分|
|DRAFT仍為DRAFT|使用者提供現況／前階段證據；本輪未讀取|
|預設APPROVED不fallback|未取得授權後HTTP回應；不能宣稱通過|

同一Basic帳號的授權由服務端建立，客戶端移除角色header、改父PowerShell的權限環境變數或省略密碼，都不能合法模擬「已登入但缺PREVIEW」。現有實作只支援單一開發身分，因此目前服務無法同時提供另一個READ-only帳號。這一項需另外安排經核准的身分／隔離驗證時段，本輪不修改、重啟或新增帳號。10的Mock整合403測試可作回歸證據，但不等於正式服務403實測。

## 4. Oracle筆數與資料狀態

|資料表|使用者提供的預期|本輪實測筆數|
|---|---:|---|
|HC_RULESET|1|未驗證|
|HC_EXAM_DEF|28|未驗證|
|HC_LOCATION|5|未驗證|
|HC_CHECKPOINT|43|未驗證|
|HC_OFFERING|43|未驗證|
|HC_EXAM_RULE|28|未驗證|
|HC_TRAVEL_TIME|4|未驗證|
|合計|152|未驗證|

現有Repository SELECT明確讀取HEALTH_CHECK下的V2表；API的子資源依RULESET_ID篩選，total是回傳items的筆數，並非全表COUNT(*)。人工腳本會核對指定版本的1／28／5／43／43／28／4及原始43站的編號、名稱、分鐘數；即使全數通過，精確說法仍是「指定版本經應用JDBC讀取的API筆數符合預期」。目前八個API不提供全表COUNT、SESSION_USER或CURRENT_SCHEMA；要證明全表總數及實際JDBC身分仍需另外的唯讀資料庫證據，本輪不新增直連Oracle或SQL。沒有捏造這些結果。

## 5. 供使用者人工執行的安全驗證指令

新增純文字腳本 `docs/v2/phase-02d/11_verify_live_readonly.ps1`，**本輪只做PowerShell語法解析，沒有執行該腳本**。它只發出GET，不呼叫啟動／停止、建置、SQL、Migration或任何寫入API，不保存帳密、Header、原始JSON或病人資料。停用redirect與proxy以避免將Basic憑證轉送，目標固定IPv4 loopback；先核對人工指定Port確實由Java監聽，再讀取憑證及測試。任何必要檢查失敗即停止並拋出淨化後錯誤，不輸出原始請求物件。

請在**使用者自己的PowerShell工作階段**、服務確實仍在執行時操作；若原視窗正被Spring Boot前景程序占用，可另開PowerShell並在Get-Credential視窗安全輸入既有API帳密，不用把帳密傳給Codex。不得在執行指令中填入明文秘密，也不要啟用HTTP逐請求偵錯紀錄。

```powershell
cd D:\HealthCheckAssistant_V1_Latest
& .\docs\v2\phase-02d\11_verify_live_readonly.ps1 -Port 8080
```

Port8080是使用者指定的預期值，不是腳本自動推測；若本機實際啟動Port不同，請先人工核對服務設定／監聽，再將-Port換成已確認值。腳本若找不到Java listener會停止，不自行啟動服務或嘗試其他Port。腳本使用127.0.0.1，避開localhost解析到IPv6而服務僅綁IPv4的情況。不要求關閉PowerShell執行原則；若政策拒絕執行，保留錯誤並依本機合法政策處理。

憑證策略：自身session有V2_TEST_USERNAME及V2_TEST_PASSWORD時只在記憶體讀取；缺少時以Get-Credential提示使用者本機輸入，不自動讀取其他程序環境。密碼不會輸出，Basic header僅存在當次HTTP request記憶體，回應只輸出狀態／筆數／斷言。不要執行Get-ChildItem Env:、輸出PSCredential／Authorization或開啟debug dump來提供結果。腳本不清除使用者原有環境變數，以免影響其工作階段。

腳本會驗證：

1. 八個路由匿名401及Basic challenge。
2. 帶合法身分的DRAFT列表、版本詳情及六種子資源200；核對1／28／5／43／43／28／4，DRAFT、previewOnly及不可營運／不可排程旗標。
3. 預設與明查APPROVED皆200且空集合，不回退DRAFT。
4. 原始checkpoint43筆名稱／編號／分鐘與offering秒數，HARD2／SOFT26、四筆HINT及零筆EDGE。
5. V1目錄200及5筆、進度200及3筆；不輸出病人身份，其他V1九個業務路徑不冒充已驗。

若將來已有**另外合法提供且服務確實可驗證**的V2_READ-only身分，才可手動選擇以下選項，它會安全提示第二組憑證，先確認APPROVED200，再確認DRAFT列表／詳情／offering403。**目前未具備，不要拿同一PREVIEW帳號充數；預設會明確輸出此項UNVERIFIED。**

```powershell
& .\docs\v2\phase-02d\11_verify_live_readonly.ps1 -Port 8080 -CheckReadOnlyIdentity
```

腳本完成只代表其所選HTTP檢查；若未選READ-only身分，不能宣稱全部驗收完成。請僅回傳TIME／BASE、監聽位址／PID、GET HTTP狀態、PASS／STOP／UNVERIFIED等淨化輸出，不附密碼、Header、Get-Credential內容或原始病人JSON。若有STOP，後續項目都是未測，不當成整批成功。

## 6. 本輪交付與停止狀態

本輪只新增本11文件與上述人工驗證腳本。未修改Java、React、設定、Oracle或原V1 API；未執行DDL／DML、02B／02C、測試腳本或Migration，未重啟／停止任何服務。正式整合驗證目前受阻於可見主機無監聽及代理無合法憑證；等待人工確認實際服務位置與安全腳本結果，再更新實測證據。本輪到此停止。

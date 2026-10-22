# Phase 02E-4：DRAFT場次本機寫入安全審查

日期：2026-10-20（Asia/Taipei）。狀態：**設計可供審核，寫入NO-GO**。使用者已原則允許LIVE/DRAFT準備容器；第一道阻擋改為缺少寫入實作授權及必要後端防護；本輪不修改安全設定、Java、React或Oracle，不執行安全／寫入測試。

## 1. 實際安全現況

|實際程式／設定|已具備|未具備|
|---|---|---|
|V2LocalIdentitySource|v2-local-dev＋OS V2_TEST_AUTH_ENABLED=true、loopback、完整環境帳密、PBKDF2；只允許READ/PREVIEW|沒有V2_SESSION_MANAGE或寫入開關，現在加新角色會設定驗證失敗|
|V2ReadonlyVerificationSecurityConfiguration|/api/v2/**、GET需V2_READ，其餘denyAll；stateless Basic，保留Spring CSRF，loopback檢查|沒有合法POST matcher、命令權限、Origin政策或CSRF取得／送回契約|
|Servlet security proxy|僅/api/v2/*，V1保持既有行為|不能把新filter註冊到全站而污染V1|
|application-v2-local-dev.yml|127.0.0.1、forward-headers-strategy=none|不是Origin allowlist，也不是POST授權|
|Vite proxy|V2先到127.0.0.1:8080，原/api保留；不rewrite|同來源proxy不會自動提供CSRF保護或寫入權限|
|v2ReadonlyApi.ts|只GET、相對路徑、credentials:omit、拒redirect，帳密在頁面記憶體|不能直接拿它送需要CSRF cookie的POST；不改成通用全method client|

目前22個業務API數量不變。讀取成功、Basic登入成功、PREVIEW或持有合法CSRF都不是建立場次的充分條件；需同時通過模式政策、權限、Origin、CSRF與命令驗證。

## 2. 後續最小身份／權限方案（未核准實作）

沿用相同本機Basic provider，不建立另一套帳號系統、不造JWT或萬用Token。未來新增**V2_SESSION_MANAGE**（沿用02E-2規劃名稱）作此最小包的唯一建立能力，並要求V2_READ及V2_PREVIEW；MANAGE在此只授權POST /api/v2/sessions，不能因此發布RS／CA、OPEN、登記Visit或執行站點。

另建OS環境旗標V2_DRAFT_SESSION_WRITE_ENABLED，缺少／false時關閉，啟用仍須local profile、原AUTH啟用、合法身份及角色。未知旗標字面／不安全bind／forwarded策略應安全拒絕設定，不讓系統猜測；不修改既有READ／PREVIEW帳號的權限，也不預設加MANAGE。LIVE/DRAFT模型已原則確認，但不等於寫入實作／部署／測試授權，不能只設這個旗標就視為已獲允許POST。

本輪不提供可直接執行的變更環境角色指令；現有程式不認新名稱，不能讓使用者以為現在可POST。未來可信actor取server principal，body actorRef／user／station header不授權。新建純session不含PATIENT／Visit，不需要先造病人scope，但其metadata仍循READ/PREVIEW限制；網路部署逐場scope保留為未來邊界。

## 3. 精確安全chain範圍

建議新建較高優先序的命令安全chain，matcher**只包含**：

- GET /api/v2/security/csrf（新增安全輔助，現在不存在）。
- POST /api/v2/sessions（條件式建立，現在不存在）。

其他既有GET仍走原readonly chain；其餘method／route維持deny，POST其他V2路徑、HEAD／OPTIONS等不因新能力開放。兩個新入口共用既有AuthenticationManager、身份設定與loopback限制，且不建立全域filter bean；Servlet proxy範圍仍/api/v2/*。寫入開關關閉或命令驗證未通過時不得落入SQL；若route未建立，維持現在的拒絕，不虛報已有FEATURE_DISABLED handler。

新chain須用MockMvc與真實provider驗證，不依手工principal或假角色header。不得把全/api/v2/**改成authenticated即可POST，更不得修改V1的CSRF、認證、Header或回應。

## 4. CSRF具體候選設計

候選採Spring Security內建CookieCsrfTokenRepository，獨立cookie名HC_V2_CSRF、header名X-HC-V2-CSRF；host-only、不設Domain、Path=/api/v2、SameSite=Strict、HttpOnly=true、session cookie。HTTP僅限loopback開發；此cookie政策不當作網路部署方案。Basic仍由每次請求驗證，不用CSRF cookie保存身份／密碼，不以JSESSIONID建立登入系統。

GET安全輔助入口需合法三種能力及本機／開關門檻，使用框架request attribute中的CsrfToken，觸發deferred token並回`{headerName,token}`及no-store；保留預設XOR/BREACH處理。瀏覽器不直接讀HttpOnly cookie，而把回應的**masked token**暫存記憶體，以原樣送X-HC-V2-CSRF；cookie由瀏覽器同來源送回，框架解碼header後比對。不能把raw cookie與masked token混用，或手工關閉XOR求過測試。

此候選須另行以本專案實際Spring Security6.5.7驗證。框架的預設CSRF、cookie repository與XOR機制依[官方6.5 CSRF文件](https://docs.spring.io/spring-security/reference/6.5/servlet/exploits/csrf.html)；線上6.5分支目前標示6.5.11，不能因此擅自升級專案依賴。本文件描述候選契約，不宣稱已配置或已測通。

新寫入client才使用credentials:same-origin，Authorization、masked CSRF及cookie都只發本機同來源路徑，redirect:error、cache:no-store、不自動重送POST。既有readonly client繼續credentials:omit。透過Vite同來源proxy可轉送Set-Cookie／cookie，無需擴大後端CORS；真proxy下的cookie Path、header及XOR組合須實測，Mock的.with(csrf())不能取代這項驗證。

登出／離頁清除應用內Basic與masked token、取消請求；CSRF session cookie可能仍由瀏覽器保留到關閉，不能宣稱「記憶體清除」等於已安全抹除所有瀏覽器資料。cookie本身不是授權；無合法Basic及MANAGE／Origin仍不能寫。不得把cookie／CSRF token／Basic header寫log、URL、Vite秘密變數、localStorage或sessionStorage，也不要求使用者分享HAR。

## 5. Origin政策與proxy

POST必須有**單一且精確允許的Origin**，缺少、字面null、重複、多值、含userinfo／path／query、不合法或不在白名單均403。不以Referer、X-Forwarded-*、Host或Sec-Fetch-Site代替Origin；它是browser防護，不是身份憑證，非瀏覽器可偽造所以仍須Basic與CSRF。

候選固定白名單僅對應現有開發入口：http://127.0.0.1:5173、http://localhost:5173、http://127.0.0.1:8080、http://localhost:8080。實作前由人工確認實際使用者入口；未確認不自動信任整個localhost任意Port。不可用startsWith／endsWith localhost判斷，不允許evil.localhost、其他IP、任意Port或反射請求Origin。HTTPS／其他Port將來需明確配置，不fallback。

Vite的changeOrigin修改upstream Host，不會讓原Origin變成backend origin；所以不能簡單要求Origin等於request.getServerName而錯擋5173。Origin filter需在本機限定的兩個新入口處理，POST先做精確檢查，不影響原22API。GET /security/csrf可能沒有Origin（瀏覽器同來源GET常見），可在合法Basic／本機條件下允許缺省；若有不合法Origin則拒絕。跨來源讀token不得獲CORS放行，不增加allow-origin:*或全域allowCredentials。

POST初版連PowerShell／curl亦要求明確Origin及有效CSRF cookie/header；不因User-Agent或非瀏覽器而跳過。Swagger同來源POST若不能完成CSRF流程，先用核可的本機client驗，不關閉防護。

## 6. 錯誤順序、交易與秘密保護

既有GET未登入401維持。POST中Origin及CSRF可能在Basic filter之前拒絕，所以「匿名＋缺CSRF」可先403，不能為統一成401而讓缺token通過。測權限時需先提供其他有效條件：合法Origin＋正確CSRF但缺／錯Basic→401；有效Basic卻缺MANAGE／PREVIEW→403；有權但Origin／CSRF錯→403；命令／功能門檻未齊不得進service DML。

交易Service不得捕捉錯誤後正常return；409／422等Runtime拒絕亦須rollback。只寫新HC_SESSION、允許sequence跳號，V1／RS／CA不更新；readback在同transaction完成。重複業務鍵回409，非同payload回放，不把未知提交結果自動重送。

延續V2安全日誌：只記requestId、固定操作／拒絕碼、淨化例外類型／SQL error code。不得紀錄request body、Authorization、Cookie、CSRF、原始Origin、DB URL／密碼、個資或原始SQL exception message；惡意Origin也可能帶秘密，不能原樣印出。CREATED_BY為可信主體欄，授權資料庫內保留但不在公開回應／一般log輸出。所有請求驗證須使用參數化SQL及白名單DTO，未知欄位400。

## 7. 安全阻擋表與最小範圍

|缺件|現在判定|處置|
|---|---|---|
|LIVE/DRAFT準備容器模型|設計GO，原政策衝突已解除|不等於寫入授權；固定DRAFT、active NULL，不能升級OPEN|
|MANAGE與寫入開關|未實作|READ/PREVIEW不能POST；環境加名稱不能當已支援|
|Origin／CSRF端點與cookie／masked header|未實作|先隔離契約與proxy測試，未通過禁止開放|
|CommandService／rollback／UNIQUE分類|未實作|不能用原query repository插入；先測故障與競爭|
|完整開場／日曆／Visit／solver|未實作且超範圍|不隨新建立權開放；readiness保留阻擋|

本機最小安全寫入不是正式登入系統；未來網路部署仍需TLS、可信身份與逐資源scope、稽核及秘密管理，不能直接開放此Basic入口。下一輪僅在另獲最小程式包實作授權後，才實作兩個精確新入口及10文件第8節所有同步防護／測試；目前仍維持唯讀與文件。

## 8. 準備容器安全邊界的再確認

**現況**：V2 chain對GET以外denyAll，Controller只有GET，沒有Visit／CA發布／執行／叫號服務，因此目前可從後端拒絕這些HTTP寫入。readiness五項false是資訊，不是命令鎖；不把它當作已實作的營運Guard。DB FK也不驗父STATUS，不能替代業務授權。

**最小包不得漏項**：必須同步修改V2LocalIdentitySource與命令Security、增加可信能力context及SessionPreparationPolicy、在SessionCommandService的public交易入口重驗權限／開關與RS父狀態／revision、固定新列LIVE/DRAFT/active NULL、限制SessionWriteRepository只有SE INSERT。由測試證明非HTTP直接呼叫缺少可信context仍拒絕；不能只在Controller驗一次，也不能留下可設定任意STATUS的save方法。

三種權限採交集READ＋PREVIEW＋MANAGE，即使父RS APPROVED也不放寬此包權限。MANAGE只含準備建立，不含既有V1權限、不含Session OPEN、RS核可、CA發布或Visit。OS開關僅在原local profile、AUTH啟用、合法身份、literal loopback bind、forwarded none及明確Origin allowlist全部成立時可啟用；缺少、false即關，非法值拒絕啟用。須確認命令chain和舊chain的優先序，原GET及V1 proxy範圍維持原狀。

本包不得新增其他營運handler／排程／啟動自動轉態；denyAll涵蓋所有非建立寫入，不新增會繞過HTTP的營運bean。未來新增命令服務時，SessionOperationalGuard必須在交易中被實際呼叫並測試；不得只放一個未引用的類別作為安全證據。未來執行要求LIVE且OPEN；Visit PLANNED及日曆發布可能合法先於OPEN，須各自按10文件操作矩陣驗證，不共用一個「LIVE即可」或「全部OPEN即可」判斷。

**尚存風險**：HEALTH_CHECK owner仍可直接SQL寫資料，外部批次／其他部署版本本輪未查；本機Basic不構成正式網路身份方案。V1 writer沒有ADVANCED互斥，容器不涉及病人所以可隔離，未來Visit不能沿用這個結論。以上缺口未解前不能開放對應營運功能。

結論：安全設計方向可採（GO），目前寫入開放及任何現場命令NO-GO。本輪無程式變更、無POST與Oracle查詢；不是安全測試通過報告。
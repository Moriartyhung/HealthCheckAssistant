# Phase 02E-4：DRAFT場次建立驗收與實作閘門

日期：2026-10-20（Asia/Taipei）。本輪為文件設計，沒有執行Java／React測試、HTTP或Oracle SQL。以下案例全部是**未來經人工核准後**的驗收計畫，不是已通過結果。既有291例後端與53例前端是歷史回歸證據，不能代表POST已存在。

## 1. 更新決策：模型GO，開放寫入NO-GO

使用者已原則允許LIVE/DRAFT作尚未啟用的準備容器；原版「禁止任何LIVE與Schema衝突」不再是現行阻礙。依部署DDL，固定LIVE/DRAFT、active NULL、合法欄位及既有RS可成立，不需改Schema；狀態不能因此變OPEN。

本輪只獲分析與設計授權。專用角色／寫入開關／Origin／CSRF、命令服務與交易、Repository單表邊界及防重尚未實作，故**目前POST實作、部署啟用與真庫寫入均NO-GO**。模型GO不代表功能已完成；下一輪只能在人工另授權後做10文件第8節完整最小包，不能先開一半安全機制。

## 2. 下一包的最小清單（另獲程式實作授權後）

|項目|預期涉及檔案／責任|不納入|
|---|---|---|
|Request／寫入服務|CreateDraftSessionRequest、SessionCommandController、SessionCommandService、SessionWriteRepository|不改原SessionRepository成通用CRUD|
|本機權限|V2LocalIdentitySource允許明確授予V2_SESSION_MANAGE及新寫入旗標；沒有自動升權|不建正式帳號、JWT或新IdP|
|精確安全鏈|V2DraftSessionSecurityConfiguration及非全域Origin filter，只處理GET csrf與POST sessions|不改V1安全規則，不放行其他POST|
|CSRF輔助|V2CsrfController，Cookie repository與masked token契約|不是登入API、不發萬用token，不存Oracle|
|重送查回|GET sessions的sessionCode精確filter、UNIQUE衝突處理|不建通用idempotency ledger，不回放不同payload|
|readiness|canSaveDraft語意與授權／功能判斷；其他能力維持false與缺件|不把POST成功變成OPEN／solver就緒|
|隔離測試／文件|Controller、Service、Repository、安全及proxy契約測試，回歸22既有API|不在正式Oracle故障注入／競爭測試|

新增POST才會是第23個業務API；CSRF GET另計安全輔助。既有Spring Security、QueryService及環境allowlist要變更，均屬下一包待核准範圍，本輪沒有修改。React表單、日期更新、刪除、RS核可、CA發布、Visit、WS adapter及OR-Tools均不自動加入。

## 3. 政策與Schema測試

|案例|預期／必要證據|
|---|---|
|未獲寫入實作授權／功能仍關閉|目前不執行任何POST；未來功能關閉時在NEXTVAL／DAO前停止，零INSERT|
|原角色／flag缺少|現有READ/PREVIEW使用者不會突然可POST；新功能預設關閉|
|未來獲授權後合法建立|唯一一筆SE為MODE=LIVE／STATUS=DRAFT、active=NULL、兩rev=0，RS仍DRAFT；response誠實顯示LIVE/DRAFT|
|body控制mode/status/id/actor／未知欄位|400；不接受ARCHIVE或新MODE繞過|
|欄位與FK|SQ_SE精確19位ID、既有RS，14欄符合NN／預設／CHECK；不建CA解除FK|
|時間未知|start/end可NULL；沒有獨立sessionDate，不填今天／中午／16:00|
|時間已知|有效region及offset、老師08:00、end>start；不合法400/422；Java與Oracle時區實際支援另驗|
|父版本不存在／退役／並行變動|404／422／409，無SE殘留；expectedRulesetRowVersion不是持久快照|
|建容器後營運限制|無visit／task／CA／window／V1投影；canOpen/canExecute/canRegisterVisit/schedulingReady皆false|

Oracle實際LIVE/DRAFT建列測試只能在**可寫隔離環境另獲授權後**做；不能因本文件列了案例就對正式HEALTH_CHECK寫入。

## 4. 身份、Origin及CSRF驗收

每個負向案例只改待測條件，其他條件保持有效，以免把CSRF403誤當角色測試成功。

|條件|預期|
|---|---|
|GET匿名|401且原有GET行為不變|
|合法Origin＋正確CSRF，錯誤／缺Basic|401，無DAO|
|有效Basic但缺MANAGE、READ或PREVIEW|403，無DAO；PREVIEW不是建立權|
|有權但POST缺Origin、Origin=null、重複／多值／非法／不在精確allowlist|403，無DAO；不靠Referer或Forwarded補過|
|localhost惡意後綴、其他Port／IP／scheme|403；不得前綴／後綴匹配|
|有效Origin但缺cookie、缺masked header、錯配／他人cookie與token|403；不關閉XOR或CSRF求過|
|CSRF GET同來源缺Origin|合法身分可取得no-store token；有不允許Origin或跨來源CORS讀取拒絕|
|真實CSRF往返|先GET取得cookie及masked token，再帶header POST；使用實際filter/repository，不只.with(csrf())|
|Vite 5173真proxy|Origin保留、backend Host可變、cookie host-only及/api/v2 path正確；不rewrite至V1，不把Origin強改成8080|
|不支援method／路徑|其餘POST／PUT／PATCH／DELETE／HEAD不開放，沒有寬鬆authenticated catch-all|
|登出／離頁|應用內Basic與masked token清除、請求abort；CSRF cookie不是登入，不能單靠它發命令|

另驗cookie HttpOnly／SameSite／Path／Domain／session lifetime，以及本機HTTP下候選策略；不得把開發cookie設定當正式TLS部署保證。CSRF／Origin錯誤可能先於Basic回403，匿名缺所有防護的請求不強制回401。

## 5. 交易、故障與重複提交

1. Mock及服務交易測試：權限／準備容器命令政策／DTO不符在寫入前拒絕；父RS狀態／revision在鎖內重驗；INSERT及readback失敗皆拋例外並rollback。
2. 另授權Oracle副本：插入後故障、同碼兩連線競爭、鎖等待、parent revision變更，驗一人201一人409及無半筆；不能用Mockito宣稱Oracle回滾／鎖已驗。
3. 序列跳號可接受，不reset SQ_SE；PK異常與U_SE_01衝突分開處理，非所有ORA／constraint都當重複code。
4. 同code同payload與不同payload都不覆寫、不自動201；後者明確409。沒有HC_SESSION command hash／回應表，不宣稱exactly-once回放。
5. 模擬commit後回應遺失：以原code精確GET查回、核對實際內容後人工處理，不自動加後綴或重送POST。未擴充sessionCode filter前，不宣稱該查回參數已可用。
6. 成功結果前後核對：除本次SE及sequence外，RS狀態與內容、CA／windows、PATIENT及V1六表、visit／task／execution／token均不變。未建立業務資料的CSRF GET不取DB sequence。
7. 對一般錯誤只記安全requestId／碼，不dumpSQL、body、Authorization、cookie、CSRF、原始Origin或個資；測試檢查禁止內容，測試秘密使用合成值。

## 6. 分層與相容性

新單元／MockMvc測試排除DataSourceAutoConfiguration或使用Mock DataSource，採真Basic provider及CSRF filter；不使用正式帳密、不重跑02B／02C。完整後端回歸保留原291例與22業務API的route／JSON／HTTP，新增API數量的Smoke斷言另明列，不放寬V1斷言。

若未來增加寫入client或CSRF proxy測試，以合成上游測試服務驗證，不能讓測試流程誤連正式8080執行POST。既有React唯讀reader保持GET-only及credentials:omit；無需為本輪設計重新啟動服務。任何真Oracle DML／競爭／清理都須另行指定隔離環境及授權，不能以過去部署或本輪文件當許可。

## 7. 必須追加的防護驗收（全部待實作／待測）

|案例|必須證明的結果|
|---|---|
|MODE單一判斷回歸|LIVE/DRAFT即使RS APPROVED或時間已到，仍非OPEN；GET不轉態、不取號、不寫列|
|READ及PREVIEW邊界|無PREVIEW不可讀DRAFT；有PREVIEW只讀metadata；READ/ PREVIEW均不單獨授權POST|
|原始碼／handler清單|只新增精確建立POST及CSRF GET；沒有Visit、CA發布、OPEN、execution、token或calling寫入handler／啟動任務|
|其他命令嘗試|有完整Basic、三角色、合法Origin與CSRF，對非建立命令仍拒絕；不進任何DML。測試先有有效安全條件，不能只靠缺token403誤判成功|
|內部service繞路|直接呼叫public命令服務缺少可信授權context／功能開關也拒絕；父RS狀態與revision在transaction內重驗，不只測Controller|
|Repository白名單|建立路徑只允許RS讀／鎖、SQ_SE及單筆SE INSERT；沒有UPDATE SE或V1／子表DML，不能接受任意mode/status entity|
|營運Guard演進門檻|本包無營運service；未來若新增，必須掛實際Guard並測直接service入口。未引用Guard或readiness=false不算命令防護|
|操作生命週期分離|正式執行需LIVE且OPEN；未來Visit PLANNED與CA發布依各自條件可先於OPEN，不把當前全面禁用誤寫成永久全部需OPEN|
|V1競爭風險揭露|容器無patientId也無compat scope／projection；原WS與admin可照舊工作。未解V1互斥不得提前開Visit，不以挑新病人代替守衛|
|成功與未知結果|201僅在commit後；commit後連線失敗不能宣稱已rollback；原code GET查回，不自動換碼新增|

上述命令、handler及回滾測試應在隔離測試配置以Mock／測試DataSource執行；真Oracle鎖、constraint、交易實測仍須另授權可寫隔離環境。本輪不跑測試、不啟動服務、不以正式8080做POST。

## 8. 本輪靜態檢查與結論

檔案依據為02B production DDL、現有SessionController／QueryService／Repository、V2本機Identity及Security、V1 ws1／ws2／admin writer與前端唯讀程式。逐項核對14欄、9條C_SE、PK／UK／兩FK及SQ_SE；檢查子表FK不會驗父發布／開場狀態，並確認目前沒有V2寫入handler或場次自動啟用流程。這不是Oracle metadata或執行測試。

前版以「禁止LIVE」作NO-GO原因的段落已改為使用者新確認政策；10文件第7～9節新增誤判證據、必要同步程式包、逐操作後端拒絕／未來開放條件與V1邊界。11文件保留原精確Origin／CSRF候選契約並補服務入口強制驗證；本文件補負向與繞路驗收。

最終結論：**GO＝採用LIVE/DRAFT準備容器模型與最小安全設計；NO-GO＝現在開放寫入、正式Visit／發布日曆／開場／執行／叫號。** 下一次人工授權前只維持現有唯讀功能。本輪停在三份設計文件，不進程式實作。

相關文件：[10實作設計](10_draft_session_write_design.md)、[11安全審查](11_draft_session_security_review.md)。本次實際檔案範圍檢查結果附後，不能沿用前次新增三檔時的hash數據。

本次實際靜態結果：HC_SESSION欄位14個、C_SE CHECK 9條，三份文件圍欄／本機Markdown連結／編碼0錯誤；已移除把未決MODE政策當作現行阻礙的舊文字。作業前後397個既存檔SHA-256核對，修改僅10／11／12三份文件，0新增、0刪除（排除node_modules／target／dist／build／.git／.gradle／.tools／.npm-cache）。未連線Oracle、未執行HTTP GET或POST、未執行編譯或應用測試；此結果不能替代Oracle實體、交易或安全驗證。

# Phase 02E-3：場次唯讀API編譯與測試結果

日期：2026-10-19（Asia/Taipei）。**最終Maven package成功，291例／0 failures／0 errors／0 skipped，31個suite。** 測試在隔離建置副本執行，沒有啟動HTTP服務、連線Oracle、執行Migration／DML或停止／重啟目前Spring Boot。

## 1. 測試數量與命令

|範圍|實際結果|
|---|---|
|原後端測試|239例持續通過；未刪舊案例|
|SessionApiTest|30例通過，含參數化401、404、非法query／ID|
|SessionQueryServiceTest|17例通過，含7種非法ID|
|SessionRepositoryTest|5例通過|
|新增合計|52例、3個suite；SessionFixtures為助手，不計suite|
|完整最終|291例、31個suite，0失敗／錯誤／跳過|
|編譯／封裝|Java17 release；77個main、38個test Java來源；隔離JAR產出成功|
|OracleIT|既有*OracleIT未選取，不能稱已通過或skipped|

以原backend/pom.xml與src複製至backend/target/phase02e3-work，再指定其pom；原backend/target/classes及原JAR沒有被本輪Maven覆寫。最終命令（專案根目錄）：

```powershell
.\backend\mvnw.cmd -f backend/target/phase02e3-work/pom.xml '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' package
```

Mockito javaagent沿用前階段本機已快取路徑，避免動態attach停滯；不是新增產品依賴。其他環境須解析自己的路徑，未把這個使用者目錄寫進pom。最終完成時間2026-10-19 20:29:23 +08:00，25.221秒，BUILD SUCCESS。Surefire XML重新加總結果與Maven summary一致。

證據：backend/target/phase02e3-final.log、backend/target/phase02e3-work/target/surefire-reports/TEST-*.xml、backend/target/phase02e3-work/target/health-check-assistant-0.0.1.jar。target屬本機可重建證據，不代表目前服務已部署該JAR。

## 2. RED→GREEN與完整回歸修正

1. 先加空列表HTTP測試；原路由404、預期200，1例明確失敗後才寫production程式。紀錄phase02e3-red.log。
2. 實作三GET後，最初案例通過；phase02e3-green.log。
3. 分層／權限／readiness擴充完成，52例聚焦測試通過；phase02e3-focused.log。
4. 第一輪全suite291例僅ApplicationSmokeTest總path數預期16、實際19失敗；其餘290例通過。紀錄phase02e3-full-initial.log。只更新該數量及增加三GET／無POST斷言，所有V1契約斷言保留。
5. 將完整營運資料fixture的開始時間調成精確08:00，避免測試被額外的微秒偏差阻擋而掩蓋「存在性不等完整就緒」；微秒保真仍有Repository獨立測試。最終完整package291例全部通過。

沒有用改回200空集合掩蓋DB錯誤，沒有為讓測試通過關閉安全、擴張角色或改正式資料。

## 3. 三層覆蓋證據

### Controller／真實Security（30例）

SpringBootTest排除DataSourceAutoConfiguration，JdbcTemplate及SessionRepository以Mockito替身提供；真Controller、Service、V2Authorization、Basic filter／PasswordEncoder及V2 advice參與。使用現有測試initializer的隨機密碼，未讀使用者帳密，MockMvc不dump請求。

驗證列表200空items／total0／page0／size20、已存在detail／readiness200、19位ID／revision完整字串、null結束／日曆、no-store、DRAFT各種缺件、三個路由匿名401、缺READ403、假角色header401、READ無PREVIEW讀草稿／readiness403、APPROVED OPEN metadata可讀、兩種父不存在404。

另驗13種非法query（狀態、頁數／size、錯日期／逆區間、空版本、未知／重複參數等）、4種非法ID、detail／readiness拒query，以及POST帶合法Basic與CSRF仍403、HEAD403。Repository故意拋測試例外時回安全500／requestId，原始message不洩漏。

### Service（17例）

驗DRAFT、缺end／active calendar／capacity／demand、無效時間範圍、時區不合法／start未知、session region跨UTC日界、19位ID、404、7種非法ID、逆日期、READ/PREVIEW限制及repository query授權參數。

APPROVED＋PUBLISHED calendar＋存在正容量與完整offering的案例，確認不再列「缺資料」碼，但仍回CAPACITY_NOT_FULLY_EVALUATED／NOT_EVALUATED、所有命令能力false；不以COUNT存在性假稱G02/G03全驗證。Clock固定驗evaluatedAt，沒有用現在時間補未知startsAt。

### Repository（5例）

真Repository配Mock JdbcTemplate／ResultSet，驗單一SELECT映射、19位decimal、nullable數值／TSTZ、offset與微秒、同場同版CA JOIN、active revision容量子查詢、READ SQL排除未發布範圍、惡意version當bind、區域日期typed bind、page×size以long計算、空分頁仍保留total，以及不存在find。

所有捕捉的JdbcTemplate方法均query；沒有update／execute／NEXTVAL。這些測試不解析／執行Oracle SQL，不能證明driver、NLS／時區檔、optimizer、索引成本或真實資料權限。

## 4. 舊API與來源一致性

現有八V2定義GET與V1十一業務API production檔案摘要不變；原契約／安全／V1回歸suite都通過。OpenAPI實際MockMvc驗19個path keys＝8個V1 path＋8定義path＋3場次path，共22個method/path。唯一既存檔修改為ApplicationSmokeTest的總數及新增route斷言，不改V1產品程式。

對SessionRepository中46處未加引號的s/r/c/w/o欄位引用，以02B production CREATE TABLE逐表核對，0不存在欄位；"MODE"另核實明確引用。五個表為HC_SESSION／HC_RULESET／HC_CAL_REV／HC_CP_WINDOW／HC_OFFERING；沒有使用SESSION_DATE、ACTIVE_PLAN_RUN_ID或V2.1表。

最終來源與隔離副本逐檔hash比較0差異，因此測試的是目前提交的來源，不是舊副本。作業前379個既存檔hash存於代理記憶體（排除node_modules／target／dist／build等），完成時比對原production／React／SQL／設定不得改動；新增檔完整列08。

## 5. 審查、限制與人工驗收

獨立唯讀程式審查未發現Critical／Important。Minor指出：資料庫只對TIMEZONE_REGION做NOT NULL，若已存無效region，有日期filter時Oracle AT TIME ZONE可能令整個查詢500；unfiltered detail則可回TIME_POLICY_INVALID／localDate null。本輪未用V$視圖／廣泛權限／假時區規避，將此保留為需隔離Oracle驗證與後續設計的限制；詳見08§6。沒有把該假設寫成正式庫目前有錯誤。

Oracle正式三GET尚未實測，沒有場次測試資料，也未使用合法生產Basic憑證。需由使用者另行安排編譯／載入與重啟才能使新route生效，本輪沒有操作現行服務。之後先驗無資料列表200、匿名401；若真實已有場次再驗detail/readiness，否則404是正確行為，不為湊200新增示範資料。

readiness是部分評估與功能關閉，不是開場許可；來源／writer、完整日曆、可信站、正式scope、命令、Visit、WS adapter、叫號與solver均未實作。完成本輪後停止，等待人工確認。

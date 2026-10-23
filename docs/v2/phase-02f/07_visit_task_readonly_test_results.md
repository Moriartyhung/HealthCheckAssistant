# Phase 02F-2：測試結果

日期：2026-10-23（Asia/Taipei）。完全離線；沒有Oracle/API實機驗收，也沒有建立任何正式Visit。

## 執行紀錄

| 階段 | 實際結果 |
|---|---|
| 原始main基線 | 415例、0 failures/errors/skipped，package成功，33.514秒 |
| 路由／拒絕預設RED | 6例，4 failures；新路由不存在而回404，預期的新路由403未成立；匿名401已通過 |
| 路由／拒絕預設GREEN | 6例全部通過，10.381秒 |
| scope／SQL／API／角色測試 | 72例，只有新V2_VISIT_READ被舊角色白名單拒絕的1 error；其餘全部通過 |
| 新角色白名單加入後 | 72例全部通過，14.624秒 |
| 首次完整回歸 | 474例、1 failure；Swagger path仍預期20，新GET後實際22；無其他失敗 |
| Swagger更新與補充Basic／封存測試後 | 477例、0 failures/errors/skipped，Maven package成功，33.561秒 |

最終完整執行完成時間：2026-10-23 17:39:10 +08:00；Surefire XML重新加總確認41 suites／477 tests／0 failures／0 errors／0 skipped，與Maven summary一致。若後續review產生程式修正，另補最終結果，不以本表冒稱未執行的驗證。

## 覆蓋與證據

- VisitReadDefaultDenyApiTest：8例，真正預設resolver；READ/PREVIEW不足、全部角色但沒有scope、匿名401；兩例走真Basic provider，仍安全403且無JDBC。
- VisitReadScopeTest：16例；成對授權不變成交叉乘積、深層不可變、空scope拒絕、格式／控制字元／256pair上限、opaque patientId及redacted toString。
- VisitReadApiTest：30例，真Controller／Authorization／Service／Repository／Mapper；只mock外部JDBC與scope resolver，使用合成Principal與資料。
- VisitReadRepositoryTest：7例；檢查實際發出的SQL與bind，計數／分頁僅取授權child、同session/ruleset/visit/exam JOIN、不可插入SQL、SELECT-only、空頁與缺父不同、微秒時間、巨大字串ID、NUMBER(10,0)不轉Int、Y/Nboolean與未知值拒絕。
- 既有V2LocalIdentitySourceTest新增1例：新角色只能明確授予，且本身沒有scope。

API測試包含：DRAFT預覽、公開APPROVED/OPEN但仍需scope、父404、200空集合、超頁保留total、缺角色、錯subject、跨場／跨病人scope、故意讓mock JDBC回錯scope或錯ruleset時不洩漏資料、格式／query400、空時間、無姓名、無Task假startedAt、SQL錯誤遮罩、HEAD/POST拒絕與GET csrf仍503 FEATURE_DISABLED。

Swagger檢查22條path、兩個集合schema、nullable時間、boolean required、字串occurrence與集合required keys。原V1及既有V2套件持續執行，沒有刪除／跳過原測試或改readiness。ERROR日誌中有故意注入的資料與JDBC失敗，這些案例通過安全錯誤斷言，不是未報告的測試失敗。

## 隔離執行方式

Java17，既有Maven wrapper -o -Dtest=*Test package；只複製pom/src到backend/target/phase02f2-work。OFFLINE datasource指向127.0.0.1:1/OFFLINE，合成佔位帳密，sql.init.mode=never，本機認證／寫入啟用值預設false；測試initializer僅在自己的Spring context建立合成身份。Mockito javaagent沿用既有快取，不新增依賴。

不選取*OracleIT；只在test-compile編譯它們，沒有執行。隔離產物及日誌位於ignored backend/target，未修改原本運行中的Spring Boot JAR/classes或另一個程序的環境／開關。

## 尚未驗證

Mock JDBC只能證明本程式發出SELECT、正確bind與mapper；未實證Oracle SQL解析／執行計畫、部署權限、真實資料、鎖與並行變更。正式scope來源尚未存在，因此正常部署的新GET預設403，不以離線200當作正式病人存取核可。非空場景沒有寫入正式資料。

本輪沒有重新執行F1人工Oracle驗收，也不擴張其JSON尾端未核對的既有證據。舊三份未提交文件保留並有本機ignored副本。

## 最終審查與保留查核

獨立唯讀review檢查產品程式、測試、05～09文件與四份範例，沒有可操作問題；reviewer未重新執行測試或存取Oracle／服務。Oracle SQL相容性僅依checked-in Schema作靜態檢視，不宣稱真庫驗收。

git diff --check通過；三份原未提交F1文件與ignored備份SHA256完全一致。V1產品、React、Android、SQL／Migration、既有runtime resources、pom及Session產品程式對HEAD diff為空。所有20份新增／修改Java檔與最終477例測試來源快照雜湊一致；最後只更新文件，沒有再改Java。

本輪新增26檔（12產品、5測試／fixture、5文件、4JSON），修改3份既有程式／測試檔（角色白名單、角色測試、Swagger測試）；另外完整保留原先3份未提交文件修改，共6 modified＋26 new。index空，沒有commit／push／PR；main與origin/main仍0462f9c88b8b11414226fea07bb81dd849a67af8，v1.0 tag未變。
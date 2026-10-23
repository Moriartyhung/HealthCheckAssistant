# Phase 02F-1：準備診斷測試結果

日期：2026-10-23（Asia/Taipei）。全部是離線測試，不是正式 Oracle／部署驗收。

## 已完成的執行證據

| 階段 | 實際結果 |
|---|---|
| 新測試初次編譯 | 測試的 Mockito／Hamcrest 靜態 import 名稱衝突，修正測試 import；沒有藉此修改產品契約 |
| RED：PreparationReportApiTest | 14例、12 failures、0 errors；新路由尚不存在而回404；匿名及安全拒絕案例已通過 |
| GREEN：PreparationReportApiTest | 14例全部通過 |
| 首次完整回歸 | 415例、1 failure；僅 ApplicationSmokeTest 的Swagger path數量仍預期19，新增後實際20 |
| 更新 path／新 DTO 斷言後完整 package | 37 suites、415例，0 failures／errors／skipped，BUILD SUCCESS，31.359秒 |
| OpenAPI null／required RED | 6例、1 failure；新 schema 沒有 required，OpenAPI 3.1 下 nullable=true 也未輸出 null 型別 |
| 新 DTO 改用 requiredProperties／string-null union 後 | ApplicationSmokeTest＋PreparationReportApiTest：20例全部通過，26.232秒 |

最終完整回歸／package：2026-10-23 16:27:23 +08:00 完成，40.930秒；37 suites、415 tests、0 failures、0 errors、0 skipped，BUILD SUCCESS。Surefire XML重新加總與Maven summary一致；包含OpenAPI required/null修正後的最終Java來源。

## 驗證範圍

PreparationReportApiTest 使用真 MockMvc、SecurityFilterChain、V2Authorization、SessionController、SessionQueryService、SessionRepository、RowMapper 與 PreparationReportChecks。只將外部 JdbcTemplate 替換為合成 ResultSet；另 Mock SessionWriteRepository 監看不得呼叫，排除 DataSourceAutoConfiguration，沒有可連線 Oracle DataSource。

固定 Clock 為合成時間；身份由既有 V2TestIdentity 在記憶體產生；沒有使用正式帳密、dump MockMvc請求或HTTP認證。正常回應可選擇輸出為不含請求／憑證的合成 JSON。

覆蓋：
- 新路由200、no-store、大於JS安全整數的字串ID與revision、所有check欄位及4種狀態。
- DRAFT規則仍對REGISTER_VISIT／OPEN／EXECUTE／SCHEDULE阻擋，四個readiness能力均false。
- 已記錄時間／APPROVED狀態只對指定metadata檢查PASS；容量仍未完整評估、G01與路徑仍NOT_EVALUATED。
- 來源／版本缺失保留null與UNKNOWN，不補0或假來源；開始／結束／active calendar／TTL缺值保留阻擋。
- 巢狀readiness與原readiness端點在同一合成Clock下逐JSON相等。
- 匿名401、缺READ403、READ無PREVIEW讀DRAFT為403；不存在場次404 SESSION_NOT_FOUND。
- 0、前導0、負數、超長ID及未知query為400；前置拒絕不呼叫JDBC。
- JDBC失敗回500 INTERNAL_ERROR／requestId，不洩漏原始例外文字。
- HEAD／POST拒絕；既有POST /sessions仍503 FEATURE_DISABLED。
- 成功GET只執行一次參數化query，驗證同次取得ruleset revision／sourceRef與精確ID bind；JDBC無update／execute、無NEXTVAL／FOR UPDATE／DML，writer零呼叫。
- Swagger包含新回應schema、required集合、4種status，以及activeCalRev／rulesetRowVersion／sourceRef的OpenAPI 3.1 string-null union。

既有完整套件包括V1 API／Repository／Service／交易，V2定義／session查詢、DRAFT受控命令、認證關閉、Basic／角色、CSRF、Origin、loopback與寫入開關。沒有移除或跳過原有普通測試。

## 執行方式及產物

Java17、既有 Maven wrapper與快取依賴；-o、-Dtest=*Test、package。只複製 backend/pom.xml 與 src 到 backend/target/phase02f1-work，沒有覆寫原 backend/target/classes 或原JAR。隔離JAR：
backend/target/phase02f1-work/target/health-check-assistant-0.0.1.jar。

本機被忽略的 backend/target/phase02f1-run.ps1 設定：
- JAVA_HOME 指向本機JDK17。
- DB_URL／SPRING_DATASOURCE_URL 指向 127.0.0.1:1/OFFLINE；username/password為明確合成佔位。
- sql.init.mode=never；V2_TEST_AUTH_ENABLED=false、V2_DRAFT_SESSION_WRITE_ENABLED=false。
- 清除子程序繼承的身份、profiles、JSON／JVM options，測試自己的initializer按各案例建立合成身份。
- Mockito javaagent使用既有本機快取，沒有新增pom依賴。
- 不選取 *OracleIT。Maven正常test-compile會編譯它們，但未執行真庫測試。

範例重跑（只在相同安全隔離設定下）：
```powershell
& .\backend\target\phase02f1-run.ps1 -Selector '*Test' -Label final -Goal package
```

本機log與Surefire XML在ignored target，沒有提交原始日誌。examples/preparation-report.json是固定合成API回應；另三個草案JSON只作跨平台Mock，不表示真的建立Visit／Task／Execution。

## 證據界線

Mock JDBC證明本程式路徑只有SELECT與正確mapper，不證明正式Oracle執行計畫、權限、約束、跨交易鎖競爭或正式資料內容。未啟動真HTTP服務、未重新驗收使用者既有場次、未執行Migration／SQL、未開啟寫入；不能把本輪BUILD SUCCESS當成正式營運核可。

## 最終唯讀審查與保留查核

獨立reviewer檢查未提交產品程式、測試、交付文件與JSON，未發現可操作問題。審查沒有執行測試／存取Oracle；真正Oracle執行、部署授權設定及G01～G08業務完整性維持本輪證據界線，未據此宣稱通過。

HEAD/main/origin/main同為fa5fde32d1f20e97ad885b1e35837abc0ef02d2d；v1.0 tag維持96391469c5681928f762eb16240ff8b217891253。V1產品目錄、React、Android、database、既有DDL/seed、pom、runtime resources及V2 security對HEAD的diff為空。git diff --check通過；index無暫存變更。合成preparation-report.json與實際MockMvc輸出逐JSON相等。

交付為4個既有檔修改、13個新增檔；全部未commit。未啟動服務、未連正式Oracle、未修改場次或開關、未push／PR。最後只更新文件紀錄，沒有在最終完整測試後再修改Java。
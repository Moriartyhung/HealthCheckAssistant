# Phase 02F-1：準備診斷測試結果

日期：2026-10-23（Asia/Taipei）。本文件分開保存離線測試歷史與使用者人工執行的真實 Oracle API 驗收。最新人工結果見下節；本輪代理只更新文件，沒有重新呼叫 API、連線 Oracle、操作服務或重跑測試。

## 最終人工 Oracle API 驗收（使用者執行回報）

驗收時間：2026-10-23 17:16:28 +08:00（Asia/Taipei）。來源為使用者貼上的 HTTP 回應與本次明確確認；不是代理自行執行結果。GET /api/v2/sessions/1/preparation-report 回傳 HTTP 200、Cache-Control: no-store。此結論限既有 SessionId=1 的成功唯讀查詢及下列可確認欄位。

| 檢查項目 | 使用者回報／可見回應 | 判定界線 |
|---|---|---|
| sessionId | "1" | 查詢既有保留場次，沒有新建資料 |
| versionCode | TCHR2026_608BA873D2379FB0B04A | 實際可見規則版本 |
| readiness.rulesetStatus | DRAFT | 不代表規則核可或正式開場 |
| rulesetRowVersion | "0" | 版本字串可讀取，不是未來請求的固定值 |
| sessionRowVersion / readiness.rowVersion | "0" / "0" | 本次觀測值 |
| stateRev / readiness.stateRev | "0" / "0" | 本次觀測值 |
| activeCalRev | null | 沒有以假日曆補缺 |
| assessmentStatus | PARTIALLY_EVALUATED | 部分診斷，不是完整G01～G08驗證 |
| canSaveDraft | false | 本次沒有草稿寫入能力 |
| canRegisterVisit / canOpen | false / false | 不開放登記或開場 |
| canExecute / schedulingReady | false / false | 不開放執行或排程 |
| checks | 正確列出規則未核可、日曆／容量等缺件，以及尚未完成的功能 | 只確認已顯示內容，不宣稱逐項完整核對 |
| RULESET_REVISION: PASS | reasonCode=RECORDED_VALUE_ONLY | 只代表版本欄位可讀取，不表示APPROVED、G01完成或營運授權 |
| 寫入關閉檢查 | GET /api/v2/security/csrf 為 HTTP 503 / FEATURE_DISABLED | 此檢查早於成功GET；未提供獨立精確時間，不套用17:16:28 |

### 完整性限制與未驗事項

**完整 JSON 尾端未核對，不得宣稱逐欄完整驗收、完整JSON結構驗證、所有checks逐項對照或與合成範例逐JSON相等。** 成功GET的requestId未提供，不從較早401／500回應補造。未做本次資料庫前後筆數／內容對帳，也未據此證明全部V1／V2 API、並行交易、寫入、回滾、正式部署或前端E2E已通過。

此人工驗收是GET成功與已見能力限制的證據；不授權POST、核可Ruleset、修改DRAFT場次、建Visit／Task或開啟V2營運寫入。寫入保持關閉；examples/preparation-report.json仍是原合成測試範例，沒有改成真庫回應。沒有保存或提交帳密、Authorization或原始終端日誌。

### 連線障礙處理歷史

初次請求曾出現401及500；日誌500對應CannotGetJdbcConnectionException／Oracle錯誤12505。使用者唯讀查核發現OracleServiceORCL為Stopped、Listener僅列CLRExtProc；之後使用者回報orcl instance READY，再取得本節HTTP200。這些是人工排障歷史，不是本輪代理啟停服務或修改Oracle的紀錄，也不把早先失敗當成已通過測項。

## 離線測試歷史

### 離線階段已完成的執行證據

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

## 離線實作階段的證據界線（歷史）

Mock JDBC證明本程式路徑只有SELECT與正確mapper，不證明正式Oracle執行計畫、權限、約束、跨交易鎖競爭或正式資料內容。未啟動真HTTP服務、未重新驗收使用者既有場次、未執行Migration／SQL、未開啟寫入；不能把本輪BUILD SUCCESS當成正式營運核可。

## 離線交付時的唯讀審查與保留查核（歷史）

獨立reviewer檢查未提交產品程式、測試、交付文件與JSON，未發現可操作問題。審查沒有執行測試／存取Oracle；真正Oracle執行、部署授權設定及G01～G08業務完整性維持本輪證據界線，未據此宣稱通過。

HEAD/main/origin/main同為fa5fde32d1f20e97ad885b1e35837abc0ef02d2d；v1.0 tag維持96391469c5681928f762eb16240ff8b217891253。V1產品目錄、React、Android、database、既有DDL/seed、pom、runtime resources及V2 security對HEAD的diff為空。git diff --check通過；index無暫存變更。合成preparation-report.json與實際MockMvc輸出逐JSON相等。

交付為4個既有檔修改、13個新增檔；全部未commit。未啟動服務、未連正式Oracle、未修改場次或開關、未push／PR。最後只更新文件紀錄，沒有在最終完整測試後再修改Java。
## 2026-11-07 恢復開發紀錄

本次保留上方 F1 人工 Oracle HTTP 200 與「完整 JSON 尾端未核對」限制，未重新連線 Oracle 或擴張驗收結論。F2 已以 9256fee8a5e055c95df83f3d5da747f264d740a1 完成 Visit／Task 唯讀 GET；477 項測試通過及 package 成功為 2026-10-23 的歷史離線證據，詳見 07_visit_task_readonly_test_results.md，不是 F2 正式 Oracle 驗收。F2 尚未做正式 Oracle 驗收，可信 scope adapter 仍未接通，產品預設拒絕（已認證無 grant 為 403）。F3 未開始，V2 營運寫入保持關閉。

本次將三份保留的 F1 驗收／進度文件獨立提交，再於現有 F2 分支 merge 最新 main、離線驗證並交付 PR；不改寫 F2 功能 commit。整合驗證結果與推送狀態以交付 PR 為準；本文件不預先宣稱成功。更新前已確認三份工作文件與 .integration-private/phase02f2-doc-backup 既有備份 SHA-256 相同，未修改備份。

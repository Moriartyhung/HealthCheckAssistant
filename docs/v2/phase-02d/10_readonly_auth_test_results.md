# Phase 02D-4：本機唯讀認證實作與測試結果

日期：2026-10-18（Asia/Taipei）。本輪僅修改後端本機認證及測試／文件，不連線 Oracle、不發出正式 HTTP 請求、不停止／重啟使用者服務。實際啟用方式與變更清單見09文件；07的208例為前階段歷史紀錄，以下是本輪最新結果。

## 1. 實際建置與測試

|項目|實測結果|
|---|---|
|Maven package|exit 0、BUILD SUCCESS；2026-10-18 19:57:43 +08:00完成，21.559秒|
|完整測試|235 tests／0 failures／0 errors／0 skipped，27個suite|
|既有回歸|原208例持續通過，其中 DefinitionApiTest 的35例改用真實 Basic transport|
|新增認證整合|V2LocalBasicAuthenticationTest：10例|
|新增設定驗證|V2LocalIdentitySourceTest：12例（含參數化案例）|
|新增停用／V1隔離|V2DisabledAuthenticationTest：5例|
|語言／相依|javac release17；Spring Boot3.5.9，Spring Security6.5.7，Mockito5.17.0|
|正式 Oracle IT|未選取任何 *OracleIT；不將未執行誤報為通過|

完整測試結果由隔離目錄27份 `TEST-*.xml` 再次加總核對，與 Maven summary 一致。最終 package 重編33個test source files；production在同一隔離副本的前輪已編譯，本輪未變動production後重跑完整測試與封裝，不宣稱最終命令為 clean package。

## 2. 保護目前服務的建置方式

將原 `backend/pom.xml`、`backend/src/` 複製到 `backend/target/phase02d4-work/`，再指定該副本 pom。所有編譯、測試與JAR輸出均位於該副本的 target，不覆寫原 `backend/target/classes` 或原服務 JAR，也未啟動另一個 Spring Boot HTTP 服務。

實際最終命令（工作目錄為原 backend）：

```powershell
.\mvnw.cmd -f target/phase02d4-work/pom.xml '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' package
```

javaagent 沿用本機已快取的 Mockito，避免此環境動態 attach 停滯；其他機器須解析自己的 jar 路徑。建置依賴下載曾因沙箱禁止寫入 Maven cache而失敗，經工具核准下載後重跑成功，沒有因此停用測試或修改產品設定。

|證據|位置（相對於專案根目錄）|
|---|---|
|最終完整輸出|backend/target/phase02d4-final.log|
|Surefire XML|backend/target/phase02d4-work/target/surefire-reports/TEST-*.xml|
|本輪隔離JAR|backend/target/phase02d4-work/target/health-check-assistant-0.0.1.jar|
|作業前來源雜湊清單|backend/target/phase02d4-baseline.json|

以上 target 為可重建的本機證據，不應當作正式部署成品已自動載入。測試輸出含Mockito CDS警告及既有測試故意引發的例外stack；最終Surefire確認沒有failure/error。最終log未出現 Spring Boot 產生預設安全密碼的訊息。

## 3. 覆蓋與失敗後修正證據

先新增實際 Basic 測試，觀察登入預期200卻401，再實作filter/provider；RED紀錄為 `backend/target/phase02d4-red.log`。補強OS來源時，再先寫「一般屬性不能替代缺少的OS密碼」，觀察舊程式未拋設定錯誤，才將讀取限定至systemEnvironment；紀錄為 `backend/target/phase02d4-env-red.log`。兩者最後皆由完整235例GREEN覆蓋。

新增27例實際涵蓋：

- 正確 Basic 可通過真實 provider；錯誤密碼、匿名、Bearer、損壞 Basic 回401，無JDBC互動。
- 有效但只有PREVIEW者缺READ回403；READ可查APPROVED但讀DRAFT清單／子資源回403；兩種權限可讀DRAFT且狀態未改成APPROVED。
- 預設APPROVED查詢不fallback；原DefinitionApiTest繼續驗證28／43／5／43／28／4筆fixture映射、404及非法輸入。
- 非GET（含帶合法CSRF的POST及HEAD）拒絕；無session沿用，下一次不帶Basic仍401。
- profile停用或flag為false不建身分；本機profile下缺OS啟用flag，即使一般屬性為true亦不啟用。
- 缺帳號／密碼／權限、非loopback bind、未知角色、forwarded處理拒絕；一般屬性不能替代OS密碼。
- 以真實PBKDF2驗證雜湊，明文不作儲存值，Identity字串不含密碼或hash。
- 非loopback請求即使帶X-Forwarded-For localhost也403。
- servlet proxy僅註冊/api/v2/*；V1 GET帶無效Basic及非本機remote仍原200；V1 POST無CSRF仍走原400message驗證；V1matrix path仍原200，沒有新全域firewall攔截。

獨立唯讀程式審查未發現Critical／Important；指出OS啟用flag缺漏加一般屬性衝突的Minor測試缺口，已補案例並納入最終235例。

## 4. 無資料庫與機密副作用的界線

新的SpringBootTest明確排除DataSourceAutoConfiguration，JdbcTemplate／Repository以Mockito替身提供；身分設定單元測試不啟動服務。原API測試沿用Mock JDBC。沒有執行Oracle SQL、Migration、清空／重建／寫入資料；測試無法證明正式JDBC／Oracle權限或部署後實際HTTP行為。

測試用密碼執行期間隨機產生；測試initializer只替換測試ApplicationContext的環境來源，沒有修改真實OS或使用者JVM。MockMvc禁止自動dump請求，避免Basic header在失敗紀錄中出現。本文件及09沒有密碼、Authorization值或資料庫連線憑證。

## 5. 修改範圍與待人工驗證

作業前907個來源／文件檔雜湊清單（排除target、build、dist、node_modules、.git、.gradle、.tools）存於baseline；摘要為 `9063f9babc2f4de8cead6d3d6fb9253965b02c33192e161dfc321bb7f8dab397`。與baseline比較，既存檔只修改pom、啟動類的security import、V2Authorization、DefinitionApiTest及09文件；未刪除既存檔。新增檔完整列於09，未修改V1業務程式、前端、基本application.yml或任何Oracle SQL。

仍須由使用者安排新版本編譯／載入及人工重啟，再以本機環境身分依08步驟驗證八個GET、401／403、DRAFT／APPROVED及正式Oracle筆數。本輪沒有執行這些動作，**不能宣稱Phase02D-3正式Oracle V2 API已通過**。本輪完成後停止，不開始寫入API、React或排程。

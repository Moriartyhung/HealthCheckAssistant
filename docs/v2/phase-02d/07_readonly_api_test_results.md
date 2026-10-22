# Phase 02D-2 實際編譯與測試結果

日期：2026-10-18，Windows／Java17.0.12，專案 `D:\HealthCheckAssistant_V1_Latest\backend`。本輪執行Maven、MockMvc及Mock JDBC，**沒有連線Oracle、執行Migration／真實SQL、匯入或清理正式資料**。沒有啟動對外HTTP服務；MockMvc在測試application context內運作。

## 1. 最終結果

|項目|實際結果|
|---|---|
|Java17乾淨編譯|clean package成功，javac release17，66個production source files（原48＋新增18）|
|最終package|BUILD SUCCESS，14.790秒，產出 `backend/target/health-check-assistant-0.0.1.jar`|
|最終完整測試|**208 tests／0 failures／0 errors／0 skipped**，24個suite|
|既有回歸|20個既有suite，共158例通過|
|新增V2|4個suite，共50例通過|
|正式Oracle IT|三個既有*OracleIT皆未被選取／執行；不是「成功但skipped」|
|API盤點|V1仍11個method/path；V2新增8個GET，合計19個method/path、16個OpenAPI path keys|

新增測試分布：DefinitionApiTest 35例、DefinitionQueryServiceTest 9例、DefinitionRepositoryTest 4例、V2JdbcValuesTest 2例。TeacherFixture是助手而非測試suite；新增5個test Java檔（含助手），連既有23個檔共28個test source files。

clean package在交叉審查修正測試助手前已成功一次（207例）；修正後執行完整package並重新跑全部測試，最終208例。最終production Java與已完成乾淨編譯的版本相同；新增的一例測試驗證成功篩選，不是刪掉失敗斷言。

## 2. 實際執行命令及環境問題

本機已快取Mockito5.17.0；為避免此執行環境的動態attach停滯，顯式給予測試JVM javaagent，**不修改pom／application.yml**：

```powershell
cd D:\HealthCheckAssistant_V1_Latest\backend
.\mvnw.cmd '-Dtest=DefinitionApiTest' '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' test
.\mvnw.cmd '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' clean package
.\mvnw.cmd '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' package
```

其他機器需先解析自己的Mockito jar路徑，不可假設此使用者目錄存在。這些命令未設定真正DB密碼，也未指定*OracleIT。

第一次普通test baseline與初始RED測試在Spring context的Mockito初始化後沒有繼續產生結果，均已中止，不算通過。顯式agent後測試可穩定完成；未取得JVM thread dump，不把停滯原因武斷歸為Oracle或程式錯誤。最初clean plugin未快取，沙箱拒寫.m2而失敗；獲工具提升權限後下載必要建置套件並完成clean package，並非修改產品相依版本。

輸出含Mockito bootstrap classpath的CDS警告；既有測試故意注入DB例外也會讓V1 handler印出ERROR stack。最終Surefire沒有失敗／錯誤，這些預期輸出不代表真實資料庫故障，也不能隱藏曾有的失敗測試。

## 3. RED→GREEN與修正紀錄

|步驟|觀察與處理|
|---|---|
|第一個RED|anonymous V2請求預期401、實際404，因route尚不存在；1例確定失敗後才開始production實作|
|完整API RED|34例全因尚未實作的V2 route返回404而失敗，0測試執行錯誤；中間測試編譯括號／import歧義已先修正，沒有當作功能RED證據|
|第一輪API GREEN|Controller／Service／Repository實作後34例通過|
|第一輪全suite|192例，僅ApplicationSmokeTest的歷史總path數8不符新增後16；其他原契約斷言未改。修改此測試數量斷言，未改V1production路徑或DTO|
|分層單元驗證|Repository4、Service9、值轉換2，共15例通過|
|第一次clean package|207例全部通過、乾淨編譯與JAR完成|
|獨立唯讀程式審查|無Critical／Important；Minor指出測試助手把OR當AND且忽略alias，無法測成功examCode篩選|
|審查修正RED|新增成功篩選HTTP案例，依序看到10F預期33實際0、修正alias後MRI預期1實際0；確認助手缺口可被抓出|
|審查修正GREEN|助手明確處理地點alias與規則FROM/TO OR；production SQL不變。最終完整package208例通過|

## 4. 覆蓋內容與正式資料證據的界線

API測試使用完整Spring MVC與真Controller／Service／Repository，外部邊界僅mock JdbcTemplate／ResultSet；該測試context排除DataSourceAutoConfiguration，不存在可連Oracle的DataSource。其他新單元測試完全不載入DataSource。既有suite沿用其原有mock／固定Clock與交易管理器替身，未執行有DML副作用的IT。

固定 `src/test/resources/v2/teacher-draft.json` 來自已核對老師43站／28類及02C的對照清單；合成19位PK只留在測試記憶體，刻意超過Java signed long及JS安全整數。驗證28／43／5／43／28／4筆、PET位置null、分鐘與秒、HARD2／SOFT26、MRI ABDOMEN、4個HINT、EDGE空集合及多個成功篩選；這是**Mock回應映射驗證，不是正式庫API查詢實證**。

另驗匿名401、假身份header不能授權、缺角色403、DRAFT預覽權、預設APPROVED不fallback、19位ID字串、null不轉0、超int秒數、帶offset微秒時間、CLOB、非法enum／空白／過長／重複query400、所有父版本不存在404、SQL故障500不洩漏細節及V1錯誤仍message-only。

Repository獨立測試捕捉bind及同RULESET_ID JOIN、FROM/TO OR、LEFT JOIN保留未知位置、既定ORDER BY、摘要不讀CLOB；mock呼叫只出現query，無update／NEXTVAL。它不能模擬Oracle optimizer、NLS、權限、實體排序或driver行為；靜態SQL欄位核對則以02B production DDL逐alias比對，0不存在欄位。

## 5. V1與範圍完整性

作業前879檔（排除node_modules、target、build、dist、.gradle、.tools、.git）的排序相對路徑＋SHA256 JSON摘要為 `680b4924368b4511eb63a087844cf833830143abfbc6d82c25c5cedb6b3224ae`。

完成後排除本輪新增v2 production／test／fixture與06／07文件，僅在記憶體**虛擬還原**ApplicationSmokeTest那一行8→16及新增註解，保留原混合換行bytes，再重算879檔摘要，與基線完全相同。未將檔案實際還原。這證明既有檔案唯一差異就是已記錄的測試斷言與註解，V1 48個production Java、pom／設定、React、原SQL及152筆來源文件未變。

正式資料庫未連線，無法由檔案hash宣稱當前正式表筆數不變；只能確認本次沒有透過Oracle或真實應用寫入。V1十一API源碼未改、原158例回歸通過；實際線上Oracle行為仍待另行授權的唯讀驗收。

## 6. 留存位置與停止點

完整最終輸出：`backend/target/phase02d2-final-package.log`；乾淨編譯輸出：`backend/target/phase02d2-clean-package.log`；審查RED：`backend/target/phase02d2-review-red.log`、`phase02d2-review-red-or.log`；測試XML／文字：`backend/target/surefire-reports/`。target為建置產物，未來clean會移除，不當作永久正式部署紀錄。

身份供應器／可信角色部署未整合，預設未登入仍401；真Oracle查詢、權限、TSTZ driver、效能及DRAFT一致快照未驗證。G01發布、場次／需求、寫入、叫號、V2.1、前端都不在本輪。程式與文件交付後停止，等待人工確認。

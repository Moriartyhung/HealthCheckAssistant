# Phase 02D：V2 rulesets HTTP 500 診斷

日期：2026-10-19（Asia/Taipei）。**已確認V2例外被轉成500但未記錄的原因；尚未取得正式服務底層例外，不能宣稱正式500已修復。** 本輪未讀取帳密、未發出正式HTTP或連線Oracle、未停止／重啟目前服務。

## 1. 已確認的呼叫流程

1. V2 security chain驗證HTTP Basic及V2_READ；未登入401、缺權限403。
2. DefinitionController.list先呼叫access：檢查Servlet身分、角色及query名稱／重複值，設定Cache-Control:no-store。
3. DefinitionQueryService.listRulesets：status缺省時精確選APPROVED；明確狀態只允許DRAFT／APPROVED／RETIRED／ARCHIVE，未發布查詢需V2_PREVIEW。
4. DefinitionRepository.listRulesets呼叫JdbcTemplate.query，狀態透過bind傳入，不拼接使用者輸入。
5. 只有ResultSet有資料列時才執行summary RowMapper，再由Service包裝items／total，Jackson輸出JSON。
6. V2ExceptionHandler以最高優先權處理com.healthcheckassistant.v2控制器的例外；V1沿用GlobalExceptionHandler。

實際列表SQL：

```sql
SELECT RULESET_ID, VERSION_CODE, STATUS, DEFAULT_START_LOCAL, APPROVED_AT, APPROVED_BY
FROM HEALTH_CHECK.HC_RULESET
WHERE STATUS = ?
ORDER BY VERSION_CODE
```

無query時bind為APPROVED。只有DRAFT而無APPROVED時，預期200及空items／total=0，**不是500，也不fallback至DRAFT**。此時不執行RowMapper，所以APPROVED_AT的OffsetDateTime轉換不應列為該空結果場景的首要原因；資料若與已知狀態不同，仍須依實際例外查證。

## 2. 與02B實際DDL及RowMapper核對

基準為docs/v2/phase-02b/V2000_001_tables.sql的HEALTH_CHECK.HC_RULESET，以及20_validate_schema_readonly.sql。這是對檔案核對，**沒有查詢正式Oracle實體Schema**。

|欄位|02B型別|列表讀取方式|靜態判定|
|---|---|---|---|
|RULESET_ID|NUMBER(19,0)、NOT NULL|BigDecimal → BigIntegerExact → String|可保留19位整數，未轉Java long|
|VERSION_CODE|VARCHAR2(64 CHAR)、NOT NULL|getString|名稱相符|
|STATUS|VARCHAR2(24 CHAR)、NOT NULL|getString、列舉檢查|CHECK允許DRAFT／APPROVED／RETIRED／ARCHIVE；APPROVED bind相符|
|DEFAULT_START_LOCAL|VARCHAR2(5 BYTE)、nullable|getString|名稱相符，可為null|
|APPROVED_AT|TIMESTAMP(6) WITH TIME ZONE、nullable|getObject(OffsetDateTime.class)|設計型別相符；真實driver轉換能力仍需實測|
|APPROVED_BY|VARCHAR2(100 CHAR)、nullable|getString|名稱相符；本輪未輸出實際值|

未發現這條SQL的拼錯欄位、錯誤表名、DRAFT／APPROVED值錯用或字串拼接問題。列表不讀RULES_TEXT CLOB、沒有JOIN、沒有NEXTVAL及DML。程式固定讀HEALTH_CHECK owner；目前JDBC實際帳號是否能讀該owner、實際連線目標是否為部署資料庫，本輪未驗證。

## 3. 為何PowerShell沒有ERROR

原V2ExceptionHandler.handle捕捉Exception後直接產生INTERNAL_ERROR／服務暫時無法使用／UUID；沒有Logger或log呼叫，也不重新拋出。這會使Spring MVC認定例外已被處理，不能預期容器自動替它印出原始例外。

V1的GlobalExceptionHandler原本有log.error，但V2 advice的優先權及package範圍讓這些V2例外先被接走。**不應為了取得V2日誌修改V1 handler或改變V1回應。** 這足以解釋使用者觀察的「500但沒有新的ERROR」，不等於已找到觸發500的底層原因。

## 4. 本輪最小診斷修改

|動作|檔案|
|---|---|
|修改|backend/src/main/java/com/healthcheckassistant/v2/common/V2ExceptionHandler.java|
|新增|backend/src/test/java/com/healthcheckassistant/v2/common/V2ExceptionHandlerTest.java|
|新增|docs/v2/phase-02d/12_v2_rulesets_500_diagnosis.md|

僅在V2的5xx記錄一筆ERROR，欄位為requestId、exceptionType、rootCauseType、sqlErrorCode、sqlState、origin（類別／方法／行號）。回應與日誌使用同一UUID，既有HTTP／JSON契約不變；預期4xx不產生此5xx日誌。

不記錄Throwable全文、getMessage、完整stack、SQL、bind、連線設定、URL/query、Header、body、帳密或個資。SQLState只接受5個大寫英數字元，其他值標示unavailable。cause追蹤最多16層並偵測循環；超過範圍的rootCauseType代表最後可見節點，不宣稱一定是最底層。這是安全的第一層分類診斷，可能仍需依取得的類型／錯誤碼做下一步針對性查核。

沒有修改Controller／Service／Repository／RowMapper、安全設定、V1、資料庫、基本設定或前端，也沒有為掩蓋500而改成回空集合。

## 5. 隔離重現與測試證據

建置副本位於backend/target/phase02d500-work，從原pom與src複製；只在副本的target編譯／封裝，未覆寫使用者可能正在使用的原target/classes或原JAR。沒有啟動HTTP服務。

- RED：先加4個handler測試，3個因實際log為空而失敗，1個4xx契約通過；0執行錯誤，紀錄backend/target/phase02d500-red.log。
- GREEN：加入安全日誌後完整package成功，**239 tests、0 failures、0 errors、0 skipped，28個suite**；原235例加4例，沒有刪掉或放寬舊測試。
- 新4例驗：SQL例外的同requestId／類型／vendor code／SQLState；非SQL例外；403不寫5xx log；非法SQLState及循環cause不洩漏或停滯。所有訊息為人工合成測試字串，不是正式Oracle錯誤。
- 既有DefinitionApiTest仍重現Mock JDBC拋例外後HTTP500／INTERNAL_ERROR；原V1錯誤回應維持message-only。
- 既有Service及HTTP測試確認：APPROVED空集合回200；DRAFT需PREVIEW；讀到DRAFT仍標示DRAFT。

最終命令（backend工作目錄）：

```powershell
.\mvnw.cmd -f target/phase02d500-work/pom.xml '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' package
```

實際完成時間2026-10-19 19:33:11 +08:00，BUILD SUCCESS，23.816秒。最終log為backend/target/phase02d500-final.log；XML為backend/target/phase02d500-work/target/surefire-reports/TEST-*.xml，已重新加總核對239例。這不是正式Oracle實測；三個既有*OracleIT未選取。

## 6. 未確認的原因與最小根因驗證

目前仍可能位於JDBC取得連線、Oracle物件存取／實際Schema差異、SQL執行或非預期框架／回應處理；**沒有證據可挑其中一個宣稱根因**。目前沒有正式requestId對應的底層類型或SQL錯誤碼，不能把Mock例942／17002當成正式環境錯誤。

不需變更目前服務即可先做的唯讀縮小範圍：

1. 使用既有本機客戶端GET `/api/admin/exams`，只記HTTP狀態及項目筆數；不要回傳原始病人JSON。若V1也500，優先查共用資料來源；若V1成功，仍不能證明V2 owner／物件存取正常。
2. 如使用者已有SQL Developer合法HEALTH_CHECK連線，可人工執行以下SELECT，只需回報狀態與筆數。不需重新輸入或傳送DB_PASSWORD；本代理沒有執行它。

```sql
SELECT STATUS, COUNT(*) AS ROW_COUNT
FROM HEALTH_CHECK.HC_RULESET
GROUP BY STATUS
ORDER BY STATUS;

SELECT COUNT(*) AS APPROVED_COUNT
FROM HEALTH_CHECK.HC_RULESET
WHERE STATUS = 'APPROVED';

SELECT COLUMN_NAME, DATA_TYPE, DATA_PRECISION, DATA_SCALE, CHAR_LENGTH
FROM USER_TAB_COLUMNS
WHERE TABLE_NAME = 'HC_RULESET'
  AND COLUMN_NAME IN ('RULESET_ID','VERSION_CODE','STATUS',
                      'DEFAULT_START_LOCAL','APPROVED_AT','APPROVED_BY')
ORDER BY COLUMN_ID;
```

SQL Developer成功只證明該連線，不代表應用JDBC為同帳號／同資料庫；不要以此直接排除連線環境差異，也不應透過授予廣泛權限來試錯。

取得正式底層證據的下一步：**等待人工確認後，由使用者安排載入本輪診斷版本**，再以既有合法Basic GET `/api/v2/rulesets`，記下回應requestId，對應一筆`V2 request failed`的淨化欄位。不要全面啟用JdbcTemplate TRACE、SQL bind或HTTP Header debug。這個程式變更不會自動進入目前JVM；本輪沒有重啟／停止服務，也沒有要求現在重啟。

拿到類型／sqlErrorCode後才決定最小根因修復，例如連線環境、特定物件存取或型別映射；沒有理由現在先改Oracle、改核可狀態、停用認證或重構Repository。本輪完成後停止等待人工確認。

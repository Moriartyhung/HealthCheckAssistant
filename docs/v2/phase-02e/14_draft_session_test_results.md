# Phase 02E-5：DRAFT場次建立API測試結果

> 後續驗收更新（2026-10-20）：本文件保留Phase 02E-5當時的隔離測試與未驗事項。Phase 02E-6已由使用者人工完成一次指定DRAFT建立（201／SessionId=`"1"`／PostAttempts=1）、Oracle對帳及驗收後關閉寫入；完整紀錄見 [最終驗收第8節](16_controlled_write_acceptance.md#8-最終受控寫入驗收結果人工執行回報)。保留場次 `E6-SAFETY-20261020-01`，不再提交或刪除。該成功不補證本文件列出的真庫競爭、回滾、非NULL時間綁定與瀏覽器POST等未驗情境；本次沒有重跑程式測試或連線服務。

日期：2026-10-20（Asia/Taipei）。最終隔離Maven package成功：**401例、36個suite，0 failures／0 errors／0 skipped**。完成時間13:31:50 +08:00，30.476秒。Java17編譯85個main及43個test Java來源，隔離JAR封裝完成。

本輪未連線Oracle、未執行任何正式SQL或網路POST，未啟動／停止／重啟使用者服務。MockMvc的POST是在記憶體中呼叫測試Servlet，不是對localhost:8080或正式環境發送請求。OracleIT不在本次選取集合，不宣稱已通過或被skipped。

## 實際數量與證據

|範圍|結果|
|---|---|
|既有測試案例|原291例保留；SessionApiTest原「無POST」改驗新API預設關閉503，其他GET／V1斷言保留|
|新增suite：DraftSessionApiTest|50例；真Basic provider、Origin／CSRF鏈及實際命令服務，DB repository與交易管理器替身|
|新增suite：SessionCommandServiceTest|17例；真服務邏輯；其中以真Spring TransactionInterceptor＋DataSourceTransactionManager配Mock Connection驗commit／rollback|
|新增suite：SessionWriteRepositoryTest|5例；真Repository搭Mock JdbcTemplate／Connection／PreparedStatement／ResultSet|
|新增suite：CreateDraftSessionRequestTest|21例；真嚴格DTO／時間、region及JSON解析|
|新增suite：V2DraftSessionSettingsTest|14例；OS來源、預設關閉、Origin及local profile門檻|
|既有suite新增案例|3例：SessionApiTest查回、SessionRepositoryTest精確bind與scope、V2LocalIdentitySourceTest明確MANAGE|
|新增合計|110例（5新suite共107例＋既有suite新增3例）|
|最終全部|401例、36 suite；Surefire XML重新加總一致，Oracle suite數0|

使用backend/pom.xml及src複製到backend/target/phase02e5-work，不覆寫原target/classes／原JAR，不部署目前服務。命令由專案根目錄執行：

```powershell
.\backend\mvnw.cmd -f backend/target/phase02e5-work/pom.xml '-DargLine=-javaagent:C:/Users/USER/.m2/repository/org/mockito/mockito-core/5.17.0/mockito-core-5.17.0.jar' package
```

javaagent為本機已快取Mockito路徑，沒有修改pom或產品依賴。其他電腦須解析自己的路徑；不把本機路徑當通用設定。證據為backend/target/phase02e5-final-package.log、隔離副本target/surefire-reports/TEST-*.xml及target/health-check-assistant-0.0.1.jar。target為可重建本機證據，不代表正式已部署。

## RED／失敗調查／GREEN紀錄

1. phase02e5-red.log：新增CSRF GET契約，原程式404而預期200，1例失敗；實作後phase02e5-security-green.log通過。
2. phase02e5-command-red.log：真Basic＋真cookie／masked header往返後POST原405而預期201；新增分層建立流程後phase02e5-command-green.log的19例通過。
3. phase02e5-query-red.log：新增sessionCode查回參數原400而預期200；擴充既有GET的精確bind filter後通過。
4. phase02e5-expanded.log：嚴格JSON負向案例揭露V2 Handler把HttpMessageNotReadableException當500。僅於V2 advice分類成400。該輪另因兩次建置誤共用隔離輸出而出現class暫缺；改為等待每次建置結束後才重建，後續串行執行。此失敗不當成產品／Oracle故障或通過證據。
5. phase02e5-readiness-red.log：新增canSaveDraft資格測試，原false而預期true；僅加入已啟用＋三權限＋loopback的建立資格提示，其他四能力保持false。phase02e5-focused.log的105例全部通過。
6. phase02e5-full-initial.log：首次完整package393例全部通過；當時尚未包含新增HTTP交易斷言與尾端JSON測試，不能代替最終結果。
7. phase02e5-trailing-red.log：第二段JSON原被忽略，預期拋例外卻未拋，1例失敗。於本DTO decoder加入尾端拒絕，不修改全域Jackson設定；最終通過。
8. phase02e5-final.log：396例中4個新HTTP交易斷言失敗，原因為測試排除DataSourceAutoConfiguration後，Mock交易管理器未觸發交易代理自動設定。補測試專用@EnableTransactionManagement及SimpleTransactionStatus，未更動產品／V1交易設定；phase02e5-http-transactions.log的45例通過。
9. 再補其他HTTP methods與獨立缺cookie／header負例後，phase02e5-final-package.log：401例完整package成功，為最終依據。

沒有刪除負例、放寬權限或修改Oracle資料來取得通過。

## 安全與HTTP覆蓋

- 真PBKDF2／Basic驗證：合法寫入、錯Basic／未登入401，分別缺READ／PREVIEW／MANAGE403；既有兩個GET角色不自動獲MANAGE。
- 新旗標缺省false；一般property不可代替OS來源。未設Origin啟用失敗，非法旗標／非本機profile／unsafe bind／forwarded模式拒絕啟用；既有身份不被自動升權。
- 精確Origin：合法已配置5173入口成功；缺少、null、多值、其他已審候選但未配置的localhost、未知port／scheme／query／path／惡意host拒絕。Forwarded不能代替Origin，非loopback remote拒絕。
- 真CSRF helper GET→cookie＋masked token→POST，不只用.with(csrf())。檢查host-only／HttpOnly／SameSite Strict／Path=/api/v2／session lifetime；raw cookie不是masked token。缺cookie、缺header、兩者皆缺、錯配或raw header均403。
- unknown／server-owned JSON欄位（mode/status/active/actor/id/patient等）、重複key、第二段JSON、非字串revision、缺必填值、query參數拒絕。錯誤400且不進Repository。
- MANAGE＋完整Basic仍不能POST其他Visit／OPEN／CA發布／execution／token／calling路徑；PUT／PATCH／DELETE／HEAD／OPTIONS亦不因新role開放。直接service呼叫只有角色、沒有核可HTTP context仍403，無Repository SQL。
- 新POST回201／Location／no-store，LIVE/DRAFT/active NULL/rev0及營運能力false。資料庫例外500保留requestId且不洩漏合成敏感訊息。

401只在其他防護條件有效時測；Origin／CSRF可能先回403，功能關閉先503，沒有為統一401而放寬防護。

## 業務、SQL及交易覆蓋

- DRAFT／APPROVED父可建容器，RETIRED／ARCHIVE父422、不存在404、stale父revision409；parent鎖在取號／INSERT前。DRAFT規則不變APPROVED。
- 不合法代碼、region、日期／offset／微秒精度、revision、逆時間範圍與非父已知開始時間拒絕；未知start/end保持NULL，不猜資料；中文64 CHAR邊界、19位精確ID／revision及區分大小寫均覆蓋。
- 只用現有SQ_SE，BigDecimal不縮為long；版本／代碼皆bind。TSTZ使用明確JDBC型別；零row INSERT例外，未吞成成功。
- 真CommandService的@Transactional代理：成功在讀回後commit；INSERT／readback失敗rollback且不commit。HTTP測試亦使用真代理＋Mock交易管理器驗commit／rollback；另一組真DataSourceTransactionManager＋Mock Connection驗實際JDBC commit／rollback方法。這不是Oracle資料恢復／鎖測試。
- 同代碼成功後重送同／不同payload409，不換碼、不覆寫、不自動重試。只有Oracle code1及精確U_SE_01轉409；PK_SE、U_SE_02、相似名稱不誤判。對帳用sessionCode精確GET，原READ範圍及total可見集合不變。
- Repository只有一個固定HC_SESSION INSERT、無其他DML；12個INSERT欄位與production CREATE TABLE逐一核對，0未知欄位，其餘兩欄為DB時間預設。PK／FK／CHECK符合文件來源，未執行Oracle parser或metadata查詢。

## 相容性、審查與範圍

原V1十一API及V2十一GET的完整回歸均通過；OpenAPI原19個業務path keys保留，sessions同path新增POST 201，CSRF輔助以@Hidden不混入業務API計數。V1產品／安全程式、React、Vite proxy、pom及application設定沒有修改。原V2 readonly security chain也未改成通用authenticated放行。

獨立唯讀程式審查核對安全鏈、服務端私有marker、父鎖／revision、固定DRAFT SQL、交易及部署DDL；指出的尾端JSON接受問題已修正，最終沒有剩餘Critical／Important／Minor已確認問題。審查者沒有修改檔案、執行HTTP／build或連線DB；靜態審查不取代環境實測。

當前backend/src與隔離建置副本逐檔SHA-256核對0差異，確認最終測試來源一致。作業前397檔基線用於限制變更，最終只允許13所列8個新產品檔、7個產品修改、5個新測試、4個測試修改及兩份新交付文件；完整檔案摘要核對結果附後。

## 尚未驗證及人工停止點

|事項|狀態|
|---|---|
|正式Oracle筆數／目前metadata／sequence／constraint狀態|未重新查詢；沒有正式DML|
|Oracle19c實際TSTZ bind、Java／Oracle時區檔差異|未驗；Mock不解析SQL／driver行為|
|Oracle真實UNIQUE競爭、鎖等待、rollback後資料對帳|未驗；需另核准可寫隔離環境|
|commit後HTTP遺失／序列化失敗的實際資料查回|策略與GET已實作；未對Oracle故障注入|
|瀏覽器／真Vite cookie與masked token完整往返|未驗；MockMvc涵蓋5173 Origin但不是Vite運行；React沒有寫入UI|
|運行中Spring Boot已載入本輪程式|否；未重啟／部署。需使用者自行安排|
|正式Oracle DRAFT建立|仍待人工核准，不因401例通過取得授權|

需由人工先審程式與13的安全設定、唯一代碼與父revision、指定實際可寫驗證目標及對帳方式，再決定是否部署／啟用旗標。預設false保留，沒有對使用者現行服務執行任何請求。規則核可、CA發布、Visit、WS adapter、叫號及OR-Tools均未實作；本輪交付後停止。


最終範圍檢查：397檔基線比對後為412檔，新增15檔（8產品、5測試、2文件）、修改11檔（7個V2產品、4測試）、0刪除；沒有V1產品、React／Vite、Oracle SQL、pom或設定變更。兩份交付文件的Markdown圍欄／本機連結／編碼0錯誤。排除node_modules／target／dist／build／.git／.gradle／.tools／.npm-cache；隔離建置來源與當前backend/src逐檔hash一致。

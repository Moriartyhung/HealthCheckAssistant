# Stage 06D-4B｜授權來源與證據契約離線整合驗證

- 驗收狀態 `STAGE_06D4B_OFFLINE_VALIDATED`
- 查核日期 2026-11-23（Asia/Taipei）。工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支為 `review/v2.1-scheduler-demo`。起始 HEAD 為 `7c4dac6db7a1fa41a1c8c2113282fe34ce10ecca`，祖先檢查成功，工作樹乾淨。
- 06D-4A 指定的兩個 Java 測試與現有接點一致。Stage 06B 維持 `STAGE_06B_BLOCKED`，Stage 06D-2 維持 `STAGE_06D2_BLOCKED`。本次僅使用合成資料和 JDBC mock，未連線任何 Oracle。 [06D-4A 準備](v2_1_stage06d4a_source_readiness.md) · [06D-2D 隔離範圍](v2_1_stage06d2d_cross_schema_isolation.md)

## 測試改動與資料流

| 檔案 | 改動 |
| --- | --- |
| `OfflineOracleSnapshotIntegrationTest.java` | 以測試私有的 `SyntheticAuthorization` 實作既有 `VisitScopeResolver` 介面。同一合成授權持有 principal、成員／別名、有效期、授權狀態與可推進世代，一起供應 Reader scope、`Grant` 與 scope `SourceEvidence`。測試可在 JDBC mock 的 Visit 讀取點觸發撤權或重授。 |
| `OracleDynamicProjectionTest.java` | 增加測試 helper overload，從整合測試接收 `FormalScope`、Visit 查詢觀察點及 mock 回傳的受檢者鍵。保留原有獨立投影測試的固定參數，並把 Reader 拒絕的原狀態與細項診斷交回既有驗證器。 |

1. Validator 首次呼叫 `Source.current` 時取得場次、principal、revision、來源與核定識別、有效期、覆蓋證明及撤銷世代。授權與證據檢查完成才進投影。
2. Reader 透過 `FormalScope` 呼叫同一來源的 `VisitScopeResolver`，取得該場次的授權成員，再使用來源持有的同一份 alias map。JDBC mock 驗證 Session 與受檢者查詢參數；回傳記錄超出範圍時，由既有 Reader 拒絕。合成快照採用 alias，內部受檢者鍵留在查詢邊界。
3. Reader 比較前後 alias map；Validator 再比較 grant、scope revision 和 evidence。相同 alias 的撤銷後重授仍推進 grant 及撤銷世代，讀取期間的舊授權以 `ACCESS_DENIED` 拒絕。之後持新授權重驗舊輸入，則由既有版本綁定回 `STALE_SNAPSHOT`。
4. 既有 06D-1 合成 Solver 正例仍驗證三個 Hash、指派及 Java 獨立驗算，結果維持 `SYNTHETIC / NOT_PUBLISHED`。本次新增的拒絕案例在 transport 前結束，沒有驗證收據或可發布候選。測試私有 scope resolver 只用於本整合；現有 LocalVisitScopeResolver 與安全設定由各自的回歸測試核對。

[整合測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OfflineOracleSnapshotIntegrationTest.java) · [JDBC 投影測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/oracle/OracleDynamicProjectionTest.java) · [06C-2 證據契約](v2_1_stage06c2_evidence_revision_validation.md) · [06D-1 快照整合](v2_1_stage06d1_offline_snapshot_integration.md)

## 授權及證據測試矩陣

| 情境 | 預期及實際診斷 |
| --- | --- |
| 同一有效授權 | Resolver 僅允許該場次與成員，拒絕同名自報 principal；JDBC 記錄精確 scope bind，Validator 回傳三個 Hash 的收據。 |
| 跨場次請求 | `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE`，進入 JDBC 投影前拒絕。 |
| 跨受檢者資料 | Resolver 拒絕，Reader bind 只含授權成員。模擬 JDBC 誤回越界列時，Reader 與整合回應均保留 `ACCESS_DENIED / VISIT_SCOPE_MISMATCH`。 |
| Visit 讀取期間撤權 | `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`。首讀及查詢已進行，重查拒絕。 |
| 同成員撤銷後重授 | 成員與 alias 相同，但 grant revision 及撤銷世代不同。進行中的舊讀取回 `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`；以新授權重驗舊輸入回 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。 |
| 到期邊界 | 到達 `validUntil` 時回 `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE`，無投影。 |
| scope 來源版本缺失 | `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`，無投影。 |
| scope 完整性證明缺失 | grant 仍有效，但證據不足，回 `DATA_INCOMPLETE / SOURCE_COVERAGE_UNCONFIRMED`，無投影。 |
| scope 撤銷狀態缺失 | `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`，無投影。 |
| 來源冒用 | `ACCESS_DENIED / SOURCE_AUTHORITY_MISMATCH`，無投影。 |

06D-1 原有負例保留多重異常的優先序。撤權、需求版變更和投影缺件同時存在時，回傳 `ACCESS_DENIED / FORMAL_SCOPE_CHANGED`。授權保持有效時，投影缺件仍保留既有 `DATA_INCOMPLETE`。Stage 05 診斷與演算法語意維持。

## 測試命令與結果

以下 PowerShell 命令於專案根目錄執行。前置設定沿用 06D-1 的本機 Maven／Python；沒有啟用 Oracle 實機測試設定。

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")

& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OfflineOracleSnapshotIntegrationTest#sharedAuthorizationDeniesAnotherSessionBeforeJdbc' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OfflineOracleSnapshotIntegrationTest#sharedAuthorization*' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OfflineEvidenceSnapshotValidatorTest,FormalSnapshotAssemblerTest,OracleSchedulingReadRepositoryTest,OracleSchedulingConfigurationTest,V2VisitScopeConfigurationTest,LocalVisitScopeResolverTest,OfflineOracleSnapshotIntegrationTest,OracleDynamicProjectionTest,DynamicReplanIntegrationTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dscheduler.dynamic.benchmark=true' test
```

| 執行範圍 | 通過 | 失敗 | 錯誤 | 跳過 |
| --- | ---: | ---: | ---: | ---: |
| 改動前的跨場次重現 | 0 | 1 | 0 | 0 |
| 最終授權整合定向 | 10 | 0 | 0 | 0 |
| 06C-2、06D-1、Reader／Scope、Stage 05 定向回歸 | 219 | 0 | 0 | 0 |
| Java 完整離線回歸 | 1,173 | 0 | 0 | 1 |

最初跨場次測試碰到原有測試替身的場次固定斷言；改為讓替身依授權範圍拒絕後，既有 Validator 正常回傳 `ACCESS_DENIED`。定向回歸總計含 48 個 06C-2 證據測試、33 個 06D 整合測試、3 個 Oracle mock 投影測試和 52 個 Stage 05 動態契約測試。各輪測試數有重疊。完整回歸唯一跳過的是既有選用靜態效能基準 SyntheticCpsatBenchmarkTest。Stage 05 動態規模實測 5／20／50 人各四種策略，12／12 為 CANDIDATE_READY / PASSED / NOT_PUBLISHED。

## 正式缺口與下一批來源

正式排程用途的權威授權服務、核定角色與場次／受檢者完整性、可查詢的授權及撤銷世代、跨來源共同讀視圖仍待核定與實機證明。尤其 Reader 的獨立 alias map 無法辨認同成員重授，須由含版本的權威證據重查防止舊輸入失效後復用。本次只證明協調後的離線行為。

人工審核後，可依 06D-3 第二階段對 `DemandSource` 和 `CatalogDemandSource` 進行離線接點驗證。先釐清登記／套餐的核定角色與選做權限，再以既有合成清冊對帳 Visit、Task、occurrence 及選做決策，驗證完整性、需求換版與撤銷。正式權威服務與測試環境實機驗證分別核准；本階段於文件和兩個 Java 測試停止。 [06D-3 分階段計畫](v2_1_stage06d3_source_implementation_plan.md)

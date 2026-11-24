# Stage 06C-2｜可信來源證據與快照失效離線驗證

2026-11-22（Asia/Taipei）。本次工作區為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`，開始時 HEAD 為 `80aa467b2ce8e763eba20b260f80e96a266c4191`，祖先檢查成功、工作樹乾淨。離線狀態為 **`STAGE_06C2_OFFLINE_VALIDATED`**。正式環境仍為 **`STAGE_06B_BLOCKED`**。 [06B 報告](v2_1_stage06b_oracle_readonly_verification.md) · [06A-2 驗收](v2_1_stage06a_offline_snapshot_validation.md)

## 元件及設計對照

| 元件 | 實作與依據 |
| --- | --- |
| `OfflineEvidenceSnapshotValidator` | 無 Spring／JDBC 接線的 Java 離線邊界。使用注入的 `Source` 和時鐘，核對配置允許的 authority／核定角色、來源 ref、核定 ref、scope、來源版本與 digest、有效窗、覆蓋聲明、水位及撤銷世代。沿用 `FormalSchedulingSource.Evidence` 的核定與有效期型別。正式模式在呼叫任何來源前回 `ACCESS_DENIED`。 |
| 版本依賴及快照一致性 | 同一場次先讀 grant 與 manifest，以該版次取得 Stage 05 請求並複製凍結，最後重讀 grant、來源與撤銷世代。檢查擷取時點落在兩次 manifest 讀取的共同區間，並核對各分項依賴版本。比較完整 manifest 可偵測同一內容但撤銷世代變更、核定更正或來源替換。 |
| `OfflineExecutionEvidenceValidator` | 使用既有 Stage 05 JSON 投影及 `DynamicReplanVerifier.Facts`。核對基準指派與選定的 Task 集、occurrence、Offering、開始／結束。確認完成事件、必要實際錨點、執行中估計與固定占用、出發觀測、人工鎖和容量，並將缺件、歷史矛盾與已證實的固定衝突映射至既有診斷。 |
| `DynamicReplanFlow`／`DynamicReplanVerifier` | 開放同 package 重用 Stage 05 的欄位集合、envelope、hash 綁定及唯讀驗證。將執行歷史和歷史鎖檢查拆成可共用的方法，維持既有呼叫順序與條件。離線回執只含 `snapshotHash`、`inputHash`、`baseRevisionHash`，不回傳資料列、Solver 輸入內容或排程指派。 |
| `OfflineEvidenceSnapshotValidatorTest` | 沿用 classpath 的 Stage 05 動態 Fixture，使用固定時鐘與可變合成 manifest 模擬取證、異動及撤銷。 |

06C-1 的證據欄位和 Stage 05 wire 的精簡來源欄位適用範圍不同。實作用 Java 內部 manifest 補足證據，按來源綁定既有 `sourceRef`、`revision`、`contentHash` 與 `revocationRef`，再比對預先承諾的整份 `snapshotHash` 與 `inputHash`。現行 v0.1 Fixture 的個別 digest 仍是替身提供的承諾；真實來源逐項 canonical 事實、權威驗簽或查詢方式留待另行核定。三個 hash 的既有計算與 wire 格式未改動。 [來源契約](v2_1_stage06c_source_contract.md) · [版本鏈](v2_1_stage06c_revision_vector.md) · [Execution 與觀測](v2_1_stage06c_execution_observation.md) · [基準與鎖](v2_1_stage06c_baseline_lock.md) · [缺口矩陣](v2_1_stage06c_gap_matrix.md)

## 八類來源證據的離線覆蓋

| 來源 | 已驗證的離線條件 | 仍缺的正式來源 |
| --- | --- | --- |
| 受檢者與場次授權 | grant、scope revision、核定角色、有效期、跨場次與前後撤權。 | 正式 principal、受檢者範圍與 alias 的權威接點。 |
| 個人需求與選做 | 需求來源缺件、版次異動、Task occurrence 與選做、baseline 集合比對。 | 正式需求批次與逐次選擇的核定及撤銷。 |
| 報到、位置與現場觀測 | 位置出發證據、`observations` revision、到期、來源撤銷、更正與中途改版。 | 正式報到及設備入口、優先序、逐筆資料效期及修正事件。離線替身以來源集合的效期為準。 |
| Execution 與固定占用 | 已完成事件及 HARD 所需 START、執行中預計結束、ACTUAL 起訖矛盾、容量覆蓋。 | Execution／Event Reader、站點事件、可信估計及全部占用覆蓋。 |
| 站點容量與時窗 | 日曆依賴與修訂、缺站點窗，以及 Stage 05 固定占用超量。 | 已發布容量及共用容量池／占用範圍的正式證據。 |
| 動線與規則 | `travel` 和 `ruleset` 來源與依賴必備，沿用 Stage 05 有向動線與規則回歸。 | 核定動線涵蓋、同點移動及逐次規則展開。 |
| 政策版本 | 缺 policy、核定角色不符、policy 改版，以及 QUEUED 未決拒絕。 | 正式政策 Registry、有效版次及核定責任。 |
| 基準與人工鎖 | 同場次及基準版本、完整指派、鎖生效與版本、空鎖聲明與筆數、鎖新增／解除。 | 正式基準讀取、調度權限、同場次鎖事件及水位。 |

## 11 個 Revision Vector 分項

所有分項均有缺件拒絕案例，wire 中的分項集合須與 Stage 05 一致。此處依賴是離線最低核對條件。權威來源還可提供對同一向量的額外依賴，並須逐項相符。

| Key | 最低依賴 | 額外實測 |
| --- | --- | --- |
| `baseline` | `session` | 與基準本體 revision 綁定，途中替換、基準跨場次及多出／無效指派皆拒絕。 |
| `session` | `scope` | 同場次 scope 綁定與 Visit／Task 參照檢查。 |
| `ruleset` | `session` | 本體版次與途中替換檢查。 |
| `calendar` | `session` | 本體版次與途中替換；缺容量與已證實容量衝突分別診斷。 |
| `demands` | `ruleset` | 查詢期間需求改版失效。 |
| `executions` | `demands` | 完成／執行中證據及固定事實互斥。 |
| `observations` | `scope` | 途中更新、到期、撤銷及被更正的舊版。 |
| `locks` | `baseline` | 依賴不符、途中改版或撤銷世代變更，新增與解除均失效。 |
| `travel` | `ruleset` | 使用同版動線證據；缺分項拒絕。 |
| `policy` | `ruleset` | 途中改版失效；來源缺失與行為未核定分別診斷。 |
| `scope` | 根分項，對照當前 grant | grant 撤銷、同範圍重授或 scope 版本不符均拒絕。 |

## 快照失效與診斷矩陣

| 情境 | 預期及離線結果 |
| --- | --- |
| 來源全數一致，含完整空鎖或有效人工鎖 | 回傳與 Stage 05 相同的三個 hash，未產生求解或發佈候選。 |
| 缺資料、版本證據、完整性或空鎖計數不符 | `DATA_INCOMPLETE`，如 `SOURCE_EVIDENCE_MISSING`、`SOURCE_COVERAGE_UNCONFIRMED`、`LOCK_COVERAGE_MISMATCH`。 |
| 缺已完成的必要 START 或執行中估計，或歷史時點矛盾 | `DATA_INCOMPLETE`，分別回 `EXECUTION_HISTORY_MISSING`、`EXECUTION_ESTIMATE_MISSING`、`EXECUTION_HISTORY_INVALID`。 |
| 到期、查詢中撤銷、已被更正 | `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE`。當前授權失效走 `ACCESS_DENIED`。 |
| 同時間戳但依賴版本不同 | `STALE_SNAPSHOT / SOURCE_DEPENDENCY_CHANGED`。缺依賴證據回 `DATA_INCOMPLETE`。 |
| 查詢期間需求、觀測、基準、鎖、Ruleset、Calendar 或政策異動 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。人工鎖新增與解除推進集合與撤銷世代。 |
| grant 缺少、失效、跨場次或舊版授權 | `ACCESS_DENIED`。正式模式不讀來源，跨來源 scope 及中途撤權均不提供候選。 |
| 固定 ACTUAL 起訖矛盾或固定總量超過可信容量 | `FIXED_ASSIGNMENT_CONFLICT`。缺站點容量回 `DATA_INCOMPLETE`。 |
| QUEUED 未核定 | `POLICY_UNRESOLVED / QUEUED_POLICY_UNRESOLVED`。 |
| 模擬重寫快照並重算 hash | 若整份內容與可信 manifest 不符，回 `STALE_SNAPSHOT / SOURCE_CONTENT_CHANGED`。 |
| 同時缺件、過期或撤權 | 授權優先。可辨認的版本不符或證據過期先於覆蓋缺件。已撤權的呼叫者不取得原診斷。 |
| 既有 wire 結構不合法 | 沿用 Stage 05 的 `INPUT_INVALID` 等格式錯誤；離線來源診斷保留上述語意。 |

## 實際測試

| 驗證 | 通過 | 失敗／錯誤 | 跳過 |
| --- | ---: | ---: | ---: |
| 最終 Java 定向驗證 | 133 | 0／0 | 0 |
| 最終 Java 完整回歸，含 Stage 05 動態規模 | 1,140 | 0／0 | 1 |
| Python Stage 05 離線回歸 | 10 | 0／0 | 0 |

初次測試確認離線驗證元件尚不存在。補入審查案例後，測試重現基準指派漏檢、歷史誤分類與版本優先序問題，再完成修正。動態 Fixture 產生器 `--check` 與已提交資料一致。完整回歸跳過的是舊版選用效能基準。最後一輪規模驗證結果為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED（12／12）`。

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OfflineEvidenceSnapshotValidatorTest,FormalSnapshotAssemblerTest,DynamicReplanIntegrationTest,OracleSchedulingReadRepositoryTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dscheduler.dynamic.benchmark=true' test
& $py -B -m unittest discover -s scheduler-offline
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
git diff --check
```

## 正式阻礙與 Stage 06D 進入條件

- 由 DBA 完成 Stage 06B 正式唯讀部署、資料可用性和權限驗證。現況為 `STAGE_06B_BLOCKED`。
- 由身分、規則、場務及調度權責人核定正式來源、缺件處理、有效期、撤銷與完整性，包含共享容量的占用範圍、位置時效、預計結束、基準及人工鎖。
- 在核准環境驗證各來源承諾、事件水位、跨來源共同視圖及撤銷，並確認資料最小化和用途隔離。此次離線替身提供已封存的 Stage 05 請求，跨系統的正式查詢、事實逐項投影與核定接點均待實作。
- 完成獨立人工審核，另行核准下階段範圍。本次無正式 Oracle 操作、Migration、正式求解或發佈。

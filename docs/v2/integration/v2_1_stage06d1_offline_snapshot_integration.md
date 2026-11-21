# Stage 06D-1｜正式排程快照離線端對端整合

2026-11-22（Asia/Taipei）。工作目錄為 `D:\HealthCheckAssistant_V1_Latest\v2-local-review`，分支 `review/v2.1-scheduler-demo`，起始 HEAD 為 `a5ffe26359fa84518b2ee135b1e9f233ecc03b30`。祖先檢查成功，起始工作樹乾淨。離線狀態為 **`STAGE_06D1_OFFLINE_VALIDATED`**。正式 Oracle 仍為 **`STAGE_06B_BLOCKED`**。 [Stage 06B](v2_1_stage06b_oracle_readonly_verification.md)

| 分類 | 本次證據範圍 |
| --- | --- |
| `OFFLINE_VALIDATED` | 固定合成來源、JDBC Mock、正式來源證據的離線判斷、既有 Stage 05 合成求解及獨立 Java 驗算。 |
| `DOCUMENTED_ONLY` | 正式來源責任、資料結構、版本水位與核定協議，證據來自 DDL 與設計。 |
| `BLOCKED` | 正式 Oracle Reader、實機結構與權限、正式來源完整性及跨系統一致性。 |

## 整合架構與資料流

**整合前。** 06A-2 以 JDBC Mock 驗證 Oracle 欄位投影後可交 Stage 05。06C-2 以固定合成的 wire 請求驗證證據與 revisionVector，只回傳三個 Hash。現有 `FormalSnapshotAssembler` 是 v0.2 合成初排入口，它的正式模式維持拒絕；Stage 05 動態採 `hc-scheduler-dynamic/0.1`。兩個版本用途不同，本次沿用動態入口。 [Stage 05](v2_1_stage05a_dynamic_rescheduling_contract.md) · [06A-2](v2_1_stage06a_offline_snapshot_validation.md) · [06C-1 版本設計](v2_1_stage06c_revision_vector.md) · [06C-2](v2_1_stage06c2_evidence_revision_validation.md)

**整合後。** 權威替身先提供 grant、11 項版本及預先固定的雙 Hash。通過授權與來源檢查後，`Source.read` 以同一場次的 JDBC Mock 呼叫既有 `OracleSchedulingReadRepository`，由既有 06A-2 測試投影和 Stage 05 `prepare` 產生合成快照。凍結 bytes 後重查 grant、有效期、來源、依賴與撤銷水位。驗過的同一份 bytes 才交給既有 `DynamicReplanFlow.solve`。Stage 05 傳輸前與回覆後用同一 authority 重新核對。失敗結果只返診斷；成功返既有三個 Hash 的回執。回應沒有排程指派或正式發布入口。

| 元件 | 本次變更 |
| --- | --- |
| `OfflineEvidenceSnapshotValidator` | 新增 `integrate`，重用 06C-2 的驗證流程。bytes、manifest 與 Hash 回執在同一內部快照中維持綁定。沿用 `validate` 的既有 API。投影若回報失敗，仍先重查授權。傳輸例外時補做證據回查，因既有 Stage 05 的傳輸錯誤路徑直接返回。 |
| `OfflineExecutionEvidenceValidator` | 回傳最早到期的執行中預計結束時間，讓傳輸前後能以同一凍結事實判定估計是否仍有效。 |
| `DynamicReplanFlow` | 同 package 共用既有 `NOT_PUBLISHED` 常數。其 wire、Hard／Soft Constraints、Objectives、輸入和結果驗算行為均沿用現行實作。 |
| `OracleDynamicProjectionTest` | 讓整合測試重用既有 JDBC Mock 和投影。負例可修改測試 draft，然後由 Stage 05 重新計算三個 Hash。 |
| `OfflineOracleSnapshotIntegrationTest` | 將權威 manifest、投影、驗證與真正的合成 subprocess 放在同一情境；用既有 Fixture 搭配受控變更，覆蓋缺件、競態及獨立硬約束驗算。 |

離線權威替身的預期 Hash 在讀取前固定，也能證明只把已驗證的 bytes 傳給 Stage 05。Oracle Mock 仍保留其原本的 `DATA_INCOMPLETE` 診斷，只有測試範圍由獨立合成權威補上核定證據。Execution、選做、基準、空鎖集及政策的正式接點尚不存在；此處使用明示的固定合成來源。

## 正常路徑與三個 Hash

成功案例由兩筆已選任務、一筆未選任務構成，包含相同 Exam 的不同 occurrence。Oracle 投影保留大整數字串場次與 Task ID，並以 `SYN-SUBJECT` alias 隔離內部識別。固定完成紀錄保留實際起訖與位置；容量及 ALLOW／BLOCK 服務區間、不同方向的移動時間與 10 秒 HARD 最小 lag 一起傳遞。合成基準與完整空鎖集均有證據。既有 Python 合成 Solver 回送結果後，Java 再驗算一次。只為已選且待做的 occurrence 產生指派，開始不早於第 50 秒、結束不晚於第 80 秒。結果與回執維持 `SYNTHETIC`、`CANDIDATE_READY / PASSED / NOT_PUBLISHED`。

測試逐一比對 `snapshotHash`、`inputHash`、`baseRevisionHash`，將權威承諾、實際傳輸 bytes、Solver 回覆與最終回執連在同一輸入。只重算 Hash 的變造投影仍會因不符權威承諾而拒絕。三個 Hash 的 Stage 05 計算語意維持原樣。

## 失敗路徑、競態與版本驗證

| 情境 | 既有 outcome／診斷 | 觀察結果 |
| --- | --- | --- |
| 無授權或要求 FORMAL | `ACCESS_DENIED / FORMAL_SCOPE_UNAVAILABLE` | 未讀 Oracle Mock；正式模式在讀取 manifest 前拒絕。 |
| 投影期間撤權、需求改版且投影回缺件 | `ACCESS_DENIED / FORMAL_SCOPE_CHANGED` | 授權優先於較低層的版本及缺件診斷，未進傳輸。 |
| 投影缺件且授權仍有效 | `DATA_INCOMPLETE / ORACLE_PROJECTION_MISSING` | 重查權限後保留原診斷。 |
| 來源缺失或無完整性證明 | `DATA_INCOMPLETE / SOURCE_EVIDENCE_MISSING` 或 `SOURCE_COVERAGE_UNCONFIRMED` | 在查詢投影前拒絕。 |
| 來源過期或被撤銷 | `STALE_SNAPSHOT / SOURCE_EVIDENCE_INACTIVE` | 即使 fixture 內容可讀仍拒絕。 |
| 需求、觀測、人工鎖改版或基準替換 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED` | 讀取中的快照遭拒。將新依賴發布後重送舊投影，同樣遭拒。 |
| 政策依賴的 Ruleset 版次不符 | `STALE_SNAPSHOT / SOURCE_DEPENDENCY_CHANGED` | 時間相同仍擋下。 |
| 鎖、觀測等來源在組裝完成與傳輸前異動 | `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED` | 傳輸前重新讀 authority，舊 bytes 未送出。 |
| 快照截點落在兩次 manifest 間的可證明區間之外 | `STALE_SNAPSHOT / SNAPSHOT_READ_WINDOW_MISMATCH` | 所有 Hash 相同仍拒絕。 |
| 來源或基準跨場次 | `ACCESS_DENIED / SOURCE_SCOPE_MISMATCH` | 不回傳 scope 外事實。 |
| ACTUAL 固定占用超量 | `FIXED_ASSIGNMENT_CONFLICT / FIXED_CAPACITY_CONFLICT` | 在合成傳輸前拒絕。 |
| 證據完整且 Hash 繫結，但只剩反向 EDGE | Stage 05 `DATA_INCOMPLETE` | 合成輸入驗證拒絕，無候選回執。 |
| 合成回覆宣稱候選，但比 HARD 最小 lag 早一秒 | Stage 05 `CHECK_FAILED` | Java 獨立驗算拒絕。 |
| 傳輸後剛好到達執行中預計結束，來源 manifest 仍有效 | `STALE_SNAPSHOT / EXECUTION_ESTIMATE_INACTIVE` | 到期邊界即丟棄原本可驗算的回覆。 |
| 已收到有效合成回覆，或傳輸自身失敗，此時權限已撤銷 | `ACCESS_DENIED / FORMAL_SCOPE_CHANGED` | 捨棄回覆或原傳輸診斷。 |

所有拒絕均保留 `NOT_PUBLISHED`，沒有成功回執或可採用指派。這些測試使用一個可固定版本的合成權威，未取得正式跨系統原子視圖的證據。正式接點仍須獨立驗證共同讀視圖、逐來源水位、有效期與撤銷。

## 實際執行的回歸

| 範圍 | 通過 | 失敗／錯誤 | 跳過 |
| --- | ---: | ---: | ---: |
| Java 初輪定向（新增估計到期案例前） | 125 | 0／0 | 0 |
| Java 估計到期單案（最終程式與可推進時鐘） | 1 | 0／0 | 0 |
| Java 完整離線回歸，含 Stage 05 動態規模 | 1,163 | 0／0 | 1 |
| Python 離線 Solver／Validator | 10 | 0／0 | 0 |
| Python 固定原型測試 | 481 | 0／0 | 0 |

新增執行估計到期案例後，以同一凍結快照的最早估計截止點作回查。初次測試曾替換時鐘物件，既有驗證器仍持有原時鐘，修正為推進同一個離線時鐘後通過。較早的完整回歸與另一輪測試編譯使用同一 target，出現類別載入錯誤；最終完整回歸採獨立的一輪執行。動態 Fixture generator `--check` 一致。Stage 05 的 5／20／50 人、四種策略共 12 個情境，結果為 `CANDIDATE_READY / PASSED / NOT_PUBLISHED（12／12）`。最終完整 Java 回歸包含 23 項端對端、48 項 06C-2，以及 52 項 Stage 05 動態契約測試。跳過的是既有選用效能基準。

```powershell
$mvn = (Get-ChildItem 'C:/Users/USER/.m2/wrapper/dists/apache-maven-3.9.11' -Recurse -Filter mvn.cmd | Select-Object -First 1).FullName
$py = (Resolve-Path backend/target/stage03c/python314/python.exe).Path
$proto = (Resolve-Path backend/target/stage03c/scheduler-prototype).Path
$stub = (py -3.11 -c 'import sys; print(sys.executable)')
$javaArgs = @("-Dscheduler.dynamic.python=$py", "-Dscheduler.strategy.python=$py", "-Dscheduler.cpsat.python=$py", "-Dscheduler.cpsat.prototype=$proto", "-Dscheduler.test.python=$stub")
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OfflineOracleSnapshotIntegrationTest,OracleDynamicProjectionTest,OfflineEvidenceSnapshotValidatorTest,DynamicReplanIntegrationTest' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dtest=OfflineOracleSnapshotIntegrationTest#anExecutionEstimateThatExpiresDuringTransportInvalidatesTheReply' test
& $mvn -o -f backend/pom.xml @javaArgs '-Dscheduler.dynamic.benchmark=true' test
& $py -B -m unittest discover -s scheduler-offline
& $py -B -m pytest -q backend/target/stage03c/scheduler-prototype/tests -p no:cacheprovider
& $py -B scheduler-offline/generate_dynamic_demo_fixtures.py --check
git diff --check
```

## 正式阻礙與 06D-2 進入條件

- DBA 完成本次正式 Schema、實際 Reader 權限、資料覆蓋及唯讀一致交易驗收，解除 `STAGE_06B_BLOCKED`。
- 核定並證明正式身分與場次範圍、個人需求與選做、Execution／Observation 及剩餘時間、容量與有向動線、政策與基準／鎖。空鎖集仍須有正式完整性聲明。
- 核准逐來源的事實投影、共同時間窗、權威 revision／撤銷水位，以及安全診斷。合成權威的預先封存內容與前後一致的 Hash 無法證明這些正式條件。
- 人工審核本階段成果後另行放行 06D-2 的驗證範圍。本階段無 Oracle 連線、Migration、真實受檢者資料、正式求解或正式發布。

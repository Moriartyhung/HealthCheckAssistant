# V2.1 Stage 05B 離線合成動態重排

以 `review/v2.1-scheduler-demo` 的 `a76d698` 及工作樹內的 05A 四份文件為基準。本階段提供 `hc-scheduler-dynamic/0.1` 的離線求解與 Java 硬約束驗算。適用單場次及版本固定的合成資料。下一站、路線差異及 Java 動態指標驗算留待 05C。

[05A 契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [狀態與觀測矩陣](v2_1_stage05a_state_observation_matrix.md) · [S01–S12 規格](v2_1_stage05a_scenario_test_plan.md) · [待人工核定事項](v2_1_stage05a_open_decisions.md)

## 求解與驗算

動態 wire 沿用 v0.2 的嚴格 JSON、整數秒與 canonical hash 實作，另有獨立版本與事實投影。快照摘要綁定基準與觀測，輸入摘要另外綁定派生候選、策略及執行限制。Solver 只接收合成快照。Java 接受候選前另以本機可信來源固定請求摘要並檢查當前版本與效期。兩個舊版入口及回傳不受動態模式影響。

05A 的 v0.2 簡稱對應現行 strict reader 的實際 wire 值 `hc-scheduler/0.2-proposal`，舊版 hash profile 為 `JCS-SHA256-V1`。動態版採 05A 提案的 `JCS-SHA256` 與 `hc-scheduler-dynamic-facts/0.1` 投影。05A 是設計稿，未定義每一欄的序列化。05B 合成投影以 offering 連結站點、位置及需求量，並以作用域來源的有效期與版本向量約束觀測；目前 attempt 另有獨立識別。

- **可移動服務。** 每個未鎖且已選的 `PENDING` occurrence 從有效窗口的候選選一個 Offering。開始下界含重排截點、Visit release、Task earliest 與時窗。路線從可信可出發地點及時間開始。若有完成紀錄，出發位置須有不早於最近完成的觀測。規則已知、所有窗口均放不下服務時，可在求解前證明無解。
- **固定服務。** 進行中按實際 Offering、實際開始與可信合成預計結束保留占用。同 Visit 後續從預計結束及站點出發。人工鎖引用原 run 及同一 occurrence，按有效期固定原站點與起訖。一筆服務同時符合實際與人工證據時只計一次。已完成者僅作歷史錨點。
- **容量與路線。** CP-SAT 以 optional interval 表達候選，並以固定區間表達實際及鎖定占用。每站使用 cumulative 上限，額外以固定容量差補足每個時段的上限變動，包含已知關閉區間。重排只檢查截點後容量。路線 circuit 對實際相鄰站套用方向移動，包含顯式同位置邊，核對個人不重疊及 HARD 前置。固定區間本身在任一容量區段超載時直接拒絕。
- **政策界線。** `QUEUED` 與終止前置仍被已選後繼引用時回 `POLICY_UNRESOLVED`。未開始的可變服務只能在重排截點之後開始，或恰在截點開始。進行中剩餘時間缺失回 `DATA_INCOMPLETE`，舊版來源與效期回 `STALE_SNAPSHOT`。
- **結果。** Java 獨立核對基準、輸入摘要、出處、候選、每個 occurrence 的完整性、固定區間、時窗、容量、受檢者路線及 HARD 約束。`INFEASIBLE`、`UNKNOWN`、運輸逾時與驗算失敗各自呈現。拒絕結果不帶新指派。成功時仍為 `NOT_PUBLISHED`。

[Python 契約與前處理](../../../scheduler-offline/dynamic_contract.py) · [Python CP-SAT](../../../scheduler-offline/dynamic_replan.py) · [Java 離線流程](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanFlow.java) · [Java 驗算](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanVerifier.java)

## 本階段計量選擇

四種 v0.3 策略名稱與基本意義沿用。動態等待從每個 Visit 的可出發觀測時間，或執行中的預計結束，量到最後一筆剩餘服務結束。扣除此範圍內的服務與有向移動時間。可出發時間早於重排截點時，這段已等待時間保留。進行中本身不計入新的服務等待，但其預計結束納入最後結束時間。完工使用更新後服務的最晚結束。逾時使用各有剩餘工作的 Visit 的 `visitDueSec`。這些是本輪合成求解口徑，與初排結果的計量母體分開。

本輪沒有把 T11 轉為硬限制，也沒有增加正式空腹時長。動態 T11 加權、策略分數獨立重算、差異及下一站驗算留待後續核定。S01／S04／S05 在 05B 驗收重排指派本身，05A 同列的路線差異及推薦欄位留在 05C。S12 以舊契約測試及 Stage 04 的實際 Python 子程序聯調回歸。

## 重播方式

依 [固定的 Python 原型與執行環境](../../../scheduler-offline/README.md) 準備 OR-Tools 9.15.6755，令 `$py` 指向可匯入固定版本 `hc_sched` 的 Python。由 Git 根目錄執行：

```powershell
& $py -B scheduler-offline/test_dynamic_wire.py
& $py -B scheduler-offline/test_dynamic_replan.py
& $py -B scheduler-offline/test_dynamic_replan.py --emit S01
& $py -B scheduler-offline/test_strategy.py
```

`--emit` 輸出包含雜湊的合成 JSON，可作 `dynamic_replan.py` 的 stdin。此 stdout 是 Solver 提案，只有通過 Java 邊界的候選才可視為 05B 已驗算結果。

`DynamicReplanFlow.prepare` 可從合成草稿重建有效窗口、候選與雜湊。呼叫端取得和固定受信來源後，再呼叫 `solve`。目前執行資料版本和效期由注入的 `SnapshotEvidence` 提供，Solver 回覆不參與這個判定。相同的草稿可重建相同的位元組。

使用已準備的 CP-SAT Python，於 `backend` 執行實際 Java → Python → Java 的合成與舊版聯調。

```powershell
mvn -o '-Dtest=DynamicReplanIntegrationTest,SharedFixtureContractTest,OfflineStrategyIntegrationTest,SchedulerDemoCpsatTest' "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" test
```

完整 Java 測試可另外設定 `-Dscheduler.test.python` 指向標準 CPython，以驗證既有 Adapter 的 `-m` 路徑。若同時啟用原型聯調，`-Dscheduler.cpsat.python` 指向固定 CP-SAT 環境，`-Dscheduler.cpsat.prototype` 指向同版原型目錄。

[可重播合成案例](../../../scheduler-offline/test_dynamic_replan.py) · [Java 聯調與偽造回覆案例](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanIntegrationTest.java)

## 驗證結果（2026-11-21）

- Java 17 離線 Maven 完整回歸執行 1,017 項，0 失敗、0 錯誤、1 略過（規模 Benchmark 未啟用）。其中動態聯調 37 項全通過，涵蓋 S01–S12、Java 產生候選、求解中版次更換與偽造回覆。第四階段四策略保持 `OPTIMAL`，目標值依既有順序為 120、165、90、15 秒。
- Python 固定原型 481 項通過，動態與 v0.3 策略套件另有 9 項通過，包含合成矩陣各子案例與動態四策略。在 S04 固定超載的變體，Java 提供 S1 的 [60,70) 秒衝突區段。
- 既有 Adapter 模組測試使用標準 Python 3.11。第一次以 embeddable Python 跑該舊測試時，`-m` 找不到動態建立的測試模組。切換該測試的 Python 後，完整回歸通過。OR-Tools 求解全程使用固定 9.15.6755 環境。

05B 提供了 05C 所需的離線、已驗算候選。開始 05C 前仍須人工驗收 05B，並核定路線差異、下一站與動態計量的解讀。所有輸出仍是合成且 `NOT_PUBLISHED`。

# V2.1 Stage 05C 下一站、路線差異與獨立驗算

本階段使用單場次、固定合成資料。沿用 05B 的請求、求解、硬驗算及 trusted snapshot 邊界。新增 `hc-scheduler-dynamic-analysis/0.1` 選用回覆，內含完整的原版 `proposal` 與獨立的 `metrics`。Java 先以 05B 驗算指派，再重新計算 metrics。只有符合兩者的候選可供後續讀取。05B 入口與原回覆形狀沿用。

[05A 契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [狀態與觀測矩陣](v2_1_stage05a_state_observation_matrix.md) · [05B 實作與驗收](v2_1_stage05b_offline_dynamic_rescheduling.md) · [Java 讀取與驗算](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteAnalysis.java) · [Python 選用回覆](../../../scheduler-offline/dynamic_analysis.py)

## 下一站資料契約

| 來源 | 資料與行為 |
| --- | --- |
| `BASELINE_PLAN` | 獨立讀取同一場次的 `SYNTHETIC_REFERENCE`。採原指派起始順序、目前 Task 狀態與可信位置，不呼叫 Solver。排除已完成、已取消、已略過及不適用項目，保留原站點與順序。失效時回原因，下一站為空。 |
| `REPLAN_CANDIDATE` | 從已通過 05B 和 05C 的不透明 Run 讀取同 Visit 的第一個未開始項目。回應前重新核對授權、版本與效期。Run 綁定原始請求，候選版本為驗算過的 05B proposal canonical digest。 |

`Next` 包含 `source`、`planKind`、`status`、`visitId`、`stop`、`earliestDepartureSec`、`plannedDepartureSec`、`reason`、`versions` 與 `publicationStatus`。`stop` 含 Visit、Task、Exam 定義、occurrence、Offering、站點、位置、起訖、順序及鎖定種類。可讀檢查名稱可在 05D 由白名單目錄對照 `examDefId`。時間均為同一 epoch 的整數秒。

- `GO_NOW` 表示可以出發前往該站。站點服務從 `startSec` 開始。`WAIT_TO_DEPART` 表示候選時程有效，但尚未到合成展示的建議出發時刻。這個時刻取可信可出發時點與「排定開始減有向移動」的較晚者。`earliestDepartureSec` 保留來源的可出發錨點。逾過可抵達時間且未觀測到新位置時，該次讀取回失效。
- `PRECEDENCE_BLOCKED` 表示第一筆未開始項目已在計畫內，但必要的前置 START／END 尚未觀測。可顯示該筆預定時段，出發欄位留空，不跳往另一站。
- 執行中以可信預計結束作未來計畫的估計錨點。同一 Visit 或同站其他 Visit 在預計結束已到且仍無實際完成時，回 `AWAITING_EXECUTION_COMPLETION`，等待新觀測。進行中且無其他待開始項目回 `IN_PROGRESS`。
- `ALL_COMPLETED` 表示所有已選項目已確認完成。`NO_REMAINING_TASKS` 也涵蓋可選項目沒有選取或終止後無剩餘工作的情況。缺位置、時間或必要方向邊回 `DATA_INCOMPLETE`；版本過期回 `STALE_SNAPSHOT`；違反原排程條件回 `BASELINE_INVALID`。授權拒絕及驗算失敗均隱藏候選資料。
- 基準與候選輸出一律 `NOT_PUBLISHED`。基準另標示 `SYNTHETIC_REFERENCE`，候選標示 `SYNTHETIC_CANDIDATE`。既有設計中正式核准計畫的權威讀取來源仍待建置。

上述可出發狀態是合成排程閱讀口徑。實際候診、提早移動及現場放行規則仍由流程負責人核定。

## 路線比較與 Java 重算

`Comparison` 綁定基準 run／revision、候選 run／revision、snapshot hash、epoch、重排截點與策略。兩個 Plan 各含 `byVisit`／`byStation`，均從該計畫的同一份 Stop 建立。基準 Plan 保留原始指派，包括後來完成或排除的項目。比較原／新站點、位置、Offering、起訖與剩餘路線順序。用 Task ID 搭配 Visit／Exam 定義／occurrence 的穩定識別。原始順序留在 before，ORDER 變更按兩側同一剩餘集合的相對順序判斷。鎖定標記取自目前快照證據。

`Change` 採 `UNCHANGED`、`MOVED`、`COMPLETED_SINCE_BASELINE`、`CANCELLED_SINCE_BASELINE`、`SKIPPED_SINCE_BASELINE`、`NOT_SELECTED`。取消或略過可帶來源原因。回傳的移動原因是目前重排、執行觀測或人工鎖，不從 Solver 解反推單一因果。`changedCount` 按有新增差異欄位的 occurrence 計數，每筆最多計一次，含由基準移除的任務。

以同一快照檢查基準的硬時窗、截止、容量、重疊、固定項目、HARD 前置、有向移動及可信時間。容量問題回每個受影響站點第一個超額區段。不可行基準保留原指派及問題列表，`metricsComparable=false`，基準 metrics 留空。候選 metrics 仍可供單獨檢視。

| 指標 | Java 實算口徑 |
| --- | --- |
| 剩餘總等待、平均及最長等待 | 逐 Visit、逐路段累計「本段開始 − 前段結束或可信可出發時點 − 有向移動」。服務時間由起訖消化，不重複扣除。第一個錨點可在重排截點前，保留 05B 已經過的等待。執行中以預計結束接續，該項本身等待為零。平均除以有剩餘工作或執行中服務的 Visit 數，三位小數四捨五入。 |
| 全體完成、Makespan | 剩餘服務最後完成的 epoch 秒數，同 05B 的 `MIN_MAKESPAN`。預計執行結束納入最後完成時間。 |
| 逾時時間與人數 | 各納入 Visit 的 `max(0, 完成 − visitDueSec)` 加總，統計逾時大於零的人數。只要有任一納入 Visit 缺 soft due，兩欄皆為 null；選用逾時策略時要求 due 完整。 |
| 策略分數 | 依策略取總等待、最長等待、Makespan 或總逾時之一。Java 比對 Python 延伸回覆的各欄，任何不一致清空候選。可比時並列兩組以同一口徑重算的指標。 |

S11 基準剩餘站點為 S2，等待 0 秒、完工 75 秒。候選為 S1，等待 10 秒、完工 70 秒。在這個 Makespan 案例，完成提早 5 秒，等待多 10 秒。S04 基準在 S1 的 [60,70) 秒超量，原指派保留作診斷，基準 metrics 留空。

[路線投影、差異及口徑](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteProjection.java) · [第四階段策略](v2_1_stage03c_strategy_contract.md)

## T11 與合成證據

適用抽血、腹超、PET、冠狀動脈 CT、MRI 的 ABDOMEN variant，沿用 SOFT 性質。一般及未知 MRI 不套入。合成 companion 提供 Exam 代碼與可追溯的 FOOD_INTAKE／MEAL_PICKUP。領餐未伴隨進食證據時回 `PICKUP_WITHOUT_INTAKE`。截點當秒事件可用，晚於截點不接受。多筆進食事件保留 `MULTIPLE_FOOD_INTAKE_EVENTS`，等候取用規則核定。

Companion 證據由可信目錄固定。各自驗證其 snapshot、Ruleset 與 observation revision，並比對該快照已固定的來源內容摘要。合成 Ruleset 摘要的投影為 `synthetic-t11-exams/0.1` 與 Exam 代碼對照，觀測摘要使用 `synthetic-t11-observations/0.1`、原觀測及依來源順序的事件陣列。同一版本標籤下竄改內容會遭拒絕。

本階段顯示適用性及證據，動態計分明列 `POLICY_UNRESOLVED`，未參與 Objective Score。原 v0.3 的合成加權、進食邊界及回歸沿用。正式進食來源、遲報／撤銷、動態權重及多事件規則仍待核定。

[T11 程式與摘要投影](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SyntheticT11Assessment.java)

## 05D 接線契約

以下是後續受控展示需要的資料與讀取條件。

- **輸入**沿用 05A 白名單 `scenarioId`、`stepId`、合成 `visitAlias` 及策略。伺服器解析可信 baseline、凍結請求、有效授權及最新版本。基準查詢使用 baseline 讀取，動態工作完成後保存已驗算 Run。選用 T11 時，另從可信目錄取符合摘要的 companion。
- **輸出**以 analysis 版本封裝任務狀態、基準／候選版本、`replanAtSec`、`epochAt`、時區、horizon、兩種 Next、Comparison、候選 metrics 與可選的 T11 assessment。摘要、時點與策略綁定相同 Run。未授權、過期、缺件或驗算失敗時不傳候選指派與比較。
- **邊界**工作版本、擁有者及 Visit 授權交給 05D 的伺服器讀取層。延續既有展示的 no-store、請求防護與合成白名單。05C 提供離線 Java 邊界，正式核准與發布權限另行審查。

## 測試與重播

以既有 05B 合成 fixture 與固定 CP-SAT 環境重播。Java 測試透過實際 Python 子程序，涵蓋兩種下一站、硬前置等待、全完成、位置缺失、基準失效、固定與鎖定、occurrence、順序與排除原因、四種策略指標、T11 與過期候選。偽造的 Python 指標、推薦來源、差異、發布標記及 T11 證據均有拒絕案例。

```powershell
mvn -o '-Dtest=DynamicRouteAnalysisTest,DynamicReplanIntegrationTest,OfflineStrategyIntegrationTest,SchedulerDemoCpsatTest,SharedFixtureContractTest' "-Dscheduler.dynamic.python=$py" "-Dscheduler.strategy.python=$py" test
```

[聯調與反例](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteAnalysisTest.java)

### 實測結果

- Java 17 完整離線 Maven 回歸 1,045 通過、1 略過、0 失敗、0 錯誤。略過項為未啟用的規模 Benchmark。Stage 05C 聯調 29 項與 05B 聯調 37 項均通過。
- Python 固定原型、動態及 v0.3 測試共 490 項通過。05C 四策略聯調的 Objective Score 依總等待、Makespan、最長等待、總逾時為 120、165、90、15。第四階段四策略仍維持 `OPTIMAL` 與相同目標值。
- 偽造總等待、策略分數、基準推薦冒充候選、空差異、`PUBLISHED` 或同版次不同內容的 T11 證據均遭拒絕。共享站點的預計完成時刻已到且仍缺完成事件時，受影響的下一站留空。

目前停在 05C 人工驗收點。正式來源及 05D 路由、持久化、UI 和發布維持後續審核。

# v0.2 模型瓶頸分析與 ModelOptions 實驗（SYNTHETIC）

日期 2026-11-16 · 同一台 Windows 11 · Python 3.14.0 · OR-Tools 9.15.6755 · numWorkers=1 · randomSeed=1。
結論：**目標函數建模正確；兩項結構強化在 5／20 人沒有穩定改善，因此保持預設關閉，未進行 50 人第三階段。**

## 1. 目標函數（END_BY／MAKESPAN）檢查

- `objective.py` 以 `AddMaxEquality` 建立 `late = max(0, end − target)` 與 `makespan = max(end)`，是精確等式，不是只有下界。
- `SOLVER_OBJECTIVE_SLACK` 的來源：CP-SAT presolve 可把只出現在目標、係數為正的 max 等式放鬆為 `≥`。
  兩種寫法的最佳值相同（任何指派下，放鬆變數的最小值就是精確值），所以：
  - `bestBound` 是放鬆問題最佳值的下界 = 真實問題最佳值的下界，仍然有效；
  - 回傳的指派本身是可行解，其真實目標由獨立 checker 精確重算；CP-SAT 回報值偏高不影響指派正確性；
  - 以精確重算值計算 objective 與 gap，比以 CP-SAT 回報值計算更準確，且 gap 只會更小、不會虛報。
- 證據：本輪 20 人 `full` 變體再次出現 slack（CP-SAT 20040、重算 19980，差 60 秒＝1 個 GCD 單位）。
  當時的診斷版本對「每個分量都相符」與「無法取值」都輸出空陣列，無法區分；已改為
  `componentEvidence = {"evaluated": bool, "mismatches": [...]}`，下次出現 slack 時可直接確認是否只差在
  `objective_value`。上述 presolve 解釋目前是推論，尚未由新欄位實測確認。
- 防護不變：回報值低於重算值、或 OPTIMAL 時兩者不一致，仍為 `CHECK_FAILED`；checker 沒有放寬。

## 2. 結構分析（模型大小，gcd，每人約 8 個 selected task）

| 人數 | 變體 | proto 變數 | proto 限制 | 路徑弧 | 刪除弧 |
|---|---|---|---|---|---|
| 5 | base | 580 | 797 | 364 | 0 |
| 5 | full | 434 | 675 | 218 | 146 |
| 20 | base | 2390 | 3289 | 1512 | 0 |
| 20 | prune | 1804 | 2773 | 926 | 586 |
| 20 | full | 1804 | 2793 | 926 | 586 |

- 路徑（AddCircuit）佔變數大宗：每位受檢者 n(n−1)+2n 條弧，每條弧一個布林與一條 reified 移動限制。
  Java 展開的 FIRST／LAST 與其他 HARD 先後已決定許多弧不可能，初版模型仍要求求解器自行推導。
- 容量：每個 station 一條 Cumulative，占位區間只有 3 個（ECG-A 降容、腹超-A 空窗、抽血晚開），不是瓶頸。
- HARD PRECEDENCE：每人約 15 條線性限制，規模小。
- 下界：5 人 bound 4500–5280 對 objective 6900–7140；差距主要來自 station 排隊（Cumulative 的 LP 鬆弛弱），
  不是路徑；END_BY 目標＝最短服務時長＋600 秒，所以「服務時長＋最小移動」的路徑下界幾乎推不出遲到。

## 3. 實驗變體（`ModelOptions`，預設全部關閉）

- `prune`：依 HARD PRECEDENCE 推得的嚴格先後（只用 minLag ≥ 0 且 END→START／START→START／END→END）刪除不可能的
  首弧、尾弧與相鄰弧；先後有循環時該 Visit 不刪。離線窮舉 40 組隨機 DAG：所有一致的排列都仍被允許。
- `lb`：唯一最晚 task 的 `end ≥ atSec + Σ duration + Σ 最小進入移動`。
- `full`：兩者都開。
- 可證明最優的 15 個小案例（含超載、移動不足、HARD 循環）：base 與 full 狀態與最優值完全相同。

## 4. 比較結果

第一階段：5 人 × 3 情境（det 5、wall 30；6 次求解，合計 60.8 秒）

| seed | base 狀態 | base obj／bound／gap | full 狀態 | full obj／bound／gap |
|---|---|---|---|---|
| 1 | OPTIMAL | 6660 ／ 6660 ／ 0 | OPTIMAL | 6660 ／ 6660 ／ 0 |
| 2 | FEASIBLE | 6900 ／ 4500 ／ 0.348 | FEASIBLE | 6900 ／ 4620 ／ 0.330 |
| 3 | FEASIBLE | 7140 ／ 5280 ／ 0.261 | FEASIBLE | 7140 ／ 5160 ／ 0.277 |

第二階段：20 人 seed 1（det 20、wall 120；4 次求解，合計 422.5 秒）

| 變體 | objective | bestBound | gap | makespan | ΣEND_BY | solver 秒 |
|---|---|---|---|---|---|---|
| base | 19500 | 10380 | 0.468 | 7080 | 12420 | 103.4 |
| prune | **18540** | 9720 | 0.476 | 6720 | 11820 | 107.5 |
| lb | 21180 | 9600 | 0.547 | 7140 | 14040 | 106.3 |
| full | 19980 | 9660 | 0.517 | 6900 | 13080 | 105.2 |

- `base` 與上一輪 ff80c63 完全相同（objective、bound、assignments 雜湊 `0fbc21424f685eac`），證明預設模型未改動。
- `prune` objective 好 4.9%，但 bound 差 6.4%；`lb`、`full` 兩者都變差。單一 seed、單執行緒的差異也可能只是搜尋路徑不同。
- 依「確認沒有回歸才進第三階段」的規則，**沒有執行 50 人第三階段**；本輪 benchmark 共 10 次求解，合計約 483 秒。

## 5. 有證據的下一步

1. **多執行緒是已證實的最大槓桿**（`v02_profile_w8.json`：50 人 objective 287100 → 141180、bound 11820 → 36660）。
   在契約 `numWorkers` 由 Java 決定的前提下，建議 20／50 人使用 8 workers；需要可重現時評估 CP-SAT `interleave_search`
   （需另行決定是否擴充 solverLimits，本輪不改契約）。
2. **以 solver seed 重複量測**：要判斷 `prune` 是否真有效，需在同一情境以 3–5 個 randomSeed（8 workers、各 60 秒）比較分布，
   預算約 10 分鐘。
3. **下界瓶頸在 station 排隊**：可評估 Cumulative 的能量推理參數或每 station 的排隊下界；路徑下界已證實幫助不大。
4. **solution hint**：以貪婪 list scheduling 產生初始解提供給 CP-SAT，改善單執行緒的初始 objective（需先確認 hint 與 checker 一致）。

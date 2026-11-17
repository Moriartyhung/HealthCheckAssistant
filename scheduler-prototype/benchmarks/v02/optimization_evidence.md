# v0.2 最佳化證據與路徑 DP 下界（SYNTHETIC）

日期 2026-11-17 · Windows 11 · Python 3.14.0 · OR-Tools 9.15.6755 · 8 邏輯核心。
資料全由 `tests/v02/synth_v02.py` 產生。重現：`scripts/v02_diagnose.py --phases <phase>`（各階段時間上限寫在腳本說明）。
原始紀錄：`evidence_v04_diag.json`（slack／capacity／workers／hint）、`evidence_v04_dp.json`、`evidence_v04_dp50.json`。

## 1. SOLVER_OBJECTIVE_SLACK：實際原因與證據

方法：以 solution callback 記錄每一個解的三個值，並記錄最終回覆。
- `reported`：CP-SAT 的 `objective_value`。
- `varsum`：Σ 權重 × 解中目標變數值。
- `exact`：依解中 end 值精確重算。

| 案例 | 解的數量 | varsum ≠ exact | reported > exact | reported < exact | 最終回覆 |
|---|---|---|---|---|---|
| 20 人 seed 2 none（det 20） | 669 | 0 | 382 | 0 | reported 34727、varsum 34726、exact 34726 |
| 5 人 × 5 seed × gcd／none（det 1） | 614 | 0 | 191 | 0 | 全部 reported = exact |
| 20 人 seed 2 none，`cp_model_presolve=False` | 15 | 0 | 0 | 0 | reported = exact = 39540 |

結論：
- CP-SAT 回傳的每個解都滿足模型：目標變數值與精確重算值一致。
- 偏差只出現在 CP-SAT 回報的 objective 值，而且只會偏高、從不偏低。
- 關閉 presolve 後沒有出現偏差，與「presolve 放寬只出現在目標中的 max 等式」的解釋一致；但關閉 presolve 只有 1 次、15 個解，屬支持性證據，不是證明。

處理：
- 結果的 objectiveValue 一律用精確重算值。
- `SOLVER_OBJECTIVE_SLACK` 診斷附 `componentEvidence`：本例為 `{"evaluated": true, "mismatches": []}`。
- 回報值低於重算值，或 OPTIMAL 時不一致，仍為 CHECK_FAILED。

bestBound 與 gap：
- **bestBound 的合法性**：上述所有解在當下都滿足 bound ≤ exact（每個解都檢查，並有測試不變量 `test_objective_evidence_invariant`）。
- **用最優值獨立驗證**：已知最優值的案例，所有 bound 都不超過最優值：
  - 5 人 seed 1 的最優值 6660 由 CP-SAT 證明；
  - 5 人 seed 2 的最優值 6900，由獨立計算的 DP 下界與可行解相等而證明。
- **gap 公式**：`|obj − bound| / max(1, |obj|)`，obj 用精確值。因為 bound ≤ 最優值 ≤ exact ≤ reported，這個 gap 是真實次優比例的保守上界，不會虛報品質。

## 2. 瓶頸分析（20 人 seed 1）

| 實驗 | objective | bestBound | gap | 說明 |
|---|---|---|---|---|
| 初版，1 worker det 20（上一輪） | 19500 | 10380 | 0.468 | |
| 容量 ×10 放寬，1 worker det 20 | 16560 | 9720 | 0.413 | 拿掉排隊後 bound 幾乎不變 → 下界瓶頸不在容量 |
| 初版 1／2／4／8 workers，wall 30 秒 | 20700／18900／18840／17520 | 9540／8520／9840／10920 | 0.54／0.55／0.48／0.38 | 確定性時間 11／22／47／53 |
| greedy hint，1 worker det 20 | 26400 | 9540 | 0.639 | 停在 hint 本身，沒有改善 → 不採用 |
| greedy hint，8 workers wall 60 | 17100 | 11520 | 0.326 | 與無 hint 的 16560 相近 → 不採用 |

- 貪婪排程本身（0.5 秒內）在 50 人優於單執行緒 CP-SAT 300 秒：199620／142860／137400 對 287100／168000／166320。這說明單執行緒的問題在搜尋，但 hint 並未改善搜尋。
- 獨立計算「每人不排隊時的最短完成時間」（依 HARD 先後的所有順序與 candidate，含有向移動）：
  - 20 人 seed 1 的下界 15000、seed 2 為 16080（CP-SAT 只有 10380 與 9180）；
  - 5 人 seed 2 為 6900，等於已知解。

  → 下界瓶頸是每位受檢者的路徑順序：AddCircuit 加 reified 移動限制的線性鬆弛很弱。

## 3. 改善：每 Visit 路徑 DP 下界（`ModelOptions.route_dp_bound`，預設開啟）

- 限制：唯一最晚 task L（例如 Java 展開的 LAST）滿足 `end_L ≥ atSec + DP(Visit)`。
- DP 的放寬：拿掉容量、時窗與 maxLag，以 bitmask DP 求 Σ 時長 + Σ 相鄰有向移動的最小值；task 數超過 12 時跳過。
- 這只是一條冗餘限制，不改路徑、容量或目標的建模。`ModelOptions.baseline()` 可完全回退。
- 正確性：
  - DP 值與窮舉所有合法順序、candidate 組合的結果完全相同（測試）。
  - 14 個可證明案例（8 個小情境＋6 個負面情境）的狀態與最優值和初版相同。

| 情境 | 設定 | 初版 objective／bound／gap | DP 下界 objective／bound／gap |
|---|---|---|---|
| 5 人 seed 2 | 1 worker det 5 | 6900 ／ 4500 ／ 0.348（FEASIBLE） | **6900 ／ 6900 ／ 0（OPTIMAL）** |
| 20 人 seed 1 | 1 worker det 20 | 19500 ／ 10380 ／ 0.468 | 18840 ／ **15000** ／ **0.204** |
| 20 人 seed 1 | 8 workers wall 60 | 16560 ／ 12120 ／ 0.268 | 17040 ／ **15900** ／ **0.067** |
| 50 人 seed 1 | 8 workers wall 120 | 141180 ／ 36660 ／ 0.740 | 142560 ／ **72060** ／ **0.495** |

- bound 大幅提升（20 人 +45%／+31%、50 人 +97%）。objective 在同一時間預算下與初版相近（−3.4%～+2.9%），屬搜尋差異。
- 所有可行結果經獨立 checker，違規數 0。

## 4. 執行次數與時間

- 診斷求解共 22 次，solver 時間合計約 578 秒：
  - slack 12 次，約 96 秒；
  - 容量 1 次，37 秒；
  - workers 4 次，120 秒；
  - hint 2 次，103 秒；
  - dp 2 次，102 秒；
  - dp50 1 次，120 秒。
- pytest：第一階段 37 項 25 秒、第二階段 28 項 19 秒、完整 652 項 190 秒。
- 沒有重跑 27 次 benchmark。

## 5. 尚存限制

- 50 人 gap 仍約 0.49：上界側（找好解）在 120 秒內幾乎沒有進步，bound 提升後差距主要落在 objective。
- 單一 worker 的 objective 依然差。numWorkers 由 Java 透過契約決定，Python 不擅自改。
- DP 下界只在有唯一最晚 task 的 Visit 生效；每 Visit task 數超過 12 時不加。
- 每個設定只跑一次；8 workers 不可重現。若要比較 objective 的小幅差異，需要多個 solver seed。

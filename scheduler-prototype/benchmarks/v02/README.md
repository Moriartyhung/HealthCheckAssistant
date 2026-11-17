# v0.2 CP-SAT 合成 benchmark 紀錄（SYNTHETIC）

日期 2026-11-16 · Windows 11 AMD64 · 8 邏輯核心 · Python 3.14.0 · OR-Tools 9.15.6755。
資料全部由 `tests/v02/synth_v02.py` 產生（dataClass=SYNTHETIC、approvalStatus=SYNTHETIC_TEST_ONLY），
不含任何真實病人、站點或院內資料。每筆結果都是真正 `CpSolver.solve` 的輸出，並經獨立 checker 重驗。

## 重現方式

```powershell
.\.venv\Scripts\python.exe scripts\v02_benchmark.py --out out\v02_benchmark                       # 主表（約 65 分鐘）
.\.venv\Scripts\python.exe scripts\v02_benchmark.py --sizes 5 --seeds 1 2 3 --out out\v02_quick     # 快速版（約 1 分鐘）
```

主表設定：`numWorkers=1`、`randomSeed=1`、`maxDeterministicTime` 5／20／40（5／20／50 人）、`wallTimeSec` 30／120／300。
每個情境依序執行 `gcd`、`gcd`（重跑檢查可重現性）、`none`（原始秒級）。

## 情境

| 人數 | selected task | candidate | HARD 限制 | 未選 task（UNDECIDED／EXCLUDED） | 平凡 makespan 下界 |
|---|---|---|---|---|---|
| 5 | 40–42 | 46–49 | 72–75 | 8–13 | 2940–3540 |
| 20 | 162–164 | 188–191 | 286–293 | 36–47 | 4380–5100 |
| 50 | 414–422 | 475–501 | 734–754 | 83–96 | 8340–8820 |

12 種合成檢查（不是 28 類全套），每人平均約 8 項；9 個位置、14 個 station、有向不對稱移動；
ECG-A 前 1 小時容量 2 之後 1、腹超-A 有 600 秒空窗、抽血 600 秒後開放；FIRST／LAST 展開為 PRECEDENCE、
抽血 → 腹超、報到 → 尿液 maxLag 5400。目標 = MAKESPAN + Σ END_BY（每人一條，權重 1）。

## 主表結果（gcd#1；gcd#2 與之完全相同）

| 人數 | seed | 狀態 | objective | bestBound | gap | makespan | solver 秒 | 確定性時間 |
|---|---|---|---|---|---|---|---|---|
| 5 | 1 | OPTIMAL | 6660 | 6660 | 0 | 4200 | 8.4 | 2.98 |
| 5 | 2 | FEASIBLE | 6900 | 4500 | 0.348 | 4800 | 16.0 | 5.00 |
| 5 | 3 | FEASIBLE | 7140 | 5280 | 0.261 | 4680 | 12.4 | 5.02 |
| 20 | 1 | FEASIBLE | 19500 | 10380 | 0.468 | 7080 | 111.4 | 20.0 |
| 20 | 2 | FEASIBLE | 24300 | 9180 | 0.622 | 7140 | 101.7 | 20.0 |
| 20 | 3 | FEASIBLE | 24900 | 10260 | 0.588 | 7260 | 116.6 | 20.0 |
| 50 | 1 | FEASIBLE | 287100 | 11820 | 0.959 | 21120 | 300.0（wall 上限） | 15.8 |
| 50 | 2 | FEASIBLE | 168000 | 12960 | 0.923 | 13920 | 300.0（wall 上限） | 16.8 |
| 50 | 3 | FEASIBLE | 166320 | 11880 | 0.929 | 17160 | 300.0（wall 上限） | 17.1 |

- 沒有 INFEASIBLE／UNKNOWN；FEASIBLE 一律 `terminationReason=UNSPECIFIED`，**沒有任何一筆因時間限制被稱為 OPTIMAL**。
- 所有可行結果（含 none 模式）獨立 checker 違規數 0；`check_result` 與 `solve.py` 內建 checker 結論一致。
- 驗證＋建模＋擷取＋checker 的額外時間：5 人約 0.1 秒、20 人約 0.3 秒、50 人約 1 秒（建模 0.25–0.30 秒）；
  時間幾乎全部在 `CpSolver.solve`。

## 穩定性

- 9 個情境的 `gcd#1` 與 `gcd#2`：objective、bestBound、assignments 雜湊完全相同（包含 50 人撞到 wall 上限的情況）。
- 但以 wall 上限停止的結果**不保證**可重現：20 人 seed 3 none 模式在 120 秒 wall 上限停止，兩次分別得到 33988 與 34793。
  需要可重現時應以 `maxDeterministicTime` 為主要停止條件，並給足 wall 上限。

## GCD 無損縮放

模型變數數完全相同（GCD 只縮小值域，不改結構）；所有時間量都是 60 的倍數，GCD 單位 = 60 秒。

| 人數 | gcd 較佳 | 相同 | none 較佳 | 說明 |
|---|---|---|---|---|
| 5 | 1（seed 3：7140 vs 7260） | 2 | 0 | seed 1 gcd 證明最優（2.98 確定性時間），none 5.0 仍未證明（bound 4383） |
| 20 | 3（19500／24300／24900 vs 34689／34726／33988–34793） | 0 | 0 | none 的 bound 約只有 gcd 的 0.46–0.60 |
| 50 | 2 | 0 | 1（seed 1：287100 vs 223080） | 兩者都撞 wall 上限，差異屬搜尋路徑差異 |

結論：GCD 縮放在相同確定性預算下 bound 明顯較強、20 人規模 objective 低 27–44%；50 人規模受單執行緒限制，差異不穩定。
`tests/v02/test_v02_synthetic_bench.py` 已驗證最優時兩者 objective 一致，並驗證任一時間量不是 60 的倍數時 GCD 退化為 1。

## 發現的問題與處理

1. **CP-SAT 回報值帶 slack（已修正）**：20 人 none 模式有 2 次 `CHECK_FAILED`。診斷顯示 CP-SAT 回報 34727，
   依指派重算為 34726（另一例 35300 vs 34793）。原因是 presolve 可把只出現在目標的 `AddMaxEquality`
   放鬆為 `≥`，FEASIBLE 時回報值高於指派的真實目標；指派本身有效。
   修正：FEASIBLE 且回報值 > 重算值時，以精確重算值為 objectiveValue，記錄 `SOLVER_OBJECTIVE_SLACK`；
   回報值 < 重算值或 OPTIMAL 時不相等，仍為 `CHECK_FAILED`。修正後重跑兩例皆 FEASIBLE、checker 通過（`v02_rerun_none.json`）。
2. **品質瓶頸是單執行緒（尚未改模型）**：同一 50 人情境，`numWorkers=8` 120 秒的 objective 141180、bound 36660，
   單執行緒 300 秒則是 287100／11820；20 人 8 執行緒 60 秒 16560（gap 0.27），單執行緒 110 秒 19500（gap 0.47）。
   單執行緒沒有 LNS 與並行下界搜尋，是目前品質差的主因（`v02_profile_w8.json`）。
3. **確定性時間對 wall 時間比例偏低**：5 人約 0.3–0.45、20 人約 0.18、50 人約 0.06（300 秒只累積 16–17 單位），
   代表單一搜尋 worker 在此模型上推進很慢；建議下一步先以多執行緒＋固定 seed 的「近似可重現」設定量測，
   再考慮模型層面的改善（例如以貪婪排程作為 solution hint、加強每位受檢者的下界），但本輪未改動模型。
4. **50 人目標值主要來自 END_BY**：makespan 13920–21120 秒，ΣEND_BY 15–27 萬秒；END_BY 目標值只以服務時長加 600 秒
   估算，未含移動與排隊，因此必然大量遲到。這是合成目標設定的特性，不是違規。
5. 測試設計修正：`overload_ok` 第一版忽略首站移動 540 秒而判斷錯誤，已改為以移動後可容納量建構。

## 檔案

- `v02_benchmark.json`／`v02_benchmark_table.md`：主表 27 次求解完整紀錄
- `v02_diag_20_2_none.json`：slack 問題的診斷（修正前）
- `v02_rerun_none.json`：修正後重跑
- `v02_profile_w8.json`：8 執行緒瓶頸對照

註：本目錄 JSON 由修正前的腳本產生，`instance.model.variables` 是 CP-SAT proto 變數數，
`instance.model.constraints` 被 `bm.stats` 的 HARD 限制數覆蓋（不是 proto 限制數）；
現行腳本改為 `protoVariables`／`protoConstraints` 以避免混淆。

## 後續：模型瓶頸分析（`model_options.md`）

目標函數檢查、模型結構分析與 `ModelOptions` 實驗（5 人 × 3、20 人 × 4 變體；結論：預設維持初版模型）。
資料：`model_options_stage1_n5.json`、`model_options_stage2_n20.json`。

## 後續：最佳化證據與路徑 DP 下界（`optimization_evidence.md`）

SOLVER_OBJECTIVE_SLACK 逐解證據、容量／worker／hint 瓶頸實驗，以及預設開啟的每 Visit 路徑 DP 下界
（20 人 gap 0.468 → 0.204（1 worker）、0.268 → 0.067（8 workers）；50 人 bound 36660 → 72060）。

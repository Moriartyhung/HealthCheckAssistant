# 03A CP-SAT 目標值異常

原始 100 人、5 秒案例在 OR-Tools 9.15.6755 回報 6133 ticks。回傳向量按原模型目標係數為 6131 ticks，指派也重算為 91,965 秒，與原回報 91,995 差兩個 15 秒 ticks。原型用預設 runner 可重現。Python 拒絕並清空指派，Java 回 `PYTHON_CHECK_FAILED`。檢查使用同一份 `CpSolverResponse`，每個目標輔助變數與指派重算相符，因此差異已存在於 solver response。

OR-Tools 的 [issue #5453](https://github.com/google/or-tools/issues/5453) 記錄同一缺陷，報告涵蓋 9.14.6206、9.15.6755 和當時的原生主線。v9.15 的 presolve 把只供目標使用的 `lin_max` 改為優先不等式，並在 postsolve 恢復 exact max。搜尋分數可能在恢復之前已計算，而原始解向量在恢復之後輸出。三變數對照確認本機也符合此機制。 [v9.15 PresolveLinMax 原始碼](https://github.com/google/or-tools/blob/v9.15/ortools/sat/cp_model_presolve.cc) · [上游草案 #5452](https://github.com/google/or-tools/pull/5452)

以鎖定 Python 從儲存庫根目錄執行 `& $py -B backend/src/test/benchmark/objective_reproduction.py --full`。本機 9.15.6755 結果如下，實際搜尋進度會隨牆鐘預算及負載改變。

| 案例 | Workers | Presolve | Callback | 狀態 | 回報／向量 ticks |
| --- | ---: | --- | --- | --- | --- |
| 三變數，固定搜尋首解停止 | 1 | 開 | 有 | FEASIBLE | 10／0，callback 也不符 |
| 同三變數 | 1 | 關 | 有 | FEASIBLE | 0／0 |
| 100 人，5 秒 | 1 | 開 | 無 | FEASIBLE | 6385／6385 |
| 100 人，5 秒 | 1 | 開 | 有 | FEASIBLE | 6529／6529 |
| 100 人，5 秒 | 2 | 開 | 無 | FEASIBLE | 4874／4756 |
| 100 人，5 秒 | 1 | 關 | 無 | FEASIBLE | 7389／7389 |

時間限制和 worker 改變停止點。縮小案例以首解停止避開牆鐘競態；全案對照顯示 callback 及雙 worker 都不是發生的必要條件。關閉 presolve 的結果只代表本次對照，可能有求解品質成本。保留原始 pin 和拒絕機制。安全替代方案是另開合成試驗使用關閉 presolve 的受控設定，仍經兩端完整驗算，或待相容版本修正後另案驗證。正式放行不依據任一實驗設定。

新增 Java 真 CP-SAT 回歸，以只改動回報分數的故障注入確認 `CHECK_FAILED`、無指派、`NOT_PUBLISHED` 與 Java 拒絕。此測試與上述原生重現各自提供守衛與上游行為證據。

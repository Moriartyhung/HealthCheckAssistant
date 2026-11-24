# Java v0.2 Python stdio Adapter

用 `PythonSubprocessSolverAdapter.script(executable, cwd, script, limits)` 或 `module(executable, cwd, moduleName, limits)` 建立實例，再注入 `OfflineSolverFlow`。設定由可信本機呼叫端提供。腳本相對路徑以 cwd 為基準，模組名稱使用 Python dotted name，Windows 使用 Python .exe。Java 直接啟動參數陣列，工作目錄及腳本路徑可含空格。Limits 分別設定 stdin、stdout、stderr 的最大 bytes，Duration 為單次程序預算。

| CLI 介面 | 約定 |
|---|---|
| stdin | 一份原始 UTF-8 v0.2 input JSON，寫完即關閉串流 |
| stdout | 一份原始 UTF-8 v0.2 result JSON |
| stderr | 非機密診斷，與 stdout 分開讀取，限量後丟棄，不進日誌 |
| exit 0 | CLI 應已產生可解析回覆，Java 仍會解析、重查證據與獨立驗算 |
| exit 非 0 | SOLVER_NONZERO_EXIT，丟棄 stdout。直接呼叫 Adapter 可由 ProcessFailure 取得數字 exit code |

stdin、stdout、stderr 同時以獨立 worker 處理。等待使用單一 monotonic deadline。逾時、執行緒中斷或超限觸發程序清理，使用 ProcessHandle 持續收集可見後代並強制終止已掌握的程序，清理等待最多一秒。OfflineSolverFlow 自己的逾時也會中斷 Adapter worker，程序清理可能在流程回傳後完成。這是針對受控 CLI 的程序管理。Java ProcessHandle 輪詢無法保證追蹤刻意脫離程序樹或在輪詢間重新掛接的後代，正式運行若需要這項保證，仍須使用 OS 級程序容器。

找不到指定執行檔回 SOLVER_UNAVAILABLE。啟動被拒或失敗、非零退出、pipe 失敗及 byte 超限各自使用 SOLVER_FAILED 細碼。空 stdout、非法 UTF-8／JSON、版本或結果不符交由 OfflineSolverFlow 與既有驗證器分類。失敗不生成 INFEASIBLE。Python 只取得輸入 bytes 和執行設定，證據由 Java 持有。

在 backend 目錄以 Java 17 和本機 Python 執行：

```powershell
$py = (Get-Command python).Source
mvn -o "-Dscheduler.test.python=$py" "-Dtest=PythonSubprocessSolverAdapterTest" test
```

只有顯式指定 Python 執行檔才啟用這組測試。合成腳本使用標準函式庫，F01 直接回放共用手工結果。待 Python v0.2 CLI 完成後，以相同 stdin/stdout 協定核對真實回傳的契約欄位、終止理由及診斷，再決定部署時的程序隔離和資源限制。

# Java v0.2 第一次 Windows CP-SAT 聯調

Java 基底為 385d780977b87e3afd9b5d4200538bcb9cfed63f。透過 git fetch 確認 origin/feature/v2-ortools-prototype 為 daed618c771807c2d51896226f9ced43f5cca4b9，以 git archive 匯出 scheduler-prototype 至獨立私有目錄。匯出原型含 model.py、objective.py、checker.py、solve.py 和 cli.py。118 個匯出檔案與原 commit 逐 byte 一致，原型來源檔設為唯讀。

Windows x64 CPython 3.14.0 GIL 版使用 Python.org 的 embeddable runtime。執行器、匯入路徑及 requirements-lock.txt 的 wheels 皆位於私有目錄。以 Python 3.14 實際檢查套件依賴條件及 CP-SAT 匯入。Google OR-Tools 版本為 9.15.6755。合成子程序回歸另用原有 Python 3.11.3，因嵌入版的 ._pth 隔離載入規則排除暫存 cwd 中的測試模組。

## F01 與拒絕結果

Windows 上直接執行原型 `python -m hc_sched.v02.cli`。stdout 為一份可解析的結果，stderr 為兩行 JSONL，包含模型診斷與 RESULT_WRITTEN。F01 實際求解狀態 OPTIMAL、終止理由 PROVEN_OPTIMAL，objective 270、bestBound 270、relativeGap 0.000000000000。當次 wallTimeSec 為 0.0048671，deterministicTime 為 0.000012481999999999997。個別執行的 wall time 可不同。

Java 聯調以原 fixture 建立合成 Projection 和非 wire 快照證據，由 Exporter 產出 canonical bytes，經 PythonSubprocessSolverAdapter 送給原型 v0.2 CLI。Python Checker 回 PASSED。Java 原有 Schema、版本綁定及獨立驗算回 ACCEPTED，publishStatus 為 NOT_PUBLISHED。測試比對交付給 Adapter 的 input bytes 及 Adapter 回傳的 stdout bytes，確保 Java 驗收前後內容一致。

| 情境 | 測試來源及判定 |
|---|---|
| INFEASIBLE | 真 CP-SAT 證明兩項 105 秒的任務無法共同在 150 秒內完成。Java 回 RESULT_NOT_ACCEPTED。 |
| UNKNOWN | 先執行真 CP-SAT，再由 Java 測試專用暫存 probe 注入 UNKNOWN。Python 回 UNSPECIFIED，Java 回 RESULT_NOT_ACCEPTED。 |
| CHECK_FAILED | 暫存 probe 改動真實解後觸發 Python Checker。Python 移除 assignments 並回 FAILED，Java 回 PYTHON_CHECK_FAILED。 |
| CLI 非零退出 | 原型 CLI 接收 malformed input，Adapter 回 SOLVER_NONZERO_EXIT。 |
| stderr 分流 | 直接 CLI 分開捕捉 stdout 與 JSONL 診斷。Java 成功解析並驗收原始 stdout。 |
| Hash／revision／runId | 從真實 CLI 結果逐項注入不一致，Java 拒絕，保留原始被拒絕 bytes。 |
| 預算超限 | 對真實 CLI 呼叫使用 1ms 傳輸預算，Java 回 SOLVER_TIMEOUT。 |
| 不完整輸出 | 對真實回傳刪除 assignments 或截斷 JSON，Java 分別回 MISSING_FACT 或 INVALID_RESULT_JSON。 |
| HARD 違反 | 真實解的封套維持原樣，將第二任務移早一秒並保留 PASSED 宣告，Java 獨立回 HARD_PRECEDENCE。 |

首輪發現 Java 將無解及 UNKNOWN 的 pythonCheck=NOT_RUN 分類為 checker 失敗。已修正為 RESULT_NOT_ACCEPTED，實際 FAILED 仍回 PYTHON_CHECK_FAILED。gap 依數值核對，保留 Python 的十進位字串。共用 Schema 的 failure、issues、violations 仍使用現有 stage1 表示，細節保留在 stderr。若未來要將更多診斷放進 wire result，需共同定義欄位與相容策略。

## 重跑

在 backend 目錄使用 Java 17 及 Maven 3.9.11。以下兩個路徑指向已備妥的專用 Python 與原型匯出：

```powershell
mvn -o "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$prototype" "-Dtest=RealPythonCpsatIntegrationTest" test
```

原型的 `tests/v02/test_v02_cpsat.py` 由同一專用 Python 離線執行。Java 完整相關回歸可另外設定 `scheduler.test.python` 指向一般 Python 執行器以啟用既有合成 stdio 測試。

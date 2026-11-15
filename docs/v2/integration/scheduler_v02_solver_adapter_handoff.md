# Java v0.2 離線 Solver Adapter 交接

## Bytes 邊界

`SolverAdapter.solve(byte[] inputJson, Duration budget)` 接收 `OfflineSnapshotExporter` 產生的原始 UTF-8 v0.2 input bytes。Python adapter 將這些 bytes 送入求解器，並回傳該 run 的原始 UTF-8 v0.2 result bytes。結果欄位遵循文件 28，包含 envelope、run 與 revision 回填。傳輸層超時另由 Java API 表達，沿用現有 input/result schema。預算由呼叫端另外提供，保留 input 內已綁定的 solver limits。

`OfflineSolverFlow` 將 snapshot canonical bytes 的防禦性複本交給 adapter，保留原輸入做綁定驗證。回傳 bytes 同樣複製保留，連非法 JSON 都可由 outcome 的 `resultJson()` 取得供合成測試比對。只有 Java 的 `OfflineSchedulerContractFlow` 與 `SchedulerIndependentResultValidator` 通過後才回 ACCEPTED，且結果仍維持 FEASIBLE 或 OPTIMAL 的原有 solver 狀態及 NOT_PUBLISHED。成功與失敗都停在記憶體中的技術判定。

## 責任與錯誤

Java 維護 snapshot、事實與來源、identity、hash、revision 及核定證據。回傳後 Java 重查來源效期與撤銷，再獨立驗算結果，驗收成功前再次核對來源紀錄。Python 只負責求解與按契約回傳結果，`checker=PASSED` 是供驗收參考的欄位。測試 Stub 位於 test source，直接重播 F01 手工結果，保留 `SYN-ILLUSTRATION-NOT-EXECUTED`。

| 狀況 | Java Outcome |
|---|---|
| adapter 回傳非空 bytes | 進入 Java 驗收，`resultReturned()` 為 true |
| adapter 不可用 | SOLVER_UNAVAILABLE |
| adapter 回報 TimeoutException 或等待超過預算 | SOLVER_TIMEOUT |
| IOException、執行或排程執行緒失敗 | SOLVER_FAILED，細分 code |
| null、零長度或只有 JSON 空白 | EMPTY_RESPONSE |
| 結果有非法 JSON／Unicode | INVALID_RESULT_JSON |
| 不支援的結果版本或 Hash profile | UNSUPPORTED_RESULT_CONTRACT |
| run、Hash、欄位、狀態或獨立驗算遭拒 | RESULT_REJECTED，保留 Java verdict |
| 匯出遭拒、證據缺漏、撤銷、過期或變更 | SNAPSHOT_REJECTED |

呼叫方提供可非同步提交工作的 ExecutorService，並管理它的生命週期。請使用會明確拒絕超額提交的執行緒池，避免在呼叫端同步執行提交的工作。逾時時 Java 中斷等待並要求取消工作，未來真實 adapter 須負責協作中止、清理程序／連線及處理晚到回應。執行失敗、逾時、空回應皆保留為介接結果，不生成 solver JSON 或 INFEASIBLE 結果。

## 接入前待確認

- Python v0.2 實際回傳的 envelope、run/assignment 參照、Hash 與 revision echo、terminationReason、diagnostics 和 solverLimits echo。
- Java 目前支持的 FEASIBLE／OPTIMAL、不可預先接受／發布狀態，以及 OPTIONAL_EXCLUDED 和多 Task END_BY 的既有暫定映射。雙方應先用共用 fixture 核對。
- 程序或其他 transport 的選擇、逾時與取消、輸出大小上限、stderr 及異常退出分類，以及無解／未知等結果的契約相容性。Java 的獨立驗收仍是接受前的必要階段。

在 backend 目錄使用 Java 17 執行 `mvn -o "-Dtest=OfflineSolverFlowTest" test`，可重跑手工結果及故障注入案例。

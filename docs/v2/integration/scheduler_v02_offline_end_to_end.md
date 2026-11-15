# Java v0.2 離線端對端測試

在 Maven backend 目錄使用 Java 17 和已快取的依賴執行：

```powershell
mvn -o "-Dtest=OfflineSchedulingEndToEndTest" test
```

測試入口為 `OfflineSchedulingEndToEndTest`。每案由 F01 合成資料建立獨立 projection，交給 `OfflineSnapshotExporter` 產生 v0.2 canonical bytes。測試端的 `ResultProvider` 回傳事先準備的手工結果。F01 的 engineVersion 保留 `SYN-ILLUSTRATION-NOT-EXECUTED`，Maven 結果行以 `SYNTHETIC_HAND_AUTHORED` 開頭。Harness 在取得結果後重查合成來源，再透過 `OfflineSchedulerContractFlow` 呼叫嚴格 parser、版本綁定與 `SchedulerIndependentResultValidator`。

| 合成案例 | 預期判定 | 階段與錯誤碼 |
|---|---|---|
| F01 手工可行解 | ACCEPTED | JAVA_VERIFICATION |
| 同 Visit 任務重疊 | REJECTED | JAVA_VERIFICATION / VISIT_OVERLAP |
| 不同 Visit 共用站點容量超載 | REJECTED | JAVA_VERIFICATION / STATION_CAPACITY_EXCEEDED |
| 有向相鄰移動不足 | REJECTED | JAVA_VERIFICATION / ADJACENT_TRAVEL_INSUFFICIENT |
| HARD 最小間隔違反 | REJECTED | JAVA_VERIFICATION / HARD_PRECEDENCE |
| Snapshot 和 stateRev 更新後回傳舊結果 | REJECTED | RESULT / RESULT_BINDING_MISMATCH |
| 送出前證據恰好過期 | REJECTED | EXPORT / SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY |
| 取得結果後查到證據已過期 | REJECTED | SNAPSHOT_EVIDENCE / SNAPSHOT_EVIDENCE_OUTSIDE_VALIDITY |
| 取得結果後查到來源撤銷 | REJECTED | SNAPSHOT_EVIDENCE / SNAPSHOT_EVIDENCE_REVOKED |

測試核對原始 projection、送給 provider 的輸入 bytes 和結果 bytes。通過案例保留 FEASIBLE 與 NOT_PUBLISHED。證據與撤銷的模擬由測試 harness 管理。

未來 Python adapter 的介面邊界是單次接收匯出的 UTF-8 v0.2 input JSON bytes，再回傳同一 run 的 v0.2 result JSON bytes。回傳結果依契約 echo envelope、run 和 revision 綁定欄位。Java 保管來源證據，在接收結果時重查可信來源，並執行獨立驗收。正式介接還需決定傳輸、逾時、資源限制與錯誤映射，再對真實 Python v0.2 輸出跑相同的 Java 驗收。正式來源 exporter、Oracle 寫入、發布和動態重排各自需要後續實作。

# Phase 02F4C Java 非空庫與 Oracle 快照驗收

Oracle 19c 四階段合成匯入與 SQL 驗收已由使用者完成。此文件適用於保留在 `HEALTH_CHECK_TEST` 的 `SYNTH-02F4C-R1` 批次。Java 測試分為非空庫唯讀驗收和需要另行核准 Owner 寫入的並行觀察。兩個入口預設停用，正式 Repository 授權維持拒絕。

## Java 非空庫唯讀驗收

在 Oracle 所在的電腦開啟 PowerShell，從 backend 執行。輸入 `HC_SCHED_TEST_RO` 密碼時使用遮蔽提示。

~~~powershell
Set-Location 'D:\HealthCheckAssistant_Git_Integration\backend'
$env:SPRING_PROFILES_ACTIVE = 'scheduler-oracle-test'
$env:SCHEDULER_ORACLE_SCHEMA = 'HEALTH_CHECK_TEST'
$env:SCHEDULER_ORACLE_URL = 'jdbc:oracle:thin:@//localhost:1521/orcl'
$env:SCHEDULER_ORACLE_USERNAME = 'HC_SCHED_TEST_RO'
$schedulerSecret = Read-Host 'HC_SCHED_TEST_RO 密碼' -AsSecureString
try {
    $env:SCHEDULER_ORACLE_PASSWORD = [System.Net.NetworkCredential]::new('', $schedulerSecret).Password
    .\mvnw.cmd -o '-Dtest=OracleSchedulingPopulatedIT' '-Dscheduler.oracle.populated=true' test
} finally {
    Remove-Item Env:SCHEDULER_ORACLE_PASSWORD -ErrorAction SilentlyContinue
    $schedulerSecret.Dispose()
}
~~~

成功時顯示 MAIN_AB、MAIN_ABC、GAP_A 各 12 組 Java projection 與輸入記錄驗證 PASS，最後確認現行正式授權、場次缺件、版本不符和讀取期間授權變更均被拒絕。Maven 預期 1 項執行，失敗、錯誤與跳過皆為 0。所有 projection 的欄位、實際 Java 型別、空值、六位小數與時區按已驗收的 [expected.json](expected.json) 檢查。固定合成 scope 驗證 ID 關聯和 SUBJECT_REF 去識別化。測試把可用欄位投影到現有 `SchedulingInput.Session`、`Visit`、`Task`、`CapacityWindow`。完整輸入仍需要正式需求證據、選站與規則展開，MAIN 的 Repository 結果仍為 `DATA_INCOMPLETE`。

## 並行交易準備

以下為待人工核准的寫入清單。先讓非空庫唯讀驗收通過，將表列變更、回復及時間窗口交由人工核准。核准後只允許 `HEALTH_CHECK_TEST` 在隔離測試時段執行。

| 測試表與固定鍵 | 欄位 | 原值 | 暫時測試值 |
| --- | --- | --- | --- |
| HC_SESSION，SESSION_ID 904400501 | ROW_VERSION | 7 | 8 |
| 同上 | STATE_REV | 9 | 10 |
| HC_CAL_REV，SESSION_ID 904400501、CAL_REV 2 | ROW_VERSION | 2 | 3 |
| 同上 | CONTENT_HASH | `3384E2FEFC13A0CEBAC0557F5B0DA6D2E45AD4E57D06BDBFFFB82107F1BDD6B5` | `80B75C21BD4DD763A676E2DC007010DB2ADC1834A705D1AAC55B08205E2821F9` |
| HC_CP_WINDOW，CP_WINDOW_ID 904400802 | CAPACITY | 2 | 3 |

暫時日曆摘要依 fixture 的日曆內容算法計算，只將指定窗的容量帶入 3。場次仍指向日曆 2。其餘欄位保持基準值。已驗收的預期 SHA-256 檔用於檢查原始及回復後狀態。 [Owner 修改與回復腳本](06_snapshot_owner.sql)

1. 以 Owner 在新 SQL Developer 工作表執行原版 [03_verify_owner.sql](03_verify_owner.sql)，確認 28 張表的原筆數與摘要均通過。準備兩份版本庫外的 `06_snapshot_owner.sql` 副本，把 `HC_SYNTHETIC_SNAPSHOT_ACTION` 分別設為 `APPLY_SYNTH-02F4C-R1` 與 `RESTORE_SYNTH-02F4C-R1`。另開專用工作表，以既有 `HEALTH_CHECK_TEST`、Default 角色登入，關閉 auto-commit，先停在待執行狀態。
2. 使用前節 PowerShell 的連線設定與遮蔽輸入，把 Maven 那一行換為

   ~~~powershell
   .\mvnw.cmd -o '-Dtest=OracleSchedulingSnapshotIT' '-Dscheduler.oracle.snapshot=observe' test
   ~~~

   Java Reader A 在同一個 Oracle 唯讀交易讀完場次標頭後暫停。只有看到 `READY: Reader header read. Apply the approved owner change within 180 seconds.` 才能執行下一步。若看不到 READY 或 Java 已結束，停止寫入。
3. 在獨立的 Owner 連線用 **F5** 執行 APPLY 副本，預期 `PASS: APPLY_SYNTH-02F4C-R1 committed (3 synthetic rows)`。腳本在同一交易核對基準值、來源及固定鍵，三筆都成功才提交。有錯即回滾；有 ORA、PLS、SP2 或斷線時停止，依下節確認資料狀態。
4. Java 以短暫的新 Reader 連線觀察 B 的提交，保留原交易 A，直到觀察到完整的新值才放行。A 應仍得到全部 12 組舊 projection（包含舊版次和容量 2）。新 Repository 交易應看到版次 8／10／3 和容量 3，其他事實仍符合基準，舊 expected version 重讀應得到 `STALE_SNAPSHOT / SOURCE_VERSION_CHANGED`。這一步只驗證並行可見性，下一步回復與 Oracle 全庫驗收完成後才算整體通過。 [Oracle 19c 唯讀交易](https://docs.oracle.com/en/database/oracle/oracle-database/19/sqlrf/SET-TRANSACTION.html)

### 回復及狀態不明時的處理

- APPLY 若已提交，等 Java 結束或退出後，立即以新 Owner 工作表執行 RESTORE 副本。成功時顯示 `PASS: RESTORE_SYNTH-02F4C-R1 committed (3 synthetic rows)`。回復只接受完整的暫時測試值，遇到異動、非預期筆數或鎖衝突會拒絕並回滾。
- 若 Java 逾時、連線中斷或不確定是否提交，先在新的 Owner 連線跑 03。若 03 通過，資料已在原始基準。若 03 不通過且已知寫入可能提交，取得人工確認後執行 RESTORE 副本。若 RESTORE 拒絕，保存第一個錯誤及現況，停止並交由人工查明完整狀態。
- 回復後，以新的 Owner 連線重新執行 03，確認 **28 張表筆數與 SHA-256**；再以 Reader 跑 [04_verify_reader.sql](04_verify_reader.sql) 核對 36 組查詢與正式隔離。保留合成批次與驗收輸出供人工審核。

## 2026-11-18 實機驗收結果

- 17:43:00（UTC+8）非空庫驗收通過三種 scope 共 36 組 Java projection 與既有輸入記錄，正式授權及缺件等拒絕行為符合預期。
- 第一次 APPLY 提前於 READY，屬操作偏差，已 RESTORE 並重新確認全庫基線；第二次在 READY 後才提交三筆。17:55:06（UTC+8）的 Surefire 確認舊交易保留 12 組基線查詢、新交易看到一致提交，舊版次被拒絕。兩項 Java 實機報告各 1 項通過，失敗、錯誤與跳過皆為 0。
- 最後 RESTORE 提交，Owner 28 表筆數與 SHA-256 恢復，Reader 的 36 組 SQL 及正式探測拒絕再次通過。保留 62 筆合成資料。 [實機結案](../../../phase-02f/24_phase02f4c_oracle_closeout.md)

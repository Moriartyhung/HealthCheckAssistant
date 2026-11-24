# Phase 02F4C Oracle 合成排程驗收與結案

驗收日期為 2026-11-18（UTC+8）。分支為 `feature/v2-phase02f4c-demand-import`，實機測試程式基準為 `92cd64a`。本次結案以 Oracle 19c 的 `HEALTH_CHECK_TEST`、合成批次 `SYNTH-02F4C-R1` 為範圍。

## 交付與完成條件

| 項目 | 結果與證據 |
| --- | --- |
| 版本化來源 | 已交付離線需求匯入、來源摘要與版次檢查、合成來源組裝和缺件拒絕。合成批次可從固定 fixture 重現。 [需求測試](23_patient_demand_import_test_results.md) · [合成資料與預期結果](../phase-02b/health-check-test/synthetic-scheduling/README.md) |
| JDBC 與空庫 | 已通過獨立 Reader DataSource 登入、14 張表的查詢與欄位驗證、唯讀交易、正式零列探測拒絕，以及空庫的 SESSION_MISSING。 |
| SQL 匯入及初驗 | Owner 預檢確認 28 張空表。62 筆已匯入 22 張表。Owner 核對全部 28 張表的筆數與 SHA-256。Reader 三種 scope 各通過 12 組 SQL，合計 36 組。 |
| Java 非空庫 | 17:43:00 本機 Surefire 報告驗證 MAIN_AB、MAIN_ABC、GAP_A 各 12 組 Java projection 及既有輸入記錄，涵蓋 JDBC 型別、時間、版本、ID 與別名。報告記錄正式授權拒絕，以及缺件、舊版次與 scope 改變均被拒絕。 |
| Oracle 並行快照 | 17:55:06 本機 Surefire 報告驗證 Writer 提交後，原 Reader 交易仍取得全部 12 組基線查詢結果，新 Reader 交易看到同一筆提交的完整新值，使用舊版次重讀被拒絕。 |
| 回復及終驗 | 使用者回報第二次 RESTORE 已提交三筆原值。Owner 的 03 全部 28 表筆數與 SHA-256 再次通過。Reader 的 04 三種 scope 共 36 組 SQL 再次通過，正式探測仍遭拒。62 筆合成資料保留在測試 Schema。 |

Oracle Owner／Reader 腳本結果採使用者提供的 SQL Developer 輸出。兩項 Java 實機結果以本機 Surefire 報告核對，各為 1 項通過、0 失敗、0 錯誤、0 跳過。本次結案整理和離線回歸期間未連線 Oracle。 [資料庫開發日誌](../../database/DATABASE_DEV_LOG.md) · [Java 實機驗收](../phase-02b/health-check-test/synthetic-scheduling/java-acceptance.md)

## 實機操作偏差及復驗

1. **第一次嘗試提前 APPLY。** Owner 在 Reader READY 之前提交變更，未建立本次驗收要求的先讀後寫順序，因此這次操作不計入有效並行測試。使用者以 RESTORE 回復三筆資料，再執行 Owner 基線驗收，確認 28 張表恢復原筆數與 SHA-256。
2. **第二次按順序執行。** Reader 先確認原始標頭並輸出 READY，Owner 再由另一連線提交三筆測試改動。原交易完整保留基線，新交易看到場次 ROW_VERSION／STATE_REV 8／10、日曆 ROW_VERSION 3 及暫時摘要、容量 3。舊版次重讀取得 STALE_SNAPSHOT / SOURCE_VERSION_CHANGED。
3. **回復第二次變更。** Owner 以 RESTORE 恢復場次 7／9、日曆 ROW_VERSION 2 和原摘要、容量 2。最終 Owner 驗收確認全 28 表回到原始筆數與 SHA-256。Reader 三種 scope 的 36 組 SQL 和正式隔離檢查再次通過。

## 結案離線資格確認

- Maven 排程與需求回歸選取 413 項，386 項通過、0 失敗、0 錯誤、27 項依既有 Python 測試選項跳過。排除 Oracle IT 以保留實機報告。Maven BUILD SUCCESS。
- Node 重新核對 fixture 與已產生 SQL、28 表摘要、12 組查詢 × 3 個 scope、匯入回滾及清除回滾的 SQLite 模擬。結案時保留既有 expected.json、Oracle 匯入／驗收腳本、正式授權程式及依賴版本。
- Git 核對結案範圍、空白差異、已追蹤的核准設定與暫存內容。證據檔保留在本機忽略目錄，版本庫只保存驗收摘要。

## 技術完成與限制

已確認 Oracle `SET TRANSACTION READ ONLY` 可在同一 Reader 交易提供多表快照。正式資料表隔離透過測試帳號的 grants 與零列探測驗證。Java 以已驗收的摘要驗證欄位與型別，固定合成 alias 遮蔽病人識別碼，跨 scope、舊版次與缺件均依既有契約拒絕。三筆暫時變更以條件更新及整筆交易回復，並以全庫摘要確認還原。

V2.0 已完成既有場次唯讀／readiness、Visit／Task 唯讀、合成可信 scope、登記規劃及離線需求匯入等切片。Phase 02F4C 完成至合成資料的 Oracle 讀取與快照驗收。正式 principal／scope／alias、需求與選做核定證據、規則展開、觀測、營運資料及跨來源撤銷協議仍待接通；正式 Repository 維持 ACCESS_DENIED。正式求解、持久化、寫入與發布仍待獨立審核。 [整體進度](../../../PROJECT_STATUS.md) · [正式來源缺件盤點](../integration/scheduler_v02_formal_source_gap_audit.md)

依既有 Roadmap，下一階段先取得 DBA 對正式部署與資料可用性唯讀盤點的授權，並確認正式身分、需求、選做、營運來源及其版本與撤銷責任。再審查正式 scope／證據與完整唯讀快照的來源邊界。完成這些前置條件後，才評估受控正式求解試行。本分支止於 Phase 02F4C 結案人工審核。 [正式資料整合 Roadmap](../integration/scheduler_v02_formal_integration_roadmap.md)

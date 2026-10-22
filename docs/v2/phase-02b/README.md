# V2.0 Phase 02B — Oracle Migration SQL 草案

整理日期：2026-10-18（Asia/Taipei）。狀態：**僅草案，未連線、未執行任何SQL，等待人工審核**。

## 檔案與閱讀順序

| 檔案 | 用途 |
| --- | --- |
| [01-migration-plan.md](01-migration-plan.md) | 範圍、版本、順序、重跑防護、後續隔離驗證門檻 |
| [02-object-manifest.md](02-object-manifest.md) | 來源到SQL的欄位／鍵／CHECK／索引／sequence清單 |
| [03-failure-and-recovery.md](03-failure-and-recovery.md) | Oracle映射差異、備份、DDL隱含提交、局部失敗與回復 |
| [04-static-validation.md](04-static-validation.md) | 本機檔案核對證據、未驗證事項、隔離測試案例 |
| [05-final-sql-review.md](05-final-sql-review.md) | 12份SQL最終審查、修正前後差異／hash、獨立測試環境門檻 |
| [00_driver_DRAFT.sql](00_driver_DRAFT.sql) | 預設拒絕執行的範本；不是可直接部署的批准版本 |
| [00_execution_guard.sql](00_execution_guard.sql) | owner／database／container／人工隔離旗標檢查，不修改資料 |
| [10_precheck_readonly.sql](10_precheck_readonly.sql) | 唯讀前置metadata、六表筆數與型別／鍵、防重跑檢查 |
| [V2000_001_tables.sql](V2000_001_tables.sql) | 22張空表與兩個UTC衍生虛擬欄位 |
| [V2000_002_keys.sql](V2000_002_keys.sql) | 22 PK與37 UNIQUE |
| [V2000_003_checks.sql](V2000_003_checks.sql) | 193具名單列CHECK；228 NOT NULL已在建表檔 |
| [V2000_004_foreign_keys.sql](V2000_004_foreign_keys.sql) | 46 FK，最後關閉SESSION→CAL_REV循環 |
| [V2000_005_indexes.sql](V2000_005_indexes.sql) | 8條件唯一索引、35個未被普通鍵前導欄位覆蓋的FK索引 |
| [V2000_006_sequences.sql](V2000_006_sequences.sql) | 20個獨立ID sequence；不呼叫NEXTVAL |
| [20_validate_schema_readonly.sql](20_validate_schema_readonly.sql) | 初始空V2的完整欄位／約束／索引／sequence驗證草案 |
| [30_reconcile_v1_readonly.sql](30_reconcile_v1_readonly.sql) | 同一停寫窗口前後六表COUNT、逐列鍵／內容雜湊及metadata對帳 |
| [40_guard_diagnostics_readonly.sql](40_guard_diagnostics_readonly.sql) | 部分跨表／跨列G01～G08缺失偵測；不是即時守衛實作 |

沒有seed、搬移DML、trigger、grant、drop/truncate、應用變更或V2.1建表。也沒有為版本歷史新增第23張表。22張新增＋V1六張＝28張；本次不建立V2.1三張表或ACTIVE_PLAN_RUN_ID。

## 人工證據與限制

使用者由SQL Developer回報：owner HEALTH_CHECK；PATIENT=3、CHECK_STATION=5、EXAM_ITEM=5、EXAM_PREREQUISITE=4、PATIENT_EXAM=12、CHECK_CONFIRMATION=9；P=6、R=6、C=17。未提供擷取時間／SCN、全部欄位與約束文字。本輪沒有重查正式庫，不將人工數量確認擴大宣稱為完整Schema／交易實測。

C類包含NOT NULL，不能解讀為17條業務CHECK。17與本機DDL的14個顯式NOT NULL＋3個業務CHECK相符，但實際分類仍須看metadata。前置檢查不相符就停止，不能自動改基準迎合當下資料；測試副本writer須停止，以免測量漂移。

## 執行預設與技術映射

全部SQL都未執行。driver的批准旗標為NOT_AUTHORIZED、資料庫與container為UNSET，預設在任何DDL前失敗。未來只有人工核可的隔離副本可使用簽核launch副本設定明確目標。名稱相同不等於隔離環境，旗標也不是權限系統；DBA仍需核實連線／網路／PDB。必須使用全新、無未提交DML的session與SQL*Plus／SQLcl Script模式（相對@@路徑），不得以GUI「執行單一選取statement」繞過guard。

本草案按Oracle 19c語法處理。兩個時間UNIQUE改為OPENS_AT_UTC虛擬TIMESTAMP欄；沒有業務資料變動，但屬須人工核可的Oracle物理映射。CHECK明確處理NULL分支，跨表不可變／發布順序／真正站點授權／並行鎖序仍是後續服務與G01～G08的責任，不以DDL包宣稱現場可用。

可以準備隔離驗證與人工審查；**本輪未獲准實際執行隔離測試或正式Migration**。先核可SQL映射差異、完整環境metadata、權限與備份，再另行授權隔離編譯／正負例／中斷回復驗證。完成草案後停止。

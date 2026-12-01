# V2.1 Stage 06D-2｜結案判定（Option 1，待人工核准）

> **SYNTHETIC_TEST_ONLY。** 結果只證明 `HEALTH_CHECK_TEST` 合成場次 904400501 的測試環境，一律 `SYNTHETIC / NOT_PUBLISHED`。不代表正式醫療來源、正式政策或老師／業務責任人已核定。06B 不受影響，維持 BLOCKED。

狀態：`ACCEPTANCE_RUN_PASS / ONE_MANDATORY_GAP / AWAITING_DECISION`（2026-12-01 16:00，Asia/Taipei）。**06D-2 維持 BLOCKED**，是否解除由使用者決定。

## 1. 本輪執行紀錄

| 項目 | 結果 |
| --- | --- |
| 授權 | 2026-12-01 15:40：核准 `TRAVEL-SYN-501-R2`，授權補做三項真實讀取拒絕情境與結案 |
| 程式版本 | 程式 `cd6ba54`、盤點文件 `d7297df`；IT 與 `Synthetic501World` 的 SHA-256 都和審查版本一致 |
| 第一次執行 | 執行腳本有錯：IT 的啟用參數名稱被字串替換改掉，導致 IT 全部跳過，判定為 FAIL；沒有讀取任何 Oracle 資料。只修正參數名稱後重跑；第一次的輸出另存 `attempt1-property-typo-all-skipped`（不進版本庫） |
| 受影響的離線測試 | 309 項：失敗 0、錯誤 0、跳過 11（其中 10 項是預設跳過的本 IT）；包含 `Stage05fDynamicBenchmarkTest` 的 12 個動態情境。完整 Java 回歸 1,499 項已在 `ce854e0` 通過；`cd6ba54` 只改 assembler 與測試 |
| 靜態檢查 | IT 與 world 的寫入語句都是 0 |
| Reader 唯讀 IT | **10／10 通過**（Maven exit 0）；輸出檔案中沒有出現密碼 |
| 執行前後 | SYSDBA catalog 摘要前後相同，兩份檔案逐位元組相同。摘要涵蓋資料摘要、物件、欄位、限制、索引、序號（含 LAST_NUMBER）、物件與系統權限。Reader 看得到的 904400501 指紋（19 列）、16 個資料表與檢視的筆數清冊、V1 快照、R7 備份檔也都相同 |

## 2. 真實 JDBC 與合成來源的區分

| 類別 | 內容 |
| --- | --- |
| **真實 JDBC**（Reader，產品讀取路徑，`SET TRANSACTION READ ONLY`） | 904400501 的 Session、Visit、Task、Visit Event、Offering、容量、時窗、動線、規則、Execution、Event；一次組裝的 14 個 SELECT 在同一個唯讀交易、同一條連線內完成；依授權範圍只回傳對應病人的資料（P01 範圍：Visit 1／Task 2；場次清冊：Visit 3／Task 5） |
| **Oracle 版本綁定的合成 token** | session 8、ruleset 3、calendar 2：token 必須等於真實列版，否則拒絕 |
| **合成承諾** | executions：合成授權方對真實 Execution／Event 列的 digest 承諾，加上 `EST-SYN-501-R1` 與 `TERM-SYN-501-R1` |
| **合成來源**（registry） | baseline、demands、observations、locks、travel（`TRAVEL-SYN-501-R2`）、policy、scope |

## 3. 本輪結果

- **P01＋P02 只用已核定來源：**
  - 完整 Stage 05 草稿 PASS。
  - 送解結果 **`CANDIDATE_READY / OPTIMAL / PASSED / NOT_PUBLISHED`**（PROVEN_OPTIMAL）。
  - 702 保留 ACTUAL [1200,1800)；703 → Offering 311 [1320,1620)。
  - 三種 hash：snapshotHash `c77073dd…`、inputHash `fd540519…`、baselineResultHash `45ce2e53…`，revisionHash `9a79bfbc…`，都由測試獨立重算比對。
- **只含 P01：** `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。
- **只有 `TRAVEL-SYN-501-R1`（回歸對照）：** `DATA_INCOMPLETE`（缺同地點動線），符合預期。

| 拒絕情境（真實讀取上重現） | 觸發方式 | 結果 |
| --- | --- | --- |
| 跨範圍存取 | 合成 scope 比伺服器授權範圍寬；scope token 屬於其他 scopeRef；以 501 證據讀另一個場次 | `ACCESS_DENIED`（在讀 Oracle 之前） |
| 讀取期間 scope 撤回 | 讀取中撤銷 scope token；讀取中把 scope 縮小為只有 P01；讀取中收回伺服器端授權（沒有修改資料庫權限） | `SOURCE_EVIDENCE_REVOKED`／`FORMAL_SCOPE_CHANGED`／`FORMAL_SCOPE_CHANGED` |
| 鎖衝突 | 測試用內容 `LOCK-SYN-501-TEST-BASELINE-MISMATCH` | `FIXED_ASSIGNMENT_CONFLICT`，沒有容量衝突 |
| 容量衝突 | 測試用內容 `BASELINE-…-TEST-CAPACITY`＋`LOCK-…-TEST-CAPACITY`，讓 703 落在 CP2，與真實的 702 ACTUAL 重疊 | `FIXED_ASSIGNMENT_CONFLICT`，`CapacityConflict(904400212, 1320, 1740)` |
| 前一輪已重現 | FORMAL、缺少來源、換版、撤銷、ABA、估計過期、觀測 R1 過期、Oracle 列版不符、704 缺終止證據、SKIPPED 冒充 COMPLETED、缺前置條件政策 | 全部符合預期 |

## 4. 對照原始解除條件（`v2_1_stage06d5a_wiring_gap_review.md`「Stage 06D-2 解除 BLOCKED 的必要條件」）

| # | 條件原文要點 | 判定 |
| --- | --- | --- |
| 1 | 書面測試授權與 DBA 核可；釘住 `HEALTH_CHECK_TEST`、`scheduler-oracle-test`、`HC_SCHED_TEST_RO`、合成批次與 scope；核對 14 表的最小有效權限；保存隔離證據 | **滿足**：2026-12-01 15:14、15:40 授權；Reader 只有 16 項 READ 與 CREATE SESSION；Schema／場次層級隔離沿用 5D-2 結案的限制 |
| 2 | 真正 JDBC 取得完整測試場次；清冊與投影對帳；保留交易證據、精確 ID、時區秒數、半開窗；Oracle 資料不得被 fixture 補齊 | **滿足**：16 個資料表與檢視的清冊、單一唯讀交易證據、Oracle 事實沒有被替換（只有 Oracle 缺乏的來源由合成 registry 提供，並分類標示） |
| 3 | **具八類核定合成來源與 11 項有效版本的完整 proof**，驗證共同讀視圖、覆蓋及撤銷；缺件、正式模式、跨範圍、過期、撤權、來源換版在實際路徑重現；另存容量／鎖衝突 | **部分滿足**：拒絕情境全部重現；共同讀視圖（兩輪讀取）、撤銷世代、ABA 都已證明。**尚未滿足：** 06C-1 第 4 步與 06D-5A 要求的「每一來源的 dependency」與覆蓋證明。現行既有完整 manifest 驗證器（`OfflineEvidenceSnapshotValidator.validate`，含 `REQUIRED_DEPENDENCY` 的 10 條依賴邊：baseline→session、session→scope、ruleset→session、calendar→session、demands→ruleset、executions→demands、observations→scope、locks→baseline、travel→ruleset、policy→ruleset，以及每一項的 Coverage）**沒有在 Option 1 路徑上執行**。Option 1 只對 scope、demands、executions 產生 proof（已驗證 executions→demands、demands→ruleset），其餘 8 項以 token、內容 digest、Oracle 版本綁定與兩輪讀取保護，沒有宣告與驗證依賴邊和覆蓋 |
| 4 | 實際事實送入 Stage 05 契約；三種 hash；Java 獨立驗算；`SYNTHETIC / NOT_PUBLISHED`；重跑 12 個動態情境與相關回歸；保存命令與通過數；提交人工審核 | **滿足**（§3；12 個情境 PASS；人工審核待使用者） |

### 同一 Oracle SCN

原始契約**沒有**強制要求同一 SCN：
- 06C-1 第 2 步：Oracle 內資料在一個唯讀交易完成；「支援 SCN 時**可**保留核准的視圖標記」。
- 06C-1 第 3 步明文允許雙讀：先完成所有來源的第一輪版本讀取，再擷取資料，最後完整重讀。共同區間＝第一輪最後一次版本讀取，到第二輪第一次版本重查。
- 正式整合 Roadmap 的「評估 Oracle 同一讀取視圖或同一 SCN」屬於正式寫入／發布前的條件，不是 06D-2 的條件。

Option 1 符合雙讀定義，不宣稱同一 SCN；這一點不構成差距。

## 5. 結案建議

**目前尚未全部通過，不提出解除建議。** 唯一剩下的強制差距是條件 3 的「11 項完整 proof（依賴邊與覆蓋）」。

補齊方式（範圍窄，不需要寫入 Oracle）：
1. 由 registry 的 11 個 token 產生 11 項 `SourceEvidence`，每一項都宣告規定的依賴邊（依賴版本＝目標 token revision）與 Coverage。
2. 連同 prepared request 的 snapshotHash／inputHash，送進既有的 `OfflineEvidenceSnapshotValidator`（`validate`／`integrate`）。
3. 在離線測試與既有唯讀 IT 中各新增一項，並加上依賴錯配、覆蓋未確認兩種拒絕情境。

此項完成並通過後，建議以下列限制解除 06D-2：
- Option 1。
- 合成來源兩輪版本核對。
- Oracle 事實位於單一唯讀交易。
- 不宣稱所有來源位於同一 SCN。
- Schema／Session 層級隔離。
- 不代表正式醫療來源已核定。

另一種處理方式是由使用者判定「token 綁定已足以代替依賴邊與覆蓋 proof」，並記為人工決定的限制。這屬於調整驗收標準，只能由使用者決定，本文件不預設採用。

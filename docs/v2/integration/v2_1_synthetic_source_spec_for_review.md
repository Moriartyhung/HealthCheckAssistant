# V2.1 合成測試來源規格（待人工核定）｜D01、Stage 05 Supplement、Stage 06 baseline、5D-2 估計

> **SYNTHETIC_TEST_ONLY。** 本文件所有參數只用於 `HEALTH_CHECK_TEST` 合成場次 904400501 的離線與開發環境測試，結果一律 `SYNTHETIC / NOT_PUBLISHED`。**不是正式醫療政策、不是正式排程規則、不是正式資料來源**，不得用於真實受檢者或正式環境，也不能代替老師或業務責任人的核定。

狀態：**`APPROVED_SYNTHETIC_TEST_ONLY`**（2026-12-01 13:23 由使用者核定 C1–C6，只作為 SYNTHETIC_TEST_ONLY 規格，不提升為正式醫療政策或正式資料來源；§7「需老師／業務」各項仍未核定）。原狀態：`PROPOSED / REQUIRES_APPROVAL`（2026-12-01，Asia/Taipei）。只整理與提案，沒有修改程式、沒有連線 Oracle。06D-2、06B、5D-2 維持 BLOCKED。

標記說明：
- **【開發者核定】**：只影響合成測試，可由專題開發者核定；核定後記錄版本與核定人。
- **【需老師／業務】**：涉及真實流程或醫療規則；本文件只用保守的合成值，正式語意須由老師或業務責任人確認。
- 「既有」＝已在版本庫的合成資料或文件中；「提案」＝本文件新提出的值。

## 0. 合成場次的既有事實（02F4C，`SYNTH-02F4C-R1`）

| 項目 | 內容 |
| --- | --- |
| 場次 | 904400501 `SYN-02F4C-MAIN`，2035-01-15 08:00–10:00（Asia/Taipei），Ruleset 904400101，active 日曆 rev 2（PUBLISHED） |
| 時間基準（epoch） | 08:00；所有秒數相對 08:00（既有，5D 文件） |
| Visit | 601（P01，CHECKED_IN，08:05 報到、08:06 位置 L1）；602（P02，CHECKED_IN，08:08 報到、08:09 位置 L2）；603（P03，CANCELLED） |
| Task | 701 P01 BASE（COMPLETED 08:16）；702 P01 FOLLOW（PENDING，08:17–09:45）；703 P02 BASE（PENDING，08:17–09:45）；704 P02 AUX（選做，SKIPPED）；705 P03 FOLLOW（CANCELLED） |
| Offering（日曆 rev 2） | 311 BASE@CP1 300 秒（ALLOW 08:00–10:00）；312 BASE@CP2 420 秒（ALLOW，08:30–09:00 BLOCK）；313 FOLLOW@CP2 600 秒（ALLOW 08:15–09:45）；314 AUX@CP1 240 秒 |
| 容量（日曆 rev 2） | CP1：2；CP2：1 |
| 規則 | BASE END → FOLLOW START，最小 lag 60 秒，HARD（`SYN-BASE-BEFORE-FOLLOW`） |
| 動線 | L1→L2 30–60 秒、L2→L1 40–70 秒（`SYN-WALK`）；另有一筆 HINT |
| 5D-2 寫入後（尚未執行） | Execution 904450101（701，08:11–08:16，COMPLETED）、904450102（702，08:20 開始，IN_PROGRESS）；Event 3 筆 |

## 1. D01 合成版本

| 項目 | 提案值 | 分類 |
| --- | --- | --- |
| 動態契約 | `hc-scheduler-dynamic/0.1`（既有，05A／05B 已離線實作） | 【開發者核定】合成範圍 |
| 事實投影 | `hc-scheduler-dynamic-facts/0.1`，hash profile `JCS-SHA256`（既有） | 【開發者核定】 |
| 適用範圍 | 單一場次、只接受合成資料、`SYNTHETIC_TEST_ONLY`；正式入口一律 `ACCESS_DENIED` | 【開發者核定】 |
| Visit 狀態 | 動態求解接受 `PLANNED` 與 `CHECKED_IN`；`CHECKED_IN` 必須有可信的報到與執行證據；初排 Java 驗算仍只接受 `PLANNED`（不變） | 合成範圍【開發者核定】；真實流程是否允許重排已報到者【需老師／業務】 |
| QUEUED | 不支援，回 `POLICY_UNRESOLVED / QUEUED_POLICY_UNRESOLVED` | 【開發者核定】（保守） |
| 未核定的 HARD 例外 | 直接阻擋 | 【開發者核定】（保守） |
| 已執行時段 | 重排時保留已完成與進行中的 attempt，不可移動 | 【開發者核定】 |
| 版本識別 | `D01-SYN-R1` | 提案 |

## 2. Stage 05 Supplement 合成來源

`OracleStage05DraftProjection` 規定下列內容不得推定，必須由明確注入的 Supplement 提供（06D-6C）。提案版本 `SUPP-SYN-501-R1`，所有 source 列標 `SYNTHETIC`，並在 revision vector 有對應版次。

| 欄位 | 提案值 | 分類 |
| --- | --- | --- |
| envelope 底稿 | run `SYN-501-RUN-1`、strategy 沿用 05B 預設、policies／locks／sources 指向本規格各版本 | 【開發者核定】 |
| 逐 occurrence 規則展開 | 每個 Visit 的 BASE occurrence 1 → FOLLOW occurrence 1，END→START，lag 60 秒，HARD；P01：701→702；P02 沒有 FOLLOW Task，不產生邊 | 展開方式【開發者核定】；真實先後規則【需老師／業務】 |
| 可出發時間 | ＝最新有效的觀測時間（沿用 06D-1 合成決策） | 合成【開發者核定】；真實放行規則【需老師／業務】 |
| 位置觀測選擇 | 取效期內最新 `LOCATION_OBSERVED`；過期即缺件 | 合成【開發者核定】 |
| 動線取值 | 取 `MAX_SEC`（保守）；HINT 不作為有向邊 | 合成【開發者核定】；正式取值【需老師／業務】 |
| `visitDueSec` | 601、602 都是 7200（場次結束 10:00） | 合成【開發者核定】 |
| 需求與選做 | 601：301 `SELECTED`、302 `SELECTED`；602：301 `SELECTED`、303 `NOT_SELECTED`（對應 704 SKIPPED）；603 整個 Visit 取消，不列入 | 合成【開發者核定】；正式選做來源【需老師／業務】 |
| 進食（T11） | 不使用；`FASTING_REPORTED=UNKNOWN` 不影響求解 | 【需老師／業務】（D05 未核定） |

## 3. Stage 06 baseline 合成來源

904400501 目前在 `HC_PLAN_VERSION` **沒有** Plan。提案以 Supplement 注入合成 baseline，**不**為 501 寫入 Plan（寫入 Plan 需另行授權）。

| 項目 | 提案值 | 分類 |
| --- | --- | --- |
| baseline 識別 | run `SYN-501-BASE-1`、revision `BASELINE-SYN-501-R1`、內容 hash（JCS-SHA256，由實作產生） | 【開發者核定】 |
| 701（P01 BASE） | Offering 311，[660,960)（＝實際 08:11–08:16） | 【開發者核定】 |
| 702（P01 FOLLOW） | Offering 313，[1200,1800)（08:20–08:30；滿足 lag 60 與 08:15 開放） | 【開發者核定】 |
| 703（P02 BASE） | Offering 311，[1080,1380)（08:18–08:23；L2→L1 最多 70 秒，CP1 容量 2） | 【開發者核定】 |
| 人工鎖 | **明確的空集合**，版本 `LOCK-SYN-501-R1`，有效 08:00–10:00；不得從「查無資料」推定為空 | 合成【開發者核定】；正式鎖權責【需老師／業務】 |
| 核定角色 | 合成調度角色 `SYN-DISPATCH`（只限測試） | 【開發者核定】 |

## 4. 5D-2 進行中 Task 的預計結束與觀測效期

沿用 5D 文件已寫的值（既有），本文件只補上版本與分類。

| 項目 | 值 |
| --- | --- |
| 綁定 | Execution 904450102（Task 702，attempt 1）、Offering 313 |
| 合成時鐘 | 2035-01-15 08:22（明確注入） |
| 觀測時間 | 08:22 |
| 預計結束 | 08:30 |
| 估計效期 | 至 08:24（半開區間，08:24 起失效）；Execution proof 效期不得晚於估計效期 |
| 預期結果 | 一筆 `ACTUAL`，[1200,1800)（相對 08:00） |
| 來源與版本 | 來源 `SYN-SITE-ESTIMATE`、方法 `SYNTHETIC_FIXED`、版本 `EST-SYN-501-R1` |
| 分類 | 合成值【開發者核定】；正式由誰提供、可否更正、過期後的現場處理【需老師／業務】（D03） |

其他觀測效期（提案）：報到與位置觀測自發生起 15 分鐘有效；過期即 `DATA_INCOMPLETE`。【開發者核定】

## 5. 八類來源與 11 項版本的對應

| 八類來源 | 合成來源（本規格） | 對應版本分項 | 合成版本識別 |
| --- | --- | --- | --- |
| 1. 受檢者與場次授權 | 合成 grant：測試 Reader、場次 501、Visit 601／602 | `scope`、`session` | `SCOPE-SYN-501-R1`；`session`＝`HC_SESSION` ROW_VERSION／STATE_REV（Oracle） |
| 2. 個人需求與選做 | §2 需求與選做 | `demands` | `DEMAND-SYN-501-R1` |
| 3. 報到、位置、現場觀測 | 02F4C `HC_VISIT_EVENT`＋§4 觀測效期 | `observations` | `OBS-SYN-501-R1` |
| 4. 檢查執行與固定占用 | 5D-2 的 Execution／Event＋§4 估計 | `executions` | `EXEC-SYN-501-R1`（綁 Execution 列版與事件水位）＋`EST-SYN-501-R1` |
| 5. 站點容量與營運時窗 | 日曆 rev 2（Oracle） | `calendar` | `HC_SESSION.ACTIVE_CAL_REV`＝2、`HC_CAL_REV` 內容 hash |
| 6. 動線與先後規則 | Ruleset 904400101（Oracle）＋§2 規則展開與動線取值 | `ruleset`、`travel` | Ruleset ROW_VERSION／SOURCE_HASH；`TRAVEL-SYN-501-R1` |
| 7. 正式政策（本處為合成政策包） | §1、§2 的 QUEUED、HARD 例外、出發、動線、T11 不使用 | `policy` | `POLICY-SYN-501-R1` |
| 8. 基準排程與人工鎖 | §3 | `baseline`、`locks` | `BASELINE-SYN-501-R1`、`LOCK-SYN-501-R1` |

11 項全部有對應：`baseline`、`session`、`ruleset`、`calendar`、`demands`、`executions`、`observations`、`locks`、`travel`、`policy`、`scope`。每個合成版本須是不可重用的 token，綁定 `authorityId + sourceRef + scopeRef + revision + contentDigest + revocationGeneration`（06C-1 提案），不得以全庫最大 `ROW_VERSION` 代替。

## 6. 06D-2 完整快照驗收仍缺的條件

即使本規格核定、5D-2 R2 完成，06D-2 仍缺：

1. **書面測試授權**：目標環境、`scheduler-oracle-test`、Reader `HC_SCHED_TEST_RO`、合成批次與 scope；Schema 級隔離的接受（路徑 2）。
2. **合成來源的實作**：§1–§5 目前只是規格；需要一個可信的合成來源服務或證據版次表（06D-3 建議），能發行不可重用的版本 token、內容 digest、效期與撤銷世代。**這需要新的開發，另行授權。**
3. **真實 JDBC 完整快照**：以 Reader 在同一唯讀交易讀取 501 的全部事實（含 5D-2 寫入的 Execution／Event），與清冊對帳。
4. **共同讀視圖**：證明 Oracle 讀取與外部合成來源的版本在同一時間有效（兩輪版本讀取、撤銷世代一致）。
5. **實機重現拒絕情況**：缺件、正式模式拒絕、跨範圍、過期（例如 08:24 後估計失效）、撤權、來源換版、容量／鎖衝突。
6. **Stage 05 送解與驗算**：三種 hash 綁定，Java 獨立驗算通過，結果 `SYNTHETIC / NOT_PUBLISHED`；重跑 12 個動態情境與相關回歸。
7. **人工審核**：結果只證明測試環境；06B 不因此解除。

## 7. 待核定清單

【開發者核定】（你可以決定，請逐項勾選並記錄版本）：

- [ ] D01 合成範圍（§1）與 `D01-SYN-R1`
- [ ] Supplement 合成內容（§2）與 `SUPP-SYN-501-R1`
- [ ] 合成 baseline 三個時段與空鎖集（§3）
- [ ] 5D-2 估計值與觀測效期（§4）
- [ ] 版本命名與 token 規則（§5）

【需老師／業務】（本規格只用保守合成值，正式語意待確認）：

- [ ] 已報到受檢者在真實流程中是否可重排、可移動的範圍
- [ ] 檢查先後規則與 lag 的真實值
- [ ] 選做的決策來源與更正方式
- [ ] 預計結束與觀測效期的提供者、更正、過期處理
- [ ] 人工鎖與基準排程的權責
- [ ] 動線時間的取值方式
- [ ] 進食／空腹是否為 HARD（D05）
- [ ] 取消、略過、排隊撤回的語意（D02）

## 8. 2026-12-01 15:14 核定的新版合成來源（只限 SYNTHETIC_TEST_ONLY）

使用者核准三項合成測試政策。全部以**新版本**發行，原版本保留不覆寫。不適用 FORMAL，也不代表老師或正式業務責任人已核定。

| 新版本 | 內容 | 與舊版的關係 |
| --- | --- | --- |
| `OBS-SYN-501-R2` | 位置觀測自發生起 1800 秒有效（半開區間）；P01 08:06 的觀測可用到 08:35:59 | `OBS-SYN-501-R1`（900 秒）保留，仍會拒絕 08:22 的擷取 |
| `EST-SYN-501-R1` | **不變**：估計至 08:24 失效 | 觀測效期與 Execution 估計效期是兩個獨立的概念 |
| `POLICY-SYN-501-R2` | ① 已完成 Task 以已驗證的 Execution 實際起訖作為「歷史時間範圍」（`VERIFIED_EXECUTION_HISTORY`）；② SKIPPED 且沒有 attempt 的 Task，以已驗證的終止時點作為零長度範圍（`VERIFIED_TERMINATION_POINT`）；③ 重排前置條件 `CHECKED_IN_ARRIVED_VALID_OBSERVATION`：SELECTED 的 PENDING Task，只有在 Visit 為 CHECKED_IN、有 ARRIVED 事件、位置觀測仍在效期內時才可重排 | `POLICY-SYN-501-R1` 保留（只有 P01、沒有 ②、③） |
| `TERM-SYN-501-R1`（隨 `EXEC-SYN-501-R2`） | Task 704：state `SKIPPED`、occurredAt 08:08（P02 報到）、reason `SYN-AUX-NOT-SELECTED`、來源 `SYN-SITE-TERMINATION` | 不修改 Oracle；SKIPPED 不等於 COMPLETED（state 不符即拒絕） |
| `SCOPE-SYN-501-R2`、`DEMAND-SYN-501-R2`、`EXEC-SYN-501-R2` | 範圍加入 P02（別名 `synthetic-subject-2`）；需求：703 `SELECTED`、704 `NOT_SELECTED`；Execution 承諾涵蓋 4 個 Task | R1 版本（只有 P01）保留 |

歷史範圍與終止時點只是為了滿足 Stage 05 契約「每個 Task 都要有整數時間窗」的格式要求，**不是原始允許檢查時間窗**。Snapshot 的 `derivedWindows` 會逐 Task 標明來源。已完成、進行中、略過的 Task 都不會產生 candidate；未完成 Task 的時間窗要求沒有放寬。

**同地點動線（2026-12-01 15:40 核定）：** 02F4C 的 `HC_TRAVEL_TIME` 沒有同地點（L1→L1、L2→L2）的列，但 Stage 05 路徑模型需要。核定版本為 `TRAVEL-SYN-501-R2`：L1→L1 0 秒、L2→L2 0 秒，加上 C2 取最大值；只限 SYNTHETIC_TEST_ONLY，不適用 FORMAL，不修改 Oracle 的動線資料，也不覆蓋 Oracle 既有的邊。原本的提案識別 `TRAVEL-SYN-501-R2-PROPOSED` 停用；`TRAVEL-SYN-501-R1`（沒有同地點邊）保留作為回歸情境。

**拒絕測試用的內容（不是核定值）：** specRef 含 `TEST-` 的內容，例如 `LOCK-SYN-501-TEST-BASELINE-MISMATCH`、`LOCK-SYN-501-TEST-CAPACITY`、`BASELINE-SYN-501-TEST-CAPACITY`，只用來證明既有契約會拒絕它們。核定的人工鎖仍是 `LOCK-SYN-501-R1` 空集合。

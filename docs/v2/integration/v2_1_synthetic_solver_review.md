# V2.1 合成 Solver 第一批人工審核

基準為 `db8b9a3`。本分支以既有 v0.2 Solver 和 Java 離線驗收入口驗證專題案例。 `SYNTH-02F4C-R1` 與 Java／Python 共用 fixture 維持原始 Git 內容。 [Phase 02F4C 結案](../phase-02f/24_phase02f4c_oracle_closeout.md)

## 原型盤點

| 項目 | 核對結果 |
| --- | --- |
| 歷史來源 | 本機遠端追蹤 ref `origin/feature/v2-ortools-prototype` 指向 `daed618c771807c2d51896226f9ced43f5cca4b9`。`fdcf6a2` 為 v0.1 原型，`099c9ca`、`4d644bd`、`19bf0a9` 加入並校對 v0.2 契約層，`daed618` 交付 v0.2 CP-SAT、checker 和 CLI。主程式位於 `scheduler-prototype/src/hc_sched/v02/`。 |
| 環境與依賴 | 本次採用既有 Windows x64 CPython 3.14.0、OR-Tools 9.15.6755、pytest 8.4.2、Java 17、Maven 3.9.11。依賴鎖在歷史原型的 `scheduler-prototype/requirements-lock.txt`，含 OR-Tools 及 NumPy、pandas、protobuf、absl-py、immutabledict 等執行相依套件和測試依賴。 |
| v0.2 契約 | `hc-scheduler/0.2-proposal`、`JCS-SHA256-V1`、整秒、重複檢查 occurrence、`SYNTHETIC`、`INITIAL_PENDING_ONLY`。共用 fixture 與 Schema 的樹內容逐檔一致。 |
| Hard Constraints | SELECTED 任務恰選一個候選；同 Visit 不重疊；初始觀測位置到首站及任務相鄰的有向移動；釋放、到場及到期限制；站點容量與有效時窗；`PRECEDENCE` 上下限與錨點；Java 已展開的 FIRST／LAST。 |
| Soft Constraints 與 Objective | `END_BY` 按逾時秒數累加。最小化 `MAKESPAN` 和 `END_BY:<id>` 的加權和，`MAKESPAN` 取最大結束秒數。Python checker 和 Java 各自驗算指派、目標分量與加權值。 |
| 明確限制 | 本版限 PLANNED Visit 的初始 PENDING 任務。空腹、未展開 FIRST／LAST、其他 HARD 規則、同一任務跨多個 END_BY、執行中重排與鎖定均超出支援。跨場共用資源、等待、總流程耗時、公平性與多目標分層排序尚無 v0.2 模型。 |
| Java 交接 | Java 驗證合成來源與選做證據，Exporter 以 canonical UTF-8 bytes 經 bounded stdio 子程序送入 CLI。Python stdout 專供 result JSON，stderr 供 JSONL 診斷。Java 核對契約、run、版本、雜湊及有效證據，再由獨立驗算器重算指派與目標。結果為 `NOT_PUBLISHED`。 |

共用 F01 的已知答案是 `OPTIMAL`、objective 和 best bound 皆為 `270`，gap 為 0。歷史 5 人與 20 人 cohort 也已存在，兩者沿用原型驗收。 [首次跨語言聯調](scheduler_v02_first_cpsat_integration.md) · [v0.2 交接](30_scheduler_v02_implementation_handoff.md)

## 專題合成案例與已知答案

`SYN-V21-INITIAL-DEMO-R1` 從共用 F01 派生，另用 snapshot、run 及來源識別碼保存。兩位受檢者均為合成 alias。需求批次、選做證據、到場觀測、容量、時窗、秒數、前置關係、權重及版本皆是合成測試參數。wire 中的 OPEN、APPROVED 與 PUBLISHED 是 fixture 的契約狀態，來源核定標記為 `SYNTHETIC_TEST_ONLY`。

- Visit 3 於第 0 秒在位置 10 到場。任務 40 必做，任務 41 依固定的合成證據 `SYN-DEMO-SELECT-41-R1` 選做，任務 42 保留未決 omission。Visit 4 於第 15 秒在位置 11 到場，任務 43 必做。Java 與 Python 的測試核實介面各自持有固定的任務與證據配對。
- 所有已選任務各有兩個候選站。站 6／位置 10 開放 `[0, 210)`，站 7／位置 11 開放 `[60, 360)`。兩站容量均為 1，每項服務 105 秒、消耗容量 1。
- 有向移動 10 → 11 為 45 秒，11 → 10 為 75 秒，同位置為 0。任務 41 須在任務 40 結束後至少 15 秒開始。
- 目標是 `MAKESPAN + 2 × max(0, END(41) − 180)`。任務 41 若在站 6 完成，同站連做至少需 225 秒，跨站返回又超出站 6 時窗。任務 41 若在站 7 完成，從站 6 最早前往要到第 150 秒開始、第 255 秒結束。兩項都在站 7 時最早第 285 秒結束。
- 取得下界的指派為 40 在站 6 的 0–105 秒，43 在站 6 的 105–210 秒，41 在站 7 的 150–255 秒。任務 43 先滿足到場與反方向移動下限第 90 秒，再等站 6 釋出。最優值為 `255 + 2 × 75 = 405`。

## 驗收方式

| 情境 | 測試及預期 |
| --- | --- |
| 已知最優、多站擇一、方向、前置、容量及時窗 | 真 CP-SAT 重現 F01 與專題案例的已知 objective／bound。Java 驗算全部指派、omission 及 `NOT_PUBLISHED`。 |
| 無解 | 既有真 CP-SAT 案例中，105 秒的兩任務各自能在 150 秒內排入，合併無解。Python 證明 `INFEASIBLE`，Java 回 `RESULT_NOT_ACCEPTED`。 |
| Java 獨立驗算 | 保留 Python `PASSED` 後改動真實結果，分別觸發 `ASSIGNMENT_WINDOW`、`STATION_CAPACITY_EXCEEDED`、`VISIT_OVERLAP`、`ADJACENT_TRAVEL_INSUFFICIENT` 與 `HARD_PRECEDENCE`。 |
| 缺件 | 選做無可信證據時，Java 在啟動 Solver 前回 `SELECTION_EVIDENCE_UNVERIFIED`。共用 fixture 與既有回歸另涵蓋來源、容量／時窗、候選及欄位缺件。 |
| 版本及雜湊 | 以真實回傳改壞 `inputHash`、`snapshotHash` 或 runId，Java 回 `RESULT_BINDING_MISMATCH`；改壞 `baseRevisionHash` 回 `BASE_REVISION_HASH_MISMATCH`。既有契約利用結果對輸入及版次的綁定，wire 欄位沿用 v0.2。 |

重跑使用歷史原型的鎖定環境。從 `daed618` 匯出整個 `scheduler-prototype`，連同 v0.1 測試在同一根目錄相對路徑所需的 `docs/v2/reference/checkpoint_utf8.txt`。Windows 以 `git -c core.autocrlf=false archive` 匯出可保留 Git blob 的原始行尾。令 `$prototype` 指向該原型目錄，`$py` 指向可匯入該目錄 `src` 及鎖定依賴的專用 Python，再從 `backend` 執行：

```powershell
mvn -o "-Dscheduler.cpsat.python=$py" "-Dscheduler.cpsat.prototype=$prototype" "-Dtest=RealPythonCpsatIntegrationTest,SharedFixtureContractTest" test
```

Python 歷史回歸可從原型目錄執行 `& $py -B -m pytest -p no:cacheprovider tests -q`。專題輸入位於 `backend/src/test/resources/scheduler-demo/synthetic-initial-demo.json`，Java 的合成選做配對只由測試注入。

## 本次重現紀錄

- 從 `daed618` 匯出的原型 118 個已追蹤檔案均與 Git blob 一致。原型及 Java 共用 fixture 的內容比對無差異，鎖定依賴 15 個版本一致。Python 歷史測試 481 項全數通過。第一次全套測試缺 v0.1 所需的歷史 catalog，補入同提交的 catalog 後全套通過。
- Java 離線排程及需求回歸共 415 項，0 失敗、0 錯誤、0 跳過，含真 CP-SAT 聯調 13 項及共用契約 53 項。沙箱曾將不存在工作目錄的啟動錯誤分類為拒絕，並使 Mockito 測試停滯。使用相同測試選集在沙箱外重跑通過，Oracle 實機 IT 排除。
- F01 最優值為 270，新案例最優值及 bound 為 405。歷史 5 人最優值為 3720。20 人在 10 秒預算內取得 `FEASIBLE`，objective 46575、bound 29805、relative gap 0.360064412238。Java 均驗算通過並維持 `NOT_PUBLISHED`。
- Oracle 合成基線透過 Node 及記憶體 SQLite 驗證 62 筆、28 表摘要及 3 個 scope 各 12 組查詢。本次執行範圍為離線測試，正式 profile 依既有條件維持 `ACCESS_DENIED`。
- 原始工作區乾淨。相對本機追蹤基準 `d1b124e` 的六個提交依序為 `60ab152`、`ca84627`、`5fce636`、`d8af121`、`92cd64a`、`db8b9a3`。逐一通過 Git 差異檢查。六個提交新增行的憑證樣式檢查與敏感檔名檢查均為零命中。此次憑證檢查範圍為私鑰、常見 GitHub／AWS token 及 DB 密碼賦值樣式。

下一階段先用合成案例量測 20 人以上及更緊的容量競爭，記錄可行性、bound、gap 與瓶頸，再審議正式目標與約束的優先次序。正式 IdP、Registry、撤銷、營運資料、寫入與發布依既有 Roadmap 獨立放行。 [正式整合 Roadmap](scheduler_v02_formal_integration_roadmap.md)

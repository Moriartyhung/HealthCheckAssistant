# V2.1 第五階段｜合成動態排程整合驗收

驗收日期為 2026-11-21（Asia/Taipei）。基準分支為 `review/v2.1-scheduler-demo`，HEAD 為 `a76d698eed3243e48576f71d40cb15c838616ff3`。驗收包含工作樹內 05A–05E 成果及 Stage 05F 新增的測試證據。展示採固定合成資料、記憶體工作及 `NOT_PUBLISHED`。

## 完成範圍

| 階段 | 已交付 |
| --- | --- |
| 05A | 動態契約 `hc-scheduler-dynamic/0.1`、執行觀測、鎖定、版本及拒絕語意。 [契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [觀測矩陣](v2_1_stage05a_state_observation_matrix.md) · [待核定事項](v2_1_stage05a_open_decisions.md) |
| 05B | Python CP-SAT 動態候選及 Java 硬約束驗算，涵蓋實際執行、人工鎖、分段容量、有向移動、HARD 前置、時窗和到達限制。 [離線重排](v2_1_stage05b_offline_dynamic_rescheduling.md) |
| 05C | 基準與候選下一站、occurrence 路線差異、Java 重新計量與 T11 合成證據。 [推薦及指標](v2_1_stage05c_next_station_and_metrics.md) |
| 05D | Spring Boot 白名單 API、版本與所有權驗證、CSRF、共用求解席位及效期。 [展示 API](v2_1_stage05d_dynamic_demo_api.md) |
| 05E | Admin 重排區、提交與輪詢、兩種下一站、新舊甘特圖及安全失效呈現。 [Admin 介面](v2_1_stage05e_admin_dynamic_demo.md) |
| 05F | 端到端、S01–S12、既有功能、安全及規模回歸，固定執行環境及人工複驗步驟。 |

## 端到端流程

Admin 在本機 `/admin/v2/scheduler-demo` 以合成身分連線，從伺服器目錄選取 `routine / after-first / SYN-V1 / MIN_MAKESPAN`。基準查詢只有 GET，原計畫的 occurrence 2 在 S2 [75,95)。瀏覽器重新取得 CSRF cookie 與 token，下一筆展示請求即為動態 POST。Spring Boot 回 202 並建立版本化工作，Python CP-SAT 求解，Java 獨立重驗硬約束、重新計算指標及生成版本化路線。瀏覽器輪詢收到 HTTP 200 的 `CANDIDATE_READY / OPTIMAL / PASSED`，候選 occurrence 2 改為 S1 [50,70)，Makespan 與 Objective Score 均為 70，結果維持 `NOT_PUBLISHED`。頁面同步顯示兩種下一站、新舊甘特圖、已完成 occurrence 1、路線差異和 T11 進食證據。T11 動態 SOFT 計分仍待核定。

自然效期驗證使用同一畫面、同一選項、另一個策略的真實工作。從提交起 143.6 秒後，輪詢回 `STALE_SNAPSHOT`，頁面撤下候選推薦與甘特圖並停用重新提交。 [Chrome 測試](../../../frontend/tests/scheduler-dynamic-chrome.mjs)

### S01–S12 實測

S01–S11 使用 05B 的固定 Python fixture 與 Java 驗算。05D 實際提供十個白名單步驟，其中 `after-first` 採 S11 的同檢查多 occurrence 版本。S07 及 S08 的專用拒絕 fixture 在離線層驗證，頁面驗證其對應拒絕碼的通用呈現。S12 以舊契約測試及打包服務的第四階段 HTTP 回歸驗證。 [05A 原計畫](v2_1_stage05a_scenario_test_plan.md) · [離線 fixture](../../../scheduler-offline/test_dynamic_replan.py) · [Java 整合](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/DynamicReplanIntegrationTest.java)

| 案例 | 05F 實測結果 |
| --- | --- |
| S01 | `CANDIDATE_READY`。已完成 A 僅為實際時間錨點，B 開始至少第 55 秒，Java 拒絕將已完成 A 加回候選。 |
| S02 | `CANDIDATE_READY`。A 固定在 S1 [20,70)，後繼 B 不早於第 85 秒，同站容量同時納入固定占用。竄改執行中的指派遭拒。 |
| S03 | `CANDIDATE_READY`。人工鎖的 Offering、站點和時間維持，竄改鎖時段或固定占用遭拒。 |
| S04 | `CANDIDATE_READY`。降容前後按區段驗算，原路線保留容量診斷。固定占用超載負例為 `FIXED_ASSIGNMENT_CONFLICT`。Chrome 顯示 `metricsComparable=false`，比較差值欄隱藏。 |
| S05 | `CANDIDATE_READY`。候選服務開始至少第 90 秒，原指派失效。欠可信位置為 `DATA_INCOMPLETE`，與人工鎖衝突為 `FIXED_ASSIGNMENT_CONFLICT`。Chrome 驗證缺位置的拒絕。 |
| S06 | `POLICY_UNRESOLVED`。未核定的 `QUEUED` 走拒絕路徑。 |
| S07 | `CANCELLED`／`SKIPPED` 被 HARD 前置引用時均為 `POLICY_UNRESOLVED`。無該依賴的對照保留其餘合法指派，Java 差異分別標示 `CANCELLED_SINCE_BASELINE` 與 `SKIPPED_SINCE_BASELINE`。 |
| S08 | `DATA_INCOMPLETE`。執行中缺可信預計結束或剩餘時間，沒有候選指派。將同份輸入的 observations 效期設為截點則回 `STALE_SNAPSHOT / NOT_RUN`。 [效期對照測試](../../../scheduler-offline/test_dynamic_acceptance.py) |
| S09 | `STALE_SNAPSHOT`。驗證受理前觀測失效、解題中版本變更及候選效期截止。Chrome 同時驗證基準拒絕的 null 版本回應。 |
| S10 | `INFEASIBLE`。空硬時窗前處理為 `NOT_RUN`，完整容量硬衝突由原生 CP-SAT 證明 `INFEASIBLE`。Chrome 顯示已證明無解，沒有候選。 |
| S11 | `CANDIDATE_READY`。同檢查 occurrence 1 已完成，僅 2 重新分派。重複識別與偽造 occurrence 拒絕。Chrome 實跑 `after-first`。 |
| S12 | v0.2 與 v0.3 相容。舊 parser 拒絕動態 envelope。真實第四階段 API 重跑四策略，目標依序為 120／165／90／15，四筆 `OPTIMAL`，兩種檢視的指派一致。 |

## 回歸與安全證據

環境為 Windows 11、Java 17.0.12、Spring Boot 3.5.9、固定 CPython 3.14.0／OR-Tools 9.15.6755、Node 24.11.0、Vite 8.3.1、Chrome 157.0.8103.79。打包服務及 Vite 只在本機回送位址對外提供測試入口，資料庫 URL 指向 loopback 離線占位端點。

| 驗證 | 通過 | 失敗 | 略過 | 執行方式 |
| --- | ---: | ---: | ---: | --- |
| 固定 Python 原型 | 481 | 0 | 0 | `python -B -m pytest -q backend/target/stage03c/scheduler-prototype/tests -p no:cacheprovider` |
| 03B 模型補丁 | 1 | 0 | 0 | `python -B backend/src/test/benchmark/test_stage03_model.py` |
| 離線策略及動態測試 | 10 | 0 | 0 | `python -B -m unittest discover -s scheduler-offline` |
| Java 完整離線回歸，含動態規模 | 1069 | 0 | 1 | `mvn -o -f backend/pom.xml -Dscheduler.dynamic.benchmark=true test` 加固定 Python 與 prototype 路徑。另重跑 05C 路線分析類別驗證最後新增的 S07 對照。略過的是舊選用效能基準。 |
| React／TypeScript | 247 | 0 | 0 | `npm.cmd --prefix frontend test`，26 個測試檔。 |
| Vite 正式建置 | 1 | 0 | 0 | `npm.cmd --prefix frontend run build` |

Python 指令採 `backend/target/stage03c/python314/python.exe`。適用同一執行檔的 Maven 參數為 `scheduler.dynamic.python`、`scheduler.strategy.python` 及 `scheduler.cpsat.python`，`scheduler.cpsat.prototype` 指向 `backend/target/stage03c/scheduler-prototype`，既有子程序 stub 的 `scheduler.test.python` 指向本機 Python 3.11。初排及動態 fixture 產生器各以 `--check` 通過。打包指令為 `mvn -o -f backend/pom.xml -DskipTests package`。完整 Maven 套件包含 V1 API、WS1／WS2、05B 竄改硬約束、05C 偽造指標與推薦及 T11 邊界、05D 安全與工作生命週期。 [固定原型重播](../../../scheduler-offline/README.md) · [Java 路線分析測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/contract/DynamicRouteAnalysisTest.java)

| 安全／版本 | 證據 |
| --- | --- |
| 版本與工作重用 | 打包服務 sweep 核對基準 run／revision、snapshot、觀測及政策版本、候選 run／revision，錯快照回 409。相同版本與身分重用工作，十個不同白名單輸入取得各自工作。Java 另以受控時鐘與版本來源證明求解或輪詢前的觀測／政策變更使舊候選失效。 |
| 授權與 CSRF | 真實匿名輪詢回 401，缺少 token 或 token 不符的 POST 都回 403。Java Spring 安全鏈回歸驗證角色、來源、同一工作所有權與跨身分 404。 |
| 工作限制及發布 | Java 工作測試驗證初排與動態共用一個求解席位，競爭回 429，TTL 後查不到結果。前端測試驗證 404、429、版本錯誤與未發布旗標，也驗證候選已顯示後收到 TTL 404 時會撤下。 |
| 正式資料隔離 | 白名單來自 classpath 合成資源，展示 API 只讀合成入口。原有正式來源 `ACCESS_DENIED` 測試通過，05F 執行設定只指向本機離線占位。 |
| 業務拒絕 | 含 `DATA_INCOMPLETE`、`POLICY_UNRESOLVED`、`FIXED_ASSIGNMENT_CONFLICT`、`INFEASIBLE` 和 `STALE_SNAPSHOT`。HTTP 200 的完成工作要再核對 `result.outcome`。拒絕資料均沒有候選、推薦或比較指派。 |

[真實動態 API 驗證](../../../scheduler-offline/verify_dynamic_demo_live.py) · [真實第四階段 API 測試](../../../scheduler-offline/test_demo_api_live.py) · [生命週期與安全測試](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/demo/DynamicDemoApiTest.java) · [第四階段既有驗收報告](v2_1_stage04_scheduler_demo_acceptance.md)

## 5／20／50 人規模

量測以本機測試專用白名單重播。打包展示目錄最多兩位受檢者，規模測試另由相同合成例建立 5／20／50 人、10／40／100 個 Task occurrence，各人有一筆已完成的歷史檢查及一筆待排同類檢查，使用兩站、錯開的到達與截止時點、有向移動和 HARD 前置。Spring Boot 隨機回送埠執行同一組控制器、安全鏈、工作處理、Python Adapter 與 Java 驗算，DataSource 自動配置在該測試排除。既有展示白名單保留原樣。

每組規模與策略各量測一次，CP-SAT 設定 5 秒、單 worker、seed 7。Python 欄包含原生求解與 Python 分析，排除直譯器啟動。Java 欄以 API 同一份請求與 Python 回覆重播，單獨計算硬約束與指標驗算，排除 Solver 及 HTTP。API 欄從 POST 到第一次收到 `COMPLETED` 的 GET 計時，包含輪詢，排除先行 CSRF 取得時間。最後一欄的 Objective 是該策略分數，主指標依序為總等待／最長等待／Makespan／總逾時／逾時人數，前四項為場次秒或持續秒，末項為人。

| 人數 | 策略 | Solver | CP-SAT ms | Python ms | Java ms | API ms | 主要指標 | Objective |
| ---: | --- | --- | ---: | ---: | ---: | ---: | --- | ---: |
| 5 | 總等待 | `OPTIMAL` | 5.23 | 19.29 | 1.49 | 1145.67 | 0／0／1115／0／0 | 0 |
| 5 | Makespan | `OPTIMAL` | 4.75 | 18.65 | 1.12 | 803.62 | 0／0／1100／0／0 | 1100 |
| 5 | 最長等待 | `OPTIMAL` | 5.78 | 20.07 | 1.37 | 874.99 | 0／0／1115／0／0 | 0 |
| 5 | 總逾時 | `OPTIMAL` | 5.65 | 18.57 | 1.08 | 866.82 | 0／0／1100／0／0 | 0 |
| 20 | 總等待 | `FEASIBLE` | 5001.56 | 5031.73 | 2.81 | 5844.24 | 1000／160／1215／185／4 | 1000 |
| 20 | Makespan | `FEASIBLE` | 5000.33 | 5031.79 | 2.77 | 5819.23 | 1000／160／1215／175／5 | 1215 |
| 20 | 最長等待 | `OPTIMAL` | 4492.38 | 4523.28 | 2.90 | 5371.33 | 1000／100／1215／135／5 | 100 |
| 20 | 總逾時 | `OPTIMAL` | 203.85 | 233.06 | 3.13 | 1031.85 | 1000／180／1215／0／0 | 0 |
| 50 | 總等待 | `FEASIBLE` | 5003.05 | 5063.53 | 6.26 | 5883.98 | 10000／440／1515／6140／35 | 10000 |
| 50 | Makespan | `FEASIBLE` | 5003.09 | 5073.45 | 9.88 | 6076.39 | 10015／495／1515／6080／33 | 1515 |
| 50 | 最長等待 | `FEASIBLE` | 5011.61 | 5074.73 | 5.47 | 5847.34 | 10000／400／1515／6375／35 | 400 |
| 50 | 總逾時 | `FEASIBLE` | 5002.64 | 5064.53 | 5.31 | 5861.80 | 16480／800／1860／12220／34 | 12220 |

12／12 筆是 `CANDIDATE_READY / PASSED / NOT_PUBLISHED`。5 人四種策略證明最優，20 人兩種最優、兩種可行，50 人皆有可行解，皆未證明最優。這一輪沒有 `UNKNOWN`、`INFEASIBLE`、`SOLVER_TIMEOUT` 或資源拒絕。量測為同一部 Windows 11、Intel Core i7-12700H 主機的合成樣本。重播使用 `-Dtest=Stage05fDynamicBenchmarkTest -Dscheduler.dynamic.benchmark=true -Dscheduler.dynamic.python=<固定 Python 路徑>`。原始值與子程序 round trip 存於忽略目錄 `backend/target/stage05f-dynamic-benchmark/results.json`。 [規模測試程式](../../../backend/src/test/java/com/healthcheckassistant/v2/scheduling/demo/Stage05fDynamicBenchmarkTest.java)

## Chrome 與人工複驗

**瀏覽器自動化通過。** 自動化驗收時，Windows 互動工具啟動失敗（`CreateProcessWithLogonW 1920`），改以實際 Chrome 無頭模式與真實打包後端重播。桌面 1280 px 驗證選擇器、提交中停用按鈕、基準與候選分區、甘特圖及差異。390 px 主要操作可觸及，差異表內容 570 px、可視 289 px，可捲至末端 281 px。第四階段表格可捲至末端 739 px，四個 `OPTIMAL` 和 `0.00%` 均維持單行。無解、資料缺件、過期的提示各自可辨識。

人工複驗使用 05E 的本機啟動方式及合成帳號，可依序進行以下操作。

1. 開啟 Admin 排程展示，選 `routine / after-first / SYN-V1 / MIN_MAKESPAN`。先查看基準下一站 S2，再提交動態重排，確認按鈕在工作執行時停用，候選下一站 S1 和 `NOT_PUBLISHED` 顯示。
2. 展開兩份甘特圖的任一時段，在受檢者及站點檢視間切換。確認差異表有已完成 occurrence，並可讀到原／新站點、時間和順序。切換 `capacity-drop` 與 `SYN-V2`，確認原基準容量診斷與候選獨立指標，且無比較差值。
3. Chrome 將 viewport 設為 390 px，操作四個選擇器及兩個主要按鈕，將差異表及第四階段策略表捲到底。確認最右欄可見、`OPTIMAL`、`0.00%` 皆完整。
4. 依序重播 `edge-cases / missing-location`、`infeasible`、`expired-observation`。確認只有正確的拒絕原因與適當的重新載入提示。若要複驗已顯示候選的自然過期，重啟本機展示服務後重新執行 `routine / after-first`，保持畫面與選項約 140 秒，等待畫面撤下候選。

自動化重播先依 05E 啟動 Vite 與打包 JAR，設定 `SCHEDULER_CHROME`、`SCHEDULER_TEST_USER`、`SCHEDULER_TEST_PASSWORD`，執行 `node frontend/tests/scheduler-dynamic-chrome.mjs --wait-for-expiry`。真實 HTTP sweep 及初排回歸使用 `V2_TEST_USERNAME`、`V2_TEST_PASSWORD`，由同一固定 Python 依序執行 `-B scheduler-offline/verify_dynamic_demo_live.py`、`-B scheduler-offline/test_demo_api_live.py`。

## 人工驗收紀錄

**使用者已確認 16 項，HTTP 409 人工專項維持 `PENDING_MANUAL_ACCEPTANCE`。** 原 15 項功能通過紀錄照列。依使用者確認，`NOT_PUBLISHED` 候選標示另引用既有 Windows Chrome 截圖作為人工證據。HTTP 409 自動化通過紀錄保留。每項操作、預期結果與證據保存方式見 [Windows Chrome 人工驗收手冊](v2_1_stage05_manual_acceptance_runbook.md)。

2026-11-21 定版準備的自動化預檢以 Maven wrapper 離線封裝，啟動回送位址上的 Spring Boot／Vite，使用 CPython 3.14.0 與 OR-Tools 9.15.6755。無頭 Chrome 重播第四階段與動態展示，並以手冊的單次快照標頭測試重現 HTTP 409 及介面要求重新載入。十個真實 API 白名單步驟、247 項前端測試、10 項離線 Python 測試與兩份 fixture 產生器檢查通過。這些結果屬自動化，未填入人工欄位。

證據為使用者的 Windows Chrome 操作回報，以及使用者確認可引用的候選標示截圖，窄視窗寬度為 390 px。操作日期時間、環境版號與影像位置未提供。影像保留在版本庫外，Network 明細及其他未逐項回報的觀察保留原有證據。

| 項目 | 檢核 | 人工狀態 | 使用者回報 |
| --- | --- | --- | --- |
| 1 | Admin 展示登入 | 通過 | 本機測試身分登入成功。 |
| 2 | 第四階段四策略比較 | 通過 | 四筆均為 `OPTIMAL`，Java 驗證通過，相對差距為 `0.00%`。 |
| 3 | 動態重排情境 | 通過 | 情境可操作。 |
| 4 | 基準下一站 | 通過 | S2 [75,95)。 |
| 5 | 動態候選下一站 | 通過 | S1 [50,70)，Objective Score 70，Java 驗算通過。 |
| 6 | 甘特圖、路線差異與指標 | 通過 | 原始與候選甘特圖、路線差異及指標顯示正常。 |
| 7 | 容量下降情境 | 通過 | 可辨識基準不可行，保留人工鎖及候選獨立指標。 |
| 8 | 求解期間提交控制 | 通過 | 提交按鈕停用。 |
| 9 | 已顯示候選過期 | 通過 | 候選自動撤下，顯示 `STALE_SNAPSHOT`。 |
| 10 | 缺少可信位置 | 通過 | 顯示 `DATA_INCOMPLETE`。 |
| 11 | 硬約束無解 | 通過 | 顯示 `INFEASIBLE`。 |
| 12 | 排隊政策未決 | 通過 | 顯示 `POLICY_UNRESOLVED`。 |
| 13 | 固定占用超過容量 | 通過 | 顯示 `FIXED_ASSIGNMENT_CONFLICT`。 |
| 14 | 觀測效期已過 | 通過 | 顯示 `STALE_SNAPSHOT`。 |
| 15 | 390 px 版面 | 通過 | 主要操作可用，表格水平捲動正常。 |
| 16 | HTTP 409 版本衝突人工專項 | `PENDING_MANUAL_ACCEPTANCE` | 自動化驗收通過，已重現 HTTP 409 及介面重新載入提示。人工專項仍待操作。 |
| 17 | `NOT_PUBLISHED` 候選標示 | 通過 | 依使用者確認，引用既有 Windows Chrome 截圖。 |

### 介面定位與後續 UX

Admin Web 採 Desktop-first，手機版維持基本操作可用。Staff Web／App 與 Patient Web／App 採 Mobile-first。Admin 手機版操作不夠自然列入後續 UX 改善，390 px 的基本操作與水平捲動維持本次功能通過紀錄。

失敗紀錄由操作人填寫，包含項目、環境、發生時間及 Git 基準、重現步驟、預期與實際結果、錯誤碼、影響範圍及證據位置。包裝、啟動或瀏覽器互動失敗也使用同一欄位，避免混入帳密、Cookie、CSRF token 或完整 HAR。異常修正後另記複驗結果。

使用者已另外授權本次 Git 定版，提交範圍依 [Git 提交清單](v2_1_stage05_git_freeze_manifest.md) 逐檔整理。HTTP 409 人工專項不列入已確認項目。

## 缺陷、風險與結案判斷

05F 修正驗收腳本的 Windows 固定 Python 模組載入與規模腳本的 CSRF 取得順序，並補上真實 HTTP、自然效期、TTL 撤下與 S07／S08 子案例。既有 Solver、Java 硬約束、展示 API 與產品介面維持原行為。規模量測在設定 5 秒求解預算的條件下得到 50 人合成可行解，最優性仍未證明。桌面與窄視窗的自動化證據已保留，本次人工結果見上表。

真實臨床輸入需要可信現場觀測、執行中剩餘時間的責任人與有效期、政策核定與版本化，特別是 QUEUED、取消／略過對 HARD 的影響及 T11 動態權重。正式 Oracle 接線前需完成正式來源授權、可信排程輸入及版本映射。發布另需持久化候選、核准、版本一致性、並行控制、審計與回復。Staff／Patient 同步需分角色授權、可靠的事件來源、已核准版本及下一站狀態契約、舊版失效及跨 Web／App 端到端驗證。 [正式整合 Roadmap](scheduler_v02_formal_integration_roadmap.md) · [05A 待核定事項](v2_1_stage05a_open_decisions.md)

**結案判斷｜有條件驗收通過。** 合成動態排程展示的自動化整合、回歸與規模驗證通過，人工確認 16 項。HTTP 409 自動化通過，人工專項維持 `PENDING_MANUAL_ACCEPTANCE`。正式 Oracle 排程整合、發布及 Staff／Patient 同步仍未完成，T11 動態權重仍待核定。

05F 結案盤點時為 6 份已修改、38 份未追蹤。定版準備新增人工手冊及精確提交清單後，為 6 份已修改、40 份未追蹤，暫存區為空。`git diff --check` 通過，未追蹤檔案通過尾端空白檢查。46 份交付檔案的憑證特徵掃描無命中，12 份 Markdown 的 136 個本機連結可解析。合成來源與產生器相符，第四階段 Chrome 驗收報告的內容雜湊一致。提交範圍依定版清單逐檔列出，封裝、日誌與量測結果保留在忽略目錄。

**PROJECT_STATUS.md 更新草案**　「V2.1 第五階段合成動態排程展示有條件驗收通過。Windows Chrome 已確認 16 項，HTTP 409 自動化通過，人工專項待驗收。正式 Oracle 排程整合、發布與 Staff／Patient 同步仍未完成，T11 動態權重仍待核定。」本次保留狀態檔於原版。

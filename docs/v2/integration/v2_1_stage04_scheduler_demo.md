# V2.1 第四階段合成排程展示

以 `0e943a3` 為基準。Admin 的原有進度監控仍由 `/admin` 開啟。新增 `/admin/v2/scheduler-demo`，透過既有 Vite V2 代理、Spring Security、本機展示 Controller、Java v0.3 驗算和 Python CP-SAT stdio 執行。Java 驗證快照及策略綁定後才啟動子程序，收回結果後再次核對指派、時間、目標與來源證據。

## API

展示前綴為 `/api/v2/scheduler-demo`，資料皆為合成。使用既有本機 Basic 測試身分與 `V2_READ,V2_PREVIEW`。所有操作回應 `Cache-Control: no-store`。POST 只接受固定白名單情境和策略的路徑參數，須同源 Origin、對應 CSRF cookie 和 `X-HC-SCHEDULER-CSRF`，請求無 body、無 query string。

| 方法與路徑 | 回傳 |
| --- | --- |
| GET `/strategies` | 四個 Objective 枚舉字串。 |
| GET `/scenarios` | `id`、`label`、`sessionLabel`、`visitCount`、`horizonSec`。 |
| GET `/csrf` | `{token}` 與展示專用 cookie。 |
| POST `/scenarios/{id}/runs/{strategy}` | 202 和單策略工作。 |
| POST `/scenarios/{id}/comparisons` | 202 和四策略順序執行工作。 |
| GET `/jobs/{uuid}` | 同一身分可查 `id`、`scenarioId`、`status`、`results`、`publicationStatus`。 |

工作狀態為 `RUNNING` 或 `COMPLETED`。每筆結果有 `objectiveType`、`solverStatus`、`objectiveValue`、`bestBound`、`relativeGap`、`runtimeSec`、`inputHash`、`javaValidation`、`publicationStatus`、`errorCode`、`metrics`、`byVisit`、`byStation`。分數和求解時間使用原 wire 十進位字串，可為 null。只有 `javaValidation=PASSED` 才回傳有效指派和共同比較指標。站點與受檢者群組共享原始指派起訖秒數，群組欄位為 `id`、`label`、`assignments`。指派包含 `visitId`、`taskId`、`checkpointId`、`examCode`、`startSec`、`endSec`、`orderNo`。

求解狀態包含 `OPTIMAL`、`FEASIBLE`、`INFEASIBLE`、`UNKNOWN`、`CHECK_FAILED`、`TIMEOUT`、`SOLVER_ERROR`。UNKNOWN 與證明無解分開呈現。驗算失敗、無解與子程序錯誤回傳空指派陣列，無共同比較指標。所有工作與結果的 `publicationStatus` 為 `NOT_PUBLISHED`。

Java 獨立計算總等待 `totalWaitingSec`、每位實際排入受檢者的平均等待 `averageWaitingSec`（三位小數字串）、`maxWaitingSec`、相對 epoch 的全體完成 `makespanSec`、`totalTardinessSec` 與 `tardyVisits`。等待扣除服務與實際有向移動，逾時依 Visit 最後完成與同一批合成軟期限計算。runtime 與 gap 依 Solver wire 傳回，其中 gap 由 Java 核對。策略的 request hash 各自綁定策略，四個策略使用同一份 base input，回傳 `inputHash` 相同。

## 執行與限制

先按 [固定原型安裝方式](../../../scheduler-offline/README.md) 準備 v0.3 覆蓋層、CP-SAT 9.15.6755 和專用 Python。設定本機啟動用的環境變數：

- `SPRING_PROFILES_ACTIVE=v2-local-dev`、`V2_TEST_AUTH_ENABLED=true`、`V2_SCHEDULER_DEMO_ENABLED=true`。
- 本機測試帳密使用 `V2_TEST_USERNAME`、`V2_TEST_PASSWORD`，測試密碼至少 12 字元，`V2_TEST_PERMISSIONS=V2_READ,V2_PREVIEW`。
- `V2_SCHEDULER_DEMO_PYTHON` 指向獨立 Python 執行檔的絕對路徑，`V2_SCHEDULER_DEMO_SCRIPT_DIR` 指向版本庫的 `scheduler-offline` 絕對路徑。一般 CPython 可用 `V2_SCHEDULER_DEMO_PYTHONPATH` 指向已準備的原型 `src`。Windows embeddable Python 依其 `._pth` 取原型和套件。
- 僅供展示時，將 `DB_URL` 設為不可用的本機端點，如 `jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE`，`DB_PASSWORD` 使用離線佔位值。

在 `backend` 以 Java 17 啟動 Spring Boot（8080），在 `frontend` 執行 `npm run dev`，開啟 `http://127.0.0.1:5173/admin/v2/scheduler-demo`。輸入本機測試帳密後載入情境，選擇單一策略或執行四策略比較。展示 API 契約維護於本頁，既有 OpenAPI 對外路徑數維持原值。

後端必須綁定 loopback，關閉 forwarded headers，且只允許 `http://127.0.0.1:5173`／`http://localhost:5173` 的瀏覽器 POST。預設回 503 `FEATURE_DISABLED`。無效身分及權限回 401／403；未知情境或工作回 404；不同求解工作競爭回 429。正式來源依既有條件維持 `ACCESS_DENIED`。

情境只來自五個固定資源，最多 50 人、250 件任務、500 個候選、43 站、四小時、512 KB 輸入。Solver 上限 5 秒、單 worker，子程序連同傳輸上限 12 秒。全服務同時只有一個工作，四策略在同一工作內依序執行；重複工作共用 ID，暫存最多 16 筆且 15 分鐘到期。成功及已證明無解可在到期前重用，失敗可在短冷卻後重試。Java 啟動子程序時只傳遞允許的執行環境欄位，既有 DB 或本機測試帳密不傳入。工作和指派只存在服務記憶體。

規模案例由 [版本化產生器](../../../scheduler-offline/generate_demo_fixtures.py) 依 R1 合成 Benchmark 生成。執行 `python -B scheduler-offline/generate_demo_fixtures.py --check` 核對。展示服務啟動後可用 [本機規模驗證](../../../scheduler-offline/benchmark_demo_api.py) 比較 5、20、50 人。該工具僅寫彙總，保留原第二階段基線。

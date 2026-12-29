# V3 資料約定 v0.1

此頁是 A、B 兩線的起始設計，以下 V3 路徑與資料均為待實作範例。V2 API 保持原狀。兩邊先依同一組輸入與預期輸出撰寫測試，再替換為實際服務。若要變更欄位、狀態或錯誤語意，請先讓對方看到新舊案例差異並更新版號。

## 1. 排程與儲存層的交接

A 維護 `v3/exchange/` 的 Java 資料型別與排程入口。B 維護 `v3/pilot/` 的呼叫、持久化與唯一寫入端。兩邊只透過已約定的資料結構交換資訊。首輪可以在各自的測試中建等價範例，不必同步修改同一個 Java 檔案。

- **初排或重排。** B 讀取場次、時間原點、已核對的需求與目錄版本、目前修訂號、有效計畫及事件快照。A 依版本載入相應的排程輸入，再以實際事件求解及 Java 驗算。目錄版本查不到要明確拒絕。
- **套用。** A 回傳下列候選資料或明確失敗原因。`plan` 對應既有 [PlanStore.Plan 與 Slot](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/persistence/PlanStore.java)。B 在同一交易比對場次、需求版本、`expectedRevision`、`parentVersion` 與有效計畫，再保存並更新版本。初次父版為 `null`。拒絕過時、未驗算或缺對照的候選。只能由內部排程轉接取得驗算結果，前端不可自填成功旗標。
- **下一輪。** B 回傳新修訂號和有效版本，下次重排附上 `PlanStore.State` 的已完成與進行中資料，另列到站事件。各人次只呈現自己已生效的任務，不顯示尚未套用的方案。
- **單位。** ID 與版本在 JSON 一律為字串，顯示站碼和內部 ID 分開。`startSec`、`endSec` 為相對 `epochAt` 的整數秒，時間區間含起不含迄。實際動作另記伺服器時間，不能把計畫當作實際完成時間。

## 2. 同一份三站合成例

以下是測試替身的預期形狀。`PASSED` 是測例設定，沒有在本次文件交接中執行求解或驗算。只用於測試，勿當作醫療順序或正式發布結果。

```json
{
  "contractVersion": "v3-pilot/0.1",
  "sessionId": "S-DEMO-01",
  "inputVersion": "catalog-demo-1",
  "epochAt": "2099-01-02T08:00:00+08:00",
  "expectedRevision": "0",
  "plan": {
    "version": "PLAN-1",
    "parentVersion": null,
    "runId": "RUN-1",
    "solverStatus": "FEASIBLE",
    "javaValidation": "PASSED",
    "slots": [
      {"taskId":"T1","offeringId":"O1","startSec":0,"endSec":300},
      {"taskId":"T2","offeringId":"O2","startSec":420,"endSec":1020},
      {"taskId":"T3","offeringId":"O3","startSec":1380,"endSec":1980}
    ]
  },
  "tasks": [
    {"taskId":"T1","visitId":"V1","occurrenceNo":1,"examCode":"BLOOD_DRAW"},
    {"taskId":"T2","visitId":"V1","occurrenceNo":1,"examCode":"VISION"},
    {"taskId":"T3","visitId":"V1","occurrenceNo":1,"examCode":"ABDOMINAL_US"}
  ],
  "offerings": [
    {"offeringId":"O1","examCode":"BLOOD_DRAW","stationId":"CP1","stationCode":"171","name":"抽血","floor":"10F"},
    {"offeringId":"O2","examCode":"VISION","stationId":"CP2","stationCode":"161","name":"視力","floor":"10F"},
    {"offeringId":"O3","examCode":"ABDOMINAL_US","stationId":"CP3","stationCode":"301","name":"腹部超音波","floor":"11F"}
  ]
}
```

範例時鐘只用於離線測試。實機測試從當日場次另設時間原點。B1 只需下方的個人查詢結果，毋須在瀏覽器計算完整排程。

## 3. B 線的頁面和 HTTP 介面

| 用途 | 建議入口與行為 |
| --- | --- |
| 報到單 | `/v3/patient#<當次進度票碼>`。頁面讀取區分大小寫的票碼，透過 `POST /api/v3/pilot/access` 換取本次查詢狀態，清除網址中的票碼。成功後重新整理仍可讀取，過期需重新取得。 |
| 受檢者 | `GET /api/v3/pilot/me`。只回這次本人的進度。B1 測試替身直接回傳下方 JSON。讀取不會登記到站。 |
| 工作站 | `/v3/staff`。登入站務身分、選站後，以 `POST /api/v3/pilot/lookup` 送出 `sessionId`、`stationId` 和獨立的 `scanCode`。只回本站可核對的任務與狀態，禁止用進度網址代替站務碼。 |
| 事件寫入 | `POST /api/v3/pilot/sessions/{sessionId}/tasks/{taskId}/events`。站員核對後送出事件，包含 `stationId` 與 `type`，使用下述版本與重送欄位。 |

**個人查詢範例**　初排套用後修訂號變為 1。第一站到站、開始、完成各成功一次，修訂號變為 4。這個案例沒有觸發重排。

```json
{
  "revision":"4",
  "planVersion":"PLAN-1",
  "nextStationStatus":"CURRENT_PLAN",
  "completedCount":1,
  "totalCount":3,
  "next":{
    "taskId":"T2",
    "stationCode":"161",
    "name":"視力",
    "floor":"10F",
    "executionStatus":"PENDING"
  }
}
```

`nextStationStatus` 沿用 [V2.3 的七個名稱](../../../frontend/src/api/v2SchedulerIntegratedDemoApi.ts)。`CURRENT_PLAN`、`NEW_PLAN_ACTIVE` 可顯示下一步。`NO_ACTIVE_PLAN`、`WAITING_FOR_REPLAN`、`REPLANNING` 時不顯示舊指引。`FAILED_PLAN_RETAINED` 提醒向站員確認，`COMPLETE` 表示這次項目完成，不能推論已通過正式結案。無可用指引時 `next` 為 `null`。連線失敗或票碼過期另作畫面狀態。

**站務寫入範例**　對 T2 送出一次到站請求，header 為 `Idempotency-Key: demo-arrival-2`、`X-HC-State-Rev: 4` 與 `X-HC-Plan-Version: PLAN-1`。

```json
{"stationId":"CP2","type":"ARRIVE"}
```

- 事件順序為 `ARRIVE → START → COMPLETE`，執行狀態為 `PENDING → ARRIVED → IN_PROGRESS → COMPLETED`。到站是 V3 額外事件，不能當作 V2 的 `start`。單次成功回應含 `outcome`、`revision`、`planVersion` 和原事件時間 `occurredAt`。
- 先核對操作者、場次與任務歸屬。已成功的同鍵同內容重送回 `REPLAYED` 和原事件，不增加版本。同鍵異內容回 `409 KEY_REUSED`。新請求版本過舊回 `409 STALE_PLAN` 並重新讀取，非法順序或不同鍵重複登記回衝突，不寫入。不得把重送結果當成最新畫面。
- 同場次同時送兩個不同鍵的開始請求，只允許一個 `APPLIED`。未知或非該場次的任務回 404，無可用登入狀態回 401，站務權限不足回 403。錯誤都不能改變進度。

## 4. 合作驗收的預期結果

| 操作 | 必須看到的結果 |
| --- | --- |
| 套用 PLAN-1，讀取 V1 | `0/3`，10F 抽血 171。反覆查詢修訂號不變。 |
| T1 完成，送出上例的 T2 到站 | `1/3`，10F 視力 161，狀態 `ARRIVED`，修訂號 5。重送保持 5。 |
| T2 開始、完成，重啟後端 | `2/3`，11F 腹部超音波 301，修訂號 7，原事件可查。 |
| T3 到站、開始、完成 | `3/3`、`COMPLETE`、`next=null`，修訂號 10。 |
| 另開案例，在修訂號 4 觸發重排 | 先隱藏舊站。接受父版 PLAN-1、修訂號 4 的已驗算 PLAN-2 後顯示新站。再送舊版的新操作，拒絕且不寫入。 |
| 另一場沿用相同顯示碼，或同一人另一次健檢 | 個人進度、站務、版本及重送結果都不串場。 |

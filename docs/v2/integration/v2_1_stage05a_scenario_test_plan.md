# V2.1 Stage 05A 合成案例與驗收計畫

2026-11-21｜待執行。下列預期依候選契約與合成資料定義，沒有正式病人、站點參數或醫療政策。所有個案使用伺服器白名單下的合成 ID、可信合成證據、明確場次 epoch 與秒數，基準 run 保持不可變。

除刻意移除的來源外，每案提供完整的版本及有效期。表中的檢查用 A、B 表示 Task occurrence，S1、S2 是合成站；所有時間為相對場次 epoch 的秒數。成功案例允許經准許的 `FEASIBLE` 或 `OPTIMAL`，並須通過 Java、保留基準且 `NOT_PUBLISHED`。失敗案例不得有候選指派、差異或重排推薦。

| ID | 輸入與變更 | 預期與驗收證據 |
| --- | --- | --- |
| S01 | A 已在 S1 完成，實際 END=40；原基準的 A→B 有 HARD END→START 及最短 lag 10。可信位置 S1，S1→S2=15。 | `CANDIDATE_READY`；A 可作歷史錨點但不再分派，B 起點不早於 55，差異包含 A 完成，推薦 B 或顯示等待至可出發。 |
| S02 | A 在 S1 於 20 開始，截點 40，可信合成預計結束 70，A 占用一單位，S1 容量一；同 Visit 的下一站 S2 移動 15。 | A 保留原開始與站點，固定占用到 70；其他 Visit 同站不得重疊，B 不早於 85。Java 拒絕把 A 移站、縮短、重算或重複扣容量的結果。 |
| S03 | 待排 B 被人工鎖在基準 S2 [80,100)，另有未鎖的待排 A 可用 S1 或 S2；版本與鎖未撤銷。 | B 的 Offering、站點及起訖相同，A 可調整。byVisit／byStation 取自同一份指派。竄改鎖拒絕；有較新版本的解鎖在原求解中到達則回 STALE_SNAPSHOT。 |
| S04 | S1 在 60 秒時由容量 2 降至 1，有一段固定占用 [40,80)。基準另有一件待排跨過 60，S2 為合成合法替代候選。 | 待排任務移時或換站，各區段不超容量，保留固定占用。對照子案例在降容後已有兩段有效固定占用，回 `FIXED_ASSIGNMENT_CONFLICT` 並附站點與區段，Solver 不移動占用。 |
| S05 | Visit 延遲，於 65 秒重排，觀測指出此時在 S1 可出發、release=80，S1→S2=25，原指派 60 秒開始。 | 可行候選起點至少 90，原指派標已失效。欠缺可出發時點或位置的負例回 `DATA_INCOMPLETE`；若延遲和人工鎖硬衝突，回固定衝突。 |
| S06 | 有一件 `QUEUED`，即使已有可信排隊時間，尚未核定可移動能力。 | `POLICY_UNRESOLVED` 和可辨識的 QUEUED 原因，Solver 未啟動；不降級為 PENDING 或自動固定。 |
| S07 | 分別令 A 為 `CANCELLED` 與 `SKIPPED`，B 仍已選且 HARD 前置引用 A。 | 兩個子案例都回 `POLICY_UNRESOLVED`，保留不同原因及前置關聯。對照移除該 HARD 引用後，A 不產生新指派，差異仍區分兩種終止原因。 |
| S08 | A 已開始，提供 Offering 時長與 STARTED_AT，刻意省略有權來源的預計結束或剩餘秒數。 | `DATA_INCOMPLETE`，指出缺少剩餘時間證據，Solver 未啟動。對照使用同一筆已過期的有效期資料則回 `STALE_SNAPSHOT`。 |
| S09 | 先以版本 v1 受理，再在回應前把 lock、capacity 或 observation revision 改為 v2；另以一筆過期觀測測受理前檢查。 | 兩條路徑皆 `STALE_SNAPSHOT`。受理前未啟動 Solver，受理後丟棄任何已求出的新候選，輪詢與重用均不返回原候選。 |
| S10 | 完整來源證明 B 所有允許窗口均短於 duration。另有完整時窗但兩個必做工作在容量一的相同時段硬競爭。 | 兩案均 `INFEASIBLE`。一案為前處理並附 HARD_WINDOW_EMPTY、solverStatus=NOT_RUN；另一案需原生 INFEASIBLE 與證明理由。移除必要容量來源時回缺件。 |
| S11 | 同一 Visit 同一 examDef 有 occurrence 1 與 2，1 已完成，2 待排且仍依賴 1 的實際 END。 | 只分派 occurrence 2，已完成時間仍作錨點；按 taskId 和 occurrence 對照差異。重複 natural key 或跨 Visit 指派由 parser／Java 拒絕。 |
| S12 | 走既有 v0.2 初排 fixture、v0.3 四策略及第四階段 API baseline，另把動態 envelope 送舊 parser。 | 舊 schema、來源界線、舊 hash／輸出及已知四策略目標 120、165、90、15 秒維持，兩種 views 指派一致。舊 parser 明確拒絕動態版本，無降級。 |

## 額外安全與技術驗收

- 分別模擬原生 UNKNOWN、子程序逾時、結果竄改和授權撤銷。預期為 `UNKNOWN`、`SOLVER_TIMEOUT`、`CHECK_FAILED` 及 `ACCESS_DENIED`，不傳有效指派。原生 UNKNOWN 無可靠終止證據時不冒稱逾時。
- 對下一站分別測基準及重排推薦，兩者的版本、模式及可出發時間不能互換。完整合法資料且所有項目已結束的合成案例回 `NO_REMAINING_TASKS`，不啟動 Solver。基準已失效時顯示原因而非推薦新站。
- 測試有向邊反向缺失、同位置顯式 self-edge、T11 ABDOMEN／GENERAL／UNKNOWN、領餐沒有 FOOD_INTAKE。T11 案例僅採版本化合成 SOFT 參數；缺必要證據或把 SOFT 升為 HARD 的請求須明確拒絕。
- 05B 先執行離線狀態、固定占用和新舊 schema 測試。05C 再驗證差異、推薦及動態計量，05D 以受控 API 測授權、工作所有權和重用。現階段只靜態核對本測試計畫與引用。

[動態契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [狀態矩陣](v2_1_stage05a_state_observation_matrix.md) · [v0.2 共用 fixtures](../../../shared-contract-fixtures/hc-scheduler-0.2/README.md) · [現有 occurrence fixture](../../../shared-contract-fixtures/hc-scheduler-0.2/F02/occurrences.json) · [v0.3 策略測試](../../../scheduler-offline/test_strategy.py) · [第四階段驗收](v2_1_stage04_scheduler_demo_acceptance.md)

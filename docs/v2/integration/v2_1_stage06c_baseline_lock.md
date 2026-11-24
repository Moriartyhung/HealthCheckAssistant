# Stage 06C-1｜基準排程與人工鎖

**EXISTING。** Stage 05 動態合成請求使用 `SYNTHETIC_REFERENCE`，綁定 baseline run、revision、結果摘要及逐 Task 指派，與候選 run 分開。人工鎖由 Fixture 提供，合成結果為 `NOT_PUBLISHED`。V2.1 設計預留 `HC_PLAN_RUN`、`HC_PLAN_CANDIDATE`、`HC_PLAN_TASK.LOCK_KIND` 及 active plan；目前 V2.0 DDL 排除這些內容。 [Stage 05 契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [V2.1 預留](../phase-02a/02-v2-schema-and-erd.md) · [V2.0 DDL 排除](../phase-02b/05-final-sql-review.md)

## 基準的最小讀取契約

**PROPOSED。** 核定基準儲存或提供不可變 snapshot，由調度主管或具書面授權者審核。來源回傳：

| 欄位群 | 內容與不變條件 |
| --- | --- |
| Run 身分與版本 | `baselineRunId, baselineRevision, baselineResultHash, sourceRef, approvalRef, approvedByRole, validFrom, validUntil, revocationRef`。以有效的正式核定來源取得，既有合成 kind 由 Stage 05 專用。 |
| 場次與依賴 | `sessionId, rulesetId, rulesetRevision, calendarRevision, demandRevision, scopeRef, coverage`，以及 epoch、時區、時域。基準與本次請求場次與時域相同。日曆可以不同版，條件是來源可追溯且在新日曆重驗固定占用。其他版本差異須有已核定的相容條件。 |
| 逐次檢查指派 | `assignmentRef, taskId, visitId, examDefId, occurrenceNo, offeringId, checkpointId, locationId, startSec, endSec, orderNo`，綁定該 run/revision。每個納入的已選 Task occurrence 只有一筆，且必須能和需求及選做打通。 |
| 異動及撤銷 | 另登錄新 run/revision 與前版關聯，保存舊基準及原因。撤銷標示失效時點、操作者／角色及來源世代；改版或撤銷使依賴舊版的快照失效。 |

缺核定基準或逐次指派覆蓋證據回 `DATA_INCOMPLETE`；跨場次／越權回 `ACCESS_DENIED`；已引用的基準被撤銷或替換回 `STALE_SNAPSHOT`。首版遇到基準外的臨時增項，須有需求／選做證據及核定處置；未核定時阻擋。候選 run 有自己的身分與 parent，沒有基準的權威資格。

## 人工鎖與固定占用

**PROPOSED。** lock source 由具正式調度能力且在場次範圍內的人員維護。對 `sessionId + baselineRunId + baselineRevision` 回傳版本化鎖集合與完整性水位。每筆人工鎖包括 `lockId, lockRevision, lockSetRevision, baselineAssignmentRef, taskId, visitId, examDefId, occurrenceNo, offeringId, checkpointId, locationId, startSec, endSec, actorRef, actorRole, authorizationRef, reasonCode, issuedAt, validFrom, validUntil, revocationRef`。逐筆鎖 revision 用於稽核；未來 wire 視圖仍需依 Stage 05 的集合版次一致檢查，兩者的對照由 adapter 提供。

| 類型／異動 | 處理 |
| --- | --- |
| `NONE` | 一般可變指派，須由這一版的完整鎖集證明該 occurrence 無有效鎖。缺鎖資料和已驗證的零筆鎖集合有不同結果。 |
| `ACTUAL` | 由可信 Execution 與預計結束派生；Solver 和人工解鎖操作均不能移除已執行事實。 |
| `MANUAL` | 與同場次同基準的不可變指派精確匹配，固定 Offering、位置與半開起訖。有 ACTUAL 且兩份事實一致時只計一次占用，保留兩份來源。 |
| 修改、解鎖、撤銷、到期 | 追加授權事件，包含舊鎖 ref、原因碼、有效時點、操作者、請求鍵與新集合 revision。解鎖針對指定鎖版本。到期依權威時間與完整視圖判斷；舊快照即失效，重新取證判斷新集合。鎖移轉至不同基準須有核定事件及對應證據。 |

若不能證明事件水位完整或只收到部分鎖，回 `DATA_INCOMPLETE`。已引用的鎖變更或過期回 `STALE_SNAPSHOT`。已確認的人工鎖有逾過預定開始、與 ACTUAL 不一致、與終止狀態互斥或固定總量超過核定容量時，回 `FIXED_ASSIGNMENT_CONFLICT`。若已知未生效的鎖會影響本次 horizon，Stage 05 現行 active-lock 投影無法忠實表達時阻擋並回 `POLICY_UNRESOLVED`，由營運決定。各占用依 `[start,end)` 累計至相應站點／容量池。

**BLOCKED。** 缺正式基準權威來源、同場次 active 指標與鎖／解鎖事件讀取。V2.0 的表、歷史 check-in 或 Stage 05 Fixture 目前無法證明正式指派或空鎖集。

**REQUIRES_APPROVAL。** 營運主管核定基準讀取、鎖操作／解鎖角色、到期、轉移與衝突例外；治理人員核定操作者稽核、可見性與保留；DBA 審核日後持久化與讀權。可選集合版接點或資料結構見[缺口矩陣](v2_1_stage06c_gap_matrix.md)，本階段僅設計。

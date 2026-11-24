# Java v0.2 離線 Snapshot 投影

`OfflineSnapshotExporter.export(SyntheticSnapshotProjection)` 接收 correlationId、snapshotId 及已準備好的 v0.2 payload。呼叫端提供 Session、Ruleset、Calendar、Visit／Task 與個人需求版本、Offering／站點、容量及有效時窗、有向移動、展開後的 HARD／SOFT 規則及 Candidate。既有 payload 形狀用於投影，DTO 對資料做防禦性複製。Caller 提供 capturedAt、有效時窗、Candidate、選擇狀態與求解參數。相同輸入在證據有效期間可重複產生相同 canonical bytes。

Exporter 使用 `SchedulerContractHashes` 的既有三層投影。snapshotHash 和 inputHash 位於原七個 envelope 欄位內，baseRevisionHash 由 export 結果另行提供。陣列順序、Task ID 和 occurrence、demandSource 的 reference／revision／contentHash／generation／approvalStatus／catalogHash／policyRef／policyHash 均保留。求解參數變更只影響 inputHash，並需要 harness 為新的完整輸入提供對應證據。

Harness 須明確注入 Clock、SyntheticSnapshotSource 與既有 SyntheticSelectionEvidence。來源 port 依 snapshotId 讀取已獨立核對的合成 attestation，綁定 snapshotId、snapshotHash、inputHash、baseRevisionHash 與半開效期 [validFrom, expiresAt)。Validator 呼叫既有嚴格 JSON reader 檢查 Schema、時間和 Hash，再於 Candidate／HARD 驗證前後查核證據。缺件回 DATA_INCOMPLETE，內容不一致或引用錯誤回 INPUT_INVALID，證據撤銷、過期或驗證期間變更回 STALE_SNAPSHOT。每次匯出重新查證。匯出 bytes 可直接傳入 OfflineSchedulerContractFlow，harness 在後續驗收前須重新查來源 port，使用當下有效的證據。

本輪範圍是已準備合成資料的投影。F4-C 已驗證 Catalog 保有 manifest、個人需求項、來源行號及 hashes，另外由非 wire port 管理核定及撤銷。正式轉接仍缺 Patient→subjectRef 的核定映射、個別已寫入 Visit／Task 與 manifest entry 的對應及版本、正式來源 registry／scope、初始到場與行動狀態、核定的有效日曆及容量、服務時長及有向移動覆蓋、規則展開與候選供應。F4-C Catalog 本身不足以填寫這些欄位。已準備的選擇、時窗、容量、Travel Edge 及首末規則由呼叫端原樣提供。

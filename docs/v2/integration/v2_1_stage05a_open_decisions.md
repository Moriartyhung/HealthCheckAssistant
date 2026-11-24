# V2.1 Stage 05A 人工核定事項

2026-11-21｜人工審核稿。下表的處理是合成切片提案，正式營運與醫療規則仍由原責任人核定。

| 待核定 | 影響與本稿提案 | 建議核定者／時機 |
| --- | --- | --- |
| D01 動態版本與首版支援 | 核定 `hc-scheduler-dynamic/0.1` 及獨立事實投影，沿用既有排程進程。首版單場、只接受合成資料、明確不支援 QUEUED，對未核定 HARD 例外直接阻擋。 | 排程契約負責人，05B 前 |
| D02 排入、取消與略過 | 營運上何時已承諾站點，何人可撤隊，取消與略過分別如何影響 HARD 前置，何時視為終止而非可重試。既有 Execution ABORTED 與 Task CANCELLED/SKIPPED 保持各自語意。現有核定的首末關與依賴照版本套用。 | 現場流程及規則負責人；05B 可先核定保守拒絕與合成案例，正式例外另審 |
| D03 執行事實與人工鎖 | 核定誰可提供或更正預計結束、觀測效期與撤銷，以及進行中估計過期後的現場處理。確認人工鎖、解鎖及到期權責，固定指派已與執行或容量衝突時的升級流程。合成測試給明確固定值與版本。 | 現場及資料來源責任人；05B 確認合成語意，正式入口另審 |
| D04 容量、延遲與位置 | 核定誰可提供容量修訂、停站與生效時點，報到與遲到各自何時更新 release、何時允許先移動。確認位置來源優先序、時間差與有效期限，以及有向移動取值。 | 場務及資料來源責任人；05B 先確認合成窗口與錨點 |
| D05 T11 與進食 | 沿用已核定的 SOFT 適用類別。需另核定權重、進食紀錄角色、遲報／撤銷與現場適用方式。既有合成 SOFT 公式可做驗收證據。若要改成臨床 HARD 或加入空腹時長，應另由醫療規則責任人核定。 | 規則負責人；05B 僅允許明確合成參數，必要時安排與動態核心分開驗證 |
| D06 目標、變動與推薦 | 核定首個動態策略、可接受的 FEASIBLE 條件、同分時是否偏好少移動，及剩餘等待／完工／逾時計量母體。貫徹依計畫顯示與重排候選推薦的不同來源，明訂等待與不可執行的提示。 | 排程及產品負責人；05B 前確認最小合成目標，05C 前確認推薦與差異計量 |
| D07 授權與審計 | 核定基準計畫讀取身分、Staff／Patient 資料範圍、證據查詢權限、撤銷、版本保留與候選是否可被人工採用。展示用白名單、短期工作和 NOT_PUBLISHED；正式來源維持 ACCESS_DENIED。 | 身分與資料治理責任人；05D 前核定展示授權，正式能力另走 Roadmap |

## 既有規格的適用範圍與差異

- **時間與模式。** v0.2 的 strict reader 與 Java 獨立驗算限初排，現行驗算還要求 Visit 為 PLANNED。V2 Visit 共用列舉與資料模型包含 CHECKED_IN，V2.1 資料字典也預留 actual/manual。保留兩份證據，提議以新動態 profile 接受有可信到場及執行證據的合成在場 Visit。05B 的確切 Visit 狀態支援範圍需與 D01 一併核定。 [初排 Java 驗算](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/contract/SchedulerIndependentResultValidator.java) · [共用列舉](../contracts/v2-enums.json) · [V2.1 預留](../phase-02a/02-v2-schema-and-erd.md)
- **同位置移動。** v0.2 wire 要求明確的同點 self-edge；現有 DDL 的 TRAVEL_TIME EDGE 限起終點不同。合成資料可明列符合 wire 的 self-edge；正式投影需另取得可核查的同點移動時間或調整來源模型，仍保留兩邊約束。 [v0.2 移動約束](28_scheduler_unified_contract_proposal.md) · [資料模型與限制](../phase-02a/07-final-design-validation.md)
- **排程核准與暫存。** Phase 02A 預留 PUBLISHED、ACTIVE_PLAN_RUN_ID 與計畫父子版本；V2.0 DDL 排除這些項目，第四階段的展示回應是 NOT_PUBLISHED。動態展示用合成基準；正式依已核准計畫查下一站需要真正的權威讀取端。 [V2.0 DDL 排除項](../phase-02b/05-final-sql-review.md) · [第四階段展示契約](v2_1_stage04_scheduler_demo.md)
- **預計結束與原始完成。** 舊 WS2 可提供完成紀錄，沒有同等的 V2 LIVE 開始與站點證據。保留原歷史紀錄。若硬約束需要缺失的 START 或移動需要缺失位置，案例應阻擋。 [V2 設計審查](../phase-02a/06-design-review.md)
- **進度摘要與 Chrome 證據。** HEAD 的 PROJECT_STATUS 仍記「待 Chrome 複驗」。工作樹已有第四階段驗收報告的三項補記。05A 依本輪使用者確認及驗收報告作為第四階段已審核的依據，保留現有專案摘要供日後更新。 [專案狀態](../../../PROJECT_STATUS.md) · [驗收報告](v2_1_stage04_scheduler_demo_acceptance.md)

## 05B 開工門檻

05A 文件已提供可審查的版本、狀態處理、凍結快照、拒絕語意及合成案例。進入 05B 前須人工核定 D01、所選合成策略與固定占用語意、S01–S12 的預期，以及是否採用對未決政策一律阻擋的切片。再確認初排相容、無資料發布、正式環境隔離的驗收界線。若核定這個範圍，05B 可使用固定合成來源，正式身分、事件入口、資料表、臨床例外與正式發布均依原 Roadmap 另審。05A 停在人工審核。

[動態契約](v2_1_stage05a_dynamic_rescheduling_contract.md) · [狀態矩陣](v2_1_stage05a_state_observation_matrix.md) · [合成案例](v2_1_stage05a_scenario_test_plan.md) · [正式整合 Roadmap](scheduler_v02_formal_integration_roadmap.md)

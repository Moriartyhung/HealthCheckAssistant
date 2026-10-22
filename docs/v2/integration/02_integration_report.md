# V2.0 Git 整合報告

日期：2026-10-22（Asia/Taipei）。初次整合只整理副本，未暫存或提交。本輪已核准最終審查後建立一次本機 Commit；未核准推送或修改遠端。

## 結論與提交前阻礙

截至 Phase 02E-7 的程式、測試與設計文件已選擇性整合並完成先前的本機離線建置／測試；本次資料整理只重跑受影響範圍，見[測試資料整理](03_test_data_cleanup.md)。Phase 02F 與 V2.1 OR-Tools 未開始。**本輪已取得限定範圍人工確認，允許通過最終掃描及暫存審查後建立一次本機 Commit；不核准 push。** 精確證據及更正見[提交前核准](04_precommit_approval.md)。工作樹掃描乾淨不等於歷史安全。

| 項目 | 實際結果 | 必須由 owner 完成 |
|---|---|---|
| B01 舊 Git 歷史敏感資訊 | 範例檔告警為佔位文字；精確解析證實兩個 API 測試的歷史密碼設定為空值，前次未知固定值分類已更正 | 使用者確認 v2_test 密碼未用於其他服務；本輪不讀取、不驗證登入。若最終掃描出現其他未知真實憑證則停止；不重寫歷史 |
| B02 受檢者資料來源 | 目前資料已替換為新虛構姓名；使用者確認 V1 原有兩筆為自行編造，V2／後續不使用真人資料；未知 fixture 持續排除 | 本次依使用者明確範圍登錄確認，不泛稱所有未知舊資料合成；未知 fixture 不加入提交 |

Private Repository 與新增 .gitignore 不會使舊提交中的秘密消失。邀請同學前仍須審查分享範圍與私人 Repository 權限，不要求同學取得正式 Oracle 帳密。

## 範圍與保留證據

- 來源：`D:\HealthCheckAssistant_V1_Latest`，全程未修改。交付檔案範圍的 SHA256 基線 427 檔，最後重查新增／修改／刪除均 0；不含被排除的依賴、產物與本機工具快取。
- 目標：`D:\HealthCheckAssistant_Git_Integration`；分支 `integration/v2-phase02e7`。
- HEAD／main／origin/main 保持 `c4212428fa47abd4c455064d66e01d49b6867aee`；`v1.0` 指向 `6fc0b7525dad66f01b82a11c4fabbbd4f72eeda4`；不是 shallow clone。
- 沒有 tracked 檔案刪除、沒有 index 變更；未執行 git add、commit、push、merge、reset、clean，未改 tag／歷史。
- `mobile-app/` 與 V1 Schema 對 HEAD 無變更；兩份 V1 seed 在本次資料整理中僅替換姓名與增加來源註記，ID／關聯／DDL 不變。Android 本輪未重建。
- 初次整合時 backend/src 131 檔、frontend/src 51 檔與 frontend/public 1 檔均對照來源；本次僅在另列的測試及 Mock store 作授權資料替換。保留原 V1 及已完成 V2，沒有整包覆蓋或鏡像刪除。
- 18 份 `V2000_*.sql`（原版、正式版、隔離版）與來源 SHA256 全相同；正式版仍定義 22 張表及 20 個 Sequence。沒有變更 Oracle 定義或建立 V2.1 排程表。

## 共用檔案如何合併

| 檔案 | 處理 |
|---|---|
| .gitignore | 以 Git main 為底保留發布／Android 排除項，再加入來源與本機稽核、環境、匯出檔排除；不是拿較舊來源覆蓋 |
| README.md | 保留 main 的 V1.1 成果、Android 與既有驗收，補 V2 E7 及合作指引，刪除已過時的未實作 V2 描述 |
| PROJECT_STATUS.md | 頂端標明 E7 與本次阻礙，E6 與 V1 進度以歷史紀錄保留 |
| backend/pom.xml | 納入 V2 認證所需依賴，採來源已驗收版本並通過完整隔離測試 |
| HealthCheckAssistantApplication.java | 納入 V2 Security 組態匯入，保留 V1 啟動與掃描範圍 |
| ApplicationSmokeTest.java | 納入 V2 API 及安全隔離測試；不啟動正式 Oracle |
| frontend/src/App.tsx | 加入規則與場次唯讀頁路由／導航，保留 V1 原有頁面 |
| frontend/vite.config.ts | V2 proxy 先匹配，V1 proxy 保留；沒有把 V2 改寫成 V1 |

## 敏感資訊與操作模板

目前工作樹的啟動說明已改為本機安全輸入與環境變數，沒有明文密碼；backend/.env.example 的三個值留白，不自動載入。任何 VITE_* 均不得放秘密。Basic 認證、記憶體帳密及預設關閉的寫入機制保留，沒有繞過認證。

以下六個檔案的既填核准、操作者、變更／佐證參照或環境確認值改成未核准模板；各自 guard 仍要求明確人工核准，不沿用過去核准。

- `docs/v2/phase-02b/00_driver_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/01_test_settings_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/admin/01_admin_settings_DRAFT.sql`
- `docs/v2/phase-02b/production/01_production_approval.sql`
- `docs/v2/phase-02b/production/04_admin_review_confirmation.sql`
- `docs/v2/phase-02c/01_import_settings.sql`

核准值為 NOT_APPROVED、風險接受為 NOT_ACCEPTED、隔離確認為 NOT_CONFIRMED、DBA 審查為 NOT_REVIEWED，參照與待填環境值為 UNSET，依各檔原有鍵存在情況處理。原本歷史驗收文件與 hash 是當時證據，不是此次重設模板後的 hash 或重新部署驗證；此次完全沒有執行 SQL。

## 排除及待人工確認

- `docs/v2/phase-02b/health-check-test/12_v1_fixture_TEST.sql`：含 3 筆 PATIENT INSERT，未能確認來源，**未複製**。隔離測試 driver 仍引用此檔，因此該組腳本不完整，不可直接執行；須人工確認／另案補合成 fixture，不能改 driver 靜默跳過必要資料。
- 未複製 `_integration/`、`.tools/`、本機環境檔、憑證、原始日誌／稽核紀錄及任何不明匯出；未帶入來源 node_modules、target、dist 等產物。
- 本輪產生的測試／掃描紀錄置於被忽略的 `.integration-private/`，依賴與建置產物也被忽略，不列入提交。
- 既有 tracked V1 seed／Mock 的工作樹姓名本次已替換；舊 Git 歷史仍保留舊資料；本輪使用者已確認 V1 原有兩筆為自行編造，未知 fixture 仍排除。
- 保留老師 checkpoint、Phase 02A～02E、Oracle DDL／匯入／驗證 SQL 與 E6 受控工具；既有人工驗收紀錄不等於本輪再次驗證 Oracle。

## 初次整合驗證結果（歷史證據）

以下 401／78／53 是先前整合實測，不是此次再次執行。此次只重跑後端 64、前端 26 個受影響案例，詳見[資料整理紀錄](03_test_data_cleanup.md)。

| 檢查 | 本輪結果 | 限制 |
|---|---|---|
| Frontend 安裝 | npm ci --ignore-scripts --no-audit --no-fund 完成 | 使用 lockfile，不執行安裝 scripts |
| Frontend Vitest | 12 個測試檔、78 測試通過 | Mock／合成資料，不打真 API |
| Frontend build | TypeScript 與 Vite 正式建置成功 | 不宣稱真瀏覽器或 Oracle E2E |
| Backend Java17 package | 401 測試，0 failure、0 error、0 skipped，BUILD SUCCESS | 使用 *Test selector；36 份 Surefire 報告，不執行 *OracleIT |
| PowerShell 工具 | 53 個離線案例通過（Windows PowerShell 5.1） | 未執行正式 Submit，未測正在運行的 API；本輪未重跑 PowerShell7 |
| 專用秘密掃描 | Gitleaks 8.30.1，最終工作樹 exit0／0 finding | 官方 release checksum 核對，default rules 加 DB literal 規則；掃描不能證明所有秘密皆不存在 |
| Git 歷史掃描 | --all，存在風險，exit1 | 僅本機 redacted 報告，不輸出秘密；有效性未知，列 B01 |
| 保留驗證 | 來源基線、18 份 DDL、V1／Android、index／HEAD／tag 檢查 | Android 本輪不編譯；不連線 Oracle |

Backend 子程序使用不可連線的 OFFLINE datasource、合成佔位設定、sql.init.mode=never，停用本機認證／寫入啟用值；不讀取或繼承正式秘密來做測試。沒有啟動或停止既有 Spring Boot，沒有正式 HTTP 寫入或資料庫存取。

本次最終工作樹秘密掃描：Gitleaks 8.30.1 exit 0，0 finding；歷史告警的精確重分類與仍待人工確認項目見資料整理紀錄。

秘密掃描初次在範本中發現一處候選值，已將當前範本留白後重掃通過；不假定舊值是假資料或已失效。掃描報告完整 redact，禁止把原始秘密、Authorization、密碼或個資貼進 PR。

## 下一步（本輪不執行）

1. 人工確認已記錄於 04；本輪完成最終工作樹／歷史／暫存檢查後，僅建立一次指定的本機 Commit。
2. 不推送；需使用者另外核准後才開始 GitHub 推送／Pull Request。
3. 再由 owner 核准推送 integration 分支、開 Pull Request，另一位同學審查；不直接推 main，不自動部署。
4. 同學以功能分支開發 React，跑 Vitest／build，不需正式 Oracle。現有 dev:mock 僅覆蓋 V1，V2 瀏覽器離線預覽尚需另案設計，不得降低認證來補足。

操作說明見 [共同開發指南](../../collaboration/README.md)。本輪完成本機 Commit 後停止；未開發 Phase 02F、寫入流程或 V2.1。

## 完整 Git 工作樹交付清單

本次明確提交清單共 221 檔：新增 196、內容修改 25，無刪除。以下清單供本次一次本機 Commit 使用，未核准 push。

- `.gitignore`
- `.gitleaks.toml`
- `PROJECT_STATUS.md`
- `README.md`
- `backend/.env.example`
- `backend/pom.xml`
- `backend/src/main/java/com/healthcheckassistant/HealthCheckAssistantApplication.java`
- `backend/src/main/java/com/healthcheckassistant/v2/common/V2ApiException.java`
- `backend/src/main/java/com/healthcheckassistant/v2/common/V2ErrorResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/common/V2ExceptionHandler.java`
- `backend/src/main/java/com/healthcheckassistant/v2/common/V2JdbcValues.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/DefinitionController.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/DefinitionQueryService.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/DefinitionRepository.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/CheckpointResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/DefinitionListResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/ExamDefinitionResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/ExamRuleResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/LocationResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/OfferingResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/RulesetDetailResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/RulesetListResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/RulesetSummary.java`
- `backend/src/main/java/com/healthcheckassistant/v2/definition/dto/TravelTimeResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/SessionPreparationPolicy.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/V2Authorization.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/V2CsrfController.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/V2DraftSessionSecurityConfiguration.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/V2DraftSessionSettings.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/V2LocalIdentitySource.java`
- `backend/src/main/java/com/healthcheckassistant/v2/security/V2ReadonlyVerificationSecurityConfiguration.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionCommandController.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionCommandService.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionController.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionQuery.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionQueryService.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionRepository.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionSnapshot.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/SessionWriteRepository.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/dto/CreateDraftSessionRequest.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/dto/ReadinessBlocker.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/dto/ReadinessResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/dto/SessionListResponse.java`
- `backend/src/main/java/com/healthcheckassistant/v2/session/dto/SessionResponse.java`
- `backend/src/main/resources/application-v2-local-dev.yml`
- `backend/src/test/java/com/healthcheckassistant/admin/AdminControllerTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/AdminRepositoryTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/AdminServiceTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientArrangementApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientArrangementOracleIT.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientManagementApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientManagementOracleIT.java`
- `backend/src/test/java/com/healthcheckassistant/patient/ApplicationSmokeTest.java`
- `backend/src/test/java/com/healthcheckassistant/patient/PatientControllerTest.java`
- `backend/src/test/java/com/healthcheckassistant/patient/PatientRepositoryTest.java`
- `backend/src/test/java/com/healthcheckassistant/patient/PatientServiceTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/common/V2ExceptionHandlerTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/common/V2JdbcValuesTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/definition/DefinitionApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/definition/DefinitionQueryServiceTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/definition/DefinitionRepositoryTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/definition/TeacherFixture.java`
- `backend/src/test/java/com/healthcheckassistant/v2/security/V2DisabledAuthenticationTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/security/V2DraftSessionSettingsTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/security/V2LocalBasicAuthenticationTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/security/V2LocalIdentitySourceTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/security/V2TestEnvironmentInitializer.java`
- `backend/src/test/java/com/healthcheckassistant/v2/security/V2TestIdentity.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/CreateDraftSessionRequestTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/DraftSessionApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/SessionApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/SessionCommandServiceTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/SessionFixtures.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/SessionQueryServiceTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/SessionRepositoryTest.java`
- `backend/src/test/java/com/healthcheckassistant/v2/session/SessionWriteRepositoryTest.java`
- `backend/src/test/resources/v2/teacher-draft.json`
- `database/health_check_seed.sql`
- `docs/collaboration/README.md`
- `docs/v2/integration/01_integration_plan.md`
- `docs/v2/integration/02_integration_report.md`
- `docs/v2/integration/03_test_data_cleanup.md`
- `docs/v2/integration/04_precommit_approval.md`
- `docs/v2/phase-02a/01-v1-inventory.md`
- `docs/v2/phase-02a/02-v2-schema-and-erd.md`
- `docs/v2/phase-02a/03-migration-and-compatibility.md`
- `docs/v2/phase-02a/04-missing-inputs-and-risks.md`
- `docs/v2/phase-02a/06-design-review.md`
- `docs/v2/phase-02a/07-final-design-validation.md`
- `docs/v2/phase-02a/README.md`
- `docs/v2/phase-02b/00_driver_DRAFT.sql`
- `docs/v2/phase-02b/00_execution_guard.sql`
- `docs/v2/phase-02b/01-migration-plan.md`
- `docs/v2/phase-02b/02-object-manifest.md`
- `docs/v2/phase-02b/03-failure-and-recovery.md`
- `docs/v2/phase-02b/04-static-validation.md`
- `docs/v2/phase-02b/05-final-sql-review.md`
- `docs/v2/phase-02b/10_precheck_readonly.sql`
- `docs/v2/phase-02b/20_validate_schema_readonly.sql`
- `docs/v2/phase-02b/30_reconcile_v1_readonly.sql`
- `docs/v2/phase-02b/40_guard_diagnostics_readonly.sql`
- `docs/v2/phase-02b/README.md`
- `docs/v2/phase-02b/V2000_001_tables.sql`
- `docs/v2/phase-02b/V2000_002_keys.sql`
- `docs/v2/phase-02b/V2000_003_checks.sql`
- `docs/v2/phase-02b/V2000_004_foreign_keys.sql`
- `docs/v2/phase-02b/V2000_005_indexes.sql`
- `docs/v2/phase-02b/V2000_006_sequences.sql`
- `docs/v2/phase-02b/health-check-test/00-preparation-plan.md`
- `docs/v2/phase-02b/health-check-test/00_driver_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/00_execution_guard.sql`
- `docs/v2/phase-02b/health-check-test/01-owner-dependency-and-validation.md`
- `docs/v2/phase-02b/health-check-test/01_test_settings_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/02-test-result-template.md`
- `docs/v2/phase-02b/health-check-test/02_prepare_v1_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/03_capture_v1_before_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/04_validate_after_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/10_precheck_readonly.sql`
- `docs/v2/phase-02b/health-check-test/11_v1_schema_TEST.sql`
- `docs/v2/phase-02b/health-check-test/20_validate_schema_readonly.sql`
- `docs/v2/phase-02b/health-check-test/30_reconcile_v1_readonly.sql`
- `docs/v2/phase-02b/health-check-test/40_guard_diagnostics_readonly.sql`
- `docs/v2/phase-02b/health-check-test/50_validate_test_isolation_readonly.sql`
- `docs/v2/phase-02b/health-check-test/README.md`
- `docs/v2/phase-02b/health-check-test/V2000_001_tables.sql`
- `docs/v2/phase-02b/health-check-test/V2000_002_keys.sql`
- `docs/v2/phase-02b/health-check-test/V2000_003_checks.sql`
- `docs/v2/phase-02b/health-check-test/V2000_004_foreign_keys.sql`
- `docs/v2/phase-02b/health-check-test/V2000_005_indexes.sql`
- `docs/v2/phase-02b/health-check-test/V2000_006_sequences.sql`
- `docs/v2/phase-02b/health-check-test/admin/00_admin_guard.sql`
- `docs/v2/phase-02b/health-check-test/admin/00_inventory_readonly.sql`
- `docs/v2/phase-02b/health-check-test/admin/01_admin_settings_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/admin/02_create_test_user_DRAFT.sql`
- `docs/v2/phase-02b/health-check-test/admin/99_drop_test_user_DRAFT.sql`
- `docs/v2/phase-02b/production/00_driver_PRODUCTION.sql`
- `docs/v2/phase-02b/production/00_production_guard.sql`
- `docs/v2/phase-02b/production/01_production_approval.sql`
- `docs/v2/phase-02b/production/02_validate_PRODUCTION_readonly.sql`
- `docs/v2/phase-02b/production/03-source-hashes-and-validation.md`
- `docs/v2/phase-02b/production/04_admin_review_confirmation.sql`
- `docs/v2/phase-02b/production/05_admin_review_guard.sql`
- `docs/v2/phase-02b/production/06-precheck-privilege-fix.md`
- `docs/v2/phase-02b/production/10_precheck_readonly.sql`
- `docs/v2/phase-02b/production/README.md`
- `docs/v2/phase-02b/production/V2000_001_tables.sql`
- `docs/v2/phase-02b/production/V2000_002_keys.sql`
- `docs/v2/phase-02b/production/V2000_003_checks.sql`
- `docs/v2/phase-02b/production/V2000_004_foreign_keys.sql`
- `docs/v2/phase-02b/production/V2000_005_indexes.sql`
- `docs/v2/phase-02b/production/V2000_006_sequences.sql`
- `docs/v2/phase-02b/production/admin/10_environment_review_readonly.sql`
- `docs/v2/phase-02c/00-preparation-plan.md`
- `docs/v2/phase-02c/00_import_driver_DRAFT.sql`
- `docs/v2/phase-02c/01-source-manifest.md`
- `docs/v2/phase-02c/01_import_settings.sql`
- `docs/v2/phase-02c/02-rerun-and-failure.md`
- `docs/v2/phase-02c/02_import_guard.sql`
- `docs/v2/phase-02c/03-static-validation.md`
- `docs/v2/phase-02c/10_precheck_readonly.sql`
- `docs/v2/phase-02c/20_import_teacher_draft.sql`
- `docs/v2/phase-02c/30_validate_import_readonly.sql`
- `docs/v2/phase-02c/40_validate_driver_readonly.sql`
- `docs/v2/phase-02c/README.md`
- `docs/v2/phase-02d/01_backend_inventory.md`
- `docs/v2/phase-02d/02_api_design.md`
- `docs/v2/phase-02d/03_integration_plan.md`
- `docs/v2/phase-02d/04_compatibility_risks.md`
- `docs/v2/phase-02d/05_acceptance_plan.md`
- `docs/v2/phase-02d/06_readonly_api_implementation.md`
- `docs/v2/phase-02d/07_readonly_api_test_results.md`
- `docs/v2/phase-02d/08_oracle_readonly_integration_results.md`
- `docs/v2/phase-02d/09_readonly_auth_integration.md`
- `docs/v2/phase-02d/10_readonly_auth_test_results.md`
- `docs/v2/phase-02d/11_live_api_integration_results.md`
- `docs/v2/phase-02d/11_verify_live_readonly.ps1`
- `docs/v2/phase-02d/12_v2_rulesets_500_diagnosis.md`
- `docs/v2/phase-02e/01_frontend_integration.md`
- `docs/v2/phase-02e/02_frontend_test_results.md`
- `docs/v2/phase-02e/03_session_visit_design.md`
- `docs/v2/phase-02e/04_session_visit_api_plan.md`
- `docs/v2/phase-02e/05_session_visit_ui_plan.md`
- `docs/v2/phase-02e/06_session_visit_risks.md`
- `docs/v2/phase-02e/07_session_visit_acceptance.md`
- `docs/v2/phase-02e/08_session_readonly_implementation.md`
- `docs/v2/phase-02e/09_session_readonly_test_results.md`
- `docs/v2/phase-02e/10_draft_session_write_design.md`
- `docs/v2/phase-02e/11_draft_session_security_review.md`
- `docs/v2/phase-02e/12_draft_session_acceptance_plan.md`
- `docs/v2/phase-02e/13_draft_session_implementation.md`
- `docs/v2/phase-02e/14_draft_session_test_results.md`
- `docs/v2/phase-02e/15_draft_session_safety_acceptance_preparation.md`
- `docs/v2/phase-02e/16_controlled_write_acceptance.md`
- `docs/v2/phase-02e/17_session_frontend_implementation.md`
- `docs/v2/phase-02e/18_session_frontend_test_results.md`
- `docs/v2/phase-02e/controlled-write/10_before_readonly.sql`
- `docs/v2/phase-02e/controlled-write/20_after_readonly.sql`
- `docs/v2/phase-02e/controlled-write/DraftSessionAcceptance.psm1`
- `docs/v2/phase-02e/controlled-write/Invoke-DraftSessionAcceptance.ps1`
- `docs/v2/phase-02e/controlled-write/Test-DraftSessionAcceptanceOffline.ps1`
- `docs/v2/reference/checkpoint_utf8.txt`
- `frontend/src/App.tsx`
- `frontend/src/api/v2ReadonlyApi.test.ts`
- `frontend/src/api/v2ReadonlyApi.ts`
- `frontend/src/api/v2SessionApi.test.ts`
- `frontend/src/api/v2SessionApi.ts`
- `frontend/src/config/v2Proxy.test.ts`
- `frontend/src/mocks/store.ts`
- `frontend/src/pages/admin/PatientArrangement.test.tsx`
- `frontend/src/pages/admin/PatientManagement.test.tsx`
- `frontend/src/pages/admin/V2ReadonlyPage.test.tsx`
- `frontend/src/pages/admin/V2ReadonlyPage.tsx`
- `frontend/src/pages/admin/V2SessionsPage.test.tsx`
- `frontend/src/pages/admin/V2SessionsPage.tsx`
- `frontend/src/pages/admin/v2Readonly.css`
- `frontend/src/pages/admin/v2Sessions.css`
- `frontend/src/test/sessionFixture.ts`
- `frontend/src/test/v2Fixture.ts`
- `frontend/vite.config.ts`
- `health_check_seed.sql`
- `啟動方式.txt`

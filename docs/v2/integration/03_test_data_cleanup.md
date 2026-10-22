# 提交前測試資料整理

日期：2026-10-22。只修改 Git 整合副本；沒有 Oracle 連線、SQL 執行、正式 HTTP 請求、Git 暫存／提交／推送或歷史修改。

## 本次替換

- 兩份 V1 seed 的兩筆 PATIENT_NAME 已改為本次新建的「虛構受檢」名稱；保留原測試代碼作關聯鍵及全部 PATIENT_EXAM 關聯，不沿用舊名稱，也不宣稱舊名稱來自合成資料。
- Mock store 與前後端測試的對應名稱、輸入與斷言同步替換。共使用 13 個新虛構名稱變體。通用欄位文字「姓名」、「受檢者」、「檢查」不是識別個人資料，保留；空白、超長、SQL 注入等負向測試輸入與原斷言覆蓋保留。
- 根目錄與 database seed 保持原 Big5／CP950 編碼，兩份位元一致。靜態比較排除姓名與新增註解後，所有 SQL 結構、ID、非姓名欄位及關聯完全相同；沒有執行 SQL。
- PatientManagementApiTest 與 PatientArrangementApiTest 僅在 src/test 的 SpringBootTest 設定使用明確 unused-test-placeholder，加入 127.0.0.1:1/OFFLINE datasource 與 sql.init.mode=never；JdbcTemplate 與交易管理器已 Mock。不更動 application.yml、不將測試值加入 src/main／正式環境設定。
- OracleIT 的受檢者名稱也改為新虛構文字，但本輪只由 Maven test-compile 編譯，沒有執行這兩個 opt-in 真庫測試，不能宣稱真庫驗證通過。
- 12_v1_fixture_TEST.sql 仍不存在於副本，並新增精確 .gitignore 排除項；沒有跳過 driver 的必要檢查。隔離測試 driver 仍不完整，不可直接執行。

## 修改資料檔案

- `health_check_seed.sql`
- `database/health_check_seed.sql`
- `frontend/src/mocks/store.ts`
- `backend/src/test/java/com/healthcheckassistant/admin/AdminControllerTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/AdminRepositoryTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/AdminServiceTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientArrangementApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientArrangementOracleIT.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientManagementApiTest.java`
- `backend/src/test/java/com/healthcheckassistant/admin/PatientManagementOracleIT.java`
- `backend/src/test/java/com/healthcheckassistant/patient/PatientControllerTest.java`
- `backend/src/test/java/com/healthcheckassistant/patient/PatientRepositoryTest.java`
- `backend/src/test/java/com/healthcheckassistant/patient/PatientServiceTest.java`
- `frontend/src/api/v2ReadonlyApi.test.ts`
- `frontend/src/pages/admin/PatientArrangement.test.tsx`
- `frontend/src/pages/admin/PatientManagement.test.tsx`

## 必要測試結果

- Backend：只選 10 個受影響／關聯測試類別，64 個案例通過，0 failures／errors／skipped。所有測試使用 Mock 及 OFFLINE datasource；沒有跑 *OracleIT。
- Frontend：5 個受影響／Mock 關聯測試檔，26 個案例通過。未執行整套 78 測試或正式建置。
- 第一次前端驗證發現名稱替換誤觸 UI 標籤；已恢復通用標籤、同步資料與嵌入斷言後重跑同一組通過。沒有刪除測試或放寬斷言。
- 靜態 seed 結構／關聯核對通過。最終專用秘密掃描與 Git 差異結果記錄於整合報告。

## 工作樹與歷史的界線

工作樹的待確認姓名資料已換成本次新建資料；沒有據此聲明既有 Git 歷史的舊受檢者資料為虛構。

本機歷史可達 3 個 Commit。歷史掃描在 backend/.env.example:3 的告警已人工分類為範例佔位文字；歷史啟動說明使用安全輸入。兩個 Java API 測試的歷史固定值首次加入於 c4212428fa47abd4c455064d66e01d49b6867aee，雖用於 Mock 測試，無法證明從未在真實帳號使用。舊 seed／Mock 首次加入於 6fc0b7525dad66f01b82a11c4fabbbd4f72eeda4，來源仍未知。

仍須由 owner 確認歷史固定值及範例值未用作真實憑證，或已完成必要更換；不得測試登入驗證。舊受檢者資料的來源或後續歷史分享處置也須由 owner 確認。本次未重寫歷史，替換目前檔案不能消除既有歷史。

目前工作樹整理本身已完成，歷史人工確認未關閉，因此不宣告完全解除提交阻礙。原始 V2 專案與正式 Oracle 均未變更。

## 後續人工確認與精確更正

本輪已完成指定範圍人工確認；精確解析發現前述兩處歷史 password 設定實為空值，不是未知固定密碼。上方保留當時審核狀態，最終判定以 [04 提交前核准](04_precommit_approval.md) 為準。使用者確認 V1 原有兩筆為自行編造、V2 與後續不使用真人資料；未知 fixture 仍排除。本機 Commit 可在最終掃描及暫存檢查後建立，push 未核准。

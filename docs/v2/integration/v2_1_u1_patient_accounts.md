# V2.1 U1｜合成受檢者測試帳號

狀態：`DONE / PASS`（2026-12-02 22:12 驗收，分支 `feature/v2-patient-accounts`，接在 U2 `feature/v2-scheduling-progress` 的 `30e3683` 之後；實作 commit `77f0d50`）。

## 1. 結果

本機整合展示的 100 位合成受檢者，每一位都用**自己的帳號**登入，只看得到自己的健檢進度：

| 項目 | 內容 |
| --- | --- |
| 帳號 | 受檢者代碼本身，例如 `P001`～`P100`（大寫 P 加三位數字） |
| 密碼 | 100 個帳號共用一組展示密碼，由環境變數 `V2_DEMO_PATIENT_PASSWORD` 提供（12～256 字元），不寫入任何檔案 |
| 身分來源 | 伺服器依登入帳號決定回傳哪位受檢者；用戶端不能指定受檢者代碼 |
| Web | `/patient` 改為獨立的受檢者登入頁，不再放在工作人員／管理者的展示連線之下 |
| Patient App（Debug 版整合展示） | 以同一組受檢者帳號登入，讀取同一份資料 |
| 取消 | 受檢者端的「全員選擇清單」（Web 下拉選單、App 的可用代碼範圍與目錄查詢） |

Web 與 Patient App 共用同一個身分與同一份資料模型：Web 讀 `GET /api/v2/scheduler-demo/integrated/me`，App 讀 `GET /api/v2/scheduler-demo/integrated/mobile/me`（App 另加固定的 `X-HC-Demo-Client` 標頭），兩者回傳內容相同。

## 2. 啟用方式

預設關閉。啟動本機後端前，在同一個 PowerShell 視窗設定：

```powershell
$env:V2_DEMO_PATIENT_ACCOUNTS_ENABLED = 'true'
$env:V2_DEMO_PATIENT_PASSWORD = Read-Host '受檢者展示密碼（12 字元以上）'
```

其餘條件與既有整合展示相同：`v2-local-dev` profile、`V2_SCHEDULER_INTEGRATED_ENABLED=true`、只綁定 loopback、停用 forwarded headers。條件不符時後端拒絕啟動，不會改用其他設定。工作人員與管理者的本機展示帳號不能取 `P001` 這類受檢者格式的名稱。

## 3. 存取範圍

| 帳號 | 可以 | 不可以 |
| --- | --- | --- |
| 受檢者（`P001` 等） | 讀自己的 `/integrated/me`、`/integrated/mobile/me` | 整體畫面 `/integrated`、目錄、其他受檢者、站點、WS1／WS2、初排與套用、CSRF、排程演算法分析，以及展示以外的任何 API |
| 工作人員、管理者 | 原有的全部展示功能 | `/me`（回 403；他們不是受檢者） |

- 密碼錯誤、代碼不屬於本場次、或代碼不是大寫格式，都回 401，不透露是哪一項錯誤。
- 伺服器只在記憶體保存密碼的 SHA-256 摘要，以固定時間比較；100 個用戶端每秒查詢也不會有額外負擔。這只適用於只綁定 loopback 的合成展示。
- 帳密只存在瀏覽器分頁或 App 的記憶體；登出、關閉頁面即清除。

## 4. 實作

| 位置 | 內容 |
| --- | --- |
| 後端 `security/DemoPatientAccounts` | 開關、密碼與啟動條件檢查 |
| 後端 `security/DemoPatientAuthenticationProvider`、`DemoPatientDirectory` | 受檢者帳號驗證；帳號必須是本場次的受檢者 |
| 後端 `SchedulerDemoSecurityConfiguration` | 開啟時把受檢者驗證加在既有本機帳號之前；`/me` 只允許受檢者角色，其他路徑維持原本的角色規則 |
| 後端 `IntegratedDemoController` | `GET /integrated/me`、`GET /integrated/mobile/me`，回傳既有的受檢者資料模型 |
| Web `IntegratedPatientPage` | 受檢者登入、每秒查詢自己的資料、顯示下一站、待完成與已完成項目、選做項目與 U2 排程進度、登出 |
| Web `PatientPage` | 只保留 V1 頁面（未開啟整合展示時），移除展示模式的全員選單 |
| Patient App | `IntegratedDemoClient.me()` 取代目錄與指定受檢者查詢；登入畫面改為受檢者代碼與展示密碼 |

既有資料模型、排程演算法與 Staff App 都沒有改變。

## 5. 驗收

| 測試 | 內容 |
| --- | --- |
| `DemoPatientAccountsTest` | 開關、啟動條件、密碼長度、受檢者格式的本機帳號被拒；驗證器對正確、錯誤密碼、本場次以外的代碼、小寫代碼的處理 |
| `IntegratedDemoPatientAccountTest` | P001、P002 各自登入，Web 與 App 路徑回傳相同且只含自己的資料；錯誤密碼、不存在的代碼、小寫、未登入都是 401；受檢者讀整體畫面、目錄、其他受檢者、站點、WS1 都是 403；工作人員讀 `/me` 是 403 |
| `IntegratedMobileApiTest` 新增 | 沒有開啟受檢者帳號時，受檢者無法登入 |
| Web `IntegratedPatientPage.test.tsx` | 登入後只呼叫 `/integrated/me`、沒有選單；代碼轉大寫、非受檢者格式不送出；錯誤密碼；回傳別人的資料被拒；重排失敗時暫停指引；顯示排程進度並可登出；未開啟展示時仍是 V1 頁面 |
| Web 既有測試調整 | 三角色流程改為工作人員與管理者共用連線，受檢者頁另行登入；100 人規模與總覽測試改以 P042 帳號登入 |
| Patient App | `IntegratedDemoClientTest`、`PatientIntegratedViewModelTest` 改為受檢者登入與 `mobile/me` |
| 既有測試 | Java 全回歸（Oracle IT 全部略過）、Web 測試與建置、兩個 App 的單元測試與 Debug APK |

選擇性的真實後端 Web 測試（`HC_SYNTHETIC_ROLES_PORT`）現在另外需要 `HC_SYNTHETIC_ROLES_PATIENT_PASSWORD`，以受檢者帳號讀取下一站。

### 驗收結果（2026-12-02）

| 項目 | 結果 |
| --- | --- |
| U1 相關 Java 測試（含 `IntegratedDemoTest`） | 通過 |
| Java 全回歸 | 121 個測試類別、1,526 項：0 失敗、0 錯誤、3 略過；Oracle IT 全部略過，未連線 Oracle |
| Web 測試 | 32 個檔案、301 項通過、1 項略過（選擇性的真實後端測試） |
| Web 建置 | 通過 |
| Staff App | 61 項通過，Debug APK 建置成功 |
| Patient App | 48 項通過，Debug APK 建置成功 |

前兩輪驗收各有一項既有的 Python 求解器測試失敗：`IntegratedDemoTest` 求解器回傳 `SOLVER_ERROR`，`PythonSubprocessSolverAdapterTest` 在 Windows 無法刪除暫存資料夾。兩者都不在 U1 修改範圍，第三輪未修改它們即通過，判定為本機 Python 子程序的偶發問題。另修正兩個新測試的時序：受檢者頁是延遲載入，測試改為等頁面出現後再檢查網址與內容。

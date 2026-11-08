# Visit／Task 跨平台契約修正與驗證

日期：2026-11-08，Asia/Taipei。
基底：PR #8 已合併的 main 6d3a5495c21d46b52e0babbb118ba67f3e9d4bbd。
分支：feature/v2-visit-task-contract-alignment。本輪不 Commit、Push 或建立 PR。

## 範圍與實作順序

1. 確認原工作目錄乾淨，fetch 後查證 PR #8 為 MERGED；將本機 main 僅以 fast-forward 更新，再建立指定新分支。
2. 以後端 VisitReadController、VisitReadService、VisitReadPage、VisitListResponse、TaskListResponse 與 F2 合成範例為唯一既有契約；不變更後端。
3. 三端先補契約回歸測試，再實作分頁 envelope、父資源驗證與畫面 adapter。Android 舊 patientId query、非法 ID 與 Web 單筆 Visit API 依賴均有觀察到修正前的失敗案例。Swift 工具不存在，iOS 無法執行 red/green。
4. 驗證受影響的 Web 與 Android 測試／建置及正式／Demo 隔離；iOS 僅能靜態核對。
5. 獨立唯讀程式審查未發現阻擋問題；核對保護來源與 Git diff，不進行交付操作。

## 正式契約與修正方式

正式 GET 僅為 /api/v2/sessions/{sessionId}/visits 與 /api/v2/visits/{visitId}/tasks。
page 預設 0、範圍 0..2147483647；size 預設 20、範圍 1..100。不得傳 patientId query。
Visit envelope 保留 sessionId、rulesetId、versionCode、items、total、page、size；Task envelope 另有 visitId。
ID、rowVersion 與 occurrenceNo 保持字串，required 保持 Boolean，nullable 時間保持字串或 null，不轉成浮點 ID 或自行補值。

### React Web

VisitRepository 分開回傳 VisitPage 與 TaskPage。Visit 本身不嵌入 tasks；visitReadAdapter 明確組合畫面 VisitDetail。
有選定場次時，詳情從經驗證的 Visit 分頁尋找目標，不依賴後端尚未提供的單筆 GET /visits/{id}；找不到回 404。
無場次的既有 Demo 連結仍可使用記憶體 getVisit；正式 getVisit 仍拒絕且不送請求。
adapter 核對場次／規則／版本、Task 的 Visit 關係及所選 Visit 的病人綁定；不從 Task 推造 patientId。
多頁組裝拒絕重複 ID、缺頁、不完整頁、page／size 回傳不符、total／context 變動，不回傳部分成功。
端點狀態改分 backendImplemented 與 frontendAvailable；Visit／Task 為後端已實作、正式 Web 未開放。正式 Http Repository 仍立即 NOT_AVAILABLE，不呼叫 reader、fetch 或 Demo fallback。

### Android Patient／Staff

兩套 Retrofit 介面移除 patientId query，加入 page／size，使用 V2VisitPage 與 V2TaskPage 專用 envelope。
純分頁驗證與 nextPage 明確提供後續頁面導航，不把第一頁陣列當完整清單。
每頁保留原始 metadata，驗證 session／ruleset／version；Task 另綁定可信所選 Visit 及預期 patientId，送出前就拒絕錯誤選取。
新 Gson adapter 阻擋缺失欄位、數字 ID 被轉字串、缺失或被強制轉型的 required、非法分頁；正式 ID 檢查為 1～19 位正十進位字串，patientId 仍是一般字串。
合成傳輸僅用於隔離契約測試；正式 Remote Repository 的 Visit／Task 拒絕流程及 NoTrustedV2Auth 未變更。

### iOS Patient／Staff

新增 listVisitPage／listTaskPage，保留既有 V2VisitList／V2TaskList envelope。
既有陣列便利方法逐頁取得全部 Visit／Task，拒絕可觀察的 metadata 漂移、重複 ID 與無進展，不再靜默只取第一頁。
已知 Visit／Session 的 overload 核對父資源與版本，loader 使用已知 context；病人 findVisits 仍不提供正式查詢，也不由 patientId 推導場次結果。
Remote、Debug Demo 與 Scenario 六個 conformances 均已補分頁方法。NoTrustedV2Auth、未授權時不建立 transport、Debug 隔離及 golden fixtures 不變。
新增 V2PaginationTests 共 15 個測試方法（14 個一般、1 個 DEBUG），未在本機執行。

## 本輪驗證

| 項目 | 結果 |
|---|---|
| Web 受影響測試 | 9 個檔案、120 項通過；含四份未修改 F2 範例、第一／多頁、空列表、邊界、父資源錯配、401／403／404／409、正式拒絕及 Demo 隔離 |
| Web 型別檢查 | 最後補測試後 tsc -b 成功 |
| Web 建置 | npm run build 與 npm run build -- --mode demo 成功；後續只有測試檔增補 |
| Web 正式 bundle | 未包含所掃描的 Demo 種子／banner 標記；共用頁既有 DEMO-V1 輸入提示文字仍存在，不是 Demo fixture 或模組洩漏 |
| Android Patient | Debug 31、Release 20 項通過 |
| Android Staff | Debug 37、Release 25 項通過 |
| Android 新契約案例 | 每套 App 新增 10 項，均在 Debug／Release 執行；零失敗、錯誤或略過 |
| Android Debug APK | 兩套均成功 |
| Android Release APK | 兩套 unsigned APK 成功，但明確排除三個 lint task，不能視為完整 Release 驗證 |
| Android Demo 隔離 | APK DEX 指定類別／種子標記在 Debug 可找到、Release 未找到 |
| iOS | 靜態審查與 diff whitespace 檢查；本機無 swift／xcodebuild，未執行 Swift Package、Xcode、Simulator 或 Release 二進位驗證 |
| 後端／Schema／V1 | 沒有變更，不重跑歷史後端測試；未連線 Oracle、執行 Migration 或建立 Visit／Task |

Web 最終測試紀錄在未追蹤的 .integration-private/visit-task-web-final-tests.log。

Android 驗證使用 cached Gradle／SDK 與 --offline。一般 assembleRelease 因未快取 com.android.tools.lint:lint-gradle:31.13.0 無法完成；
為驗證程式編譯及打包，命令列額外指定 -x lintVitalAnalyzeRelease -x lintVitalReportRelease -x lintVitalRelease。
沒有修改 Gradle 設定或下載依賴。一般 Release lint 必須在具備套件快取的環境補驗。

## 剩餘限制

- iOS 新程式與 15 個測試需在 Mac／Swift 工具環境實際編譯與執行；本文件不引用舊 PR #7 測試為本輪成功證據。
- Android 標準 Release lint 尚未完成；unsigned APK 打包成功不能取代它。
- 後端每頁為獨立 SELECT snapshot，沒有跨頁 snapshot token；adapter 僅能拒絕觀察到的變動，無法保證跨頁原子快照。
- iOS／Android Session 列表既有第一頁便利方法不在本次 Visit／Task 範圍。
- 正式身分來源、個人需求核定、V1／V2 writer 隔離仍未完成；正式 Visit／Task 讀取與 V2 營運寫入均未開啟。
- 掃描未發現高可信秘密、真實個資或交付差異中的建置產物；建置輸出僅存在既有忽略目錄。這不是對整個歷史版本庫的全面鑑識。

## 變更檔案清單

以下 38 個程式／測試檔，加本文件共 39 個預期變更：

- frontend/src/api/v2/httpVisitRepository.test.ts
- frontend/src/api/v2/httpVisitRepository.ts
- frontend/src/api/v2/plannedEndpoints.ts
- frontend/src/api/v2/v2Errors.test.ts
- frontend/src/api/v2/v2Errors.ts
- frontend/src/api/v2/visitReadAdapter.test.ts
- frontend/src/api/v2/visitReadAdapter.ts
- frontend/src/api/v2/visitRepository.ts
- frontend/src/demo/v2/demoVisitRepository.test.ts
- frontend/src/demo/v2/demoVisitRepository.ts
- frontend/src/pages/admin/V2VisitsPage.test.tsx
- frontend/src/pages/admin/V2VisitsPage.tsx
- frontend/src/pages/v2/visit/StationPage.tsx
- frontend/src/pages/v2/visit/visitContext.ts
- frontend/src/pages/v2/visit/VisitDetailPage.tsx
- frontend/src/pages/v2/visit/VisitListPage.tsx
- frontend/src/pages/v2/visit/VisitWorkspace.test.tsx
- frontend/src/types/v2Visit.ts
- ios-app/HealthCheckCore/Sources/HealthCheckCore/Demo/DemoScenario.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/Demo/InMemoryPatientV2Repository.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/Demo/InMemoryStaffV2Repository.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/Demo/StaffDemoController.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/V2/PatientV2Loader.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/V2/PatientV2Repository.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/V2/StaffV2Repository.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/V2/V2Pagination.swift
- ios-app/HealthCheckCore/Sources/HealthCheckCore/V2/V2ReadClient.swift
- ios-app/HealthCheckCore/Tests/HealthCheckCoreTests/V2PaginationTests.swift
- mobile-app/HealthCheckPatientAndroid/app/src/main/java/com/healthcheck/patient/v2/data/remote/PatientV2Api.kt
- mobile-app/HealthCheckPatientAndroid/app/src/main/java/com/healthcheck/patient/v2/data/remote/V2Http.kt
- mobile-app/HealthCheckPatientAndroid/app/src/main/java/com/healthcheck/patient/v2/data/remote/V2VisitTaskContract.kt
- mobile-app/HealthCheckPatientAndroid/app/src/test/java/com/healthcheck/patient/v2/RemotePatientV2RepositoryTest.kt
- mobile-app/HealthCheckPatientAndroid/app/src/test/java/com/healthcheck/patient/v2/VisitTaskReadContractTest.kt
- mobile-app/HealthCheckStaffAndroid/app/src/main/java/com/healthcheck/staff/v2/data/remote/StaffV2Api.kt
- mobile-app/HealthCheckStaffAndroid/app/src/main/java/com/healthcheck/staff/v2/data/remote/V2Http.kt
- mobile-app/HealthCheckStaffAndroid/app/src/main/java/com/healthcheck/staff/v2/data/remote/V2VisitTaskContract.kt
- mobile-app/HealthCheckStaffAndroid/app/src/test/java/com/healthcheck/staff/v2/RemoteStaffV2RepositoryTest.kt
- mobile-app/HealthCheckStaffAndroid/app/src/test/java/com/healthcheck/staff/v2/VisitTaskReadContractTest.kt
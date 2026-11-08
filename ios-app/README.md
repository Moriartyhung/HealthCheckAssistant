# HealthCheckAssistant iOS（健檢現場流程助手）

| App | Xcode Target | Bundle ID | 對應 Android |
|---|---|---|---|
| 受檢者 | PatientApp | com.healthcheck.patient.ios | HealthCheckPatientAndroid |
| 工作人員 | StaffApp | com.healthcheck.staff.ios | HealthCheckStaffAndroid |

一個 Xcode 專案（`HealthCheckiOS.xcodeproj`）＋兩個 App Target＋共用 Swift Package `HealthCheckCore`。
需求：Xcode 26 以上、iOS 17 以上。

## 目錄
```
ios-app/
├── HealthCheckiOS.xcodeproj   專案檔（資料夾同步群組：新增 .swift 檔不必改專案檔）
├── HealthCheckCore/           共用 Swift Package
│   ├── Sources/HealthCheckCore/
│   │   ├── Networking/  APIConfig、URLSession HTTPTransport
│   │   ├── V1/          V1 DTO（openapi.json）、APIResult、PatientV1Service
│   │   ├── V2/          V2 DTO、V2Error、V2AuthProvider／NoTrustedV2Auth、正式 Repository、進度與載入
│   │   ├── Labels/      繁中狀態標籤
│   │   ├── UI/          共用配色（與 Android Theme.kt 相同）
│   │   └── Demo/        DemoScenario、虛構資料、InMemory Repository（全部 #if DEBUG）
│   └── Tests/           單元測試＋Fixtures（docs/v2 契約範例的副本）
├── PatientApp/          受檢者 App（V1 正式查詢＋V2 Demo）
├── StaffApp/            工作人員 App（V1 掃描／手動輸入＋WS1／WS2，V2 站點 Demo）
├── PatientAppUITests/   Patient Simulator 操作測試（回歸）
├── StaffAppUITests/     Staff Simulator 操作測試（V1 手動輸入、相機退路、V2 Demo 流程）
├── Config/              Debug／Release Info.plist（預設 Base URL、Debug 限定 HTTP 例外）
└── scripts/verify.sh    測試＋四種建置＋Demo 隔離＋Simulator 截圖
```

## 執行
1. 用 Xcode 開啟 `ios-app/HealthCheckiOS.xcodeproj`，選 Scheme `PatientApp` 或 `StaffApp`，選 iPhone Simulator，按 ▶︎。
2. App 右上角「伺服器設定」可改 Backend Base URL。Simulator 與 Backend 在同一台 Mac 時可用 `http://localhost:8080/`；
   實機請用 Backend 電腦的區網 IP。預設值在 `Config/*-Info.plist` 的 `HCDefaultBaseURL`。
3. Debug 版允許 HTTP；Release 版只允許 HTTPS（與 Android 相同）。
4. 實機安裝需在 Target → Signing & Capabilities 選自己的 Team（必要時修改 Bundle ID）。

## 驗證
```
cd ios-app && bash scripts/verify.sh
```
結果在 `build-logs/summary.txt`，截圖在 `build-logs/*.png` 與 `build-logs/attachments/`。
UI 測試刻意把後端指向 `127.0.0.1:9`（不存在），只驗證錯誤處理；不代表真實後端驗收。

## Staff App
- V1：受檢者／檢查站可用相機掃描（AVFoundation，QR 內容 `P001`／`S002`）或手動輸入 →
  `POST /api/ws1/check` 顯示資格、剩餘項目、code1 → `POST /api/ws2/complete`。
  送出中所有輸入與按鈕停用，重複掃描或重複點擊不會送出第二次請求。
- 相機：未授權會請求權限；拒絕或受限時提示並可前往設定；沒有相機（Simulator）時提示並可返回手動輸入。
- V2 站點 Demo（Debug 限定）：場次／站點、完成與待處理數、報到、排入、開始、完成、中止（必填原因），
  六種情境（含 403、409）。流程限制為 Demo 暫定規則，只改 App 記憶體中的合成資料。

## 安全與範圍
- 正式 V2 授權尚未接通：`NoTrustedV2Auth` 一律拒絕，受保護 API 不送出請求；不使用共用帳密或固定 Token。
- API 失敗只顯示錯誤，不會改用 Demo 資料。
- Demo 程式與虛構資料只存在 Debug Build；Release 由 verify.sh 掃描二進位檔確認不含 Demo 內容。
- 不新增任何 V2 寫入功能；Visit／Task 正式寫入、Execution、受檢者名冊皆顯示「尚未開放／尚未提供」。

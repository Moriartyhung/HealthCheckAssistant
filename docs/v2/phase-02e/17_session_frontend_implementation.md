# Phase 02E-7：React健檢場次唯讀整合

日期：2026-10-20（Asia/Taipei）。新增獨立 `/admin/v2/sessions` 與「V2場次查閱」導航，串接既有三個GET；保留 `/admin/v2` 及V1頁面。未修改Spring Boot、Oracle、寫入開關、Vite proxy或本機認證設定，未停止／重啟既有服務。本輪未使用正式帳密呼叫API，實際Oracle畫面驗收留待使用者執行。

## 1. 實際程式與契約依據

依現有 React Router、TanStack Query、Vite及Card/Button/Table版型整合。後端契約直接核對 `SessionController`、`SessionQueryService`、`SessionResponse`、`SessionListResponse`、`ReadinessResponse` 與 `ReadinessBlocker`，沒有推測欄位或另設API。

| GET路徑 | 使用方式 |
| --- | --- |
| `/api/v2/sessions?status=DRAFT&page=0&size=20` | 初始明確草稿預覽；可選DRAFT、OPEN、CLOSED、ARCHIVED或不傳status的授權可見列表。每頁20筆，支援前後頁 |
| `/api/v2/sessions/{sessionId}` | 使用者點「查看」後顯示該筆詳情 |
| `/api/v2/sessions/{sessionId}/readiness` | 同時取得獨立readiness；不以列表摘要替代此API |

列表 `total` 是符合條件的總筆數，不要求等於本頁items長度。查詢前驗證page；sessionId以字串保存及驗證，不轉成JavaScript Number。驗證列表metadata、詳情ID、readiness ID與必要欄位型別，契約不符時安全回報服務錯誤。

Response沿用後端camelCase：場次包含sessionId/sessionCode/rulesetId/versionCode/mode/status、startsAt/endsAt/timezoneRegion/localDate、activeCalRev、stateRev/rowVersion及readiness；獨立評估包含rulesetStatus/evaluatedAt、canSaveDraft/canRegisterVisit/canOpen/canExecute/schedulingReady、assessmentStatus及blockers的code/feature/field/severity。UI不加入任何寫入功能，也不把canSaveDraft當作操作入口。

## 2. 畫面行為

- 列表呈現代碼、狀態、關聯版本、模式及起訖時間；本頁搜尋代碼／版本不發額外請求，明示「只搜尋本頁」，跨頁使用分頁按鈕。
- 詳情顯示字串ID、規則版本、模式、起訖、時區、生效日曆與修訂值。NULL／空時間顯示「未提供」，不拿08:00或目前時間補值，也不把NULL日曆轉成已發布。
- DRAFT標為「DRAFT — 尚未開場」，固定警示LIVE僅是資料模式，不能單獨判斷正式營運。
- readiness呈現規則狀態、評估時間、部分評估警示、開場／登記／執行／排程條件及逐項中文阻擋說明。未知阻擋代碼保留並標示未識別，不捏造已滿足條件。
- DRAFT場次、非APPROVED規則或否定旗標一律不呈現營運就緒；詳情與評估的stateRev/rowVersion/activeCalRev不一致時提示重新查詢，不能視為就緒。即使無blocker也不宣稱全部營運驗證完成。
- Loading、空列表及401／403／404／500提供提示；401清除本頁認證與資料並回登入表單；403不退回匿名或改查DRAFT；404提示重新查列表。失敗不顯示後端原始訊息、SQL或敏感資訊。
- 無新增、編輯、刪除、開場、Visit、日曆發布、叫號及OR-Tools控制項。容量、結束時間與移動矩陣不補假資料。

## 3. 認證與Query生命週期

採最小隔離方案：**不在兩個V2頁面間共享帳密**。沿用原有 `v2LocalEnabled`、HTTP Basic與 `V2ReadError`，使用者在場次頁重新輸入合法本機測試身分。DRAFT列表需要V2_READ＋V2_PREVIEW；本頁不需要V2_SESSION_MANAGE，不呼叫CSRF helper，不啟用寫入。

輸入只存在React state；連線時建立頁面專屬Basic closure後立即清空輸入欄。沒有全域認證store、localStorage、sessionStorage、URL帳密、console紀錄或Vite秘密變數。每個GET均使用同來源相對路徑、明確Authorization、credentials=omit、cache=no-store、redirect=error、referrerPolicy=no-referrer。

每次本頁認證建立專屬QueryClient，query key只含資源／狀態／頁碼／場次ID，不包含帳密；不使用V1全域QueryClient，也不持久化快取。停用自動重試、視窗聚焦與重連refetch；允許使用者明確重新查詢。AbortSignal傳給fetch，離開、登出、pagehide或401時取消請求、清空私有client並丟棄reader；重新整理或回到頁面須重新輸入。JS字串的記憶體回收由瀏覽器管理，這裡不宣稱物理清零。

與既有V2相同，僅允許本機Vite開發且MSW關閉。正式build能成功編譯，但**正式build／preview不提供測試帳密入口**；不是正式網路登入方案。

## 4. 新增／修改檔案

| 檔案 | 變更 |
| --- | --- |
| `frontend/src/App.tsx` | 新增import、精確導航與route；原有route保留 |
| `frontend/src/api/v2SessionApi.ts` | 新增三GET client、DTO與契約驗證 |
| `frontend/src/pages/admin/V2SessionsPage.tsx` | 新增獨立認證、私有Query、列表、詳情與readiness |
| `frontend/src/pages/admin/v2Sessions.css` | 新增僅限.v2-sessions的詳情／阻擋清單樣式 |
| `frontend/src/api/v2SessionApi.test.ts` | 新增API client隔離測試 |
| `frontend/src/pages/admin/V2SessionsPage.test.tsx` | 新增頁面／導航／生命週期測試 |
| `frontend/src/test/sessionFixture.ts` | 新增僅供測試的合成回應；應用程式不載入，不是Oracle示範資料 |
| 本17與18文件 | 實作說明、驗證證據與未驗限制 |

`frontend/tsconfig.tsbuildinfo`及dist為build產物，不是手動產品功能修改。原V1 client、各V1頁、V2規則頁／client、共用原CSS、Vite proxy、package及後端均保留。

## 5. 本機啟動與人工驗收

若Vite已運行，直接等待HMR／重新整理即可；不需要重啟Spring Boot。若前端尚未運行，在新的PowerShell執行：

```powershell
Set-Location D:\HealthCheckAssistant_V1_Latest\frontend
npm.cmd run dev
```

沿用5173 strictPort，不自動換port、不停止占用者。使用 `http://127.0.0.1:5173/admin/v2/sessions` 或導航「V2場次查閱」。原V2 proxy優先匹配 `/api/v2` 並完整轉送至 `http://127.0.0.1:8080`，原 `/api` V1 proxy不變；無需另改CORS、CSRF或安全設定。

人工步驟（本輪尚未以正式身分執行）：

1. 保持後端現有唯讀模式與寫入開關關閉；使用者自行確認既有本機身分有READ＋PREVIEW即可，不為本頁增加MANAGE。
2. 在本頁輸入合法帳密。預設DRAFT；查到 `E6-SAFETY-20261020-01` 後點「查看」。應依現有Oracle資料呈現SessionId=`1`、LIVE＋DRAFT、未開場、起訖未提供、日曆未提供及未就緒原因。本頁沒有將該代碼或ID硬編碼成資料來源。
3. 在瀏覽器Network只核對方法、路徑與狀態，不複製Authorization、Cookie、HAR或含敏感內容的截圖。初始正常為1個列表GET，選取後為詳情＋readiness共2個GET；明確刷新才再次查詢。
4. 確認搜尋、狀態與分頁；無符合資料時有空提示。離開至 `/admin/v2` 應使用該頁自己的身分輸入，回場次頁也須重新輸入；驗證登出及重新整理清除資料。
5. 開啟原 `/staff`、`/patient`、`/admin` 與 `/admin/v2` 確認原流程。不要以正式庫新增／修改資料來測錯誤狀態；401／403／404／500由隔離測試覆蓋。

驗收結果與限制見 [18測試報告](18_session_frontend_test_results.md)。保留的場次及一次性嘗試標記均不清理，不自動開始任何後續功能。

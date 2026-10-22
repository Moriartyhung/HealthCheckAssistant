# Phase 02E-1：React V2 唯讀前端整合

日期：2026-10-19（Asia/Taipei）。本輪依已核准設計完成前端整合；不修改Java、Oracle、V1業務API或既有V1 API client。使用者提供的八個Swagger200與152筆正式資料為前置現況，本輪未以正式帳密重新呼叫Oracle API。

## 1. 現有架構與整合方式

原前端為React19、React Router7、TanStack Query5、Vite8、TypeScript及Vitest／Testing Library。App.tsx提供/staff、/patient、/admin；共用V1 request以API_BASE_URL加/api呼叫。MSW僅於明確啟用的開發模式使用，Vite既有/api代理至localhost:8080。

新增/admin/v2及「V2規則查閱」導航，原首頁仍導向/staff，原三頁與路由不替換。精確匹配導航，避免/admin在/admin/v2也顯示active。新頁重用Card／Button／Table及綠色版型；樣式均置於.v2-readonly範圍。

V2 reader獨立於原request及TanStack Query：只發GET，路徑固定同來源/api/v2/rulesets及六個白名單子資源；version經encodeURIComponent，status明確傳入。沒有變更V1 client、全域fetch、V1查詢快取或其錯誤契約。

## 2. 實際API與資料呈現

|GET路由|畫面用途|
|---|---|
|/api/v2/rulesets?status={status}|規則版本清單；初始APPROVED，可明確切換DRAFT／RETIRED／ARCHIVE|
|/api/v2/rulesets/{version}|版本、狀態、原文、來源、開始時間與可用旗標|
|/api/v2/rulesets/{version}/exam-definitions|檢查／服務、流程角色及空腹定義|
|/api/v2/rulesets/{version}/checkpoints|原始站點編號、名稱、地點／樓層、來源行號|
|/api/v2/rulesets/{version}/locations|地點、建築及樓層|
|/api/v2/rulesets/{version}/offerings|檢查與站點對照、原始分鐘／秒、資源需求|
|/api/v2/rulesets/{version}/exam-rules|HARD／SOFT、適用檢查／變體、時間偏好、間隔及權重|
|/api/v2/rulesets/{version}/travel-times|HINT／EDGE、起終點及老師提供的時間範圍|

版本及六種資料以API實際回應顯示筆數，不硬編28／43／5／43／28／4為成功結果；測試另以fixture核對該預期。全部資料讀取成功才顯示該版本，失敗時不把舊版本資料當成新結果。切換狀態／版本或重試會取消前次請求、清除舊表格；取消的回應不能回填。

初始APPROVED沒有資料時顯示空狀態，不自動回退DRAFT；使用者有PREVIEW時須明確切換DRAFT。未發布狀態持續顯示警示，DRAFT即使收到矛盾的readiness=true也不呈現可排程／可營運；頁面沒有核可、寫入、排程或叫號操作。

六類表格可切換、搜尋顯示欄位並分類篩選：檢查按EXAM／SERVICE、checkpoint按地點／樓層、地點按樓層、offering按檢查、規則按HARD／SOFT、移動按HINT／EDGE。顯示篩選筆數，區分整類空資料與找不到搜尋結果。規則／offering關聯透過原字串ID對照，不把19位PK轉成JavaScript number。

null／UNKNOWN與未提供位置均顯示「未提供」，PET不補樓層；一般MRI不擴張成腹部MRI，規則適用變體獨立顯示。老師分鐘與秒數分欄；offering資源需求不等於站點容量。頁面明示容量與營業結束時間未提供，移動HINT不是完整矩陣，不推導缺失路徑。

## 3. 本機認證與秘密生命週期

只有import.meta.env.DEV、本機hostname localhost／127.0.0.1／[::1]、http(s)，且USE_MSW=false時，才顯示帳密輸入及建立／送出Basic reader。正式build、遠端hostname及MSW模式拒絕使用。這是前端輔助限制，後端v2-local-dev及角色驗證仍是授權邊界，未被關閉。

帳密由使用者在本機表單輸入；提交後立即清空輸入欄位，Basic值僅存在頁面所擁有的reader closure。沒有Vite秘密環境變數、URL參數、storage、console、全域認證singleton、React Query cache或cookie存放。Reader請求設credentials:omit、cache:no-store、redirect:error、referrerPolicy:no-referrer，Authorization只在HTTP header，且只送同來源V2路徑；不附到V1。

登出清除reader、表格及輸入；離開React頁面unmount、pagehide或重新整理會清除並取消請求。JavaScript字串不能保證立即覆寫實體記憶體；本設計是解除應用程式參照並停止請求，不宣稱安全抹除瀏覽器／OS記憶體。瀏覽器開發工具本身可觀察HTTP header，使用者不得把Network HAR、Authorization、表單或原始病人JSON分享至紀錄。autocomplete=off是瀏覽器提示，不能替外部密碼管理器提供儲存保證。

401顯示淨化提示並清除測試身分，須重新輸入；403顯示權限不足並可切回APPROVED；500／連線失敗提供重試，不輸出後端message或例外；只有符合UUID樣式的requestId可顯示作診斷。不得以PREVIEW缺漏時自動放行或改寫APPROVED。

## 4. Proxy與V1相容性

Vite在既有/api之前新增正則key `^/api/v2(?:/|\?|$)` 對應127.0.0.1:8080，不rewrite URL，保留完整/api/v2路徑及非秘密狀態query。V1原/api → localhost:8080原設定不變；/api/v20不誤匹配V2。測試直接核對真實vite.config的順序、邊界、target及無rewrite。

V2刻意不使用V1的VITE_API_BASE_URL，以免將Basic送至另行配置的遠端host。前端與代理同來源，不需本輪更動Spring Security或CORS。不同主機／正式部署、其他backend Port及正式身份供應器不在本輪範圍；不可因production build成功就把測試認證頁當成正式網路方案。

## 5. 新增與修改檔案

相對於專案根目錄D:\HealthCheckAssistant_V1_Latest：

|動作|檔案|
|---|---|
|修改|frontend/src/App.tsx|
|修改|frontend/vite.config.ts|
|新增|frontend/src/api/v2ReadonlyApi.ts|
|新增|frontend/src/api/v2ReadonlyApi.test.ts|
|新增|frontend/src/pages/admin/V2ReadonlyPage.tsx|
|新增|frontend/src/pages/admin/v2Readonly.css|
|新增|frontend/src/pages/admin/V2ReadonlyPage.test.tsx|
|新增|frontend/src/config/v2Proxy.test.ts|
|新增|frontend/src/test/v2Fixture.ts|
|新增|docs/v2/phase-02e/01_frontend_integration.md|
|新增|docs/v2/phase-02e/02_frontend_test_results.md|

未新增依賴或改package／lock。dist及tsconfig.tsbuildinfo為建置產物；backend/target/phase02e-*.log為本機驗證證據，沒有backend產品程式變更。

## 6. 本機操作

保持使用者目前已啟動的Spring Boot運作，本輪未操作它。沿用後端已設定的本機測試身份，不需要再次輸入DB_PASSWORD。由使用者在前端PowerShell執行：

```powershell
cd D:\HealthCheckAssistant_V1_Latest\frontend
$env:VITE_USE_MSW = 'false'
npm run dev
```

開啟 http://127.0.0.1:5173/admin/v2，或側欄「V2規則查閱」。5173為現有strictPort設定；若已被占用，不停止其他程序，先確認是否已是本專案Vite。輸入既有獨立V2測試帳密，預設查APPROVED；預覽老師資料時明確選DRAFT並使用V2_READ,V2_PREVIEW身份。更改Vite設定後既有Vite可能自行重新載入設定，無須操作Spring Boot。

規則版本由API列出，不硬編預設老師版本。預期選到TCHR2026_608BA873D2379FB0B04A時顯示DRAFT及28／43／5／43／28／4。頁面登出後可重新登入；離頁／重新整理需重新輸入。npm run build可驗證封裝，但npm run preview屬production bundle，刻意不提供此本機認證功能。

## 7. 尚未解決與驗收界線

本輪完成Mock頁面／client／proxy自動化及建置，未持有使用者合法帳密，也未透過瀏覽器對正式API完成本輪視覺與Oracle實測。Swagger200是使用者提供的前置證據，不代替新前端整合證據；請人工按上述流程核對實際頁面與API。Oracle帳號、Schema、152筆資料均未修改，沒有呼叫任何V2寫入或V1寫入API。

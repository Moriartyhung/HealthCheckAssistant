# Phase 02E-1：前端建置與測試結果

日期：2026-10-19（Asia/Taipei）。**最終前端建置成功，53個Vitest測試全部通過。** 本輪使用Mock fetch／jsdom，不連線正式Oracle、不執行Migration、未重啟／停止使用者Spring Boot；未持有其合法API憑證。

## 1. 執行結果

|項目|實測結果|
|---|---|
|既有測試基線|7個suite、31例通過；尚無V2頁面|
|最終完整Vitest|10個suite、53例通過，沒有失敗或跳過；11.57秒|
|V1既有回歸|原7個suite、31例全部保留並通過|
|新增V2 reader|8例（含401／403／500參數化）|
|新增V2頁面|13例（含401／403／500參數化）|
|新增proxy|1例，驗實際vite.config的V2／V1順序及邊界|
|最終建置|npm run build成功：tsc -b通過，Vite production build成功，2071個modules|
|正式API／Oracle|本輪未實測；不將Mock筆數寫成正式庫成功|

本機runtime為Node24.11.0、npm11.6.1；沿用既有React／TypeScript／Vite／Vitest版本及依賴，未新增package。沒有Git repository可供建立worktree／diff，因此在使用者指定工作目錄作業，另保存變更前來源SHA256基線。

最終命令（專案根目錄）：

```powershell
npm --prefix frontend test
npm --prefix frontend run build
```

最終測試開始時間20:00:22（Asia/Taipei），約20:00:34完成；建置亦於20:00:34完成。測試輸出在backend/target/phase02e-tests.log，建置輸出在backend/target/phase02e-build.log。dist及tsconfig.tsbuildinfo為可重建產物，不是後端部署。Production bundle會刻意停用本機測試認證頁；build成功不代表已啟用正式登入。

## 2. RED、環境問題與修正

先新增/admin/v2路由測試，既有App實際顯示找不到頁面，找不到「V2 規則查閱」heading，測試明確失敗後才實作；紀錄backend/target/phase02e-red.log。

最初沙箱內基線受到臨時SSR模組檔案ENOENT影響，產生9個失敗及部分suite載入失敗，不能視為V1程式回歸。取得工具權限後在沙箱外重跑原7個suite，31例通過；紀錄backend/target/phase02e-baseline-host.log。原失敗紀錄仍保留phase02e-baseline.log，沒有以刪掉測試解決。

整合過程曾有一個「未提供」同時出現在分類option與表格cell的測試歧義，改用cell語意查詢；另修正Mock函式參數的TypeScript型別，沒有放寬產品行為。最終完整測試與tsc均已重跑通過。

## 3. 新增測試覆蓋

### API reader（8例）

- 相對/api/v2 URL、明確GET、UTF-8 Basic、omit cookie、no-store、拒絕redirect、no-referrer；不使用V1遠端base URL。
- 401／403／500保留狀態分類，伺服器敏感message與不合法requestId不回顯。
- production及MSW demo模式拒絕建立測試reader，沒有fetch。
- total與items不一致時拒絕假成功。
- collection白名單以外資源在fetch前拒絕。

### 頁面（13例）

- /admin/v2獨立路由、原三個導航路徑仍存在，沒有登入前自動fetch；只有V2導航active。
- 使用老師fixture載入八個GET資源，顯示28／43／5／43／28／4、DRAFT警示及原字串ID關聯；PET位置未提供、搜尋與HARD篩選。
- 預設只呼叫APPROVED，空集合不自動查DRAFT。
- 401／403／500分別顯示安全錯誤；401要求重新登入，其他錯誤可重試，不回顯伺服器message。
- pending載入、登出後清欄位及資料，沒有Storage.setItem。
- unmount取消請求，返回後需要重新登入；pagehide清session。
- 重新查詢失敗先清掉舊表格，重試GET後可恢復。
- 空分類有明確空狀態，與API失敗區分。
- DRAFT即使被API回傳矛盾的readiness=true，仍不顯示可營運／可排程。
- production頁面沒有帳密輸入。

### Proxy（1例）

直接讀取vite.config，驗證/api/v2與/api/v2/rulesets（含status query）優先選127.0.0.1:8080，沒有rewrite；/api/admin/progress仍選原/api → localhost:8080，/api/v20不誤選V2。此為設定選擇測試，未啟動真代理對正式backend轉送；實際HTTP仍待人工驗收。

fixture助手只在測試引入backend/src/test/resources/v2/teacher-draft.json，該檔為先前審核過的合成PK／老師定義資料，沒有正式病人資料或帳密。測試資料不被產品頁面import，也不作離線正式資料fallback。

## 4. 審查與範圍核對

依requesting-code-review技能進行獨立唯讀審查，未發現Critical／Important。Minor指出/admin與/admin/v2同時active，已加精確導航匹配及回歸斷言；另採納DRAFT矛盾readiness的防禦建議並新增測試。審查未操作服務、Oracle或憑證。

變更前frontend/src、backend/src/main、02B／02C SQL、package／lock及Vite設定的雜湊存於backend/target/phase02e-baseline.json。比對既存檔只變更frontend/src/App.tsx與frontend/vite.config.ts；V1頁面／client／測試、Java、SQL與package／lock摘要不變。完整新增檔案見01文件，沒有修改或新增V2寫入介面。

產品V2檔案沒有console、localStorage、sessionStorage、秘密Vite變數或持久化認證；client只有GET，沒有新增依賴。全53例僅呼叫Mock，不對正式Oracle執行任何寫入，也沒有重跑02B／02C。

## 5. 尚待人工驗收

本輪未啟動新的前端HTTP服務，未用瀏覽器視覺驗證實際頁面，也未使用合法Basic身份查正式Oracle。使用者提供的Swagger八路由200可支持後端現況，但前端透過真Vite proxy、真帳密及正式資料仍須人工驗證，不能宣稱已通過。

請依01文件啟動本機前端，進入/admin/v2，以既有獨立測試身份選DRAFT，核對老師版本、六類筆數、PET未提供位置、搜尋／篩選及登出／重新整理清除。也請人工檢查桌面／窄螢幕表格水平捲動；自動化jsdom不證明實際字體與排版效果。若出現401／403／500，僅提供狀態、淨化訊息及requestId，不提供Authorization或密碼。

本輪完成後停止；不進入正式登入、V2寫入、React其他整合或智慧排程。

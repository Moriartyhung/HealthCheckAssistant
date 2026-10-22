# Phase 02E-7：場次唯讀前端測試結果

日期：2026-10-20（Asia/Taipei）。最終完整Vitest **12檔／78例全部通過**；`npm.cmd run build` 的TypeScript與Vite正式建置成功。測試只使用合成fetch回應，沒有使用正式帳密、呼叫運行中的API、連線Oracle、發出正式POST或操作現行服務。

## 1. 命令與實際結果

工作目錄：`D:\HealthCheckAssistant_V1_Latest\frontend`。

| 命令／檢查 | 實際結果 |
| --- | --- |
| 初始新增兩個測試檔 | 兩個suite因產品模組尚不存在而失敗，建立測試後才實作 |
| 初次TypeScript建置 | unknown錯誤狀態不能作ReactNode；改用明確null判斷後通過 |
| 新增套件首次執行 | 21通過、1失敗；查找中文阻擋說明的exact文字斷言未包含同列feature文字，改為語義文字匹配後通過；不是修改API或放寬安全條件 |
| `npm.cmd test` 最終完整回歸 | 12個test files passed、78 tests passed，0 failures |
| 新增API測試 | 9例，包含參數化HTTP錯誤 |
| 新增頁面測試 | 16例，包含參數化列表／詳情錯誤 |
| 既有前端回歸 | 原53例持續通過，未刪除既有測試 |
| `npm.cmd run build` | TypeScript成功；Vite 8.3.1，2074 modules transformed，build成功 |
| 獨立唯讀靜態審查 | 未發現已確認可操作問題；審查未執行測試或存取服務 |

一次sandbox內Vitest worker發生暫存檔ENOENT；依權限流程在sandbox外重跑隔離測試與完整回歸成功，沒有因該錯誤變更Vite proxy或降低測試。專案無lint script，未宣稱lint通過。

## 2. 覆蓋範圍

| 類別 | 證據 |
| --- | --- |
| 三GET契約 | 固定相對sessions路徑、GET、Basic、omit cookie、no-store、redirect error；點選後詳情與獨立readiness均被查詢 |
| 分頁與字串 | total大於items可正常處理；使用大於JS安全整數範圍的字串ID，沒有轉Number；不合法ID／頁碼在fetch前拒絕 |
| 回應驗證 | readiness回傳其他ID或不完整資料時fail closed，不顯示成功假資料 |
| 列表與詳情 | 列表、點選詳情、readiness阻擋原因、NULL顯示未提供、空列表 |
| 安全呈現 | LIVE＋DRAFT尚未開場；即使合成readiness的canOpen／schedulingReady錯誤設true，UI仍未就緒 |
| 錯誤 | 列表401／403／500；詳情404／403／500；readiness401清空資料及身份；不反射後端私有訊息 |
| 互動 | 本頁搜尋、狀態切換、伺服器分頁、登入／登出、pagehide；pending請求於unmount被abort |
| 生命週期 | logout與離頁後資料不殘留、不寫Storage；回頁須新身份；StrictMode重掛載後查詢正常 |
| 相容性 | 導航保留三個V1 route及原V2規則route；既有V1／V2規則頁／API、proxy與runtime測試全數通過 |
| 本機限制 | 正式建置禁用測試帳密入口；沿用既有DEV／loopback／MSW guard及其回歸測試 |

合成資料僅位於測試fixture，不是保留場次的實際Oracle回應，也不會被應用程式當作API失敗時的fallback。沒有以建立、刪除或變更正式場次來取得測試結果。

## 3. 實際環境未驗事項

- 本輪尚未在真人瀏覽器輸入合法本機身分，驗證三個GET經Vite到Oracle並顯示既有SessionId=1；不得以Vitest或之前02E-6的人工資料庫驗收替代這次前端端到端驗收。
- 未做真人瀏覽器的桌面／手機視覺、密碼管理器或bfcache行為驗收；目前版型沿用既有V2樣式，詳情另加scope樣式。jsdom頁面生命週期與RTL測試不等於所有瀏覽器實測。
- 沒有重新跑Maven、全部後端API或Oracle筆數對帳。Java、React既有V1頁面、Oracle與現有服務均未藉測試改動；只跑前端build及Vitest。
- 不提供寫入、日曆發布、正式Visit／Execution／Token、叫號、OR-Tools或網路正式登入方案。寫入開關保持使用者既有關閉狀態，代理未讀取其JVM環境重新驗證或變更之。

依 [17實作說明](17_session_frontend_implementation.md#5-本機啟動與人工驗收) 由使用者執行剩餘人工唯讀驗收；本輪完成後停止等待確認。

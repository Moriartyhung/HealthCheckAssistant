# B 線工作單　免安裝網頁、掃碼、資料庫與雲端

由同學與 Claude 維護。先讀 [分工與邊界](README.md) 和 [共用資料約定](CONTRACT.md)。這些是待實作的 V3 需求。每項從測試案例開始，以可獨立驗收的 PR 結束。

## 第一次開工

可直接請 Claude Code 在專案根目錄執行下列任務。

> 執行 V3 B 線，請先讀 CLAUDE.md 和 docs/collaboration/v3/ 下的三份文件，檢查已有分支與進度。若尚未開始，直接實作 B1，含本機可操作預覽、狀態測試與正式建置檢查。先用三站合成案例，不等待 A 線。交付驗收方法、實跑結果與 B2 接續點。

已在自己的分支工作就沿用它。若是新環境，先用自己的 GitHub 帳號取得儲存庫，以下為 PowerShell 範例。單純下載 ZIP 不會建立可推送的 Git 分支。

```powershell
git clone https://github.com/Moriartyhung/HealthCheckAssistant.git
Set-Location HealthCheckAssistant
git status --short --branch
git fetch origin
git branch -a --list '*v3*'
```

文件已合併且 B1 尚未開始時，執行 `git switch --no-track -c feature/v3-b1-patient origin/main`。文件仍只在 `docs/v3-parallel-handoff` 時，改執行 `git switch --no-track -c feature/v3-b1-patient origin/docs/v3-parallel-handoff`。兩者擇一。文件分支只放規劃，請勿直接在上面寫功能。若已存在同名分支，先看其中的工作，勿覆寫。文件 PR 先合併，之後同步最新 main，確認 B 的 PR 只剩任務差異。

## B1　先讓受檢者在手機瀏覽器看懂下一步

**交付目標**　打開 `/v3/patient`，即使沒有登入舊展示、沒有 Oracle、沒有 Python，也能在明示的本機測試模式操作三站案例。正式建置包含 V3 路由，只有測試模式能用示例資料。

- 先看 [既有路由](../../../frontend/src/App.tsx)、[受檢者頁](../../../frontend/src/pages/integrated/IntegratedPatientPage.tsx) 與 [下一站狀態型別](../../../frontend/src/api/v2SchedulerIntegratedDemoApi.ts)。現有整合頁限制開發模式與本機位址。新增 `frontend/src/pages/v3/` 與 `frontend/src/api/v3/`，保留既有 `/patient`、`/staff`、`/admin` 行為。受檢者頁不顯示管理側欄。
- 先定義讀取個人進度的前端介面，實作可替換的測試資料來源。把三站範例、無計畫、重排中、重排失敗、完成、過期、連線中斷及恢復寫入測試。正式模式 API 失敗時須提示重試，不能暗中改用範例。
- 第一屏顯示一句下一步、樓層、站號、項目名稱、完成數與總數。字體放大至 200% 仍可看清重點。寬度 320、390、430 像素無橫向捲動。每個狀態需有文字標示。無可信等候資料就不預估分鐘數。
- 試走 `171 → 161 → 301`。分別顯示請前往、已到站等候、檢查中、更新中與本次項目完成。模擬回應亂序，舊資料不能覆蓋新指引。交付一條可重現的本機預覽命令、網址與狀態切換方式。現有 `dev:mock` 是 V1，不能以其執行結果代替本項驗收。

**B1 完成條件**　新頁可操作、測試有實際斷言、正式建置成功，既有三條路由回歸通過。PR 附窄螢幕與重排中的畫面、執行命令和結果。此時只聲明前端驗收。

## B2　兩種 QR Code 與工作站

- 報到單使用瀏覽器網址，開啟目前這次進度。腕帶或紙卡使用站務識別碼，供 `/v3/staff` 核對。提供產生與顯示兩種 QR 的測試入口，含人工輸碼備援。辨識兩種用途，掃錯時不寫紀錄。
- [舊掃描器](../../../frontend/src/components/QrScanner.tsx) 只接受 P 或 S 加三位數且會轉大寫。新增 V3 解析路徑，保留大小寫、原有格式及錯誤處理，不把任何掃到的網址直接當作站務指令。
- 站員先選站，掃碼只查詢，再依序確認「到站」「開始」「完成」。測相機拒絕、重掃、錯站、失效碼、跨場次、重送與離線。B3 前以測試替身演練。

## B3　共用測試庫與後端

- 以 `v3/pilot/` 新增獨立場測設定、查詢和寫入服務。參考 [PlanStore](../../../backend/src/main/java/com/healthcheckassistant/v2/scheduling/persistence/PlanStore.java) 與 [Oracle 驗收紀錄](../../v2/integration/v2_1_stage07b_w3_closure.md)。V2.3 展示使用記憶體與模擬時間，既有 Oracle 驗收只限本機。不可直接對外開放原展示或取消舊限制。
- 優先沿用 Oracle 相容設計，在可用的獨立測試庫保存場次、當次受檢紀錄、任務、排程與版本、識別碼、到站／開始／完成、操作結果及伺服器實際時間。提交可重建的測試結構、合成樣本、啟動及還原說明。無可用測試庫時先跑替身與交易測試。現有 H2 屬測試依賴，不能證明真庫重啟已驗過。
- 依 [約定](CONTRACT.md) 驗證同鍵重送、並行、跨場、過時、順序不合法。重啟後查得到同一筆進度。個人頁只可看到本次本人資料，查詢不能造成到站。

## B4　接入 A3 與雙機驗收

用 A3 已驗算輸出換掉測試來源。第一支手機以內建相機掃報到單，第二支用工作站掃識別碼。使用兩機可信且可達的 HTTPS 網址，測 iPhone Safari、Android Chrome。逐站執行到站、開始和完成，重掃、重整、重啟，再觸發改派。核對兩端的站號、版本和完成數。正常網路建議目標為完成後 5 秒內更新，另列重排耗時。

記錄版本、瀏覽器、測試資料代碼、預期與實際、延遲及異常。無實體裝置時先做雙瀏覽器測試，將缺少的平台明列待驗。B4 未完成前可先準備 B5 的打包與文件。

## B5　雲端測試環境

由 B 統籌前端靜態資源與深連結、API、共用測試庫及 Python 求解環境。A 提供鎖定依賴和驗算自測。先用本機打包驗證，再列出服務商、預估費用、資料持久化方式、健康檢查、還原步驟與負責人。用環境設定注入位址和憑證，僅放合成資料。實際建立付費資源、對外發布或動用指定帳號前，確認已取得對應授權。沒有帳號時仍完成可部署套件及本機重建演練。

## B6　跨網驗收與交接

關閉開發電腦，一機走行動網路、一機走 Wi-Fi，從掃碼到最後一站完整跑一次，包含重整直達、後端重啟、重新讀取、一次真求解及舊版本拒絕。交付 `docs/v3/pilot/` 的部署、排錯、回復與重現紀錄。只有實際跨網通過才勾選雲端完成。報告不得暴露可用票碼或環境機密。

## 可執行的基準檢查

從儲存庫根目錄開 PowerShell。前端沿用 lockfile，安裝只在新環境或依賴變更時執行。加入自己新寫的測試，現有回歸不能替代 V3 驗收。

```powershell
npm.cmd --prefix frontend ci
npm.cmd --prefix frontend test -- IntegratedPatientPage IntegratedPlanStore planStoreApi
npm.cmd --prefix frontend test
npm.cmd --prefix frontend run build
git diff --check
```

有後端變更時使用 JDK 17，從儲存庫根目錄執行下列既有回歸，並另跑新增的試點測試。

```powershell
Push-Location backend
try {
    .\mvnw.cmd test "-Dtest=InMemoryPlanStoreTest,OraclePlanStoreH2Test,OraclePlanStoreApiServiceTest,OraclePlanStoreApiHttpTest"
} finally { Pop-Location }
```

回報每條命令實際的通過、失敗及略過數。若主機沒有工具、實機或雲端授權，說明哪一步仍未驗，不要補造結果。

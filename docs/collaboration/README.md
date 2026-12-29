# 兩人與Claude共同開發指南

> V3 請從[雙人開發分工](v3/README.md)進入。同學可直接讀取 [B 線工作單](v3/PILOT.md)。下文保留 Phase 02E-7 的協作紀錄，進度說明僅適用當時版本。

## 進度與界線

V2.0完成至Phase 02E-7；Phase 02F與V2.1 OR-Tools尚未開始。V1／Android與既有API必須保留。DRAFT不是正式可排程；MODE=LIVE不是已開場。不得自動連正式Oracle、執行SQL／Migration、重啟他人服務、啟用寫入或清理保留場次。

請將本文件及相關Phase設計文件提供Claude閱讀；GitHub登入由每人自己的合法Git認證處理，禁止將GitHub／資料庫Token與密碼交給聊天、程式或提交。

## Clone與前端工作（不需Oracle）

先由owner邀請collaborator，再在各自電腦的新目錄Clone私人Repository；此命令是人工操作說明，本次整合沒有再次Clone或推送：

```powershell
git clone https://github.com/Moriartyhung/HealthCheckAssistant.git
Set-Location HealthCheckAssistantrontend
npm.cmd ci --ignore-scripts
npm.cmd test
npm.cmd run build
```

測試使用合成fetch／MSW fixture，不需DB_PASSWORD、正式Basic帳密或正在運行的Spring Boot。依lock檔安裝，不自行升級依賴。

`npm.cmd run dev:mock`只提供目前V1 Mock Demo；V2認證在MSW模式停用。V2元件可用Vitest／Testing Library開發；尚未實作的V2瀏覽器離線預覽須另開功能分支設計，不可匿名放行真實API或降低認證。

真實V2頁面需由已授權操作者另行啟動本機後端並輸入合法測試身份，這不是同學開發前置要求；不能把正式Oracle網址或憑證分享給同學來解決Mock缺口。

## 分支與PR

1. 從更新的main開始一個短期功能分支，例如feature/session-ui；同一任務不要兩人同時改同一檔案。
2. 限定任務範圍；不得私自開始Visit、寫入、開場或排程。
3. 提交前執行前端test與build，檢查diff及秘密掃描；SQL／後端變更需要owner另外審查。
4. 開Pull Request，說明問題、修改範圍、測試證據、畫面及限制，由另一人審查後人工合併。
5. 不直接推main、不force push、不改既有tag；不得以PR或CI自動部署Oracle。

本次integration/v2-phase02e7已取得一次本機提交核准，提交前仍須完成精確清單與掃描；push未核准。歷史空設定與範例告警已分類，使用者確認V1原有兩筆為編造資料；未知fixture仍排除。

## 資料規範

只使用明確合成的測試資料；老師checkpoint是規則定義，不是受檢者資料。工作樹V1 seed／Mock與相關測試已換成新建虛構姓名；舊Git歷史受檢者資料來源仍待owner確認；不得拿正式資料擴充fixture。無法確認的資料不加入新提交。

禁止複製.integration-private、_integration、.tools、.env、HAR、資料庫dump、帳密、簽章與原始安全掃描報告。範本不得預填部署／匯入核准或操作者紀錄。既有歷史風險未被本次工作樹清理消除。

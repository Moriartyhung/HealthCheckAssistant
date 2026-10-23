# 待確認資料與業務決策

日期：2026-10-23（Asia/Taipei）。

## Claude 文件缺口

未在整合專案 docs、frontend、mobile-app 文件找到 Claude 的完整 V2 Web／Android 設計及「15 項待確認問題」原文。已使用 phase-02e/03、04、05 及現行 Java／Oracle Schema 完成可確認契約；沒有把任何推測寫成老師或同學已核定的規則。

請同學提供：
1. 完整設計文件或可存入 Repository 的 Markdown、版本／日期／commit。
2. 原始15題的編號、完整題文、既有回覆與核定者；收到後逐題交叉對照，不重新編造題目。
3. Web／Android 各角色流程、畫面所需欄位、預定路由、離線／刷新需求，以及是否已有 Kotlin／TypeScript DTO。
4. 已確認與提議中的狀態、個資顯示、認證方式及 API 假設；不得把 Mock 行為當既有後端功能。

## 本輪自行盤點的待決策（不是 Claude 原15題）

| 議題 | 目前可確認 | 仍需決策／資料 | 缺少時處理 |
|---|---|---|---|
| 個人需求來源 | VI/TA沒有 demandSourceRef/hash 欄位 | 核可可持久追溯的 schema 或外部不可變索引、task關聯與失敗一致性 | 不建立正式 Visit/Task |
| 首末服務補齊 | 規則要求首末各一required | 明示補齊、重複合併及矛盾拒絕政策的核定 | 只提供草案 |
| 套組／資格／MRI | 不強迫全做28類；MRI腹部規則僅ABDOMEN | 每人需求來源、資格、variant及缺值處置 | 不猜選項 |
| 場次／日曆 | 08:00基準，日期與end須實際提供 | 日期、結束、休息、例外時窗、核可人 | 維持DRAFT |
| 容量／用量／共享資源 | 43站不等於capacity=1 | CP capacity、offering demand、設備／人員及跨場占用 | 不開場或宣稱可排程 |
| 位置／移動 | PET未知、4筆HINT不是EDGE | 起終點、方向、mobility、必要有向路徑與區間政策 | 相應路徑未評估 |
| 規則核可 | G01來源與語意驗證獨立於營運就緒 | 核可人、證據與專用發布流程 | DRAFT不直接改APPROVED |
| 可信身份／授權 | 現有READ/PREVIEW與本機驗證 | Web/Android身份、角色、病人／場次scope、工作站信任及HTTPS測試環境 | 手機採Mock |
| 新碼／現場操作 | 新碼需授權offering；不可沿用legacy當新碼 | TTL、撤銷、可信站點、報到／執行／中止／收場政策 | 不發碼、不執行 |
| V1/V2資料所有權 | 原V1 writer不讀HC_COMPAT_SCOPE；scope主鍵為patientId | 所有writer的互斥、drain、投影與FROZEN／回復方案；共用PATIENT刪除影響 | V1維持writer、V2唯讀 |
| 讀取 DTO／顯示 | 三份草案按現行Schema | occurrenceNo/attemptNo字串提案、visitDetail嵌入／分頁、姓名顯示最小化、進度計算及保存期 | 草案不進正式API |
| 排程政策 | OR-Tools屬V2.1 | 目標順序、權重、travel取值、發布競爭及人工處置 | SOLVER_NOT_IMPLEMENTED |

老師已有的43列／28類／分鐘單位與HARD/SOFT語意不重複要求確認；腹超09:30、中午與空腹優先仍屬SOFT，不新增硬性空腹時數。

## 不可變更的本輪界線

準備診斷只讀metadata，不會完成G01～G08核可，不會把 sourceRef 存在、capacity列數、APPROVED狀態或PASS檢查當正式營運授權。日後真實命令須在同一交易內重新驗權、模式、狀態及CAS；不能信任先前GET。

本輪不修改V1／React／Android、不執行Oracle或Migration、不修改既有DRAFT場次、不開啟寫入、不commit／push／PR。下一階段建議先取得Claude原稿並凍結契約，再規劃具有病人／場次scope的Visit／Task唯讀查詢；營運寫入另案。

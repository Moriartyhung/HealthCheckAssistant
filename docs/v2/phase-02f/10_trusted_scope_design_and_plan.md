# Phase 02F-3：可信 scope 設計與實作計畫

日期：2026-11-08（Asia/Taipei）。需求來源：本輪使用者指示。基底 main／origin/main 為 6747833d8836a08f16ba66b89a263e66a043269b（PR #6）。指定目錄與分支內執行，不另建 worktree，不 commit／push／PR。

## 現況與目標

F2 已提供兩個 GET、成對不可變 VisitReadScope、角色與 SQL 範圍檢查；唯一 resolver 永遠拒絕。V2 認證為無狀態、僅 v2-local-dev 明確 OS opt-in 的 Basic；驗證伺服器 bind 與請求 remoteAddr 為 loopback，禁 forwarded identity。角色沒有附帶病人授權。正式登入／多使用者授權來源未核定，Android 無可信認證。

本輪提供可驗證的本機合成資料授權通路，正式模式繼續 deny-all，不把本機 Basic 升格為正式身分系統。不修改 GET 契約、Repository／SQL、V1、React、Android、Migration、資料或任何寫入開關。

## 方案比較與本輪選擇

- 啟動時環境變數 allowlist：簡單，但撤銷需重啟，會沿用舊快照，不採用。
- 正式認證服務／Oracle 授權表：需登入、grant 管理與資料來源決策及 Migration，超出本輪限制。
- **本輪工程選擇：獨立 OS opt-in 的本機合成 grant 檔，每次查詢前與回應前重新讀取**。復用現有 Basic 認證與 server-side 使用者目錄；檔案由可信本機操作者維護，沒有 HTTP grant 管理端點。正式部署不安裝此 adapter。

## 信任與撤權邊界

僅 activeProfiles 精確為 v2-local-dev、認證已啟用、literal loopback、forward-headers-strategy=none、OS V2_LOCAL_VISIT_SCOPE_ENABLED=true 且 OS 提供絕對檔案路徑時啟用。production、無 profile 或混合 profile 永遠 deny-all。application property／query／header 無法供應 grant 或啟用值。

resolver 僅接受已 authenticated 的 UsernamePasswordAuthenticationToken 且 principal 為 UserDetails，subject 必須等於啟動時明確配置帳號；每次重新查使用者是否存在、啟用、未鎖／未過期及目前角色是否等於 authentication。授權檔不得授予角色。

檔案只接受版本 1、綁定 subject、expiresAt、明確 sessionId/patientId pairs；病人 ID 限 SYNTHETIC- 前綴的 1～10 字元尾碼。最大 64 KiB／256 pairs，拒絕 wildcard、重複 pair／JSON key、未知欄位、錯型別、trailing JSON、無效 ID、過期、不可讀或 final symlink。無成功快取或 fallback；異常只形成安全 403，不輸出路徑／病人／parser 細節。檔案與父目錄需由可信操作者 ACL 保護，更新使用同目錄 atomic replace；保留舊檔或再授予 pair 是操作者的新授權，不是系統快取。

移除／替換／縮減檔案、過期、刪帳號或撤角色後，之後的請求重新拒絕；SQL 查詢期間撤權會在 controller 回應前的第二次查核被攔截。已送出的資料無法收回；第二次檢查後到序列化／傳輸仍有極短競態窗口，本輪不宣稱與外部檔案操作具跨程序原子交易或強制中斷已開始傳輸。API 不接受可重用的客戶端 scope token。

## 計畫與驗證

- [x] 安全 fetch、main fast-forward、建立 feature/v2-phase02f3-trusted-scope；基線普通離線測試。
- [x] 先新增 LocalVisitScopeApiTest，證明舊 deny-all 讓預期成功案例回 403（RED）。
- [x] V2VisitScopeConfiguration 集中選擇唯一 resolver；LocalVisitScopeResolver 負責檔案／身份檢查。
- [x] VisitReadAuthorization／Controller 回應前重新授權，原 DTO／路由／分頁／404／SQL 不變。
- [x] unit／MockMvc 測試覆蓋 opt-in 邊界、壞檔、到期、舊認證撤權、跨場／跨病人成對隔離、空列表／404、SELECT-only。
- [x] 普通 *Test 全回歸／package（541 項）、唯讀獨立 review、完整性檢查與交付文件。

不執行 *OracleIT；外部 JdbcTemplate 為 mock，datasource 固定無效 OFFLINE 位址，sql.init.mode=never。文件中的 477 為 F2／本輪基線；F3 最終結果另見 12 文件。

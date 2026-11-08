# Phase 02F-3：測試與驗證結果

日期：2026-11-08（Asia/Taipei）。全部為離線測試；無正式 Oracle HTTP／SQL、Migration、部署或真資料驗收。

## 實際執行紀錄

| 階段 | 結果 |
|---|---|
| main 6747833 基線，普通 *Test + package | 41 suites／477 tests，0 failures/errors/skipped，BUILD SUCCESS |
| 新 LocalVisitScopeApiTest RED | 14 tests／10 failures／0 errors；舊 deny-all 讓成功／空集合／404／400 案例停在 403，符合缺少 grant 通路 |
| 初步實作 targeted | 75 tests／1 failure；API 已成功，唯一失敗為新增測試的 Mockito varargs matcher，改用明確 bind 參數斷言 |
| 補充 resolver／configuration unit 與 matcher 修正 | 120 tests，0 failures/errors/skipped，package 成功 |
| 增補查詢中撤權、跨場 pair、256-pair 邊界後完整回歸 | 44 suites／541 tests，0 failures/errors/skipped，BUILD SUCCESS |
| 交付 Windows PowerShell 5 腳本 | 以 -Full 實際完成上述完整回歸與 package；Java --version／native stderr 處理已驗證 |

本輪新增 64 項測試，沒有刪除、跳過原 477 項；不是以舊 F2 結果代替本輪執行。

## 新測試覆蓋

| Suite | 數量 | 重點 |
|---|---:|---|
| LocalVisitScopeResolverTest | 33 | authenticated UserDetails／subject、帳號刪除／停用、舊角色撤銷、精確 pair 不交叉、檔案更換／刪除／壞檔／到期邊界、strict JSON、合成 ID、256-pair／64 KiB |
| V2VisitScopeConfigurationTest | 13 | production／無 profile／混合 profile deny-all、OS-only opt-in、property 無法替代、帳號未啟用／非 literal loopback／forwarded 策略／相對路徑拒絕 |
| LocalVisitScopeApiTest | 18 | 真 Basic provider + 真 resolver + 真 Controller/Service/Repository/Mapper，僅外部 JDBC mock；兩 GET 成功／空列表／404、跨場跨病人、403、匿名 401、撤檔／縮 grant／查詢中撤角色、防舊回應、DRAFT PREVIEW、query400、csrf503與POST拒絕 |

既有 VisitRead*Test、V2LocalIdentitySourceTest、V2DraftSessionSettingsTest、V1／定義唯讀／Session／PreparationReport 等普通測試全保留並通過。Repository test 檢查 SQL JOIN、成對 bind、分頁和 SELECT-only；新 API suite afterEach 僅允許 JdbcTemplate.query 且 SessionWriteRepository 無互動，不新增 DML 或行為替代。

## 執行隔離與產物

Java 17，既有 Maven 3.9.11 快取，-o；Mockito agent 沿用 5.17.0 快取，不新增依賴或改 pom。僅複製 Git 追蹤／未忽略的 backend/src 與 pom 到獨立 backend/target/phase02f3-verify-*；沒有覆寫既有 runtime JAR/classes。

資料來源固定 jdbc:oracle:thin:@//127.0.0.1:1/OFFLINE，合成佔位帳密，sql.init.mode=never；測試 context mock JDBC，普通 *Test 選擇不執行 *OracleIT。本機認證／scope／write 外層預設 false，只有專屬測試 initializer 注入合成設定。測試帳密在記憶體產生，grant 在測試 temp 目錄建立且結束清除；沒有真病人 fixture。

交付腳本也清除本程序繼承的 Spring JSON/config 額外來源、profile include 與 JVM/Maven 注入選項，執行後恢復原 process 環境；不改任何全域或運行中服務設定。腳本首版用 java -version 的 stderr 在 Windows PowerShell 5 被視為 ErrorRecord 而停止，改用 --version 的 stdout，保留嚴格 exit code 檢查後完成驗證。

詳細 Maven／Surefire 證據位於 ignored target 與 .integration-private/phase02f3-*.log；不提交原始日誌、密碼或建置產物。

## 完整性與審查

獨立 reviewer 唯讀檢查 tracked diff 與 untracked F3 檔案，未發現可操作阻擋問題；reviewer 沒有跑測試、連網或存取 Oracle。確認 production gate、即時身份／角色驗證、strict bounded grant 與二次授權；文件明示回應開始傳輸後的撤權競態限制。

React／Android、schema／Migration、runtime resources、DTO、Repository／Service、pom 與 HEAD diff 為空。兩個 GET 的契約與角色要求保留。V2 寫入開關預設 false，csrf 仍 503 FEATURE_DISABLED，Visit／Execution 寫入未開放。未啟動 HTTP 服務或改正式資料，未修改原始參考專案。

## 證據限制

本機合成授權成功不代表正式身分服務、正式 grant 管理、Oracle SQL 相容性／權限／真資料或 Android 登入已驗收。正式環境仍 deny-all；操作授權檔者屬可信本機操作者，需保護檔案與父目錄 ACL。回應前重查可攔截已觀測到的撤權，不對外部檔案更新與網路傳輸提供原子撤回保證。

F1 人工 Oracle HTTP 200 與完整 JSON 尾端未核對限制不變。本輪成果留在 feature/v2-phase02f3-trusted-scope 工作樹；HEAD 保持 6747833，不 stage／commit／push／PR。

# Phase 02F-3：本機離線驗收

日期：2026-11-08（Asia/Taipei）。本輪安全驗收方式是 MockMvc + 真 Basic provider + 真本機 grant resolver + mock 外部 JDBC；不啟動 HTTP 服務，不連 Oracle，不建立 Visit／Task，不需提供任何真實帳密。

## 前置條件

- Java 17、PowerShell、Git，既有 Maven 3.9.11 與依賴快取。
- 原始參考專案不作為執行或輸出位置。
- backend/target、測試臨時合成 grant、日誌皆不加入 Git。
- 不新增任何全域環境變數，不更動運行中後端／服務。

## 執行

在正式專案根目錄開啟 PowerShell：

```powershell
powershell -NoProfile -File .\docs\v2\phase-02f\trusted-scope\Test-TrustedScopeOffline.ps1 -JavaHome 'C:\Program Files\Java\jdk-17'
```

預設只跑 F3／F2 授權相關測試並 package；完整 V1／V2 普通離線回歸：

```powershell
powershell -NoProfile -File .\docs\v2\phase-02f\trusted-scope\Test-TrustedScopeOffline.ps1 -JavaHome 'C:\Program Files\Java\jdk-17' -Full
```

若 Maven 未自動找到，以 -MavenCommand 指定既有 mvn.cmd 絕對路徑。腳本只讀 Git 已追蹤與未忽略的 backend/src／pom，複製到每次獨立的 backend/target/phase02f3-verify-*，不覆寫 runtime classes/JAR；只用 -o，不下載套件。資料來源固定 127.0.0.1:1/OFFLINE、sql.init.mode=never，外層 auth／scope／write flags 為 false；測試自己的 Spring Environment 才配置合成身分與 grant。不執行 *OracleIT。

腳本需在新的 PowerShell 程序用 -File 執行；不 dot-source。完成後輸出 Maven 結尾、Surefire 彙總及 log 路徑，失敗會傳回非零狀態。

## 觀察重點

1. LocalVisitScopeApiTest：兩個 GET 真 Basic 身分得到 200；空集合 context 正確，父不存在與跨病人／跨場 pair 為 404。
2. 移除 grant 檔後，下個請求 403 且不查 JDBC；查詢途中撤／縮 grant、撤角色，回應前檢查也拒絕舊資料。
3. 匿名 401、另一個已認證帳號 403、缺 PREVIEW 的 DRAFT 403；patientId query 400。
4. LocalVisitScopeResolverTest：過期、壞檔、重複／未知欄位、非合成病人、過大資料、帳號停用／刪除與舊角色認證拒絕；256 pair 上限與無交叉組合。
5. V2VisitScopeConfigurationTest：production、無 profile、混合 profile、預設關閉皆 deny-all；application property 無法啟用，非 loopback／forwarded 策略被拒絕。
6. VisitReadDefaultDenyApiTest 保持正常產品缺 scope 回 403；mock JDBC 僅接受 query，不呼叫 writer；GET csrf 503 FEATURE_DISABLED，POST 403。

## 本機配置通路的使用界線

11 文件列出 opt-in 格式，供後續核准的合成資料服務使用；本輪未實際設定運行環境或產生可供真庫啟動的檔案。不要為了 HTTP 200 把正式 patientId 加入 grant、修改 bind、啟用 writes、建立測試受檢者或放寬 resolver。正式環境仍無授權 adapter，維持拒絕。真 Oracle HTTP 驗收須另輪授權，不以本離線結果冒稱完成。

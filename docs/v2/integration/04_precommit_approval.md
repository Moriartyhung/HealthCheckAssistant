# 本機提交前核准與安全審核

日期：2026-10-22。分支 integration/v2-phase02e7。只核准一次本機 Commit，不核准 push、遠端變更、歷史重寫、Oracle 連線或 SQL 執行。

## 人工確認（本輪使用者提供）

1. V1 原有兩筆受檢者資料為使用者自行編造的測試資料。
2. V2.0 及後續開發不使用真實受檢者資料。
3. v2_test 密碼從未用於其他服務；本輪沒有讀取或輸出該密碼，也不測試登入。
4. 整合副本已完成虛構資料替換與必要測試。原始 V2 專案保持不變。

## 憑證證據與前次紀錄更正

以 git show 讀取 c4212428fa47abd4c455064d66e01d49b6867aee 的 PatientManagementApiTest.java 及 PatientArrangementApiTest.java，在記憶體內解析 @SpringBootTest 的 datasource password 設定。兩者歷史值長度皆為 0，屬 Mock JDBC 測試的空設定，並非未知固定密碼。前次審核因分類程序未將空值另列而保留疑慮，現據精確比對更正；不將空值描述為真實憑證。

目前兩檔在 src/test 使用明確的測試佔位值、OFFLINE datasource 與 sql.init.mode=never；正式 application 設定沒有使用此值。歷史 .env.example 的告警是範例佔位文字；歷史啟動說明使用安全互動輸入。未測試任何憑證是否可登入。

歷史不因工作樹替換而消失。本輪保留 main／v1.0 及所有原提交；人工資料來源確認只依使用者上述範圍記錄，不擴大宣稱所有未知來源資料已獲核准。12_v1_fixture_TEST.sql 繼續缺席並精確排除，不因本次確認而補入。

## 提交條件

- 本輪先重掃工作樹及全部可達歷史，歷史範例告警按位置及內容分類；任何額外未分類真實憑證風險立即停止。
- 精確列出新增／修改檔案，排除私人稽核、日誌、環境檔、依賴、build 產物及未知 fixture；不整包加入未審查目錄。
- 暫存後再次檢查檔案、blob 與秘密，不僅依賴工作樹掃描。若有不符則不建立 Commit。
- 僅使用指定訊息 feat: integrate HealthCheckAssistant V2 phase 02E-7 建立一次本機 Commit；不 push。

本輪不重新執行全部測試；沿用先前已記錄的後端 64、前端 26 個受影響案例結果及初次整合建置證據，兩者時間／範圍不可混稱。

## 最終檢查結果

工作樹 Gitleaks 掃描為 0 finding；全部可達歷史掃描僅一項已知 .env.example 範例告警，按 Commit／檔案／行號及內容比對確認，沒有其他未分類 finding。候選檔案未包含私人稽核、環境秘密、依賴、產物或未知 fixture；未發現啟用中的 Git hooks。上述為掃描及人工確認範圍內的結論，不保證偵測工具涵蓋所有可能秘密。

暫存差異的預設空白檢查把保留的 SQL CRLF（.gitattributes 的 SQL -text）及來源文件結尾空白行列為警告。為保留已驗收 SQL 位元，本輪不自動改寫；使用單次 core.whitespace=cr-at-eol,-blank-at-eof 重查，仍檢查真正行尾空格與 tab 問題，沒有修改 Git 全域設定。

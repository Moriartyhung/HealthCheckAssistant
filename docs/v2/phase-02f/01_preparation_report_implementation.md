# Phase 02F-1：場次準備診斷 API

日期：2026-10-23（Asia/Taipei）。

## 範圍與 Git 基準

整合專案 D:\HealthCheckAssistant_Git_Integration。開始時工作樹乾淨；fetch 後本機 main 以 fast-forward-only 從 c4212428fa47abd4c455064d66e01d49b6867aee 更新至 fa5fde32d1f20e97ad885b1e35837abc0ef02d2d（GitHub PR #1）。由此建立 feature/v2-phase02f1-preparation-readonly。本輪沒有 commit、push、PR、tag 修改或歷史重寫。

## 已實作

GET /api/v2/sessions/{sessionId}/preparation-report，無 query/body。回應 PreparationReportResponse，Cache-Control: no-store。

SessionController 沿用 access()、V2_READ 及參數白名單；SessionQueryService 重用 ID 驗證、場次 authorize() 及原 assess()。沒有修改 assess() 的能力旗標、blockers 或判斷規則。DRAFT／ARCHIVE／非公開規則仍需 V2_PREVIEW；不能藉此讀取個人 Visit。

SessionRepository 的共用 SELECT 加入 r.ROW_VERSION、r.SOURCE_REF。findPreparation() 在同一 SELECT 取得原 SessionSnapshot、rulesetRowVersion、sourceRef；ID 以 BigDecimal bind，NUMBER(19,0) 以字串輸出。列表／詳情原有回應欄位不變。

PreparationReportChecks 是純資料解讀，不依賴 CommandService 或任何 writer。外層與 readiness 使用同一資料快照、同一 evaluatedAt；Oracle 的單 statement 讀取一致性避免多次 GET 拼出混合 revision。時間是評估時間，不是資料庫 SCN、鎖定租約或命令授權。

## 狀態語意

| 狀態 | 精確意義 |
|---|---|
| PASS | 只有指定的觀測條件有證據；不表示整體就緒 |
| BLOCKED | 已觀測到缺值／不符合狀態，或當前呼叫者缺少既有草稿操作資格 |
| UNKNOWN | 此次缺乏來源／revision 的可用證據，不填預設值 |
| NOT_EVALUATED | 驗證器／命令功能未完成，或本次沒有驗證該項 |

現有 readiness blocker 一對一保留 code/feature/field，reasonCode 沿用 blocker code。以下改為診斷 NOT_EVALUATED：
NOT_EVALUATED、CAPACITY_NOT_FULLY_EVALUATED、DEMAND_SOURCE_UNRESOLVED、WRITER_ISOLATION_UNAVAILABLE、STATION_AUTH_UNAVAILABLE、SOLVER_NOT_IMPLEMENTED，以及非 SAVE_DRAFT 的 WRITE_AUTH_UNAVAILABLE。其他既有 blocker 為 BLOCKED。readiness 本身沒有更改 severity 或內容。

額外觀測：
- RULESET_APPROVAL_RECORDED：只有 STATUS=APPROVED 才 PASS，reason=APPROVED_STATUS_RECORDED；沒有重新驗證 G01／核可人。
- SESSION_START_RECORDED／SESSION_END_RECORDED：有該值才 PASS，reason=RECORDED_VALUE_ONLY；不是時間政策／範圍驗證，矛盾時 readiness 仍提供對應 blocker。
- RULESET_SOURCE：有來源文字仍是 NOT_EVALUATED／SOURCE_NOT_VERIFIED；缺或空白為 UNKNOWN／SOURCE_REF_MISSING、sourceRef=null。來源文字不代表已核對 hash／原文。
- RULESET_REVISION：有版本為 PASS／RECORDED_VALUE_ONLY；缺則 UNKNOWN／RULESET_REVISION_MISSING，rulesetRowVersion=null，不造 "0"。
- RULESET_GUARDS_NOT_EVALUATED：G01_NOT_IMPLEMENTED。
- TRAVEL_NOT_EVALUATED：REQUIRED_TRAVEL_NOT_EVALUATED；未查 travel 表，沒有把 HINT 當 EDGE 或判斷某人是否適用。

checks 允許同 code 分屬多個 feature；前端以 (code,feature,field) 為鍵，不依陣列順序或固定數量。sourceRef 是資料欄位或設計來源識別，不是完成證書，也不是保證可開啟的網址。

## 安全與限制

沒有 DML、NEXTVAL、FOR UPDATE、Migration、資料補建或寫入開關更動。沒有連線正式 Oracle、操作現有 DRAFT 場次、核可 Ruleset、啟動／重啟服務、修改 V1／React／Android 功能。保留原 canSaveDraft 的按權限／開關計算；其餘四項營運能力依原實作仍為 false。

單純看見容量列不代表完整覆蓋、無重疊或資料來源已核可；APPROVED 也不等於可營運／可排程。正式 Oracle SQL 語法與部署驗收仍需另行授權；本輪為離線 API／mapper／安全鏈驗證。

## 檔案

修改：SessionController.java、SessionQueryService.java、SessionRepository.java。
新增：PreparationReportChecks.java、dto/PreparationReportResponse.java、dto/PreparationCheckResponse.java、PreparationReportApiTest.java。
既有 ApplicationSmokeTest 僅更新新增 path／schema 斷言，不改 V1 產品程式。
文件：本目錄 00 計畫與 01～04 交付文件；完整例子位於 examples/。

測試結果見 [02](02_preparation_report_test_results.md)，前端契約見 [03](03_frontend_shared_api_contract.md)，待決策見 [04](04_pending_business_decisions.md)。

# Phase 02F-1 Implementation Plan

> Execution: superpowers:executing-plans, inline in the explicitly requested checkout. No commit, push, PR, additional worktree, Oracle connection or migration.

Goal: Add a read-only preparation report without changing readiness or operational authorization.
Architecture: Extend the shared session SELECT with ruleset version/source metadata; obtain session and ruleset evidence in one statement. SessionQueryService reuses ID validation, authorization and assess(); a pure report builder labels evidence and unevaluated guards. No command dependencies.
Tech Stack: Java 17, Spring Boot, JdbcTemplate, MockMvc, JUnit/Mockito.
Spec: User-approved Phase 02F-1 request (2026-10-23) and phase-02e/04_session_visit_api_plan.md.

## Constraints and review focus
- Work on feature/v2-phase02f1-preparation-readonly from fast-forwarded main.
- All unknowns fail closed; PASS means only the named observed condition.
- DRAFT still needs PREVIEW in addition to READ; no new patient access.
- Null times, version metadata, missing parent, malformed ID and SQL failures retain safe responses.
- One SELECT snapshot; no lock, NEXTVAL, DML or write-service invocation.
- Existing readiness flags and all V1/runtime security configuration remain unchanged.
- Claude's unavailable design/15 questions must not be invented.

## Task 1 — report and contract tests
Files: new PreparationReportApiTest (real repository and mapper exercised in the API suite).
- [x] Add failing MockMvc tests for endpoint, evidence statuses, DRAFT flags, authorization, nulls, errors and no writes.
- [x] Run targeted tests and record the expected missing-route failure.
- [x] Add PreparationReportResponse/PreparationCheckResponse, repository snapshot query, service report method and controller route.
- [x] Verify targeted tests and unchanged readiness behavior.

## Task 2 — full verification and handoff
Files: four requested phase-02f documents; update OpenAPI smoke route assertion only.
- [x] Verify actual mapper and SELECT-only JDBC interactions using synthetic ResultSet rows.
- [x] Run all ordinary *Test cases and package using Java 17, isolated copied build, offline datasource and disabled writes; never run *OracleIT.
- [x] Document formal report and draft Visit/Task/Execution contracts, examples, evidence limits and pending decisions.
- [x] Review diff, V1/React/Android preservation, tag/main pointers and tests; leave all changes uncommitted.

Task 1: complete — API RED 12/14 failures from missing route, GREEN 14/14; full suite 415/415. OpenAPI required/null RED then GREEN 20/20.
Task 2: complete — four delivery documents and four synthetic examples; final package 415/415, 37 suites, 0 failures/errors/skipped; independent read-only review found no actionable issues.
Execution choices: user-specified checkout/branch; no worktree or commits. Report snapshot uses one SELECT. Draft occurrence/attempt numbers proposed as strings; Claude source absent and remains pending.

Final review: independent reviewer, no actionable findings. Actual Oracle execution, deployment authorization and G01-G08 business completeness excluded for lack of runtime evidence and explicit task restrictions; no claim of operational approval.
Implementation-time preservation (historical): protected V1/React/Android/SQL/security paths unchanged; main/origin/main/HEAD at fa5fde32; v1.0 unchanged; index empty; all deliverables uncommitted per user instruction.

## 2026-10-23 人工驗收與進度更新

Phase 02F-1 已實作並完成離線415例測試／package，之後以commit 8a3a9a052ae3ff10fa1480c80f21935a9a55f469交付；PR #3與React Demo PR #2已合併，先前本機同步main至0462f9c88b8b11414226fea07bb81dd849a67af8。上方「未commit／未連Oracle」是原實作輪次的歷史界線，不是目前Git或人工驗收狀態。

2026-10-23 17:16:28 Asia/Taipei，使用者人工GET SessionId=1的preparation-report取得HTTP200，DRAFT／revision字串0／activeCalRev=null／PARTIALLY_EVALUATED及五項能力false符合預期；先前GET csrf為503 FEATURE_DISABLED。完整JSON尾端未核對，沒有逐欄完整驗收或營運核可。正式紀錄見02_preparation_report_test_results.md。本次只更新驗收文件與必要進度紀錄，不重跑API／測試、不改程式或設定、不啟停服務、不commit或push。

## Phase 02F-2 最小範圍提案（2026-10-23 歷史；已由後續實作取代）

建議先只提供GET /api/v2/sessions/{sessionId}/visits及GET /api/v2/visits/{visitId}/tasks；Visit列表先回現有草案的基本業務欄位，詳情專用端點／嵌入tasks／進度彙總可後置。保留03文件的VisitResponse／TaskResponse草案，沒有宣稱已正式核定新契約。

- 授權：V2_READ加擬新增V2_VISIT_READ，DRAFT或非公開資源另需V2_PREVIEW。現有本機角色白名單不支援V2_VISIT_READ，未來需明確實作，現在不可直接加環境角色後啟動。只有READ/PREVIEW不得查個資。
- 最小可信scope方案：本機操作者明確配置sessionId與patientId allowlist，綁定可信principal；缺scope即拒絕，不預設全部可讀、不採request自報actor/scope/header。正式多使用者授權對照另案；本輪不改設定。
- 場次隔離：list先驗父Session授權，SQL以SESSION_ID及允許的PATIENT_ID限制；tasks從父Visit解析SESSION_ID、PATIENT_ID與RULESET_ID，再驗scope，依同visit/session/ruleset查詢，不以patientId跨場聚合。直接visitId不存在或不在授權範圍對外同404，避免揭露存在性；缺角色或場次權限403，需測試拒絕時不洩漏total/items。
- 契約：GET不接受body；page從0、size預設20且1～100；集合回items/total/page/size及sessionId/rulesetId/versionCode context。ID/revision與草案occurrenceNo均字串、nullable時間保留null、required回boolean。patientId是不可當數字轉換的不透明字串；不新增姓名、來源假欄、startedAt或已選站至Task。
- 空集合：有權且父資源存在但沒有Visit／Task，回200、items=[]、total=0；父不存在404，不製造fixture。DRAFT只准預覽既有資料，不代表可以建立Visit。
- 驗證：合成資料測401／403／404、同病人跨場、多病人scope、不同ruleset、空集合、null、分頁、精確字串ID與SELECT-only；現有SessionId=1可驗空集合，但非空場景先用離線測試，不造正式受檢者。
- 邊界：不做POST/PATCH/DELETE、Execution／Token／報到、規則核可、Migration、V1投影或solver；V2_DRAFT_SESSION_WRITE_ENABLED維持false，readiness四項營運能力語意不變。
## 2026-11-07 Phase 02F-2 實際狀態與 Git 整理

F2 已於 commit 9256fee8a5e055c95df83f3d5da747f264d740a1 實作 GET /api/v2/sessions/{sessionId}/visits 與 GET /api/v2/visits/{visitId}/tasks。歷史驗證為 477 項離線測試通過、0 failures/errors/skipped，Maven package 成功；尚未進行 F2 正式 Oracle 驗收。實作／測試／正式 GET 契約以本目錄 06、07、08 文件為準。上方提案及原實作輪次的禁止 commit/push 等敘述保留作歷史，不代表目前進度或本次 Git 交付授權。

V2_VISIT_READ 角色白名單與成對 scope 檢查已實作，但唯一產品 DenyAllVisitScopeResolver 永遠回空；已認證具角色仍為 403，匿名為 401。上方本機 allowlist 只是歷史提案，未採用為可信 grant adapter。F3 的可信身分、授權來源、撤權與稽核仍待設計實作，不得用 patientId/query/header 當身分證明。

遠端 main 7c9d32c 已合併 PR #5 React／Android 前端；本次沿用 F2 分支，以 merge 整合並保留 9256fee，不 rebase、不 force push。前端尚未串接兩個 GET，Web 嵌入 tasks 的介面、Android 集合 context／分頁及 patientId 查詢差異需後續處理。正式 Visit／Execution 寫入保持未開放。

F1 人工 HTTP 200 紀錄與完整 JSON 尾端未核對限制完整保留。本次不連 Oracle、不 Migration、不修改場次；整合後只做必要離線驗證，結果另記錄於交付 PR。原三份文件更新前已核對既有備份 SHA-256 完全一致，備份不改動。

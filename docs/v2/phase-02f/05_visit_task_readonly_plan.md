# Phase 02F-2 Implementation Plan

Goal: Add two SELECT-only Visit/Task queries with privacy authorization and deny-by-default trusted scope.
Spec: User-approved Phase 02F-2 request and phase-02e/04_session_visit_api_plan.md; prior contract in 03.
Architecture: Add V2_VISIT_READ to local role validation. A VisitScopeResolver binds an immutable map of session -> patients to the authenticated principal; production implementation grants nothing. Controller enforces READ+VISIT_READ, scope subject equality and query allowlist. Service checks ID/page and preview policy. Repository returns parent context, count and paged children from one SELECT snapshot; all scope keys and IDs are binds.
Tech: Java17 / Spring Boot / JdbcTemplate / JUnit / MockMvc.
Execution: inline using executing-plans and TDD; independent final read-only review. No commit/push/PR.

## Constraints and decisions
- Branch feature/v2-phase02f2-visit-task-readonly from origin/main 0462f9c.
- Three uncommitted F1 documents copied into ignored .integration-private/phase02f2-doc-backup and hashes verified; preserve original changes.
- No Oracle/service access, DML, NEXTVAL, migration, V1/frontend/Android change or write enable.
- Authenticated roles alone do not grant patient access; missing/empty/mismatched scope denied.
- Pair-scoped map avoids Cartesian product between separately allowed sessions/patients.
- Direct visit outside scope is indistinguishable from absent (404). Missing role/scope or forbidden session preview ->403.
- DRAFT requires PREVIEW; no live registration authorization inferred.
- Fixed ID ordering, page0/size20 (1..100), strings for IDs/revisions/occurrences, null times, strict Y/N boolean.
- No patient names, execution times, tokens, progress guesses or source persistence assumptions.

## Task 1 — tests and read model
Files: new v2/visit DTOs, VisitReadScope, VisitScopeResolver, DenyAllVisitScopeResolver, VisitReadAuthorization, VisitReadPage, VisitReadController, VisitReadService, VisitReadRepository; new scope/API/repository tests; local role whitelist and its test.
- [x] Write API/scope/repository tests; observe missing-route/role failure before product implementation.
- [x] Implement two GETs, immutable paired scope abstraction and default deny resolver.
- [x] Enforce same session/ruleset/visit joins and filtered count/page in one SQL statement; strict mapping.
- [x] Verify nulls, errors, pagination, unknown params, scoped IDs, archived/DRAFT policy, no writer calls.

## Task 2 — full regression and handoff
- [x] Update Swagger smoke assertions for two new paths and formal DTOs.
- [x] Run all ordinary *Test cases and isolated package with OFFLINE datasource; exclude *OracleIT.
- [x] Write 06 implementation, 07 tests, 08 shared contract/examples, 09 pending authorization/business decisions.
- [x] Independent review; verify 3 preserved document hashes, protected paths, no staged changes, no commits.

Task 1 complete: route RED 4 failures/6 then GREEN6; role RED1/72 then GREEN72. Scoped/API/repository/type tests passed.
Task 2 verification/docs complete: full suite477,41suites,package SUCCESS. Independent read-only review complete with no actionable findings; final preservation audit passed; no commit.

Final review: independent reviewer, no actionable findings. Oracle SQL execution/plans, actual JDBC behavior and deployment permissions remain unverified under explicit no-Oracle constraint.
Preservation: three preexisting F1 documents hash-identical to backup; protected V1/React/Android/SQL/resources/session paths unchanged. All20 changed/new Java sources match final tested build snapshot. No staged changes; HEAD/main/origin/main remain0462f9c; v1.0 unchanged.

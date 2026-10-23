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
Final preservation: protected V1/React/Android/SQL/security paths unchanged; main/origin/main/HEAD at fa5fde32; v1.0 unchanged; index empty; all deliverables uncommitted per user instruction.

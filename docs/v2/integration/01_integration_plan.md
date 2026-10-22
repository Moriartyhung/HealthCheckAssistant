# V2.0 Git Integration Implementation Plan

> For agentic workers: use superpowers:executing-plans for inline execution. User restrictions override commit and worktree defaults; no staging, commit, push, merge, reset, clean or extra checkout is authorized.

**Goal:** Preserve main/v1.0/V1/Android history while selectively integrating the source V2.0 through Phase 02E-7 into integration/v2-phase02e7.

**Architecture:** Source remains read-only. Copy only backend source/tests, frontend source/tests/public/build manifests, and docs/v2; preserve identical tracked V1 files. Merge shared configuration deliberately; sanitize current operational approvals without altering versioned DDL or history.

**Tech Stack:** Java17 / Spring Boot3.5.9 / React / Vite / Oracle19c SQL source / Git / Gitleaks.

**Spec:** User-authorized scope is recorded by this plan and the integration report; no Phase02F or V2.1 implementation.

## Constraints and review focus

- No Oracle connection or SQL/Migration execution. No production credentials in tests. No running service changes.
- Do not downgrade remote V1.1 README or lose release exclusions from .gitignore.
- Existing seed and personal-data origin cannot be assumed synthetic; withhold uncertain new data and report existing tracked risk.
- Current sanitized files do not remove historical credentials; owner rotation/attestation is a pre-commit blocker.
- Use non-Oracle tests only. Never run *OracleIT or opt-in migration/acceptance commands.

## Tasks

- [x] Check branch, clean target, HEAD/v1.0 and read-only source hash baseline.
- [x] Compare eight shared files; retain newer V1.1 text and union ignore patterns; integrate only reviewed V2 code deltas.
- [x] Copy approved source and docs without mirror/delete; withhold uncertain V1 fixture import.
- [x] Replace current startup secret instructions and reset SQL approvals/references to fail-closed templates; preserve DDL and immutable history.
- [x] Add collaborator instructions, phase boundaries and offline React workflow.
- [x] Run dedicated redacted working-tree/history scans, frontend/backend offline checks and final preservation/source-hash verification.
- [x] Record exact results, excluded files and blockers; stop without staging or committing.

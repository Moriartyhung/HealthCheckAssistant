-- DISTRIBUTION TEMPLATE: NOT APPROVED. No prior production authorization is carried forward.
-- TEMPLATE ONLY. Default values deliberately prevent all DDL.
-- Do not run against production. Review a copy and obtain isolated authorization first.
-- Changes to launch parameters require a newly signed launch-copy checksum.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET ECHO ON
SET DEFINE ON
DEFINE HC_EXECUTION_APPROVAL = 'NOT_APPROVED'
DEFINE HC_ISOLATED_CONFIRMATION = 'NOT_CONFIRMED'
DEFINE HC_EXPECT_DB_UNIQUE_NAME = 'UNSET'
DEFINE HC_EXPECT_CON_NAME = 'UNSET'
@@00_execution_guard.sql
@@10_precheck_readonly.sql
@@V2000_001_tables.sql
@@V2000_002_keys.sql
@@V2000_003_checks.sql
@@V2000_004_foreign_keys.sql
@@V2000_005_indexes.sql
@@V2000_006_sequences.sql
PROMPT DDL stages finished. NO rows migrated. Run read-only validation in a new session.
-- Do not include seed or application startup.

-- TEST ONLY. V1 baseline must already exist in HEALTH_CHECK_TEST.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET ECHO ON
SET DEFINE ON
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/01_test_settings_DRAFT.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/00_execution_guard.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/10_precheck_readonly.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_001_tables.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_002_keys.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_003_checks.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_004_foreign_keys.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_005_indexes.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_006_sequences.sql"
PROMPT Test DDL stages finished. Validate in a new HEALTH_CHECK_TEST session.

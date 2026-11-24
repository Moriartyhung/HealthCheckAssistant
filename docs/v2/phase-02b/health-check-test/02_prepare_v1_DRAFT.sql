-- TEST ONLY. Run once, empty HEALTH_CHECK_TEST owner only.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/01_test_settings_DRAFT.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/00_execution_guard.sql"
-- The separately reviewed synthetic V1 fixture is not distributed in this repository.
BEGIN
  RAISE_APPLICATION_ERROR(-20634,'STOP: historical synthetic fixture driver unavailable; use the empty-schema workflow');
END;
/

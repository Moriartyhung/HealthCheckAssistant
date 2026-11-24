-- Read-only baseline gate for scheduler continuation.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET SERVEROUTPUT ON
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/00_execution_guard.sql"
SET TRANSACTION READ ONLY;
DECLARE
  n NUMBER;
BEGIN
  -- Only the six original tables and their six PK indexes may exist at this point.
  SELECT COUNT(*) INTO n FROM USER_OBJECTS;
  IF n <> 12 THEN RAISE_APPLICATION_ERROR(-20630, 'STOP: expected exactly six V1 tables and six PK indexes'); END IF;
END;
/
ROLLBACK;
DEFINE HC_TEST_VALIDATOR_LOADED = NO
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/scheduler-readiness/02_check_empty_v1_tables.sql"
BEGIN
  IF '&&HC_TEST_VALIDATOR_LOADED' <> 'YES' THEN
    RAISE_APPLICATION_ERROR(-20604, 'STOP: required test validation script was not loaded');
  END IF;
END;
/
UNDEFINE HC_TEST_VALIDATOR_LOADED
DEFINE HC_TEST_VALIDATOR_LOADED = YES

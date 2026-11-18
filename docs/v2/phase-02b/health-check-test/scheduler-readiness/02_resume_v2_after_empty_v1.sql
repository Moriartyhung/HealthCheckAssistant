-- Continue only from the verified six-table baseline.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET DEFINE ON
DEFINE HC_PHASE02B_SQL_ROOT = UNSET
SET SERVEROUTPUT ON
DEFINE HC_EXECUTION_APPROVAL = NOT_APPROVED
DEFINE HC_ISOLATED_CONFIRMATION = NOT_CONFIRMED
DEFINE HC_EXPECT_DB_UNIQUE_NAME = UNSET
DEFINE HC_EXPECT_CON_NAME = UNSET
DEFINE HC_TEST_GUARD_LOADED = NO
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/00_execution_guard.sql"
BEGIN
  IF '&&HC_TEST_GUARD_LOADED' <> 'YES' THEN
    RAISE_APPLICATION_ERROR(-20600, 'STOP: required test guard script was not loaded');
  END IF;
END;
/
UNDEFINE HC_TEST_GUARD_LOADED
DECLARE
BEGIN
  IF NVL(UPPER(SYS_CONTEXT('USERENV','DB_NAME')), '#') <> 'ORCL'
     OR NVL(UPPER(SYS_CONTEXT('USERENV','SERVICE_NAME')), '#') NOT IN ('ORCL','SYS$USERS') THEN
    RAISE_APPLICATION_ERROR(-20620,'STOP: unexpected ORCL database or session service');
  END IF;
END;
/
DEFINE HC_TEST_VALIDATOR_LOADED = NO
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/scheduler-readiness/02_check_empty_v1_baseline.sql"
BEGIN
  IF '&&HC_TEST_VALIDATOR_LOADED' <> 'YES' THEN
    RAISE_APPLICATION_ERROR(-20604, 'STOP: required test validation script was not loaded');
  END IF;
END;
/
UNDEFINE HC_TEST_VALIDATOR_LOADED
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_001_tables.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_002_keys.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_003_checks.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_004_foreign_keys.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_005_indexes.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_006_sequences.sql"
DEFINE HC_TEST_VALIDATOR_LOADED = NO
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/20_validate_schema_readonly.sql"
BEGIN
  IF '&&HC_TEST_VALIDATOR_LOADED' <> 'YES' THEN
    RAISE_APPLICATION_ERROR(-20604, 'STOP: required test validation script was not loaded');
  END IF;
END;
/
UNDEFINE HC_TEST_VALIDATOR_LOADED
SELECT COUNT(*) AS v2_table_count FROM USER_TABLES WHERE SUBSTR(TABLE_NAME,1,3)='HC_';
PROMPT V2 continuation and empty-schema validation complete.

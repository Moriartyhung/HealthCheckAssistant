WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET ECHO OFF
SET VERIFY OFF
SET DEFINE ON
DEFINE HC_PHASE02B_SQL_ROOT = UNSET
-- Review a local copy and set the approvals and identity values after verifying the ORCL target.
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
     OR NVL(UPPER(SYS_CONTEXT('USERENV','SERVICE_NAME')), '#') NOT IN ('ORCL', 'SYS$USERS') THEN
    RAISE_APPLICATION_ERROR(-20620, 'STOP: expected ORCL database and an approved session service');
  END IF;
END;
/
-- Empty V1 objects are FK dependencies; no fixtures or source rows are loaded.
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/11_v1_schema_TEST.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_001_tables.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_002_keys.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_003_checks.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_004_foreign_keys.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_005_indexes.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/V2000_006_sequences.sql"
SELECT COUNT(*) AS v2_table_count FROM USER_TABLES WHERE SUBSTR(TABLE_NAME,1,3) = 'HC_';

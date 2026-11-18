-- One F5 invocation: do not rely on settings surviving separate Script Runner runs.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/01_test_settings_DRAFT.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/30_reconcile_v1_readonly.sql"

-- One F5 invocation. Initial-empty acceptance only, before any V2 fixture.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/01_test_settings_DRAFT.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/20_validate_schema_readonly.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/30_reconcile_v1_readonly.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/40_guard_diagnostics_readonly.sql"
@"&&HC_PHASE02B_SQL_ROOT/health-check-test/50_validate_test_isolation_readonly.sql"

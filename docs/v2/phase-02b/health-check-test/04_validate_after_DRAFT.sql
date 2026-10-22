-- One F5 invocation. Initial-empty acceptance only, before any V2 fixture.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@01_test_settings_DRAFT.sql
@@20_validate_schema_readonly.sql
@@30_reconcile_v1_readonly.sql
@@40_guard_diagnostics_readonly.sql
@@50_validate_test_isolation_readonly.sql

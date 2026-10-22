-- One F5 invocation: do not rely on settings surviving separate Script Runner runs.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@01_test_settings_DRAFT.sql
@@30_reconcile_v1_readonly.sql

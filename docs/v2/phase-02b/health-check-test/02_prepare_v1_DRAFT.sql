-- TEST ONLY. Run once, empty HEALTH_CHECK_TEST owner only.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
@@01_test_settings_DRAFT.sql
@@00_execution_guard.sql
@@11_v1_schema_TEST.sql
@@12_v1_fixture_TEST.sql
@@10_precheck_readonly.sql
PROMPT Synthetic V1 test baseline ready; no V2 tables created here.

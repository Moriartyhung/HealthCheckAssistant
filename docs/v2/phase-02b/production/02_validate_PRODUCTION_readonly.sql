-- OPTIONAL POST-DDL ACCEPTANCE ENTRY, empty V2 schema only.
-- No DDL/DML. Same production approval and fixed identity gate.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
@@01_production_approval.sql
@@04_admin_review_confirmation.sql
@@00_production_guard.sql
@@../20_validate_schema_readonly.sql
@@../30_reconcile_v1_readonly.sql
@@../40_guard_diagnostics_readonly.sql
PROMPT Review all detailed validation/reconciliation output. No data migration was performed.

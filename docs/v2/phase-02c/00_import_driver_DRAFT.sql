-- HUMAN ENTRY ONLY. One dedicated session; this file never rebuilds Schema.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
@@10_precheck_readonly.sql
@@20_import_teacher_draft.sql
PROMPT Entry end reached; this PROMPT is not an acceptance receipt. Validate in a NEW session.

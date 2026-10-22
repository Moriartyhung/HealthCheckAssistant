-- DISTRIBUTION TEMPLATE: NOT APPROVED. No prior production authorization is carried forward.
-- MANUAL WORK COPY ONLY. Default values reject every import/validation entry.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE ON
SET VERIFY OFF

DEFINE HC_IMPORT_APPROVAL = 'NOT_APPROVED'
DEFINE HC_IMPORT_OPERATOR_REF = 'UNSET'

-- Required approval: IMPORT_TEACHER_DRAFT_HEALTH_CHECK_ORCL
-- Fill the real original import operator's ASCII audit ID (1..100 chars).
-- Keep that same audit ID for later standalone validation of this import.

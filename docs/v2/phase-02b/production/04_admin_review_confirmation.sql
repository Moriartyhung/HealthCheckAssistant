-- DISTRIBUTION TEMPLATE: NOT APPROVED. No prior production authorization is carried forward.
-- Default UNVERIFIED. Fill ONLY after an administrator completed the independent review.
-- These are manual evidence references, not a machine-signed receipt.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE ON
SET VERIFY OFF

DEFINE HC_DBA_REVIEW_STATUS = 'NOT_REVIEWED'
DEFINE HC_DBA_REVIEWER_REF = 'UNSET'
DEFINE HC_DBA_EVIDENCE_REF = 'UNSET'
DEFINE HC_DBA_CHANGE_REF = 'UNSET'
DEFINE HC_DBA_REVIEWED_AT_UTC = 'UNSET'
-- Required status: REVIEWED_FOR_HEALTH_CHECK_ORCL
-- CHANGE_REF must exactly match this deployment's HC_PROD_CHANGE_REF.
-- REVIEWED_AT_UTC must be the actual admin output timestamp YYYY-MM-DDTHH24:MI:SSZ.
-- Reviewer/evidence are trusted ASCII IDs, not passwords, SQL text or quoted paths.

-- DISTRIBUTION TEMPLATE: NOT APPROVED. No prior production authorization is carried forward.
-- PRODUCTION APPROVAL TEMPLATE. Edit a reviewed execution copy manually.
-- Values deliberately block execution. Do not use any isolated/test approval value.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE ON
SET VERIFY OFF
DEFINE HC_PROD_APPROVAL = 'NOT_APPROVED'
DEFINE HC_PROD_RISK_ACK = 'NOT_ACCEPTED'
DEFINE HC_PROD_OPERATOR_REF = 'UNSET'
DEFINE HC_PROD_CHANGE_REF = 'UNSET'
-- Fixed target, NOT configurable here: HEALTH_CHECK / DB orcl / container orcl.
-- Required approval: DEPLOY_V2_HEALTH_CHECK_ORCL
-- Required risk acknowledgment: SKIP_TEST_AND_EXTRA_BACKUP_ACCEPTED
-- Operator/change references: trusted ASCII identifiers, not passwords or SQL text.

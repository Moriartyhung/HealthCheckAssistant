-- DISTRIBUTION TEMPLATE: NOT APPROVED. No prior production authorization is carried forward.
-- HUMAN-EDITED WORK COPY ONLY. Defaults reject every owner operation.
-- Never add CONNECT, production credentials or a production-owner mapping.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT SQL.SQLCODE ROLLBACK
SET DEFINE ON
SET VERIFY OFF
DEFINE HC_EXECUTION_APPROVAL = 'NOT_APPROVED'
DEFINE HC_ISOLATED_CONFIRMATION = 'NOT_CONFIRMED'
DEFINE HC_EXPECT_DB_UNIQUE_NAME = 'UNSET'
DEFINE HC_EXPECT_CON_NAME = 'UNSET'
-- Only after manual review in a separate test connection:
-- HC_EXECUTION_APPROVAL: TEST_SCHEMA_REVIEW_APPROVED
-- HC_ISOLATED_CONFIRMATION: ONLY_HEALTH_CHECK_TEST
-- Identity values: actual existing test PDB/database, verified by the DBA.

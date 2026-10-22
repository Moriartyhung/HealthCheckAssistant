-- PRODUCTION ENTRY: HEALTH_CHECK / orcl / orcl.
-- Nothing was executed when this file was generated.
-- Use a fresh dedicated session, no pending business DML, and a single executor.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE ON
SET VERIFY OFF
SET SERVEROUTPUT ON
@@01_production_approval.sql
@@04_admin_review_confirmation.sql
@@00_production_guard.sql
SELECT SYS_CONTEXT('USERENV','SESSION_USER') AS SESSION_USER,
       SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS CURRENT_SCHEMA,
       SYS_CONTEXT('USERENV','DB_UNIQUE_NAME') AS DB_UNIQUE_NAME,
       SYS_CONTEXT('USERENV','CON_NAME') AS CON_NAME,
       SYS_CONTEXT('USERENV','ISDBA') AS ISDBA FROM DUAL;
PROMPT Production approval and DBA evidence checked. Run owner-only V1/schema precheck.
@@10_precheck_readonly.sql
-- Owner precheck stops on errors; keep the explicit directive before DDL.
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
@@00_production_guard.sql
@@V2000_001_tables.sql
@@V2000_002_keys.sql
@@V2000_003_checks.sql
@@V2000_004_foreign_keys.sql
@@V2000_005_indexes.sql
@@V2000_006_sequences.sql
PROMPT Script end reached. This is NOT acceptance: review ALL output and run read-only validation.
-- No seed, row migration, app startup, cleanup or automatic rollback DDL.

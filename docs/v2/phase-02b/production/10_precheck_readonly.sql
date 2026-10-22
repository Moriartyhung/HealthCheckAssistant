-- PRODUCTION OWNER READ ONLY. No elevated catalog access is required by this file.
-- Snapshot below is the user's manual report, not a database observation by this task.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET SERVEROUTPUT ON
SET TRANSACTION READ ONLY;

SELECT SYS_CONTEXT('USERENV','SESSION_USER') AS SESSION_USER,
       SYS_CONTEXT('USERENV','CURRENT_SCHEMA') AS CURRENT_SCHEMA,
       SYS_CONTEXT('USERENV','DB_UNIQUE_NAME') AS DB_UNIQUE_NAME,
       SYS_CONTEXT('USERENV','CON_NAME') AS CON_NAME,
       DBTIMEZONE AS DB_TIMEZONE, SESSIONTIMEZONE AS SESSION_TIMEZONE
FROM DUAL;
-- Database NLS facts through the normal dictionary; protected instance checks are DBA-only.
SELECT PARAMETER,VALUE FROM NLS_DATABASE_PARAMETERS
 WHERE PARAMETER IN ('NLS_CHARACTERSET','NLS_NCHAR_CHARACTERSET');
SELECT DEFAULT_TABLESPACE,TEMPORARY_TABLESPACE FROM USER_USERS;
SELECT TABLESPACE_NAME,BYTES,MAX_BYTES FROM USER_TS_QUOTAS;
SELECT PRIVILEGE FROM SESSION_PRIVS WHERE PRIVILEGE IN ('CREATE TABLE','CREATE SEQUENCE','UNLIMITED TABLESPACE');
SELECT TABLE_NAME, CONSTRAINT_NAME, CONSTRAINT_TYPE, STATUS, VALIDATED, SEARCH_CONDITION_VC
FROM USER_CONSTRAINTS
WHERE TABLE_NAME IN ('PATIENT', 'CHECK_STATION', 'EXAM_ITEM', 'EXAM_PREREQUISITE', 'PATIENT_EXAM', 'CHECK_CONFIRMATION')
ORDER BY TABLE_NAME, CONSTRAINT_TYPE, CONSTRAINT_NAME;

DECLARE
  n NUMBER;
  PROCEDURE expect_count(p_table VARCHAR2, p_count NUMBER) IS
  BEGIN
    -- Names below come only from this fixed release whitelist; no user input.
    CASE p_table
      WHEN 'PATIENT' THEN SELECT COUNT(*) INTO n FROM HEALTH_CHECK.PATIENT;
      WHEN 'CHECK_STATION' THEN SELECT COUNT(*) INTO n FROM HEALTH_CHECK.CHECK_STATION;
      WHEN 'EXAM_ITEM' THEN SELECT COUNT(*) INTO n FROM HEALTH_CHECK.EXAM_ITEM;
      WHEN 'EXAM_PREREQUISITE' THEN SELECT COUNT(*) INTO n FROM HEALTH_CHECK.EXAM_PREREQUISITE;
      WHEN 'PATIENT_EXAM' THEN SELECT COUNT(*) INTO n FROM HEALTH_CHECK.PATIENT_EXAM;
      WHEN 'CHECK_CONFIRMATION' THEN SELECT COUNT(*) INTO n FROM HEALTH_CHECK.CHECK_CONFIRMATION;
      ELSE RAISE_APPLICATION_ERROR(-20010, 'Unlisted table');
    END CASE;
    IF n <> p_count THEN
      RAISE_APPLICATION_ERROR(-20012, 'Snapshot count changed: ' || p_table || ' expected ' || p_count || ', actual ' || n);
    END IF;
  END;
  PROCEDURE expect_column(p_table VARCHAR2,p_col VARCHAR2,p_len NUMBER,p_nullable VARCHAR2) IS
  BEGIN
    SELECT COUNT(*) INTO n FROM USER_TAB_COLUMNS
    WHERE TABLE_NAME=p_table AND COLUMN_NAME=p_col AND NULLABLE=p_nullable
      AND ((p_len IS NOT NULL AND DATA_TYPE='VARCHAR2' AND DATA_LENGTH=p_len AND CHAR_USED='B')
        OR (p_len IS NULL AND DATA_TYPE='TIMESTAMP(6)' AND DATA_SCALE=6));
    IF n <> 1 THEN RAISE_APPLICATION_ERROR(-20013, 'V1 column mismatch: '||p_table||'.'||p_col); END IF;
  END;
  PROCEDURE expect_key(p_table VARCHAR2,p_type VARCHAR2,p_columns VARCHAR2,p_parent VARCHAR2 DEFAULT NULL,p_refs VARCHAR2 DEFAULT NULL) IS
    m NUMBER;
  BEGIN
    SELECT COUNT(*) INTO m
    FROM USER_CONSTRAINTS c
    WHERE c.TABLE_NAME=p_table AND c.CONSTRAINT_TYPE=p_type
      AND c.STATUS='ENABLED' AND c.VALIDATED='VALIDATED'
      AND (SELECT LISTAGG(cc.COLUMN_NAME,',') WITHIN GROUP(ORDER BY cc.POSITION)
           FROM USER_CONS_COLUMNS cc WHERE cc.CONSTRAINT_NAME=c.CONSTRAINT_NAME)=p_columns
      AND (p_type <> 'R' OR
           (c.R_OWNER='HEALTH_CHECK' AND c.DELETE_RULE='NO ACTION'
             AND EXISTS(SELECT 1 FROM USER_CONSTRAINTS pc
                        WHERE pc.CONSTRAINT_NAME=c.R_CONSTRAINT_NAME AND pc.TABLE_NAME=p_parent
                        AND (SELECT LISTAGG(rc.COLUMN_NAME,',') WITHIN GROUP(ORDER BY rc.POSITION)
                             FROM USER_CONS_COLUMNS rc WHERE rc.CONSTRAINT_NAME=pc.CONSTRAINT_NAME)=p_refs)));
    IF m<>1 THEN RAISE_APPLICATION_ERROR(-20014,'V1 key mismatch: '||p_table||' '||p_columns); END IF;
  END;
BEGIN
  DBMS_OUTPUT.PUT_LINE('Owner-visible Oracle version: '||DBMS_DB_VERSION.VERSION||'.'||DBMS_DB_VERSION.RELEASE);
  SELECT COUNT(*) INTO n FROM NLS_DATABASE_PARAMETERS
    WHERE PARAMETER IN ('NLS_CHARACTERSET','NLS_NCHAR_CHARACTERSET') AND VALUE IS NOT NULL;
  IF n<>2 THEN RAISE_APPLICATION_ERROR(-20730,'Database NLS facts missing; stop, do not substitute session values'); END IF;
  IF DBMS_DB_VERSION.VERSION < 19 THEN
    RAISE_APPLICATION_ERROR(-20004,'This draft targets Oracle 19c or later; stop and review compatibility');
  END IF;
  IF SYS_CONTEXT('USERENV','SESSION_USER')<>'HEALTH_CHECK'
     OR SYS_CONTEXT('USERENV','CURRENT_SCHEMA')<>'HEALTH_CHECK' THEN
    RAISE_APPLICATION_ERROR(-20003,'Use the schema-owner read-only session, not CURRENT_SCHEMA masquerading');
  END IF;
  SELECT COUNT(*) INTO n FROM USER_TABLES WHERE TABLE_NAME IN ('PATIENT', 'CHECK_STATION', 'EXAM_ITEM', 'EXAM_PREREQUISITE', 'PATIENT_EXAM', 'CHECK_CONFIRMATION');
  IF n<>6 THEN RAISE_APPLICATION_ERROR(-20015,'V1 six tables missing'); END IF;
  SELECT COUNT(*) INTO n FROM USER_TAB_COLUMNS WHERE TABLE_NAME IN ('PATIENT', 'CHECK_STATION', 'EXAM_ITEM', 'EXAM_PREREQUISITE', 'PATIENT_EXAM', 'CHECK_CONFIRMATION');
  IF n<>20 THEN RAISE_APPLICATION_ERROR(-20016,'V1 column set changed'); END IF;
  expect_count('PATIENT',3);
  expect_column('PATIENT','PATIENT_ID',20,'N');
  expect_column('PATIENT','PATIENT_NAME',100,'N');
  expect_count('CHECK_STATION',5);
  expect_column('CHECK_STATION','STATION_ID',10,'N');
  expect_column('CHECK_STATION','STATION_NAME',100,'N');
  expect_count('EXAM_ITEM',5);
  expect_column('EXAM_ITEM','EXAM_ID',10,'N');
  expect_column('EXAM_ITEM','EXAM_NAME',100,'N');
  expect_column('EXAM_ITEM','STATION_ID',10,'N');
  expect_column('EXAM_ITEM','START_TIME',5,'N');
  expect_column('EXAM_ITEM','END_TIME',5,'N');
  expect_count('EXAM_PREREQUISITE',4);
  expect_column('EXAM_PREREQUISITE','EXAM_ID',10,'N');
  expect_column('EXAM_PREREQUISITE','REQUIRED_EXAM_ID',10,'N');
  expect_count('PATIENT_EXAM',12);
  expect_column('PATIENT_EXAM','PATIENT_ID',20,'N');
  expect_column('PATIENT_EXAM','EXAM_ID',10,'N');
  expect_column('PATIENT_EXAM','STATUS',20,'N');
  expect_column('PATIENT_EXAM','COMPLETED_AT',NULL,'Y');
  expect_count('CHECK_CONFIRMATION',9);
  expect_column('CHECK_CONFIRMATION','CODE1',100,'N');
  expect_column('CHECK_CONFIRMATION','PATIENT_ID',20,'N');
  expect_column('CHECK_CONFIRMATION','EXAM_ID',10,'N');
  expect_column('CHECK_CONFIRMATION','CREATED_AT',NULL,'N');
  expect_column('CHECK_CONFIRMATION','USED_AT',NULL,'Y');
  expect_key('PATIENT','P','PATIENT_ID');
  expect_key('CHECK_STATION','P','STATION_ID');
  expect_key('EXAM_ITEM','P','EXAM_ID');
  expect_key('EXAM_PREREQUISITE','P','EXAM_ID,REQUIRED_EXAM_ID');
  expect_key('PATIENT_EXAM','P','PATIENT_ID,EXAM_ID');
  expect_key('CHECK_CONFIRMATION','P','CODE1');
  expect_key('EXAM_ITEM','R','STATION_ID','CHECK_STATION','STATION_ID');
  expect_key('EXAM_PREREQUISITE','R','EXAM_ID','EXAM_ITEM','EXAM_ID');
  expect_key('EXAM_PREREQUISITE','R','REQUIRED_EXAM_ID','EXAM_ITEM','EXAM_ID');
  expect_key('PATIENT_EXAM','R','PATIENT_ID','PATIENT','PATIENT_ID');
  expect_key('PATIENT_EXAM','R','EXAM_ID','EXAM_ITEM','EXAM_ID');
  expect_key('CHECK_CONFIRMATION','R','PATIENT_ID,EXAM_ID','PATIENT_EXAM','PATIENT_ID,EXAM_ID');
  FOR k IN (SELECT 'P' typ,6 expected FROM DUAL UNION ALL SELECT 'R',6 FROM DUAL UNION ALL SELECT 'C',17 FROM DUAL) LOOP
    SELECT COUNT(*) INTO n FROM USER_CONSTRAINTS WHERE CONSTRAINT_TYPE=k.typ
      AND TABLE_NAME IN ('PATIENT', 'CHECK_STATION', 'EXAM_ITEM', 'EXAM_PREREQUISITE', 'PATIENT_EXAM', 'CHECK_CONFIRMATION');
    IF n<>k.expected THEN RAISE_APPLICATION_ERROR(-20017,'V1 constraint-type count drift: '||k.typ); END IF;
  END LOOP;
  SELECT COUNT(*) INTO n FROM USER_CONSTRAINTS WHERE TABLE_NAME IN ('PATIENT', 'CHECK_STATION', 'EXAM_ITEM', 'EXAM_PREREQUISITE', 'PATIENT_EXAM', 'CHECK_CONFIRMATION')
    AND (STATUS<>'ENABLED' OR VALIDATED<>'VALIDATED');
  IF n<>0 THEN RAISE_APPLICATION_ERROR(-20018,'V1 disabled/nonvalidated constraint'); END IF;
  SELECT COUNT(*) INTO n FROM USER_OBJECTS
    WHERE SUBSTR(OBJECT_NAME,1,3)='HC_' OR OBJECT_NAME IN ('HC_MIG_BATCH', 'HC_RULESET', 'HC_EXAM_DEF', 'HC_LOCATION', 'HC_CHECKPOINT', 'HC_OFFERING',
    'HC_EXAM_RULE', 'HC_TRAVEL_TIME', 'HC_SESSION', 'HC_CAL_REV', 'HC_CP_WINDOW', 'HC_OFFER_WINDOW', 'HC_VISIT', 'HC_VISIT_EXAM', 'HC_EXECUTION',
    'HC_EXEC_EVENT', 'HC_TOKEN', 'HC_VISIT_EVENT', 'HC_LEGACY_EXAM_MAP', 'HC_LEGACY_PE_MAP', 'HC_COMPAT_SCOPE', 'HC_MIG_ISSUE', 'PK_MB', 'U_MB_01', 'PK_RS',
    'U_RS_01', 'PK_ED', 'U_ED_01', 'U_ED_02', 'PK_LO', 'U_LO_01', 'U_LO_02', 'PK_CP', 'U_CP_01', 'U_CP_02', 'PK_OF', 'U_OF_01', 'U_OF_02', 'U_OF_03', 'PK_ER',
    'U_ER_01', 'PK_TR', 'U_TR_01', 'PK_SE', 'U_SE_01', 'U_SE_02', 'PK_CA', 'U_CA_01', 'PK_CW', 'U_CW_01', 'PK_OW', 'U_OW_01', 'PK_VI', 'U_VI_01', 'U_VI_02',
    'U_VI_03', 'U_VI_04', 'PK_TA', 'U_TA_01', 'U_TA_02', 'U_TA_03', 'PK_EX', 'U_EX_01', 'U_EX_02', 'U_EX_03', 'PK_EE', 'U_EE_01', 'PK_TK', 'U_TK_01', 'U_TK_02',
    'PK_VE', 'U_VE_01', 'PK_EM', 'U_EM_01', 'PK_PM', 'U_PM_01', 'U_PM_02', 'PK_CS', 'U_CS_01', 'PK_MI', 'U_MI_01', 'NN_MB_01', 'NN_MB_02', 'NN_MB_03',
    'NN_MB_04', 'NN_MB_05', 'NN_MB_06', 'NN_MB_07', 'NN_MB_08', 'NN_MB_09', 'NN_MB_10', 'NN_MB_11', 'NN_RS_01', 'NN_RS_02', 'NN_RS_03', 'NN_RS_04', 'NN_RS_05',
    'NN_RS_06', 'NN_RS_07', 'NN_RS_08', 'NN_RS_09', 'NN_RS_10', 'NN_RS_11', 'NN_RS_12', 'NN_ED_01', 'NN_ED_02', 'NN_ED_03', 'NN_ED_04', 'NN_ED_05', 'NN_ED_06',
    'NN_ED_07', 'NN_ED_08', 'NN_ED_09', 'NN_LO_01', 'NN_LO_02', 'NN_LO_03', 'NN_LO_04', 'NN_LO_05', 'NN_LO_06', 'NN_CP_01', 'NN_CP_02', 'NN_CP_03', 'NN_CP_04',
    'NN_CP_05', 'NN_CP_06', 'NN_CP_07', 'NN_OF_01', 'NN_OF_02', 'NN_OF_03', 'NN_OF_04', 'NN_OF_05', 'NN_OF_06', 'NN_OF_07', 'NN_ER_01', 'NN_ER_02', 'NN_ER_03',
    'NN_ER_04', 'NN_ER_05', 'NN_ER_06', 'NN_ER_07', 'NN_ER_08', 'NN_ER_09', 'NN_ER_10', 'NN_TR_01', 'NN_TR_02', 'NN_TR_03', 'NN_TR_04', 'NN_TR_05', 'NN_TR_06',
    'NN_TR_07', 'NN_TR_08', 'NN_TR_09', 'NN_TR_10', 'NN_SE_01', 'NN_SE_02', 'NN_SE_03', 'NN_SE_04', 'NN_SE_05', 'NN_SE_06', 'NN_SE_07', 'NN_SE_08', 'NN_SE_09',
    'NN_SE_10', 'NN_SE_11', 'NN_CA_01', 'NN_CA_02', 'NN_CA_03', 'NN_CA_04', 'NN_CA_05', 'NN_CA_06', 'NN_CA_07', 'NN_CA_08', 'NN_CA_09', 'NN_CA_10', 'NN_CW_01',
    'NN_CW_02', 'NN_CW_03', 'NN_CW_04', 'NN_CW_05', 'NN_CW_06', 'NN_CW_07', 'NN_CW_08', 'NN_CW_09', 'NN_CW_10', 'NN_CW_11', 'NN_OW_01', 'NN_OW_02', 'NN_OW_03',
    'NN_OW_04', 'NN_OW_05', 'NN_OW_06', 'NN_OW_07', 'NN_OW_08', 'NN_OW_09', 'NN_OW_10', 'NN_OW_11', 'NN_VI_01', 'NN_VI_02', 'NN_VI_03', 'NN_VI_04', 'NN_VI_05',
    'NN_VI_06', 'NN_VI_07', 'NN_VI_08', 'NN_VI_09', 'NN_VI_10', 'NN_VI_11', 'NN_TA_01', 'NN_TA_02', 'NN_TA_03', 'NN_TA_04', 'NN_TA_05', 'NN_TA_06', 'NN_TA_07',
    'NN_TA_08', 'NN_TA_09', 'NN_TA_10', 'NN_TA_11', 'NN_TA_12', 'NN_TA_13', 'NN_TA_14', 'NN_EX_01', 'NN_EX_02', 'NN_EX_03', 'NN_EX_04', 'NN_EX_05', 'NN_EX_06',
    'NN_EX_07', 'NN_EX_08', 'NN_EX_09', 'NN_EX_10', 'NN_EX_11', 'NN_EX_12', 'NN_EX_13', 'NN_EE_01', 'NN_EE_02', 'NN_EE_03', 'NN_EE_04', 'NN_EE_05', 'NN_EE_06',
    'NN_EE_07', 'NN_EE_08', 'NN_EE_09', 'NN_EE_10', 'NN_TK_01', 'NN_TK_02', 'NN_TK_03', 'NN_TK_04', 'NN_TK_05', 'NN_TK_06', 'NN_TK_07', 'NN_TK_08', 'NN_TK_09',
    'NN_TK_10', 'NN_TK_11', 'NN_TK_12', 'NN_TK_13', 'NN_VE_01', 'NN_VE_02', 'NN_VE_03', 'NN_VE_04', 'NN_VE_05', 'NN_VE_06', 'NN_VE_07', 'NN_VE_08', 'NN_VE_09',
    'NN_VE_10', 'NN_VE_11', 'NN_EM_01', 'NN_EM_02', 'NN_EM_03', 'NN_EM_04', 'NN_EM_05', 'NN_EM_06', 'NN_EM_07', 'NN_EM_08', 'NN_PM_01', 'NN_PM_02', 'NN_PM_03',
    'NN_PM_04', 'NN_PM_05', 'NN_PM_06', 'NN_PM_07', 'NN_PM_08', 'NN_PM_09', 'NN_PM_10', 'NN_PM_11', 'NN_PM_12', 'NN_PM_13', 'NN_CS_01', 'NN_CS_02', 'NN_CS_03',
    'NN_CS_04', 'NN_CS_05', 'NN_CS_06', 'NN_CS_07', 'NN_CS_08', 'NN_MI_01', 'NN_MI_02', 'NN_MI_03', 'NN_MI_04', 'NN_MI_05', 'NN_MI_06', 'NN_MI_07', 'NN_MI_08',
    'NN_MI_09', 'NN_MI_10', 'NN_MI_11', 'NN_MI_12', 'C_MB_01', 'C_MB_02', 'C_MB_03', 'C_RS_01', 'C_RS_02', 'C_RS_03', 'C_RS_04', 'C_RS_05', 'C_ED_01', 'C_ED_02',
    'C_ED_03', 'C_LO_01', 'C_LO_02', 'C_CP_01', 'C_CP_02', 'C_CP_03', 'C_CP_04', 'C_OF_01', 'C_OF_02', 'C_OF_03', 'C_OF_04', 'C_OF_05', 'C_OF_06', 'C_OF_07',
    'C_OF_08', 'C_ER_01', 'C_ER_02', 'C_ER_03', 'C_ER_04', 'C_ER_05', 'C_ER_06', 'C_ER_07', 'C_TR_01', 'C_TR_02', 'C_TR_03', 'C_TR_04', 'C_TR_05', 'C_TR_06',
    'C_SE_01', 'C_SE_02', 'C_SE_03', 'C_SE_04', 'C_SE_05', 'C_CA_01', 'C_CA_02', 'C_CA_03', 'C_CA_04', 'C_CA_05', 'C_CA_06', 'C_CW_01', 'C_CW_02', 'C_CW_03',
    'C_CW_04', 'C_CW_05', 'C_CW_06', 'C_OW_01', 'C_OW_02', 'C_OW_03', 'C_OW_04', 'C_OW_05', 'C_VI_01', 'C_VI_02', 'C_VI_03', 'C_VI_04', 'C_VI_05', 'C_VI_06',
    'C_TA_01', 'C_TA_02', 'C_TA_03', 'C_TA_04', 'C_TA_05', 'C_TA_06', 'C_TA_07', 'C_TA_08', 'C_EX_01', 'C_EX_02', 'C_EX_03', 'C_EX_04', 'C_EX_05', 'C_EX_06',
    'C_EX_07', 'C_EX_08', 'C_EX_09', 'C_EE_01', 'C_EE_02', 'C_EE_03', 'C_EE_04', 'C_TK_01', 'C_TK_02', 'C_TK_03', 'C_TK_04', 'C_TK_05', 'C_TK_06', 'C_TK_07',
    'C_TK_08', 'C_TK_09', 'C_TK_10', 'C_VE_01', 'C_VE_02', 'C_VE_03', 'C_VE_04', 'C_VE_05', 'C_VE_06', 'C_EM_01', 'C_EM_02', 'C_EM_03', 'C_EM_04', 'C_EM_05',
    'C_EM_06', 'C_PM_01', 'C_PM_02', 'C_PM_03', 'C_PM_04', 'C_PM_05', 'C_PM_06', 'C_PM_07', 'C_PM_08', 'C_CS_01', 'C_CS_02', 'C_CS_03', 'C_MI_01', 'C_MI_02',
    'C_MI_03', 'C_RS_06', 'C_RS_07', 'C_RS_08', 'C_RS_09', 'C_RS_10', 'C_RS_11', 'C_ED_04', 'C_ED_05', 'C_ED_06', 'C_ED_07', 'C_OF_09', 'C_ER_08', 'C_ER_09',
    'C_ER_10', 'C_ER_11', 'C_ER_12', 'C_ER_13', 'C_TR_07', 'C_TR_08', 'C_TR_09', 'C_SE_06', 'C_SE_07', 'C_SE_08', 'C_SE_09', 'C_CA_07', 'C_CA_08', 'C_CA_09',
    'C_CW_07', 'C_OW_06', 'C_OW_07', 'C_VI_07', 'C_VI_08', 'C_VI_09', 'C_VI_10', 'C_TA_09', 'C_TA_10', 'C_TA_11', 'C_TA_12', 'C_TA_13', 'C_EX_10', 'C_EX_11',
    'C_EX_12', 'C_EX_13', 'C_EX_14', 'C_EX_15', 'C_EX_16', 'C_EE_05', 'C_EE_06', 'C_EE_07', 'C_EE_08', 'C_EE_09', 'C_TK_11', 'C_TK_12', 'C_TK_13', 'C_TK_14',
    'C_TK_15', 'C_TK_16', 'C_VE_07', 'C_VE_08', 'C_VE_09', 'C_VE_10', 'C_PM_09', 'C_CS_04', 'C_CS_05', 'C_MB_04', 'C_MB_05', 'C_MB_06', 'C_MI_04', 'C_MI_05',
    'C_MI_06', 'F_ED_01', 'F_LO_01', 'F_CP_01', 'F_CP_02', 'F_CP_03', 'F_OF_01', 'F_OF_02', 'F_ER_01', 'F_ER_02', 'F_ER_03', 'F_TR_01', 'F_TR_02', 'F_TR_03',
    'F_SE_01', 'F_CA_01', 'F_CA_02', 'F_CW_01', 'F_CW_02', 'F_OW_01', 'F_OW_02', 'F_VI_01', 'F_VI_02', 'F_TA_01', 'F_TA_02', 'F_EX_01', 'F_EX_02', 'F_EE_01',
    'F_EE_02', 'F_TK_01', 'F_TK_02', 'F_TK_03', 'F_TK_04', 'F_VE_01', 'F_VE_02', 'F_EM_01', 'F_EM_02', 'F_EM_03', 'F_EM_04', 'F_EM_05', 'F_PM_01', 'F_PM_02',
    'F_PM_03', 'F_CS_01', 'F_CS_02', 'F_MI_01', 'F_SE_02', 'X_CP_LEG', 'X_ED_ROLE', 'X_TR_EDGE', 'X_VI_ARR', 'X_EX_ACTIVE', 'X_EX_SUCCESS', 'X_VE_SCOPE',
    'X_PM_CURRENT', 'IX_CP_02', 'IX_CP_03', 'IX_OF_02', 'IX_ER_02', 'IX_ER_03', 'IX_TR_02', 'IX_TR_03', 'IX_SE_02', 'IX_SE_01', 'IX_CA_01', 'IX_CA_02',
    'IX_CW_01', 'IX_CW_02', 'IX_OW_01', 'IX_OW_02', 'IX_VI_01', 'IX_VI_02', 'IX_TA_01', 'IX_TA_02', 'IX_EX_01', 'IX_EX_02', 'IX_EE_02', 'IX_EE_01', 'IX_TK_01',
    'IX_TK_02', 'IX_TK_03', 'IX_VE_01', 'IX_VE_02', 'IX_EM_04', 'IX_EM_02', 'IX_EM_05', 'IX_PM_01', 'IX_PM_02', 'IX_PM_03', 'IX_CS_02', 'SQ_MB', 'SQ_RS',
    'SQ_ED', 'SQ_LO', 'SQ_CP', 'SQ_OF', 'SQ_ER', 'SQ_TR', 'SQ_SE', 'SQ_CW', 'SQ_OW', 'SQ_VI', 'SQ_TA', 'SQ_EX', 'SQ_EE', 'SQ_TK', 'SQ_VE', 'SQ_EM', 'SQ_PM',
    'SQ_MI');
  IF n<>0 THEN RAISE_APPLICATION_ERROR(-20019,'New object names already exist: stop, no replay'); END IF;
  SELECT COUNT(*) INTO n FROM USER_CONSTRAINTS WHERE CONSTRAINT_NAME IN ('HC_MIG_BATCH', 'HC_RULESET', 'HC_EXAM_DEF', 'HC_LOCATION', 'HC_CHECKPOINT',
    'HC_OFFERING', 'HC_EXAM_RULE', 'HC_TRAVEL_TIME', 'HC_SESSION', 'HC_CAL_REV', 'HC_CP_WINDOW', 'HC_OFFER_WINDOW', 'HC_VISIT', 'HC_VISIT_EXAM', 'HC_EXECUTION',
    'HC_EXEC_EVENT', 'HC_TOKEN', 'HC_VISIT_EVENT', 'HC_LEGACY_EXAM_MAP', 'HC_LEGACY_PE_MAP', 'HC_COMPAT_SCOPE', 'HC_MIG_ISSUE', 'PK_MB', 'U_MB_01', 'PK_RS',
    'U_RS_01', 'PK_ED', 'U_ED_01', 'U_ED_02', 'PK_LO', 'U_LO_01', 'U_LO_02', 'PK_CP', 'U_CP_01', 'U_CP_02', 'PK_OF', 'U_OF_01', 'U_OF_02', 'U_OF_03', 'PK_ER',
    'U_ER_01', 'PK_TR', 'U_TR_01', 'PK_SE', 'U_SE_01', 'U_SE_02', 'PK_CA', 'U_CA_01', 'PK_CW', 'U_CW_01', 'PK_OW', 'U_OW_01', 'PK_VI', 'U_VI_01', 'U_VI_02',
    'U_VI_03', 'U_VI_04', 'PK_TA', 'U_TA_01', 'U_TA_02', 'U_TA_03', 'PK_EX', 'U_EX_01', 'U_EX_02', 'U_EX_03', 'PK_EE', 'U_EE_01', 'PK_TK', 'U_TK_01', 'U_TK_02',
    'PK_VE', 'U_VE_01', 'PK_EM', 'U_EM_01', 'PK_PM', 'U_PM_01', 'U_PM_02', 'PK_CS', 'U_CS_01', 'PK_MI', 'U_MI_01', 'NN_MB_01', 'NN_MB_02', 'NN_MB_03',
    'NN_MB_04', 'NN_MB_05', 'NN_MB_06', 'NN_MB_07', 'NN_MB_08', 'NN_MB_09', 'NN_MB_10', 'NN_MB_11', 'NN_RS_01', 'NN_RS_02', 'NN_RS_03', 'NN_RS_04', 'NN_RS_05',
    'NN_RS_06', 'NN_RS_07', 'NN_RS_08', 'NN_RS_09', 'NN_RS_10', 'NN_RS_11', 'NN_RS_12', 'NN_ED_01', 'NN_ED_02', 'NN_ED_03', 'NN_ED_04', 'NN_ED_05', 'NN_ED_06',
    'NN_ED_07', 'NN_ED_08', 'NN_ED_09', 'NN_LO_01', 'NN_LO_02', 'NN_LO_03', 'NN_LO_04', 'NN_LO_05', 'NN_LO_06', 'NN_CP_01', 'NN_CP_02', 'NN_CP_03', 'NN_CP_04',
    'NN_CP_05', 'NN_CP_06', 'NN_CP_07', 'NN_OF_01', 'NN_OF_02', 'NN_OF_03', 'NN_OF_04', 'NN_OF_05', 'NN_OF_06', 'NN_OF_07', 'NN_ER_01', 'NN_ER_02', 'NN_ER_03',
    'NN_ER_04', 'NN_ER_05', 'NN_ER_06', 'NN_ER_07', 'NN_ER_08', 'NN_ER_09', 'NN_ER_10', 'NN_TR_01', 'NN_TR_02', 'NN_TR_03', 'NN_TR_04', 'NN_TR_05', 'NN_TR_06',
    'NN_TR_07', 'NN_TR_08', 'NN_TR_09', 'NN_TR_10', 'NN_SE_01', 'NN_SE_02', 'NN_SE_03', 'NN_SE_04', 'NN_SE_05', 'NN_SE_06', 'NN_SE_07', 'NN_SE_08', 'NN_SE_09',
    'NN_SE_10', 'NN_SE_11', 'NN_CA_01', 'NN_CA_02', 'NN_CA_03', 'NN_CA_04', 'NN_CA_05', 'NN_CA_06', 'NN_CA_07', 'NN_CA_08', 'NN_CA_09', 'NN_CA_10', 'NN_CW_01',
    'NN_CW_02', 'NN_CW_03', 'NN_CW_04', 'NN_CW_05', 'NN_CW_06', 'NN_CW_07', 'NN_CW_08', 'NN_CW_09', 'NN_CW_10', 'NN_CW_11', 'NN_OW_01', 'NN_OW_02', 'NN_OW_03',
    'NN_OW_04', 'NN_OW_05', 'NN_OW_06', 'NN_OW_07', 'NN_OW_08', 'NN_OW_09', 'NN_OW_10', 'NN_OW_11', 'NN_VI_01', 'NN_VI_02', 'NN_VI_03', 'NN_VI_04', 'NN_VI_05',
    'NN_VI_06', 'NN_VI_07', 'NN_VI_08', 'NN_VI_09', 'NN_VI_10', 'NN_VI_11', 'NN_TA_01', 'NN_TA_02', 'NN_TA_03', 'NN_TA_04', 'NN_TA_05', 'NN_TA_06', 'NN_TA_07',
    'NN_TA_08', 'NN_TA_09', 'NN_TA_10', 'NN_TA_11', 'NN_TA_12', 'NN_TA_13', 'NN_TA_14', 'NN_EX_01', 'NN_EX_02', 'NN_EX_03', 'NN_EX_04', 'NN_EX_05', 'NN_EX_06',
    'NN_EX_07', 'NN_EX_08', 'NN_EX_09', 'NN_EX_10', 'NN_EX_11', 'NN_EX_12', 'NN_EX_13', 'NN_EE_01', 'NN_EE_02', 'NN_EE_03', 'NN_EE_04', 'NN_EE_05', 'NN_EE_06',
    'NN_EE_07', 'NN_EE_08', 'NN_EE_09', 'NN_EE_10', 'NN_TK_01', 'NN_TK_02', 'NN_TK_03', 'NN_TK_04', 'NN_TK_05', 'NN_TK_06', 'NN_TK_07', 'NN_TK_08', 'NN_TK_09',
    'NN_TK_10', 'NN_TK_11', 'NN_TK_12', 'NN_TK_13', 'NN_VE_01', 'NN_VE_02', 'NN_VE_03', 'NN_VE_04', 'NN_VE_05', 'NN_VE_06', 'NN_VE_07', 'NN_VE_08', 'NN_VE_09',
    'NN_VE_10', 'NN_VE_11', 'NN_EM_01', 'NN_EM_02', 'NN_EM_03', 'NN_EM_04', 'NN_EM_05', 'NN_EM_06', 'NN_EM_07', 'NN_EM_08', 'NN_PM_01', 'NN_PM_02', 'NN_PM_03',
    'NN_PM_04', 'NN_PM_05', 'NN_PM_06', 'NN_PM_07', 'NN_PM_08', 'NN_PM_09', 'NN_PM_10', 'NN_PM_11', 'NN_PM_12', 'NN_PM_13', 'NN_CS_01', 'NN_CS_02', 'NN_CS_03',
    'NN_CS_04', 'NN_CS_05', 'NN_CS_06', 'NN_CS_07', 'NN_CS_08', 'NN_MI_01', 'NN_MI_02', 'NN_MI_03', 'NN_MI_04', 'NN_MI_05', 'NN_MI_06', 'NN_MI_07', 'NN_MI_08',
    'NN_MI_09', 'NN_MI_10', 'NN_MI_11', 'NN_MI_12', 'C_MB_01', 'C_MB_02', 'C_MB_03', 'C_RS_01', 'C_RS_02', 'C_RS_03', 'C_RS_04', 'C_RS_05', 'C_ED_01', 'C_ED_02',
    'C_ED_03', 'C_LO_01', 'C_LO_02', 'C_CP_01', 'C_CP_02', 'C_CP_03', 'C_CP_04', 'C_OF_01', 'C_OF_02', 'C_OF_03', 'C_OF_04', 'C_OF_05', 'C_OF_06', 'C_OF_07',
    'C_OF_08', 'C_ER_01', 'C_ER_02', 'C_ER_03', 'C_ER_04', 'C_ER_05', 'C_ER_06', 'C_ER_07', 'C_TR_01', 'C_TR_02', 'C_TR_03', 'C_TR_04', 'C_TR_05', 'C_TR_06',
    'C_SE_01', 'C_SE_02', 'C_SE_03', 'C_SE_04', 'C_SE_05', 'C_CA_01', 'C_CA_02', 'C_CA_03', 'C_CA_04', 'C_CA_05', 'C_CA_06', 'C_CW_01', 'C_CW_02', 'C_CW_03',
    'C_CW_04', 'C_CW_05', 'C_CW_06', 'C_OW_01', 'C_OW_02', 'C_OW_03', 'C_OW_04', 'C_OW_05', 'C_VI_01', 'C_VI_02', 'C_VI_03', 'C_VI_04', 'C_VI_05', 'C_VI_06',
    'C_TA_01', 'C_TA_02', 'C_TA_03', 'C_TA_04', 'C_TA_05', 'C_TA_06', 'C_TA_07', 'C_TA_08', 'C_EX_01', 'C_EX_02', 'C_EX_03', 'C_EX_04', 'C_EX_05', 'C_EX_06',
    'C_EX_07', 'C_EX_08', 'C_EX_09', 'C_EE_01', 'C_EE_02', 'C_EE_03', 'C_EE_04', 'C_TK_01', 'C_TK_02', 'C_TK_03', 'C_TK_04', 'C_TK_05', 'C_TK_06', 'C_TK_07',
    'C_TK_08', 'C_TK_09', 'C_TK_10', 'C_VE_01', 'C_VE_02', 'C_VE_03', 'C_VE_04', 'C_VE_05', 'C_VE_06', 'C_EM_01', 'C_EM_02', 'C_EM_03', 'C_EM_04', 'C_EM_05',
    'C_EM_06', 'C_PM_01', 'C_PM_02', 'C_PM_03', 'C_PM_04', 'C_PM_05', 'C_PM_06', 'C_PM_07', 'C_PM_08', 'C_CS_01', 'C_CS_02', 'C_CS_03', 'C_MI_01', 'C_MI_02',
    'C_MI_03', 'C_RS_06', 'C_RS_07', 'C_RS_08', 'C_RS_09', 'C_RS_10', 'C_RS_11', 'C_ED_04', 'C_ED_05', 'C_ED_06', 'C_ED_07', 'C_OF_09', 'C_ER_08', 'C_ER_09',
    'C_ER_10', 'C_ER_11', 'C_ER_12', 'C_ER_13', 'C_TR_07', 'C_TR_08', 'C_TR_09', 'C_SE_06', 'C_SE_07', 'C_SE_08', 'C_SE_09', 'C_CA_07', 'C_CA_08', 'C_CA_09',
    'C_CW_07', 'C_OW_06', 'C_OW_07', 'C_VI_07', 'C_VI_08', 'C_VI_09', 'C_VI_10', 'C_TA_09', 'C_TA_10', 'C_TA_11', 'C_TA_12', 'C_TA_13', 'C_EX_10', 'C_EX_11',
    'C_EX_12', 'C_EX_13', 'C_EX_14', 'C_EX_15', 'C_EX_16', 'C_EE_05', 'C_EE_06', 'C_EE_07', 'C_EE_08', 'C_EE_09', 'C_TK_11', 'C_TK_12', 'C_TK_13', 'C_TK_14',
    'C_TK_15', 'C_TK_16', 'C_VE_07', 'C_VE_08', 'C_VE_09', 'C_VE_10', 'C_PM_09', 'C_CS_04', 'C_CS_05', 'C_MB_04', 'C_MB_05', 'C_MB_06', 'C_MI_04', 'C_MI_05',
    'C_MI_06', 'F_ED_01', 'F_LO_01', 'F_CP_01', 'F_CP_02', 'F_CP_03', 'F_OF_01', 'F_OF_02', 'F_ER_01', 'F_ER_02', 'F_ER_03', 'F_TR_01', 'F_TR_02', 'F_TR_03',
    'F_SE_01', 'F_CA_01', 'F_CA_02', 'F_CW_01', 'F_CW_02', 'F_OW_01', 'F_OW_02', 'F_VI_01', 'F_VI_02', 'F_TA_01', 'F_TA_02', 'F_EX_01', 'F_EX_02', 'F_EE_01',
    'F_EE_02', 'F_TK_01', 'F_TK_02', 'F_TK_03', 'F_TK_04', 'F_VE_01', 'F_VE_02', 'F_EM_01', 'F_EM_02', 'F_EM_03', 'F_EM_04', 'F_EM_05', 'F_PM_01', 'F_PM_02',
    'F_PM_03', 'F_CS_01', 'F_CS_02', 'F_MI_01', 'F_SE_02', 'X_CP_LEG', 'X_ED_ROLE', 'X_TR_EDGE', 'X_VI_ARR', 'X_EX_ACTIVE', 'X_EX_SUCCESS', 'X_VE_SCOPE',
    'X_PM_CURRENT', 'IX_CP_02', 'IX_CP_03', 'IX_OF_02', 'IX_ER_02', 'IX_ER_03', 'IX_TR_02', 'IX_TR_03', 'IX_SE_02', 'IX_SE_01', 'IX_CA_01', 'IX_CA_02',
    'IX_CW_01', 'IX_CW_02', 'IX_OW_01', 'IX_OW_02', 'IX_VI_01', 'IX_VI_02', 'IX_TA_01', 'IX_TA_02', 'IX_EX_01', 'IX_EX_02', 'IX_EE_02', 'IX_EE_01', 'IX_TK_01',
    'IX_TK_02', 'IX_TK_03', 'IX_VE_01', 'IX_VE_02', 'IX_EM_04', 'IX_EM_02', 'IX_EM_05', 'IX_PM_01', 'IX_PM_02', 'IX_PM_03', 'IX_CS_02', 'SQ_MB', 'SQ_RS',
    'SQ_ED', 'SQ_LO', 'SQ_CP', 'SQ_OF', 'SQ_ER', 'SQ_TR', 'SQ_SE', 'SQ_CW', 'SQ_OW', 'SQ_VI', 'SQ_TA', 'SQ_EX', 'SQ_EE', 'SQ_TK', 'SQ_VE', 'SQ_EM', 'SQ_PM',
    'SQ_MI');
  IF n<>0 THEN RAISE_APPLICATION_ERROR(-20020,'New constraint names already exist: stop'); END IF;
  DBMS_OUTPUT.PUT_LINE('Precheck PASS for this read-only snapshot; not authorization to execute DDL');
END;
/
ROLLBACK;
-- Capture 30_reconcile_v1_readonly.sql in this same stopped-writer window before DDL.

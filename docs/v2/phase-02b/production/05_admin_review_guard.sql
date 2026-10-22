-- Read-only manual DBA evidence gate. Used by every production guard.
WHENEVER OSERROR EXIT FAILURE ROLLBACK
WHENEVER SQLERROR EXIT FAILURE ROLLBACK
SET DEFINE ON
SET VERIFY OFF
DECLARE
  reviewed_at DATE;
BEGIN
  IF NVL(TRIM('&&HC_DBA_REVIEW_STATUS'),'#UNSET#')<>'REVIEWED_FOR_HEALTH_CHECK_ORCL'
     OR UPPER(NVL(TRIM('&&HC_DBA_REVIEWER_REF'),'UNSET'))='UNSET'
     OR UPPER(NVL(TRIM('&&HC_DBA_EVIDENCE_REF'),'UNSET'))='UNSET'
     OR NOT REGEXP_LIKE(NVL(TRIM('&&HC_DBA_REVIEWER_REF'),' '),'^[A-Za-z0-9_.@-]{1,100}$','c')
     OR NOT REGEXP_LIKE(NVL(TRIM('&&HC_DBA_EVIDENCE_REF'),' '),'^[A-Za-z0-9_.:-]{1,100}$','c')
     OR NVL(TRIM('&&HC_DBA_CHANGE_REF'),'#UNSET#')<>NVL(TRIM('&&HC_PROD_CHANGE_REF'),'#MISSING#')
     OR UPPER(NVL(TRIM('&&HC_DBA_CHANGE_REF'),'UNSET'))='UNSET'
     OR NOT REGEXP_LIKE(NVL(TRIM('&&HC_DBA_REVIEWED_AT_UTC'),' '),
       '^[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z$','c') THEN
    RAISE_APPLICATION_ERROR(-20731,'DBA review unverified/missing or change reference mismatch: STOP before any DDL');
  END IF;
  reviewed_at:=TO_DATE('&&HC_DBA_REVIEWED_AT_UTC','FXYYYY-MM-DD"T"HH24:MI:SS"Z"');
  DBMS_OUTPUT.PUT_LINE('Manual DBA review acknowledged: &&HC_DBA_EVIDENCE_REF; raw admin evidence must be retained');
END;
/

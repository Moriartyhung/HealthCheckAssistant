-- READ-ONLY diagnostic (SELECT only). Lists tasks that Stage 06 / OraclePlanStore would refuse because a
-- COMPLETED or IN_PROGRESS task lacks a LIVE execution with matching V2 STARTED / TASK_COMPLETED events.
-- Run only as the reader account against the authorised test owner; it changes nothing.
-- Owner placeholder: &&OWNER (HEALTH_CHECK_TEST only).
SELECT t.SESSION_ID, t.TASK_ID, t.STATUS,
       (SELECT COUNT(*) FROM &&OWNER..HC_EXECUTION x
         WHERE x.TASK_ID = t.TASK_ID AND x.STATUS <> 'ABORTED' AND x.SOURCE_KIND = 'LIVE') AS LIVE_EXECUTIONS,
       (SELECT COUNT(*) FROM &&OWNER..HC_EXEC_EVENT e
         WHERE e.TASK_ID = t.TASK_ID AND e.EVENT_TYPE = 'STARTED' AND e.SOURCE_KIND = 'V2') AS STARTED_EVENTS,
       (SELECT COUNT(*) FROM &&OWNER..HC_EXEC_EVENT e
         WHERE e.TASK_ID = t.TASK_ID AND e.EVENT_TYPE = 'TASK_COMPLETED' AND e.SOURCE_KIND = 'V2') AS COMPLETED_EVENTS
FROM &&OWNER..HC_VISIT_EXAM t
WHERE t.STATUS IN ('IN_PROGRESS', 'COMPLETED')
ORDER BY t.SESSION_ID, t.TASK_ID;

package com.healthcheckassistant.v2.scheduling.contract;
/** Trusted in-process test port. Never serialized and never usable for production authorization. */
@FunctionalInterface public interface SyntheticSelectionEvidence {
 boolean verified(String taskId,String selectionReference);
 static SyntheticSelectionEvidence unavailable(){return (task,reference)->false;}
}

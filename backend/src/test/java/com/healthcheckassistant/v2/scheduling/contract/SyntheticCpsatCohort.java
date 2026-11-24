package com.healthcheckassistant.v2.scheduling.contract;

import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

/** Builds two-stop synthetic visits using the resource facts in F01. */
final class SyntheticCpsatCohort {
    private SyntheticCpsatCohort() {}

    static ObjectNode fromF01(ObjectNode fixture, int people) {
        var envelope = fixture.deepCopy().put("correlationId", "SYN-COHORT-" + people)
                .put("snapshotId", "SYN-COHORT-SNAPSHOT-" + people);
        var original = (ObjectNode) fixture.get("payload");
        var payload = (ObjectNode) envelope.get("payload");
        payload.put("scenarioId", "SYN-COHORT-" + people);
        var run = (ObjectNode) payload.get("run");
        String runId = Integer.toString(900 + people);
        run.put("runId", runId);

        var secondExam = row(original, "exams", 0).deepCopy()
                .put("examDefId", "15").put("examCode", "SYN-EXAM-B");
        ((ArrayNode) payload.get("exams")).add(secondExam);
        row(payload, "offerings", 1).put("examDefId", "15");

        var visits = payload.putArray("visits");
        var tasks = payload.putArray("tasks");
        var candidates = payload.putArray("candidates");
        var rules = payload.putArray("constraints");
        var finishTasks = row(payload, "softPreferences", 0).putArray("taskIds");

        for (int index = 0; index < people; index++) {
            String visitId = Integer.toString(1000 + index);
            String first = Integer.toString(2000 + 2 * index);
            String second = Integer.toString(2001 + 2 * index);
            int release = index * 60; // Synthetic arrivals, seconds from F01 epoch.
            int firstStation = index % 2;
            var visit = row(original, "visits", 0).deepCopy()
                    .put("visitId", visitId).put("subjectRef", "SYN-COHORT-SUBJECT-" + index)
                    .put("releaseSec", release);
            ((ObjectNode) visit.get("initialObservation"))
                    .put("atSec", release).put("locationId", firstStation == 0 ? "10" : "11");
            visits.add(visit);

            // Always visit both synthetic stations. Alternate the direction for consecutive visits.
            addStop(original, tasks, candidates, firstStation, visitId, first, runId, release, 3000 + 2 * index);
            addStop(original, tasks, candidates, 1 - firstStation, visitId, second, runId, release, 3001 + 2 * index);
            rules.add(row(original, "constraints", 0).deepCopy()
                    .put("constraintId", Integer.toString(4000 + index))
                    .put("fromTaskId", first).put("toTaskId", second).put("minLagSec", 90));
            finishTasks.add(second);
        }
        return envelope;
    }

    private static void addStop(ObjectNode original, ArrayNode tasks, ArrayNode candidates, int station,
                                String visitId, String taskId, String runId, int release, int candidateId) {
        String exam = station == 0 ? "5" : "15";
        tasks.add(row(original, "tasks", 0).deepCopy()
                .put("visitId", visitId).put("taskId", taskId).put("examDefId", exam)
                .put("earliestStartSec", release));
        candidates.add(row(original, "candidates", station).deepCopy()
                .put("candidateId", Integer.toString(candidateId)).put("runId", runId)
                .put("visitId", visitId).put("taskId", taskId).put("examDefId", exam).put("earliestSec", release));
    }

    private static ObjectNode row(ObjectNode payload, String key, int index) {
        return (ObjectNode) payload.get(key).get(index);
    }
}

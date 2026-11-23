package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource.Approval;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import static com.healthcheckassistant.v2.scheduling.oracle.OfflineOracleSnapshotIntegrationTest.*;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleDynamicProjectionTest.*;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.EVENTS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.TASKS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.VISITS;
import static org.junit.jupiter.api.Assertions.*;

class OracleExecutionObservationIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String ATTEMPT = "9007199254741993";
    private static final String VISIT = "42";
    private static final String OFFER = "61";
    private static final SolverAdapter NO_TRANSPORT = (bytes, budget) -> fail("Unverified facts reached transport");

    @ParameterizedTest
    @ValueSource(strings = {"COMPLETED", "IN_PROGRESS", "PENDING", "CANCELLED"})
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void projectsTrustedStateAndPreservesCandidateBoundary(String state) throws IOException {
        var scene = new Scene(state);
        var adapter = python();
        var result = scene.sample.integrate((bytes, budget) -> {
            var facts = JSON.readTree(bytes).at("/payload/facts");
            var location = facts.at("/observations/visits/0");
            assertEquals("81", location.path("locationId").textValue());
            assertEquals(40, location.path("observedAtSec").intValue());
            assertEquals(40, location.path("availableAtSec").intValue());
            var history = facts.at("/observations/tasks/0");
            if (scene.attempts.isEmpty()) {
                assertTrue(history.isMissingNode());
            } else {
                assertEquals(ATTEMPT, history.path("attemptId").textValue());
                assertEquals(20, history.path("actualStartSec").intValue());
                assertEquals("IN_PROGRESS".equals(state), history.path("actualEndSec").isNull());
                if (!"IN_PROGRESS".equals(state)) assertEquals(40, history.path("actualEndSec").intValue());
            }
            assertEquals(state, facts.at("CANCELLED".equals(state) ? "/tasks/1/status" : "/tasks/0/status").textValue());
            var replyBytes = adapter.solve(bytes, budget);
            var reply = JSON.readTree(replyBytes);
            var first = assignment(reply, FIRST);
            if ("IN_PROGRESS".equals(state)) {
                assertEquals(List.of(20, 55), List.of(first.path("startSec").intValue(), first.path("endSec").intValue()));
                assertEquals(OFFER, first.path("offeringId").textValue());
                assertEquals("ACTUAL", first.path("lockKind").textValue());
                assertTrue(assignment(reply, SECOND).path("startSec").intValue() >= 65);
            } else if ("PENDING".equals(state)) {
                assertEquals("NONE", first.path("lockKind").textValue());
            } else {
                assertTrue(first.isMissingNode());
            }
            if ("CANCELLED".equals(state)) assertTrue(assignment(reply, SECOND).isMissingNode());
            return replyBytes;
        });
        assertEquals("CANCELLED".equals(state) ? "NO_REMAINING_TASKS" : "CANDIDATE_READY", result.outcome());
        assertEquals("SYNTHETIC", result.dataClass());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertNotNull(result.receipt());
    }

    @Test void leavesConfirmedQueuedAttemptToExistingPolicyGate() throws IOException {
        var scene = new Scene("QUEUED");
        reject(scene.sample.integrate(NO_TRANSPORT), "POLICY_UNRESOLVED", "QUEUED_POLICY_UNRESOLVED");
    }

    @ParameterizedTest
    @CsvSource({
            "missing-start-row,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "missing-start-event,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "missing-end-event,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "task-end-disagrees,DATA_INCOMPLETE,EXECUTION_HISTORY_MISSING",
            "reversed-end,DATA_INCOMPLETE,EXECUTION_HISTORY_INVALID",
            "missing-estimate,DATA_INCOMPLETE,EXECUTION_ESTIMATE_MISSING",
            "expired-estimate,STALE_SNAPSHOT,EXECUTION_ESTIMATE_INACTIVE",
            "arrival-only,DATA_INCOMPLETE,OBSERVATION_MISSING",
            "capacity,FIXED_ASSIGNMENT_CONFLICT,FIXED_CAPACITY_CONFLICT",
            "lock,FIXED_ASSIGNMENT_CONFLICT,FIXED_FACTS_CONFLICT"
    })
    void rejectsInvalidProjectedFacts(String scenario, String status, String diagnostic) throws IOException {
        var scene = new Scene(List.of("missing-end-event", "task-end-disagrees", "reversed-end", "arrival-only").contains(scenario)
                ? "COMPLETED" : "IN_PROGRESS");
        var original = scene.attempts.get(0);
        switch (scenario) {
            case "missing-start-row" -> scene.attempts.set(0, new Attempt(ATTEMPT, SESSION, "IN_PROGRESS", null, null));
            case "missing-start-event" -> scene.events.removeIf(event -> "STARTED".equals(event.kind()));
            case "missing-end-event" -> scene.events.removeIf(event -> "TASK_COMPLETED".equals(event.kind()));
            case "task-end-disagrees" -> scene.sample.editTasks = tasks -> tasks.get(0).put("COMPLETED_AT", time(39));
            case "reversed-end" -> {
                scene.sample.editTasks = tasks -> tasks.get(0).put("COMPLETED_AT", time(19));
                scene.attempts.set(0, new Attempt(ATTEMPT, SESSION, "COMPLETED", time(20), time(19)));
                scene.events.removeIf(event -> "TASK_COMPLETED".equals(event.kind()));
                scene.events.add(new Event(ATTEMPT, "TASK_COMPLETED", time(19), time(40)));
            }
            case "missing-estimate" -> scene.estimate = null;
            case "expired-estimate" -> scene.estimate = new Estimate(original.id(), time(35), time(40), "SYN-STATION-ESTIMATE");
            case "arrival-only" -> scene.departure = null;
            case "capacity" -> scene.sample.mutate = draft ->
                    ((ObjectNode) draft.at("/payload/facts/offerings/0")).put("resourceDemand", 2);
            case "lock" -> scene.withConflictingManualLock();
            default -> fail("Unknown fixture case");
        }
        scene.commit();
        reject(scene.sample.integrate(NO_TRANSPORT), status, diagnostic);
    }

    @Test void rejectsMissingExecutionAuthorityBeforeReading() throws IOException {
        var scene = new Scene("IN_PROGRESS");
        scene.sample.evidence.remove("executions");
        reject(scene.sample.integrate(NO_TRANSPORT), "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        assertEquals(0, scene.sample.projections);
    }

    @Test void rejectsSecondaryAttemptAndForeignSession() throws IOException {
        var overlapping = new Scene("IN_PROGRESS");
        overlapping.attempts.add(new Attempt("9007199254741994", SESSION, "IN_PROGRESS", time(21), null));
        overlapping.events.add(new Event("9007199254741994", "STARTED", time(21), time(21)));
        reject(overlapping.sample.integrate(NO_TRANSPORT), "FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");

        var foreign = new Scene("IN_PROGRESS");
        foreign.attempts.set(0, new Attempt(ATTEMPT, "9007199254740994", "IN_PROGRESS", time(20), null));
        reject(foreign.sample.integrate(NO_TRANSPORT), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
    }

    @ParameterizedTest
    @ValueSource(strings = {"executions", "observations"})
    void discardsSnapshotWhenAnEventVersionChangesDuringRead(String kind) throws IOException {
        var scene = new Scene("COMPLETED");
        scene.sample.onVisitRead = () -> scene.sample.changeVersion(kind);
        reject(scene.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertEquals(1, scene.sample.projections);
    }

    @Test void rejectsExpiredOrRevokedLocationEvenWhenCheckInStillExists() throws IOException {
        var expired = new Scene("COMPLETED");
        expired.sample.replaceProof("observations", "1", Approval.SYNTHETIC_TEST_ONLY, CAPTURE);
        reject(expired.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");

        var revoked = new Scene("COMPLETED");
        revoked.sample.afterProjection = revoked::revokeDeparture;
        reject(revoked.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        int reads = revoked.sample.projections;
        reject(revoked.sample.integrate(NO_TRANSPORT), "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
        assertEquals(reads, revoked.sample.projections);
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void acceptsCorrectedDepartureUnderANewObservationVersion() throws IOException {
        var scene = new Scene("COMPLETED");
        var prior = scene.sample.pin;
        scene.departure = new Departure("53", "SYN-LOCATION-CORRECTION", time(58), "2");
        scene.sample.replaceProof("observations", "2", Approval.SYNTHETIC_TEST_ONLY, CAPTURE.plusSeconds(20));
        scene.commit();
        assertNotEquals(prior, scene.sample.pin);
        var adapter = python();
        var result = scene.sample.integrate((bytes, budget) -> {
            var facts = JSON.readTree(bytes).at("/payload/facts");
            assertEquals("2", facts.at("/revisionVector/observations").textValue());
            assertEquals(58, facts.at("/observations/visits/0/availableAtSec").intValue());
            var reply = adapter.solve(bytes, budget);
            assertTrue(assignment(JSON.readTree(reply), SECOND).path("startSec").intValue() >= 65);
            return reply;
        });
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void actualOccupancyConsumesSharedCapacityUntilTheEstimateEnd() throws IOException {
        var adapter = python();
        for (int capacity : List.of(1, 2)) {
            var scene = new Scene("IN_PROGRESS");
            scene.sample.mutate = draft -> addContender(draft, capacity);
            scene.commit();
            var result = scene.sample.integrate((bytes, budget) -> {
                var reply = adapter.solve(bytes, budget);
                var json = JSON.readTree(reply);
                var actual = assignment(json, FIRST);
                var contender = assignment(json, REPEATED);
                assertEquals("71", actual.path("checkpointId").textValue());
                assertEquals("71", contender.path("checkpointId").textValue());
                assertEquals(55, actual.path("endSec").intValue());
                assertEquals(capacity == 1 ? 55 : 51, contender.path("startSec").intValue());
                return reply;
            });
            assertEquals("PASSED", result.javaValidation());
            assertEquals("NOT_PUBLISHED", result.publicationStatus());
        }
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void rejectsAnOtherwiseFeasibleReplyBeforeTheActualEndPlusHardLag() throws IOException {
        var scene = new Scene("IN_PROGRESS");
        scene.estimate = new Estimate(ATTEMPT, time(35), time(50), "SYN-STATION-ESTIMATE");
        scene.commit();
        var adapter = python();

        reject(scene.sample.integrate((bytes, budget) -> {
            var reply = JSON.readTree(adapter.solve(bytes, budget));
            assertEquals("CANDIDATE_READY", reply.path("outcome").textValue());
            var successor = (ObjectNode) assignment(reply, SECOND);
            // At 59 travel and the opening window fit, while the actual-end HARD anchor requires >= 60.
            successor.put("startSec", 59).put("endSec", 79);
            return JSON.writeValueAsBytes(reply);
        }), "CHECK_FAILED", "CHECK_FAILED");
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void discardsSolverReplyWhenEstimateExpiresDuringTransport() throws IOException {
        var scene = new Scene("IN_PROGRESS");
        var adapter = python();

        reject(scene.sample.integrate((bytes, budget) -> {
            var reply = adapter.solve(bytes, budget);
            assertEquals("CANDIDATE_READY", JSON.readTree(reply).path("outcome").textValue());
            scene.sample.advanceClock(CAPTURE.plusSeconds(15));
            return reply;
        }), "STALE_SNAPSHOT", "EXECUTION_ESTIMATE_INACTIVE");
    }

    private static void addContender(ObjectNode draft, int capacity) {
        var facts = (ObjectNode) draft.at("/payload/facts");
        var secondVisit = ((ArrayNode) facts.path("visits")).addObject();
        secondVisit.put("visitId", "43").put("subjectRef", "SYN-CONTENDER").put("mobilityProfile", "WALK")
                .put("releaseSec", 38).put("deadlineSec", 180);
        ((ArrayNode) facts.at("/observations/visits")).addObject().put("visitId", "43").put("locationId", "82")
                .put("observedAtSec", 35).put("availableAtSec", 38);
        ((ObjectNode) facts.at("/tasks/1")).put("selectionDecision", "NOT_SELECTED");
        facts.putArray("constraints");
        ((ArrayNode) draft.at("/payload/baseline/assignments")).remove(1);
        ((ObjectNode) facts.at("/tasks/2")).put("visitId", "43").put("examDefId", "10").put("occurrenceNo", 1)
                .put("selectionDecision", "SELECTED");
        ((ArrayNode) facts.path("offerings")).addObject().put("offeringId", "63").put("examDefId", "10")
                .put("checkpointId", "71").put("locationId", "81").put("durationSec", 20).put("resourceDemand", 1);
        ((ArrayNode) facts.path("offerWindows")).addObject().put("offeringId", "63").put("startSec", 0).put("endSec", 180);
        ((ObjectNode) facts.at("/capacityWindows/0")).put("capacity", capacity);
        ((ArrayNode) draft.at("/payload/baseline/assignments")).addObject().put("taskId", REPEATED)
                .put("offeringId", "63").put("startSec", 51).put("endSec", 71);
        ((ObjectNode) draft.at("/payload/objectivePolicy/visitDueSec")).put("43", 110);
    }

    private static JsonNode assignment(JsonNode reply, String taskId) {
        for (var row : reply.path("assignments")) {
            if (taskId.equals(row.path("taskId").textValue())) return row;
        }
        return reply.path("absentAssignment");
    }

    // Oracle-shaped attempt and event values are supplied by the test authority.
    // The JDBC Reader currently projects Visit events and Task rows but does not select Execution tables.
    private record Attempt(String id, String sessionId, String taskId, String visitId, String offeringId,
                           String state, String queuedAt, String startedAt, String endedAt) {
        Attempt(String id, String sessionId, String state, String startedAt, String endedAt) {
            this(id, sessionId, FIRST, VISIT, OFFER, state, "QUEUED".equals(state) ? time(18) : null, startedAt, endedAt);
        }
    }

    private record Event(String attemptId, String taskId, String kind, String occurredAt, String recordedAt) {
        Event(String attemptId, String kind, String occurredAt, String recordedAt) {
            this(attemptId, FIRST, kind, occurredAt, recordedAt);
        }
    }
    private record Estimate(String attemptId, String observedAt, String expectedEndAt, String methodRef) {}
    private record Departure(String eventId, String sourceRef, String availableAt, String revision) {}

    private static final class Scene {
        final Sample sample = new Sample(VALID);
        final List<Attempt> attempts = new ArrayList<>();
        final List<Event> events = new ArrayList<>();
        Estimate estimate;
        Departure departure = new Departure("53", "SYN-LOCATION", time(40), "1");
        final boolean cancelled;
        SourceEvidence executionProof;
        SourceEvidence observationProof;

        Scene(String state) throws IOException {
            cancelled = "CANCELLED".equals(state);
            var primaryState = cancelled ? "COMPLETED" : state;
            sample.editTasks = tasks -> {
                tasks.get(0).put("STATUS", primaryState);
                if (!"COMPLETED".equals(primaryState)) tasks.get(0).put("COMPLETED_AT", null);
                if (cancelled) tasks.get(1).put("STATUS", "CANCELLED");
            };
            switch (primaryState) {
                case "PENDING" -> sample.mutate = draft -> {
                    // Explicitly approved for this synthetic scenario, using the existing Stage 05 edge shape.
                    ((ArrayNode) draft.at("/payload/facts/travelEdges")).addObject()
                            .put("fromLocationId", "81").put("toLocationId", "81")
                            .put("mobilityProfile", "WALK").put("selectedSec", 0);
                };
                case "QUEUED" -> {
                    attempts.add(new Attempt(ATTEMPT, SESSION, "QUEUED", null, null));
                    events.add(new Event(ATTEMPT, "QUEUED", time(18), time(19)));
                }
                case "IN_PROGRESS" -> {
                    attempts.add(new Attempt(ATTEMPT, SESSION, "IN_PROGRESS", time(20), null));
                    events.add(new Event(ATTEMPT, "STARTED", time(20), time(21)));
                    estimate = new Estimate(ATTEMPT, time(35), time(55), "SYN-STATION-ESTIMATE");
                }
                case "COMPLETED" -> {
                    attempts.add(new Attempt(ATTEMPT, SESSION, "COMPLETED", time(20), time(40)));
                    events.add(new Event(ATTEMPT, "STARTED", time(20), time(21)));
                    events.add(new Event(ATTEMPT, "TASK_COMPLETED", time(40), time(40)));
                }
                default -> fail("Unknown Task state");
            }
            sample.liveProjection = this::project;
            commit();
        }

        void commit() throws IOException {
            var execution = JSON.createObjectNode();
            execution.set("attempts", JSON.valueToTree(attempts));
            execution.set("events", JSON.valueToTree(events));
            execution.set("estimate", JSON.valueToTree(estimate));
            execution.put("cancelled", cancelled);
            executionProof = bindDigest("executions", execution);
            observationProof = bindDigest("observations", JSON.valueToTree(departure));
            var trusted = JSON.readTree(sample.project(params -> {}));
            sample.pin = new Pin(trusted.path("snapshotHash").textValue(), trusted.path("inputHash").textValue());
        }

        private SourceEvidence bindDigest(String kind, JsonNode data) {
            var old = sample.evidence.get(kind);
            var pinned = new SourceEvidence(old.proof(), old.authority(), true, old.scope(),
                    SchedulerContractHashes.hash(data), old.dependencies(), old.coverage(),
                    new Lifecycle(old.lifecycle().ref(), old.proof().revision(), null), old.sourceRef(), old.approvalRef());
            sample.evidence.put(kind, pinned);
            return pinned;
        }

        void revokeDeparture() {
            var old = sample.evidence.get("observations");
            sample.replaceProof("observations", old.proof().revision(), Approval.REVOKED, old.proof().expiresAt());
            var revoked = sample.evidence.get("observations");
            sample.evidence.put("observations", new SourceEvidence(revoked.proof(), revoked.authority(), true,
                    revoked.scope(), revoked.digest(), revoked.dependencies(), revoked.coverage(),
                    new Lifecycle(old.lifecycle().ref(), "2", "SYN-REVOKED-LOCATION-" + departure.eventId()),
                    revoked.sourceRef(), revoked.approvalRef()));
        }

        void withConflictingManualLock() {
            var locks = sample.evidence.get("locks");
            sample.evidence.put("locks", new SourceEvidence(locks.proof(), locks.authority(), true, locks.scope(),
                    locks.digest(), locks.dependencies(), new Coverage("SYN-ONE-LOCK", "1", true, 1),
                    locks.lifecycle(), locks.sourceRef(), locks.approvalRef()));
            sample.mutate = draft -> {
                var facts = (ObjectNode) draft.at("/payload/facts");
                var lock = ((ArrayNode) facts.path("locks")).addObject();
                lock.put("taskId", FIRST).put("offeringId", OFFER).put("startSec", 20).put("endSec", 40)
                        .put("baselineRunId", draft.at("/payload/baseline/baselineRunId").textValue())
                        .put("lockRevision", facts.at("/revisionVector/locks").textValue())
                        .put("validFromSec", 0).put("validUntilSec", 180);
            };
        }

        private void project(ObjectNode draft, OracleSchedulingReadRepository.Facts rows) {
            var facts = (ObjectNode) draft.at("/payload/facts");
            bindWire(facts, "executions", executionProof);
            bindWire(facts, "observations", observationProof);
            var task = rows.rows().get(TASKS).get(0);
            var history = ((ObjectNode) facts.path("observations")).putArray("tasks");
            var fixed = facts.putArray("fixedOccupancies");
            var session = id(rows.session(), "SESSION_ID");
            for (var attempt : attempts) {
                if (!session.equals(attempt.sessionId()) || !id(task, "TASK_ID").equals(attempt.taskId())
                        || !id(task, "VISIT_ID").equals(attempt.visitId())) {
                    throw failure("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
                }
            }
            if (attempts.size() > 1) throw failure("FIXED_ASSIGNMENT_CONFLICT", "FIXED_FACTS_CONFLICT");

            for (var attempt : attempts) {
                assertEquals(task.get("STATUS"), attempt.state());
                if ("QUEUED".equals(attempt.state())) {
                    assertEquals(attempt.queuedAt(), eventTime(attempt, "QUEUED"));
                    continue;
                }
                var observed = history.addObject().put("taskId", attempt.taskId()).put("attemptId", attempt.id())
                        .put("offeringId", attempt.offeringId()).put("observedAtSec", 40).putNull("reason");
                Integer start = corroborated(attempt.startedAt(), eventTime(attempt, "STARTED"));
                var taskCompletion = task.get("COMPLETED_AT");
                Integer end = Objects.equals(attempt.endedAt(), taskCompletion)
                        ? corroborated(attempt.endedAt(), eventTime(attempt, "TASK_COMPLETED")) : null;
                observed.put("actualStartSec", start).put("actualEndSec", end);
                Integer expected = estimateEnd(attempt);
                observed.put("expectedEndSec", expected);
                if (start != null && expected != null) {
                    fixed.addObject().put("taskId", attempt.taskId()).put("offeringId", attempt.offeringId())
                            .put("startSec", start.intValue()).put("endSec", expected.intValue()).put("lockKind", "ACTUAL");
                }
            }
            if (cancelled) {
                // Explicit synthetic cancellation decision; independent of Execution ABORTED.
                history.addObject().put("taskId", SECOND).putNull("attemptId").putNull("offeringId")
                        .put("observedAtSec", 40).putNull("actualStartSec").putNull("actualEndSec").putNull("expectedEndSec")
                        .put("reason", "SYN-CANCELLATION-AUTHORIZED");
            }
            projectDeparture(facts, rows);
        }

        private void bindWire(ObjectNode facts, String kind, SourceEvidence source) {
            ((ObjectNode) facts.path("revisionVector")).put(kind, source.proof().revision());
            for (var row : facts.path("sources")) {
                if (kind.equals(row.path("kind").textValue())) {
                    ((ObjectNode) row).put("revision", source.proof().revision()).put("contentHash", source.digest());
                }
            }
        }

        private String eventTime(Attempt attempt, String kind) {
            var event = events.stream().filter(value -> attempt.id().equals(value.attemptId())
                            && attempt.taskId().equals(value.taskId()) && kind.equals(value.kind()))
                    .findFirst().orElse(null);
            if (event == null) return null;
            assertTrue(seconds(event.occurredAt()) <= seconds(event.recordedAt()));
            return event.occurredAt();
        }

        private Integer corroborated(String rowTime, String eventTime) {
            return rowTime != null && Objects.equals(rowTime, eventTime) ? seconds(rowTime) : null;
        }

        private Integer estimateEnd(Attempt attempt) {
            if (estimate == null || !attempt.id().equals(estimate.attemptId()) || estimate.methodRef().isBlank()
                    || seconds(estimate.observedAt()) > 40) return null;
            return seconds(estimate.expectedEndAt());
        }

        private void projectDeparture(ObjectNode facts, OracleSchedulingReadRepository.Facts rows) {
            var visit = rows.rows().get(VISITS).get(0);
            var arrivals = rows.rows().get(EVENTS).stream().filter(event -> "ARRIVED".equals(event.get("EVENT_TYPE"))).toList();
            assertEquals(1, arrivals.size());
            var arrived = arrivals.get(0);
            assertEquals(id(visit, "VISIT_ID"), id(arrived, "VISIT_ID"));
            assertEquals(visit.get("CHECKED_IN_AT"), arrived.get("OCCURRED_AT"));
            assertEquals("SYN-CHECKIN", arrived.get("SOURCE_REF"));
            assertNull(arrived.get("LOCATION_ID"));

            var observations = ((ObjectNode) facts.path("observations")).putArray("visits");
            if (departure == null) return;
            var location = rows.rows().get(EVENTS).stream()
                    .filter(event -> departure.eventId().equals(id(event, "VISIT_EVENT_ID"))
                            && "LOCATION_OBSERVED".equals(event.get("EVENT_TYPE"))).findFirst().orElseThrow();
            assertEquals(VISIT, id(location, "VISIT_ID"));
            assertEquals("SYN-LOCATION", location.get("SOURCE_REF"));
            if ("1".equals(departure.revision())) assertEquals(location.get("SOURCE_REF"), departure.sourceRef());
            assertEquals(departure.revision(), facts.at("/revisionVector/observations").textValue());
            observations.addObject().put("visitId", VISIT)
                    .put("locationId", id(location, "LOCATION_ID"))
                    .put("observedAtSec", seconds(location.get("OCCURRED_AT")))
                    .put("availableAtSec", seconds(departure.availableAt()));
        }
    }

    private static SchedulerContractException failure(String status, String diagnostic) {
        return new SchedulerContractException(status, diagnostic, "executions");
    }
}

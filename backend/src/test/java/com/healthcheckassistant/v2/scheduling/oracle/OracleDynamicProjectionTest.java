package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.transaction.support.TransactionOperations;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

/** A test-only mapping of one explicit synthetic scenario, with no Oracle or formal Solver connection. */
class OracleDynamicProjectionTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final OffsetDateTime EPOCH = OffsetDateTime.parse("2026-11-21T08:00:00+08:00");
    private static final String SESSION = "9007199254740993";
    static final String FIRST = "9007199254740995";
    static final String SECOND = "9007199254740996";
    static final String PRIVATE_ID = "SYN-INTERNAL-VISIT";
    static final String SUBJECT_ALIAS = "SYN-SUBJECT";
    static final String REPEATED = "9007199254740997";
    private static final String VISIT = "42";
    private static final String EXAM = "8";
    private static final String NEXT_EXAM = "9";
    private static final String OFFER = "61";
    private static final String NEXT_OFFER = "62";
    private static final String STATION = "71";
    private static final String LOCATION = "81";

    @Test void projectsSyntheticJdbcRowsIntoStage05Wire() throws IOException {
        var request = JSON.readTree(preparedSnapshot());
        var facts = request.at("/payload/facts");
        assertEquals(SESSION, facts.path("sessionId").textValue());
        assertEquals(EPOCH, OffsetDateTime.parse(facts.at("/time/epochAt").textValue()));
        assertEquals("Asia/Taipei", facts.at("/time/timezoneRegion").textValue());
        assertEquals(180, facts.at("/time/horizonSec").intValue());
        assertEquals("7", facts.at("/revisionVector/session").textValue());
        assertEquals("3", facts.path("rulesetRevision").textValue());
        assertEquals("11", facts.path("calendarRevision").textValue());
        assertEquals("SYN-SUBJECT", facts.at("/visits/0/subjectRef").textValue());
        assertEquals(40, facts.at("/observations/visits/0/observedAtSec").intValue());
        assertEquals(2, facts.at("/visits/0/releaseSec").intValue());

        assertEquals(FIRST, facts.at("/tasks/0/taskId").textValue());
        assertEquals(SECOND, facts.at("/tasks/1/taskId").textValue());
        assertEquals(1, facts.at("/tasks/0/occurrenceNo").intValue());
        assertEquals(REPEATED, facts.at("/tasks/2/taskId").textValue());
        assertEquals(1, facts.at("/tasks/1/occurrenceNo").intValue());
        assertEquals(2, facts.at("/tasks/2/occurrenceNo").intValue());
        assertEquals(facts.at("/tasks/1/examDefId"), facts.at("/tasks/2/examDefId"));
        assertEquals("NOT_SELECTED", facts.at("/tasks/2/selectionDecision").textValue());
        assertTrue(facts.at("/tasks/0/required").booleanValue());
        assertFalse(facts.at("/tasks/1/required").booleanValue());
        assertEquals("PENDING", facts.at("/tasks/1/status").textValue());
        assertEquals(42, facts.at("/tasks/1/earliestSec").intValue());
        assertEquals(175, facts.at("/tasks/1/latestEndSec").intValue());

        assertEquals("91", facts.at("/observations/tasks/0/attemptId").textValue());
        assertEquals(20, facts.at("/observations/tasks/0/actualStartSec").intValue());
        assertEquals(40, facts.at("/observations/tasks/0/actualEndSec").intValue());
        assertTrue(facts.at("/observations/tasks/0/expectedEndSec").isNull());
        assertEquals(1, facts.at("/capacityWindows/0/capacity").intValue());
        assertEquals(90, facts.at("/capacityWindows/1/endSec").intValue());
        assertEquals(90, facts.at("/capacityWindows/2/startSec").intValue());
        assertEquals(2, facts.at("/capacityWindows/2/capacity").intValue());
        assertEquals(80, request.at("/payload/effectiveOfferWindows/1/endSec").intValue());
        assertEquals(100, request.at("/payload/effectiveOfferWindows/2/startSec").intValue());
        assertEquals("82", facts.at("/travelEdges/1/fromLocationId").textValue());
        assertEquals(LOCATION, facts.at("/travelEdges/1/toLocationId").textValue());
        assertEquals(13, facts.at("/travelEdges/1/selectedSec").intValue());
        assertEquals(7, facts.at("/travelEdges/0/selectedSec").intValue());
        assertEquals(FIRST, facts.at("/constraints/0/fromTaskId").textValue());
        assertEquals(SECOND, facts.at("/constraints/0/toTaskId").textValue());
        assertEquals("END", facts.at("/constraints/0/fromAnchor").textValue());
        assertEquals("START", facts.at("/constraints/0/toAnchor").textValue());
        assertEquals(10, facts.at("/constraints/0/minLagSec").intValue());
        assertEquals(120, facts.at("/constraints/0/maxLagSec").intValue());
        assertFalse(request.toString().contains(PRIVATE_ID));
    }

    @Test void rejectsSecondsThatWouldRequireRounding() {
        assertThrows(ArithmeticException.class, () -> seconds(EPOCH.plusNanos(1_000).toString()));
        assertThrows(ArithmeticException.class, () -> integer(row("SECONDS", new BigDecimal("7.1")), "SECONDS"));
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void solvesOnlyTheProjectedSyntheticRequest() throws IOException {
        byte[] request = preparedSnapshot();
        var input = JSON.readTree(request);
        var evidence = new DynamicReplanFlow.SnapshotEvidence(input.path("inputHash").textValue(),
                SchedulerContractHashes.hash(input.at("/payload/facts/revisionVector")), 40, true);
        var adapter = PythonSubprocessSolverAdapter.isolatedScript(
                Path.of(System.getProperty("scheduler.dynamic.python")), Path.of("../scheduler-offline"),
                Path.of("dynamic_replan.py"), null,
                new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
        var result = new DynamicReplanFlow(adapter).solve(request, () -> evidence, Duration.ofSeconds(12));
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(1, result.assignments().size());
        var assignment = result.assignments().get(0);
        assertEquals(SECOND, assignment.taskId());
        assertEquals(1, assignment.occurrenceNo());
        assertTrue(assignment.startSec() >= 50 && assignment.endSec() <= 80);
    }

    private static byte[] preparedSnapshot() throws IOException {
        return preparedSnapshot(draft -> {});
    }

    static byte[] preparedSnapshot(Consumer<ObjectNode> change) throws IOException {
        return preparedSnapshot(change, session -> Optional.of(Map.of(PRIVATE_ID, SUBJECT_ALIAS)),
                parameters -> {}, PRIVATE_ID);
    }

    static byte[] preparedSnapshot(Consumer<ObjectNode> change, OracleSchedulingReadRepository.FormalScope scope,
                                   Consumer<Map<String, ?>> onVisitRead, String projectedPatient) throws IOException {
        return preparedSnapshot(change, scope, onVisitRead, projectedPatient, tasks -> {},
                OracleDynamicProjectionTest::selectedFixtureTasks);
    }

    static byte[] preparedSnapshot(Consumer<ObjectNode> change, OracleSchedulingReadRepository.FormalScope scope,
                                   Consumer<Map<String, ?>> onVisitRead, String projectedPatient,
                                   Consumer<List<Map<String, Object>>> editTasks,
                                   Function<OracleSchedulingReadRepository.Facts, Map<String, String>> selection)
            throws IOException {
        return preparedSnapshot(change, scope, onVisitRead, projectedPatient, editTasks, selection, (draft, facts) -> {});
    }

    static byte[] preparedSnapshot(Consumer<ObjectNode> change, OracleSchedulingReadRepository.FormalScope scope,
                                   Consumer<Map<String, ?>> onVisitRead, String projectedPatient,
                                   Consumer<List<Map<String, Object>>> editTasks,
                                   Function<OracleSchedulingReadRepository.Facts, Map<String, String>> selection,
                                   BiConsumer<ObjectNode, OracleSchedulingReadRepository.Facts> liveProjection)
            throws IOException {
        var jdbc = mock(NamedParameterJdbcOperations.class);
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST.HC_SESSION s"), anyMap())).thenReturn(List.of(
                row("SESSION_ID", number(SESSION), "RULESET_ID", number("5"), "SESSION_ROW_VERSION", number("7"),
                        "STATE_REV", number("9"), "ACTIVE_CAL_REV", number("11"), "CALENDAR_ROW_VERSION", number("13"),
                        "RULESET_ROW_VERSION", number("3"), "RULESET_STATUS", "APPROVED", "CALENDAR_STATUS", "PUBLISHED",
                        "STARTS_AT", time(0), "ENDS_AT", time(180), "TIMEZONE_REGION", "Asia/Taipei",
                        "VERSION_CODE", "SYN-R3", "RULESET_HASH", "a".repeat(64))));
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST.HC_VISIT v"), anyMap())).thenAnswer(query -> {
            onVisitRead.accept(query.getArgument(1));
            return List.of(scoped("VISIT_ID", number(VISIT), "PATIENT_ID", projectedPatient,
                    "STATUS", "CHECKED_IN", "FLOW_MODE", "ADVANCED", "ARRIVAL_SEQ", number("3"),
                    "OCCURRENCE_NO", number("1"), "CHECKED_IN_AT", time(1), "RELEASE_AT", time(2), "DUE_AT", time(180),
                    "MOBILITY_PROFILE", "WALK"));
        });
        var tasks = new ArrayList<>(List.of(task(FIRST, EXAM, "1", "COMPLETED", "Y", 2, 60),
                task(SECOND, NEXT_EXAM, "1", "PENDING", "N", 42, 175),
                task(REPEATED, NEXT_EXAM, "2", "PENDING", "N", 42, 175)));
        editTasks.accept(tasks);
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM e"), anyMap())).thenReturn(tasks);
        stub(jdbc, "HC_EXAM_DEF d",
                row("RULESET_ID", number("5"), "EXAM_DEF_ID", number(EXAM), "EXAM_CODE", "SYN-A"),
                row("RULESET_ID", number("5"), "EXAM_DEF_ID", number(NEXT_EXAM), "EXAM_CODE", "SYN-B"));
        stub(jdbc, "HC_VISIT_EVENT e",
                row("VISIT_EVENT_ID", number("52"), "RULESET_ID", number("5"), "VISIT_ID", number(VISIT),
                        "EVENT_TYPE", "ARRIVED", "OCCURRED_AT", time(1), "SOURCE_REF", "SYN-CHECKIN"),
                row("VISIT_EVENT_ID", number("53"), "RULESET_ID", number("5"), "VISIT_ID", number(VISIT),
                        "EVENT_TYPE", "LOCATION_OBSERVED", "OCCURRED_AT", time(40), "LOCATION_ID", number(LOCATION),
                        "SOURCE_REF", "SYN-LOCATION"));
        stub(jdbc, "HC_CP_WINDOW w", capacity(STATION, 0, 180, "1"),
                capacity("72", 0, 90, "1"), capacity("72", 90, 180, "2"));
        stub(jdbc, "HC_OFFER_WINDOW w", window(OFFER, "ALLOW", 0, 180),
                window(NEXT_OFFER, "ALLOW", 0, 180), window(NEXT_OFFER, "BLOCK", 80, 100));
        stub(jdbc, "HC_OFFERING d", offering(OFFER, EXAM, STATION), offering(NEXT_OFFER, NEXT_EXAM, "72"));
        stub(jdbc, "HC_CHECKPOINT d", station(STATION, LOCATION), station("72", "82"));
        stub(jdbc, "HC_TRAVEL_TIME t", edge(LOCATION, "82", "7"), edge("82", LOCATION, "13"));
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST.HC_EXAM_RULE d"), anyMap())).thenReturn(List.of(
                row("RULESET_ID", number("5"), "FROM_EXAM_ID", number(EXAM), "TO_EXAM_ID", number(NEXT_EXAM),
                        "RULE_TYPE", "PRECEDENCE", "STRENGTH", "HARD", "APPLIES_VARIANT", "ANY", "FROM_ANCHOR", "END", "TO_ANCHOR", "START",
                        "MIN_LAG_SEC", number("10"), "MAX_LAG_SEC", number("120"))));

        var repository = new OracleSchedulingReadRepository(jdbc, TransactionOperations.withoutTransaction(),
                scope, OracleSchedulingSchema.HEALTH_CHECK_TEST);
        var result = repository.read(SESSION, new OracleSchedulingReadRepository.Version("5", "7", "9", "11", "13", "3"));
        if (result.facts().isEmpty()) {
            throw new SchedulerContractException(result.status(), result.issues().get(0), "$/projection");
        }
        assertEquals("DATA_INCOMPLETE", result.status());
        assertEquals(OracleSchedulingFixture.INCOMPLETE, result.issues());
        assertFalse(result.toString().contains(PRIVATE_ID));
        verify(jdbc).queryForList(contains("t.RECORD_KIND = 'EDGE'"), anyMap());
        var facts = result.facts().orElseThrow();
        var draft = project(facts, selection.apply(facts));
        liveProjection.accept(draft, facts);
        change.accept(draft);
        return DynamicReplanFlow.prepare(JSON.writeValueAsBytes(draft));
    }

    static Map<String, String> selectedFixtureTasks(OracleSchedulingReadRepository.Facts rows) {
        return Map.of(FIRST, "SELECTED", SECOND, "SELECTED", REPEATED, "NOT_SELECTED");
    }

    private static ObjectNode project(OracleSchedulingReadRepository.Facts rows,
                                      Map<String, String> selected) throws IOException {
        var visit = rows.rows().get(VISITS).get(0);
        var header = rows.session();
        assertEquals("CHECKED_IN", visit.get("STATUS"));
        assertEquals(3, integer(visit, "ARRIVAL_SEQ"));
        assertEquals(1, seconds(visit.get("CHECKED_IN_AT")));
        assertEquals("SYN-R3", header.get("VERSION_CODE"));
        assertEquals("a".repeat(64), header.get("RULESET_HASH"));

        // Only metadata and evidence explicitly owned by the synthetic test are inherited from this fixture.
        // The approvals below attest this test scenario; the Reader did not provide those approvals.
        ObjectNode request;
        try (var resource = OracleDynamicProjectionTest.class.getResourceAsStream("/scheduler-demo-dynamic.json")) {
            request = (ObjectNode) JSON.readTree(resource).at("/0/steps/0/input");
        }
        var payload = (ObjectNode) request.path("payload");
        var baseline = (ObjectNode) payload.path("baseline");
        var facts = (ObjectNode) payload.path("facts");
        var time = JSON.createObjectNode().put("epochAt", (String) header.get("STARTS_AT"))
                .put("timezoneRegion", (String) header.get("TIMEZONE_REGION"))
                .put("horizonSec", seconds(header.get("ENDS_AT")));
        facts.set("time", time);
        baseline.set("time", time);
        facts.put("sessionId", id(header, "SESSION_ID")).put("rulesetRevision", rows.version().rulesetRowVersion())
                .put("calendarRevision", rows.version().calendarRev());
        baseline.put("sessionId", id(header, "SESSION_ID"));
        var revisions = (ObjectNode) facts.path("revisionVector");
        revisions.put("session", rows.version().sessionRowVersion()).put("ruleset", rows.version().rulesetRowVersion())
                .put("calendar", rows.version().calendarRev());
        facts.path("sources").forEach(source -> ((ObjectNode) source).put("sessionId", SESSION)
                .put("revision", revisions.path(source.path("kind").textValue()).textValue()));

        facts.putArray("visits").addObject().put("visitId", id(visit, "VISIT_ID"))
                .put("subjectRef", (String) visit.get("SUBJECT_REF"))
                .put("mobilityProfile", (String) visit.get("MOBILITY_PROFILE"))
                .put("releaseSec", seconds(visit.get("RELEASE_AT"))).put("deadlineSec", seconds(visit.get("DUE_AT")));
        var observations = facts.putObject("observations");
        var locationEvent = rows.rows().get(EVENTS).stream()
                .filter(event -> "LOCATION_OBSERVED".equals(event.get("EVENT_TYPE"))).findFirst().orElseThrow();
        observations.putArray("visits").addObject().put("visitId", id(locationEvent, "VISIT_ID"))
                .put("observedAtSec", seconds(locationEvent.get("OCCURRED_AT")))
                .put("availableAtSec", seconds(locationEvent.get("OCCURRED_AT")))
                .put("locationId", id(locationEvent, "LOCATION_ID"));

        var tasks = facts.putArray("tasks");
        for (var task : rows.rows().get(TASKS)) {
            String flag = (String) task.get("REQUIRED");
            assertTrue(List.of("Y", "N").contains(flag));
            tasks.addObject().put("taskId", id(task, "TASK_ID")).put("visitId", id(task, "VISIT_ID"))
                    .put("examDefId", id(task, "EXAM_DEF_ID")).put("occurrenceNo", integer(task, "OCCURRENCE_NO"))
                    .put("status", (String) task.get("STATUS")).put("variantCode", (String) task.get("VARIANT_CODE"))
                    .put("required", "Y".equals(flag)).put("selectionDecision", selected.get(id(task, "TASK_ID")))
                    .put("earliestSec", seconds(task.get("EARLIEST_START_AT")))
                    .put("latestEndSec", seconds(task.get("LATEST_END_AT")));
        }
        // The current Reader has no HC_EXECUTION query or test grant for it.
        var execution = row("EXECUTION_ID", number("91"), "TASK_ID", number(FIRST), "OFFERING_ID", number(OFFER),
                "ATTEMPT_NO", number("1"), "STATUS", "COMPLETED", "SOURCE_KIND", "LIVE", "STARTED_AT", time(20), "ENDED_AT", time(40));
        var history = observations.putArray("tasks");
        if (execution.get("STATUS").equals(tasks.get(0).path("status").textValue())) {
            assertEquals(1, integer(execution, "ATTEMPT_NO"));
            history.addObject().put("taskId", id(execution, "TASK_ID")).put("attemptId", id(execution, "EXECUTION_ID"))
                    .put("offeringId", id(execution, "OFFERING_ID")).put("observedAtSec", 40)
                    .put("actualStartSec", seconds(execution.get("STARTED_AT")))
                    .put("actualEndSec", seconds(execution.get("ENDED_AT"))).putNull("expectedEndSec").putNull("reason");
        }

        var offers = facts.putArray("offerings");
        for (var offer : rows.rows().get(OFFERINGS)) {
            var station = rows.rows().get(STATIONS).stream()
                    .filter(entry -> id(offer, "CHECKPOINT_ID").equals(id(entry, "CHECKPOINT_ID")))
                    .findFirst().orElseThrow();
            offers.addObject().put("offeringId", id(offer, "OFFERING_ID"))
                    .put("examDefId", id(offer, "EXAM_DEF_ID")).put("checkpointId", id(offer, "CHECKPOINT_ID"))
                    .put("locationId", id(station, "LOCATION_ID"))
                    .put("durationSec", integer(offer, "DURATION_SEC"))
                    .put("resourceDemand", integer(offer, "RESOURCE_DEMAND"));
        }
        var capacities = facts.putArray("capacityWindows");
        for (var window : rows.rows().get(CAPACITY_WINDOWS)) {
            capacities.addObject().put("checkpointId", id(window, "CHECKPOINT_ID"))
                    .put("startSec", seconds(window.get("OPENS_AT"))).put("endSec", seconds(window.get("CLOSES_AT")))
                    .put("capacity", integer(window, "CAPACITY"));
        }

        // This fixture has two ALLOW windows and one interior BLOCK on the second offering.
        var windows = rows.rows().get(OFFERING_WINDOWS);
        var firstWindow = windows.get(0);
        var allow = windows.get(1);
        var block = windows.get(2);
        assertEquals("ALLOW", allow.get("WINDOW_KIND"));
        assertEquals("BLOCK", block.get("WINDOW_KIND"));
        assertEquals(id(allow, "OFFERING_ID"), id(block, "OFFERING_ID"));
        var service = facts.putArray("offerWindows");
        assertEquals("ALLOW", firstWindow.get("WINDOW_KIND"));
        service.addObject().put("offeringId", id(firstWindow, "OFFERING_ID"))
                .put("startSec", seconds(firstWindow.get("OPENS_AT"))).put("endSec", seconds(firstWindow.get("CLOSES_AT")));
        service.addObject().put("offeringId", id(allow, "OFFERING_ID"))
                .put("startSec", seconds(allow.get("OPENS_AT"))).put("endSec", seconds(block.get("OPENS_AT")));
        service.addObject().put("offeringId", id(allow, "OFFERING_ID"))
                .put("startSec", seconds(block.get("CLOSES_AT"))).put("endSec", seconds(allow.get("CLOSES_AT")));

        var travel = facts.putArray("travelEdges");
        for (var edge : rows.rows().get(TRAVEL)) {
            int exact = integer(edge, "MIN_SEC");
            assertEquals(exact, integer(edge, "MAX_SEC")); // Fixture supplies one explicitly approved value.
            travel.addObject().put("fromLocationId", id(edge, "FROM_LOCATION_ID"))
                    .put("toLocationId", id(edge, "TO_LOCATION_ID"))
                    .put("mobilityProfile", (String) edge.get("MOBILITY_PROFILE")).put("selectedSec", exact);
        }
        var rule = rows.rows().get(RULES).get(0);
        assertEquals("PRECEDENCE", rule.get("RULE_TYPE"));
        assertEquals("HARD", rule.get("STRENGTH"));
        assertEquals(id(rule, "FROM_EXAM_ID"), tasks.get(0).path("examDefId").textValue());
        assertEquals(id(rule, "TO_EXAM_ID"), tasks.get(1).path("examDefId").textValue());
        // The test policy expands this rule between the selected occurrences.
        facts.putArray("constraints").addObject().put("fromTaskId", tasks.get(0).path("taskId").textValue())
                .put("toTaskId", tasks.get(1).path("taskId").textValue())
                .put("fromAnchor", (String) rule.get("FROM_ANCHOR")).put("toAnchor", (String) rule.get("TO_ANCHOR"))
                .put("minLagSec", integer(rule, "MIN_LAG_SEC")).put("maxLagSec", integer(rule, "MAX_LAG_SEC"));

        var reference = baseline.putArray("assignments");
        reference.addObject().put("taskId", FIRST).put("offeringId", OFFER).put("startSec", 20).put("endSec", 40);
        reference.addObject().put("taskId", SECOND).put("offeringId", NEXT_OFFER).put("startSec", 55).put("endSec", 75);
        ((ObjectNode) payload.path("objectivePolicy")).putObject("visitDueSec").put(VISIT, 110);
        return request;
    }

    @SafeVarargs
    private static void stub(NamedParameterJdbcOperations jdbc, String table, Map<String, Object>... rows) {
        when(jdbc.queryForList(contains("FROM HEALTH_CHECK_TEST." + table), anyMap())).thenReturn(List.of(rows));
    }

    private static Map<String, Object> task(String task, String exam, String occurrence, String status, String required,
                                            int earliest, int latest) {
        return scoped("TASK_ID", number(task), "VISIT_ID", number(VISIT), "EXAM_DEF_ID", number(exam),
                "OCCURRENCE_NO", number(occurrence), "STATUS", status, "VARIANT_CODE", "GENERAL",
                "REQUIRED", required, "EARLIEST_START_AT", time(earliest), "LATEST_END_AT", time(latest),
                "SOURCE_KIND", "LIVE", "COMPLETED_AT", "COMPLETED".equals(status) ? time(40) : null);
    }

    private static Map<String, Object> capacity(String station, int start, int end, String units) {
        return calendar("CHECKPOINT_ID", number(station), "OPENS_AT", time(start), "CLOSES_AT", time(end),
                "CAPACITY", number(units));
    }

    private static Map<String, Object> window(String offering, String kind, int start, int end) {
        return calendar("OFFERING_ID", number(offering), "WINDOW_KIND", kind, "OPENS_AT", time(start),
                "CLOSES_AT", time(end));
    }

    private static Map<String, Object> offering(String id, String exam, String station) {
        return row("RULESET_ID", number("5"), "OFFERING_ID", number(id), "EXAM_DEF_ID", number(exam),
                "CHECKPOINT_ID", number(station), "DURATION_SEC", number("20"), "RESOURCE_DEMAND", number("1"));
    }

    private static Map<String, Object> station(String station, String location) {
        return row("RULESET_ID", number("5"), "CHECKPOINT_ID", number(station), "LOCATION_ID", number(location));
    }

    private static Map<String, Object> edge(String from, String to, String exact) {
        return row("RULESET_ID", number("5"), "RECORD_KIND", "EDGE", "FROM_LOCATION_ID", number(from),
                "TO_LOCATION_ID", number(to), "MOBILITY_PROFILE", "WALK", "MIN_SEC", number(exact),
                "MAX_SEC", number(exact));
    }

    private static Map<String, Object> calendar(Object... pairs) {
        var row = scoped(pairs);
        row.put("CAL_REV", number("11"));
        return row;
    }

    private static Map<String, Object> scoped(Object... pairs) {
        var row = row(pairs);
        row.put("SESSION_ID", number(SESSION));
        row.put("RULESET_ID", number("5"));
        return row;
    }

    private static Map<String, Object> row(Object... pairs) {
        var row = new HashMap<String, Object>();
        for (int index = 0; index < pairs.length; index += 2) {
            row.put((String) pairs[index], pairs[index + 1]);
        }
        return row;
    }

    private static BigDecimal number(String value) {
        return new BigDecimal(value);
    }

    static String id(Map<String, Object> row, String field) {
        return ((BigDecimal) row.get(field)).toBigIntegerExact().toString();
    }

    private static int integer(Map<String, Object> row, String field) {
        return ((BigDecimal) row.get(field)).intValueExact();
    }

    static String time(int second) {
        return EPOCH.plusSeconds(second).format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx"));
    }

    static int seconds(Object timestamp) {
        var offset = Duration.between(EPOCH, OffsetDateTime.parse((String) timestamp));
        if (offset.getNano() != 0) throw new ArithmeticException("Subsecond precision cannot be represented");
        return Math.toIntExact(offset.getSeconds());
    }
}

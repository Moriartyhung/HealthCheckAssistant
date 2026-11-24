package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.RULES;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.VISITS;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The 06D-1 synthetic scenario's own inputs for the production {@link OracleStage05DraftProjection}: the demo
 * envelope template, its test rule expansion and departure policy, its reference baseline and due time, and its
 * fixed execution history. These are test-owned synthetic decisions, not a formal source. No Mockito, no Oracle.
 */
final class OracleDynamicProjectionFixture {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final OffsetDateTime EPOCH = OffsetDateTime.parse("2026-11-21T08:00:00+08:00");
    static final String FIRST = "9007199254740995";
    static final String SECOND = "9007199254740996";
    private static final String VISIT = "42";
    private static final String OFFER = "61";
    private static final String NEXT_OFFER = "62";

    private OracleDynamicProjectionFixture() {}

    static ObjectNode project(OracleSchedulingReadRepository.Facts rows, Map<String, String> selected) throws IOException {
        var visit = rows.rows().get(VISITS).get(0);
        var header = rows.session();
        assertEquals("CHECKED_IN", visit.get("STATUS"));
        assertEquals(3, integer(visit, "ARRIVAL_SEQ"));
        assertEquals(1, seconds(visit.get("CHECKED_IN_AT")));
        assertEquals("SYN-R3", header.get("VERSION_CODE"));
        assertEquals("a".repeat(64), header.get("RULESET_HASH"));

        // The fixture's selection map stands in for a reconciled demand result in this synthetic scenario only.
        var demand = new OracleDemandSelectionReconciler.Result("SYN-FIXTURE", "0".repeat(64), selected, selected.size());
        var request = OracleStage05DraftProjection.project(rows, demand, supplement());

        // This scenario has no execution read; its single completed attempt is fixture-owned.
        var facts = request.at("/payload/facts");
        var execution = row("EXECUTION_ID", number("91"), "TASK_ID", number(FIRST), "OFFERING_ID", number(OFFER),
                "ATTEMPT_NO", number("1"), "STATUS", "COMPLETED", "SOURCE_KIND", "LIVE", "STARTED_AT", time(20),
                "ENDED_AT", time(40));
        var history = (ArrayNode) facts.at("/observations/tasks");
        if (execution.get("STATUS").equals(facts.at("/tasks/0/status").textValue())) {
            assertEquals(1, integer(execution, "ATTEMPT_NO"));
            history.addObject().put("taskId", id(execution, "TASK_ID")).put("attemptId", id(execution, "EXECUTION_ID"))
                    .put("offeringId", id(execution, "OFFERING_ID")).put("observedAtSec", 40)
                    .put("actualStartSec", seconds(execution.get("STARTED_AT")))
                    .put("actualEndSec", seconds(execution.get("ENDED_AT"))).putNull("expectedEndSec").putNull("reason");
        }
        return request;
    }

    /** Test-owned synthetic supplement: template, rule expansion, departure policy, baseline and due time. */
    static OracleStage05DraftProjection.Supplement supplement() throws IOException {
        ObjectNode template;
        try (var resource = OracleDynamicProjectionFixture.class.getResourceAsStream("/scheduler-demo-dynamic.json")) {
            template = (ObjectNode) JSON.readTree(resource).at("/0/steps/0/input");
        }
        var baseline = JSON.createArrayNode();
        baseline.addObject().put("taskId", FIRST).put("offeringId", OFFER).put("startSec", 20).put("endSec", 40);
        baseline.addObject().put("taskId", SECOND).put("offeringId", NEXT_OFFER).put("startSec", 55).put("endSec", 75);
        var due = new LinkedHashMap<String, Integer>();
        due.put(VISIT, 110);
        return new OracleStage05DraftProjection.Supplement(template, OracleDynamicProjectionFixture::expandRule,
                (visitId, observed) -> observed, baseline, due);
    }

    static OracleStage05DraftProjection.Supplement gatedSupplement(OracleExecutionDemandWiringTest.Fixture fixture)
            throws IOException {
        var supplement = supplement();
        source(supplement.template(), "executions").put("sourceRef", "SYN-executions")
                .put("contentHash", fixture.executionDigest).put("revocationRef", fixture.executionRevisionLabel);
        source(supplement.template(), "demands").put("contentHash", fixture.demandDigest);
        return supplement;
    }

    static ObjectNode source(JsonNode template, String kind) {
        for (var row : template.at("/payload/facts/sources")) {
            if (kind.equals(row.path("kind").textValue())) return (ObjectNode) row;
        }
        return fail("template has no " + kind + " source row");
    }

    /** The scenario's test policy: one HARD precedence rule between the first two occurrences. */
    static ArrayNode expandRule(OracleSchedulingReadRepository.Facts rows, ArrayNode tasks) {
        var rule = rows.rows().get(RULES).get(0);
        assertEquals("PRECEDENCE", rule.get("RULE_TYPE"));
        assertEquals("HARD", rule.get("STRENGTH"));
        assertEquals(id(rule, "FROM_EXAM_ID"), tasks.get(0).path("examDefId").textValue());
        assertEquals(id(rule, "TO_EXAM_ID"), tasks.get(1).path("examDefId").textValue());
        var constraints = JSON.createArrayNode();
        constraints.addObject().put("fromTaskId", tasks.get(0).path("taskId").textValue())
                .put("toTaskId", tasks.get(1).path("taskId").textValue())
                .put("fromAnchor", (String) rule.get("FROM_ANCHOR")).put("toAnchor", (String) rule.get("TO_ANCHOR"))
                .put("minLagSec", integer(rule, "MIN_LAG_SEC")).put("maxLagSec", integer(rule, "MAX_LAG_SEC"));
        return constraints;
    }

    private static Map<String, Object> row(Object... pairs) {
        var row = new LinkedHashMap<String, Object>();
        for (int index = 0; index < pairs.length; index += 2) row.put((String) pairs[index], pairs[index + 1]);
        return row;
    }

    private static BigDecimal number(String value) { return new BigDecimal(value); }

    private static String id(Map<String, Object> row, String field) {
        return ((BigDecimal) row.get(field)).toBigIntegerExact().toString();
    }

    private static int integer(Map<String, Object> row, String field) {
        return ((BigDecimal) row.get(field)).intValueExact();
    }

    private static String time(int second) {
        return EPOCH.plusSeconds(second).format(java.time.format.DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ss.SSSSSSxxx"));
    }

    private static int seconds(Object timestamp) {
        var offset = Duration.between(EPOCH, OffsetDateTime.parse((String) timestamp));
        if (offset.getNano() != 0) throw new ArithmeticException("Subsecond precision cannot be represented");
        return Math.toIntExact(offset.getSeconds());
    }

}

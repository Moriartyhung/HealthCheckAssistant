package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.visit.VisitReadScope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 06D-2 E: offline integration of Option 1. The Oracle side is an in-memory copy of the 904400501 rows that 02F4C and
 * 5D-2 R2 put in {@code HEALTH_CHECK_TEST} (patient SYN02F4C-P01 scope), served through the production repository's
 * SQL and a single synthetic read-only transaction; it is NOT a real JDBC read. Every other source comes from the
 * SYNTHETIC_TEST_ONLY {@link SyntheticSourceRegistry} bundle of {@code v2_1_synthetic_source_spec_for_review.md}
 * (D01-SYN-R1, SUPP-SYN-501-R1, BASELINE-SYN-501-R1, LOCK-SYN-501-R1, EST-SYN-501-R1). Time is a synthetic clock.
 *
 * <p>One value is a <b>proposal awaiting approval</b>, not part of the approved spec: {@code OBS-SYN-501-R2-PROPOSED}
 * (observations valid 1800 s). With the approved 900 s the P01 location seen at 08:06 has expired by the 08:22
 * capture, and the complete draft is refused; that refusal is tested too.</p>
 */
class SyntheticSnapshot501IntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String SESSION = "904400501";
    static final String RULESET = "904400101";
    static final String PATIENT = "SYN02F4C-P01";
    static final String ALIAS = "synthetic-subject-1";
    static final String VISIT = "904400601";
    static final String BASE_TASK = "904400701";
    static final String FOLLOW_TASK = "904400702";
    static final String DONE = "904450101";
    static final String LIVE = "904450102";
    static final String PRINCIPAL = "SYN-READER-501";
    static final Scope SCOPE = new Scope(SESSION, RULESET, "SYN-SCOPE-501");
    static final OracleSchedulingReadRepository.Version VERSION =
            new OracleSchedulingReadRepository.Version(RULESET, "8", "10", "2", "2", "3");
    static final Map<String, Authority> AUTHORITIES = Map.of(
            "scope", new Authority("SYN-SCOPE-AUTHORITY", "SYN-ISSUER"),
            "demands", new Authority("SYN-DEMAND-AUTHORITY", "SYN-APPROVER"),
            "executions", new Authority("SYN-EXECUTION-AUTHORITY", "SYN-OPERATIONS"));
    static final Instant CAPTURE = at("08:22:00");
    static final Instant ESTIMATE_END = at("08:24:00");

    private final UsernamePasswordAuthenticationToken principal = UsernamePasswordAuthenticationToken.authenticated(
            PRINCIPAL, null, List.of(new SimpleGrantedAuthority("ROLE_V2_READ")));

    // ------------------------------------------------------------------ positive: complete draft

    @Test void assemblesTheCompleteStage05DraftOf501WithHistoryActualAndThreeHashes() throws Exception {
        var w = new World(true);
        var snapshot = w.assembler().assemble(principal, Mode.SYNTHETIC);
        var request = JSON.readTree(snapshot.prepared());
        var facts = request.at("/payload/facts");

        assertEquals("SYNTHETIC", facts.path("dataClass").textValue());
        assertEquals("2035-01-15T08:22:00+08:00", facts.path("capturedAt").textValue());
        assertEquals(1320, facts.path("replanAtSec").intValue());
        assertEquals(7200, facts.at("/time/horizonSec").intValue());

        // Task 701: completed history; window = verified actual [660, 960] under the SYNTHETIC_TEST_ONLY policy.
        var base = task(facts, BASE_TASK);
        assertEquals(List.of("COMPLETED", "660", "960"), List.of(base.path("status").textValue(),
                base.path("earliestSec").asText(), base.path("latestEndSec").asText()));
        var history = observation(facts, BASE_TASK);
        assertEquals(List.of(660, 960, 960), List.of(history.path("actualStartSec").intValue(),
                history.path("actualEndSec").intValue(), history.path("observedAtSec").intValue()));
        // Task 702: in progress, Oracle window 08:17-09:45, ACTUAL [1200, 1800) from EST-SYN-501-R1.
        var follow = task(facts, FOLLOW_TASK);
        assertEquals(List.of("IN_PROGRESS", "1020", "6300"), List.of(follow.path("status").textValue(),
                follow.path("earliestSec").asText(), follow.path("latestEndSec").asText()));
        var fixed = facts.path("fixedOccupancies");
        assertEquals(1, fixed.size());
        assertEquals(List.of(FOLLOW_TASK, "904400313", "ACTUAL", "1200", "1800"), List.of(
                fixed.get(0).path("taskId").textValue(), fixed.get(0).path("offeringId").textValue(),
                fixed.get(0).path("lockKind").textValue(), fixed.get(0).path("startSec").asText(),
                fixed.get(0).path("endSec").asText()));

        // Remaining scheduling inputs: visit, observation, offerings, capacity, windows, travel (C2 max), rule edge.
        assertEquals(List.of(300, 7200), List.of(facts.at("/visits/0/releaseSec").intValue(),
                facts.at("/visits/0/deadlineSec").intValue()));
        assertEquals(ALIAS, facts.at("/visits/0/subjectRef").textValue());
        assertEquals(List.of(360, 360), List.of(facts.at("/observations/visits/0/observedAtSec").intValue(),
                facts.at("/observations/visits/0/availableAtSec").intValue()));
        assertEquals(4, facts.path("offerings").size());
        assertEquals(2, facts.path("capacityWindows").size());
        assertEquals(2, facts.path("travelEdges").size());
        for (var edge : facts.path("travelEdges")) {
            int expected = "904400201".equals(edge.path("fromLocationId").textValue()) ? 60 : 70;
            assertEquals(expected, edge.path("selectedSec").intValue(), "C2 SYNTHETIC_MAX");
        }
        assertEquals(1, facts.path("constraints").size());
        var rule = facts.at("/constraints/0");
        assertEquals(List.of(BASE_TASK, FOLLOW_TASK, "END", "START", "60"), List.of(rule.path("fromTaskId").textValue(),
                rule.path("toTaskId").textValue(), rule.path("fromAnchor").textValue(), rule.path("toAnchor").textValue(),
                rule.path("minLagSec").asText()));
        assertTrue(rule.path("maxLagSec").isNull());
        assertEquals(0, facts.path("locks").size(), "LOCK-SYN-501-R1 is an explicit empty set");
        assertEquals(0, request.at("/payload/candidates").size(), "no PENDING task remains in the P01 scope");

        // Eleven revision kinds, each bound to one source row; Oracle kinds equal the pinned Oracle version.
        var vector = facts.path("revisionVector");
        assertEquals(SyntheticSourceRegistry.KINDS.size(), vector.size());
        assertEquals(List.of("8", "3", "2"), List.of(vector.path("session").textValue(),
                vector.path("ruleset").textValue(), vector.path("calendar").textValue()));
        assertEquals(11, facts.path("sources").size());
        for (var row : facts.path("sources")) {
            assertEquals(vector.path(row.path("kind").textValue()), row.path("revision"));
            assertTrue(row.path("contentHash").textValue().matches("[0-9a-f]{64}"));
            assertTrue(row.path("validFromSec").intValue() <= 1320 && 1320 < row.path("validUntilSec").intValue());
            // The Python dynamic contract's identifier rule (dynamic_contract.py ID).
            for (String field : List.of("sourceRef", "revocationRef", "revision")) {
                assertTrue(row.path(field).textValue().matches("[A-Za-z0-9_.:-]{1,128}"), field + " " + row.path(field));
            }
        }
        assertEquals(1440, source(facts, "executions").path("validUntilSec").intValue(), "proof ends with the estimate");

        // The three hash bindings, recomputed independently.
        assertEquals(SchedulerContractHashes.hash(request.at("/payload/baseline/assignments")), snapshot.baselineResultHash());
        assertEquals(request.at("/payload/baseline/baselineResultHash").textValue(), snapshot.baselineResultHash());
        assertEquals(SchedulerContractHashes.inputHash(request), snapshot.inputHash());
        assertEquals(request.path("snapshotHash").textValue(), snapshot.snapshotHash());
        assertTrue(snapshot.snapshotHash().matches("[0-9a-f]{64}"));
        assertEquals(SchedulerContractHashes.hash(vector), snapshot.revisionHash());
        assertEquals(2, request.at("/payload/baseline/assignments").size());
        assertEquals(1, snapshot.baselineOutOfScope(), "703 (P02) is outside the P01 scope");

        assertTrue(snapshot.consistency().contains("NOT_SINGLE_SCN"));
        assertFalse(new String(snapshot.prepared(), java.nio.charset.StandardCharsets.UTF_8).contains(PATIENT));
        assertEquals(1, w.transactions, "Oracle facts come from one read-only transaction");
        System.out.println("SYN501_FULL_DRAFT|PASS|snapshotHash=" + snapshot.snapshotHash() + "|inputHash="
                + snapshot.inputHash() + "|baselineResultHash=" + snapshot.baselineResultHash());
    }

    @Test void liveEvidenceMatchesOnlyWhileEveryTokenIsUnchanged() {
        var w = new World(true);
        var assembler = w.assembler();
        var snapshot = assembler.assemble(principal, Mode.SYNTHETIC);
        var live = assembler.live(snapshot);
        assertEquals(snapshot.revisionHash(), live.get().revisionHash());
        assertEquals(1320, live.get().currentSec());

        var called = new boolean[1];
        var flow = new DynamicReplanFlow((input, budget) -> {
            called[0] = true;
            throw new AssertionError("must not reach the solver");
        });
        w.publish("travel", "2", w.travel("SYNTHETIC_MAX").put("specRef", "TRAVEL-SYN-501-R2"));
        var stale = flow.solve(snapshot.prepared(), live, Duration.ofSeconds(5));
        assertEquals("STALE_SNAPSHOT", stale.outcome());
        assertEquals("NOT_PUBLISHED", stale.publicationStatus());
        assertFalse(called[0]);
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void solverRunAndJavaIndependentVerificationOnTheAssembledSnapshot() {
        var w = new World(true);
        var assembler = w.assembler();
        var snapshot = assembler.assemble(principal, Mode.SYNTHETIC);
        var adapter = PythonSubprocessSolverAdapter.isolatedScript(
                Path.of(System.getProperty("scheduler.dynamic.python")), Path.of("../scheduler-offline"),
                Path.of("dynamic_replan.py"), null, new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
        try {
            // Diagnostic copy of the exact request bytes (SYNTHETIC only, no patient identifier) under target/.
            var dump = Path.of("target", "06d2-offline", "syn501-request.json");
            java.nio.file.Files.createDirectories(dump.getParent());
            java.nio.file.Files.write(dump, snapshot.prepared());
        } catch (java.io.IOException ignored) {
            // diagnostics only
        }
        var result = new DynamicReplanFlow(adapter).solve(snapshot.prepared(), assembler.live(snapshot), Duration.ofSeconds(12));
        System.out.println("SYN501_SOLVE|" + result.outcome() + "|" + result.solverStatus() + "|" + result.javaValidation()
                + "|" + result.publicationStatus() + "|" + result.terminationReason());
        // P01 has no PENDING task left, but 702's ACTUAL occupancy is a fixed slot, so dynamic_replan.py runs CP-SAT
        // (it answers NO_REMAINING_TASKS only when there are neither candidates nor fixed slots). The only feasible
        // plan keeps 702 where it is; DynamicReplanFlow accepts it only after the Java verifier re-checks it.
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(1, result.assignments().size());
        var kept = result.assignments().get(0);
        assertEquals(List.of(FOLLOW_TASK, "904400313", "ACTUAL"), List.of(kept.taskId(), kept.offeringId(), kept.lockKind()));
        assertEquals(List.of(1200, 1800), List.of(kept.startSec(), kept.endSec()));
    }

    // ------------------------------------------------------------------ refusals

    @Test void theApprovedFifteenMinuteObservationValidityRefusesThe0822Capture() {
        var w = new World(false);
        assertRefused("DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED", () -> w.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    @Test void aMissingSourceRefusesTheCompleteSnapshot() {
        for (String kind : SyntheticSourceRegistry.KINDS) {
            var w = new World(true, kind);
            assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING",
                    () -> w.assembler().assemble(principal, Mode.SYNTHETIC));
            assertEquals(0, w.transactions, kind + ": nothing is read from Oracle without all eleven tokens");
        }
    }

    @Test void formalModeIsRefused() {
        var w = new World(true);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE", () -> w.assembler().assemble(principal, Mode.FORMAL));
        assertEquals(0, w.transactions);
    }

    @Test void aSourceVersionChangeDuringTheOracleReadIsRefused() {
        var w = new World(true);
        w.onExecutionRead = () -> w.publish("travel", "2", w.travel("SYNTHETIC_MAX").put("specRef", "TRAVEL-SYN-501-R2"));
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> w.assembler().assemble(principal, Mode.SYNTHETIC));

        var demand = new World(true);
        demand.onExecutionRead = () -> demand.publish("demands", "2", demand.demands());
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> demand.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    @Test void aRevocationDuringTheReadIsRefused() {
        var w = new World(true);
        w.onExecutionRead = () -> w.registry.revoke("policy", "SYN-REVOKED-FOR-TEST");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> w.assembler().assemble(principal, Mode.SYNTHETIC));

        var exec = new World(true);
        exec.onExecutionRead = () -> exec.registry.revoke("executions", "SYN-REVOKED-FOR-TEST");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> exec.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    @Test void aVersionChangedAndRestoredDuringTheRead_ABA_isRefused() {
        var w = new World(true);
        w.onExecutionRead = () -> {
            var original = w.registry.content(w.registry.current("travel"));
            w.publish("travel", "2", w.travel("SYNTHETIC_MAX").put("specRef", "TRAVEL-SYN-501-R2"));
            w.publish("travel", "1", (ObjectNode) original);
        };
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> w.assembler().assemble(principal, Mode.SYNTHETIC));

        var exec = new World(true);
        exec.onExecutionRead = () -> {
            var original = (ObjectNode) exec.registry.content(exec.registry.current("executions"));
            exec.registry.revoke("executions", "SYN-REVOKED-FOR-TEST");
            exec.publish("executions", "1", original, at("08:00:00"), ESTIMATE_END);
        };
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> exec.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    @Test void expiredEstimateAndExpiredSourcesAreRefused() {
        var w = new World(true);
        w.clock.set(ESTIMATE_END);
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE", () -> w.assembler().assemble(principal, Mode.SYNTHETIC));

        // A longer execution proof cannot outlive EST-SYN-501-R1: the existing contract refuses it.
        var longer = new World(true);
        longer.publish("executions", "2", longer.executions(), at("08:00:00"), at("08:30:00"));
        assertRefused("DATA_INCOMPLETE", "EXECUTION_ESTIMATE_MISSING",
                () -> longer.assembler().assemble(principal, Mode.SYNTHETIC));

        // Last valid second still assembles.
        var last = new World(true);
        last.clock.set(ESTIMATE_END.minusSeconds(1));
        assertNotNull(last.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    @Test void anOracleVersionOtherThanThePinnedTokensIsRefused() {
        var w = new World(true);
        var session = w.session();
        ((ObjectNode) session.path("oracleVersion")).put("sessionRowVersion", "9");
        w.publish("session", "9", session);
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> w.assembler().assemble(principal, Mode.SYNTHETIC));

        var bound = new World(true);
        bound.publish("calendar", "3", bound.calendar().put("activeCalRev", "3"));
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> bound.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    @Test void withoutTheSyntheticPoliciesTheDraftStaysRefused() {
        var noTravel = new World(true);
        noTravel.publish("travel", "2", noTravel.travel("NONE"));
        assertRefused("POLICY_UNRESOLVED", "TRAVEL_SELECTION_UNRESOLVED",
                () -> noTravel.assembler().assemble(principal, Mode.SYNTHETIC));

        var noHistoryWindow = new World(true);
        noHistoryWindow.publish("policy", "2", noHistoryWindow.policy().put("endedTaskWindow", "REQUIRED"));
        assertRefused("DATA_INCOMPLETE", "TASK_EVIDENCE_MISSING",
                () -> noHistoryWindow.assembler().assemble(principal, Mode.SYNTHETIC));

        var locked = new World(true);
        var locks = locked.content("LOCK-SYN-501-R2");
        locks.putArray("locks").addObject().put("taskId", FOLLOW_TASK);
        locked.publish("locks", "2", locks);
        assertRefused("POLICY_UNRESOLVED", "LOCK_POLICY_UNRESOLVED", () -> locked.assembler().assemble(principal, Mode.SYNTHETIC));
    }

    // ------------------------------------------------------------------ the synthetic world

    /** 904400501 rows (P01 scope) behind the production SQL, plus the registry bundle. */
    final class World {
        final SyntheticClock clock = new SyntheticClock(CAPTURE);
        final SyntheticSourceRegistry registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, clock);
        final OracleSchedulingReadRepository repository;
        Runnable onExecutionRead = () -> {};
        boolean active;
        int transactions;

        World(boolean proposedObservationValidity, String... missing) {
            var jdbc = (NamedParameterJdbcOperations) Proxy.newProxyInstance(getClass().getClassLoader(),
                    new Class<?>[]{NamedParameterJdbcOperations.class}, (proxy, method, args) -> {
                        if (!"queryForList".equals(method.getName()) || args == null || args.length != 2
                                || !(args[0] instanceof String sql)) {
                            throw new UnsupportedOperationException(method.getName());
                        }
                        return query(sql);
                    });
            repository = new OracleSchedulingReadRepository(jdbc, new TransactionOperations() {
                @Override public <T> T execute(TransactionCallback<T> action) {
                    assertFalse(active);
                    transactions++;
                    active = true;
                    try {
                        return action.doInTransaction(null);
                    } finally {
                        active = false;
                    }
                }
            }, sessionId -> Optional.empty(), OracleSchedulingSchema.HEALTH_CHECK_TEST);

            var skip = Set.of(missing);
            if (!skip.contains("baseline")) publish("baseline", "1", baseline());
            if (!skip.contains("session")) publish("session", "8", session());
            if (!skip.contains("ruleset")) publish("ruleset", "3", content("HC_RULESET/904400101").put("rulesetRowVersion", "3"));
            if (!skip.contains("calendar")) publish("calendar", "2", calendar());
            if (!skip.contains("demands")) publish("demands", "1", demands());
            if (!skip.contains("executions")) publish("executions", "1", executions(), at("08:00:00"), ESTIMATE_END);
            if (!skip.contains("observations")) {
                publish("observations", "1", content("OBS-SYN-501-R1").put("validitySec", 900));
                if (proposedObservationValidity) {
                    publish("observations", "2", content("OBS-SYN-501-R2-PROPOSED").put("validitySec", 1800)
                            .put("status", "PROPOSED_PENDING_APPROVAL"));
                }
            }
            if (!skip.contains("locks")) {
                var locks = content("LOCK-SYN-501-R1");
                locks.putArray("locks");
                publish("locks", "1", locks);
            }
            if (!skip.contains("travel")) publish("travel", "1", travel("SYNTHETIC_MAX"));
            if (!skip.contains("policy")) publish("policy", "1", policy());
            if (!skip.contains("scope")) {
                var scope = content("SCOPE-SYN-501-R1").put("principal", PRINCIPAL);
                scope.putObject("subjects").put(PATIENT, ALIAS);
                publish("scope", "1", scope);
            }
            transactions = 0;
        }

        SyntheticSnapshotAssembler assembler() {
            return new SyntheticSnapshotAssembler(registry, repository,
                    caller -> caller == principal ? Optional.of(new VisitReadScope(PRINCIPAL, Map.of(SESSION, Set.of(PATIENT))))
                            : Optional.empty(),
                    new SyntheticSnapshotAssembler.Config(SESSION, SCOPE, AUTHORITIES));
        }

        SyntheticSourceRegistry.Token publish(String kind, String revision, ObjectNode content) {
            return publish(kind, revision, content, at("08:00:00"), at("10:00:00"));
        }

        SyntheticSourceRegistry.Token publish(String kind, String revision, ObjectNode content, Instant from, Instant until) {
            var authority = AUTHORITIES.get(kind);
            return registry.publish(kind, authority == null ? "SYN-DISPATCH" : authority.id(), "SYN-" + kind + "-501",
                    SCOPE.scopeRef(), revision, content, from, until);
        }

        ObjectNode content(String spec) {
            return JSON.createObjectNode().put("approval", SyntheticSourceRegistry.APPROVAL).put("specRef", spec);
        }

        ObjectNode baseline() {
            var root = content("BASELINE-SYN-501-R1").put("runId", "SYN-501-BASE-1");
            var rows = root.putArray("assignments");
            rows.addObject().put("taskId", BASE_TASK).put("offeringId", "904400311").put("startSec", 660).put("endSec", 960);
            rows.addObject().put("taskId", FOLLOW_TASK).put("offeringId", "904400313").put("startSec", 1200).put("endSec", 1800);
            rows.addObject().put("taskId", "904400703").put("offeringId", "904400311").put("startSec", 1080).put("endSec", 1380);
            return root;
        }

        ObjectNode session() {
            var root = content("HC_SESSION/904400501");
            root.putObject("oracleVersion").put("rulesetId", RULESET).put("sessionRowVersion", "8").put("stateRev", "10")
                    .put("calendarRev", "2").put("calendarRowVersion", "2").put("rulesetRowVersion", "3");
            return root;
        }

        ObjectNode calendar() { return content("HC_CAL_REV/904400501/2").put("activeCalRev", "2"); }

        ObjectNode demands() {
            var root = content("DEMAND-SYN-501-R1").put("d01", "D01-SYN-R1").put("manifestId", "SUPP-SYN-501")
                    .put("catalogHash", "c".repeat(64)).put("entryHash", "d".repeat(64));
            var p01 = root.putObject("patients").putObject(PATIENT).put("subjectRef", ALIAS).put("entryNo", 1);
            var requirements = p01.putArray("requirements");
            requirements.addObject().put("examCode", "SYN-BASE").put("occurrenceNo", "1").put("variantCode", "GENERAL")
                    .put("required", true).putNull("earliestStartAt").putNull("latestEndAt").put("taskId", BASE_TASK)
                    .put("decision", "SELECTED").put("evidenceRef", "SYN-SELECTION-701");
            requirements.addObject().put("examCode", "SYN-FOLLOW").put("occurrenceNo", "1").put("variantCode", "GENERAL")
                    .put("required", true).put("earliestStartAt", text("08:17:00")).put("latestEndAt", text("09:45:00"))
                    .put("taskId", FOLLOW_TASK).put("decision", "SELECTED").put("evidenceRef", "SYN-SELECTION-702");
            return root;
        }

        ObjectNode executions() {
            var root = content("EXEC-SYN-501-R1").put("estimateRef", "EST-SYN-501-R1").put("taskCount", 2);
            root.putArray("estimates").addObject().put("attemptId", LIVE).put("offeringId", "904400313")
                    .put("observedAt", text("08:22:00")).put("expectedEndAt", text("08:30:00"))
                    .put("validUntil", "2035-01-15T08:24:00+08:00").put("sourceRef", "SYN-SITE-ESTIMATE:EST-SYN-501-R1")
                    .put("methodRef", "SYNTHETIC_FIXED");
            root.putObject("terminations");
            // The synthetic execution authority commits to exactly the 5D-2 rows it approved (06D-5B digest).
            var read = repository.readExecution(SESSION, VERSION, Map.of(PATIENT, ALIAS));
            assertTrue(read.base().facts().isPresent(), () -> read.base().issues().toString());
            return root.put("factsDigest", SyntheticSnapshotAssembler.executionDigest(read, root));
        }

        ObjectNode travel(String selection) {
            return content("TRAVEL-SYN-501-R1").put("selection", selection).put("hint", "EXCLUDED");
        }

        ObjectNode policy() {
            var root = content("POLICY-SYN-501-R1").put("d01", "D01-SYN-R1").put("supplementRef", "SUPP-SYN-501-R1")
                    .put("contractVersion", "hc-scheduler-dynamic/0.1").put("hashProfile", "JCS-SHA256")
                    .put("strategy", "MIN_MAKESPAN").put("acceptFeasible", true)
                    .put("departure", "LATEST_VALID_OBSERVATION").put("ruleExpansion", "HARD_PRECEDENCE_PER_VISIT_OCCURRENCE")
                    .put("endedTaskWindow", "SYNTHETIC_VERIFIED_HISTORY").put("queued", "POLICY_UNRESOLVED")
                    .put("fasting", "NOT_USED");
            var run = root.putObject("run").put("runId", "SYN-501-RUN-1");
            run.putArray("capabilities").add("DYNAMIC_REPLAN");
            run.putObject("solverLimits").put("wallTimeSec", 5).put("numWorkers", 1).put("randomSeed", 7);
            root.putObject("visitDueSec").put(VISIT, 7200).put("904400602", 7200);
            return root;
        }

        List<Map<String, Object>> query(String sql) {
            assertTrue(active, "Every Oracle read must happen inside the single read-only transaction");
            assertFalse(sql.contains("HEALTH_CHECK."), "Production schema must never be queried");
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_SESSION ")) {
                return List.of(row("SESSION_ID", n(SESSION), "RULESET_ID", n(RULESET), "SESSION_ROW_VERSION", n("8"),
                        "STATE_REV", n("10"), "ACTIVE_CAL_REV", n("2"), "CALENDAR_ROW_VERSION", n("2"),
                        "RULESET_ROW_VERSION", n("3"), "RULESET_STATUS", "APPROVED", "CALENDAR_STATUS", "PUBLISHED",
                        "STARTS_AT", text("08:00:00"), "ENDS_AT", text("10:00:00"), "TIMEZONE_REGION", "Asia/Taipei",
                        "VERSION_CODE", "SYNTH-02F4C-R1"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT ")) {
                return List.of(scoped("VISIT_ID", n(VISIT), "PATIENT_ID", PATIENT, "OCCURRENCE_NO", n("1"),
                        "FLOW_MODE", "ADVANCED", "STATUS", "CHECKED_IN", "ARRIVAL_SEQ", n("1"),
                        "CHECKED_IN_AT", text("08:05:00"), "RELEASE_AT", text("08:05:00"), "DUE_AT", text("10:00:00"),
                        "MOBILITY_PROFILE", "SYN-WALK", "ROW_VERSION", n("2")));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM ")) {
                return List.of(
                        scoped("TASK_ID", n(BASE_TASK), "VISIT_ID", n(VISIT), "EXAM_DEF_ID", n("904400301"),
                                "OCCURRENCE_NO", n("1"), "VARIANT_CODE", "GENERAL", "REQUIRED", "Y", "STATUS", "COMPLETED",
                                "EARLIEST_START_AT", null, "LATEST_END_AT", null, "COMPLETED_AT", text("08:16:00"),
                                "SOURCE_KIND", "LIVE", "ROW_VERSION", n("3")),
                        scoped("TASK_ID", n(FOLLOW_TASK), "VISIT_ID", n(VISIT), "EXAM_DEF_ID", n("904400302"),
                                "OCCURRENCE_NO", n("1"), "VARIANT_CODE", "GENERAL", "REQUIRED", "Y", "STATUS", "IN_PROGRESS",
                                "EARLIEST_START_AT", text("08:17:00"), "LATEST_END_AT", text("09:45:00"), "COMPLETED_AT", null,
                                "SOURCE_KIND", "LIVE", "ROW_VERSION", n("1")));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EVENT ")) {
                return List.of(
                        row("VISIT_EVENT_ID", n("904400901"), "VISIT_ID", n(VISIT), "RULESET_ID", n(RULESET),
                                "EVENT_TYPE", "ARRIVED", "OCCURRED_AT", text("08:05:00"), "LOCATION_ID", null),
                        row("VISIT_EVENT_ID", n("904400902"), "VISIT_ID", n(VISIT), "RULESET_ID", n(RULESET),
                                "EVENT_TYPE", "LOCATION_OBSERVED", "OCCURRED_AT", text("08:06:00"), "LOCATION_ID", n("904400201")));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_CHECKPOINT ")) {
                return List.of(row("CHECKPOINT_ID", n("904400211"), "RULESET_ID", n(RULESET), "CHECKPOINT_CODE", "SYN-CP1",
                                "LOCATION_ID", n("904400201")),
                        row("CHECKPOINT_ID", n("904400212"), "RULESET_ID", n(RULESET), "CHECKPOINT_CODE", "SYN-CP2",
                                "LOCATION_ID", n("904400202")));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_LOCATION ")) {
                return List.of(row("LOCATION_ID", n("904400201"), "RULESET_ID", n(RULESET), "LOCATION_CODE", "SYN-L1"),
                        row("LOCATION_ID", n("904400202"), "RULESET_ID", n(RULESET), "LOCATION_CODE", "SYN-L2"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_EXAM_DEF ")) {
                return List.of(exam("904400301", "SYN-BASE"), exam("904400302", "SYN-FOLLOW"), exam("904400303", "SYN-AUX"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_OFFERING ")) {
                return List.of(offering("904400311", "904400301", "904400211", "300"),
                        offering("904400312", "904400301", "904400212", "420"),
                        offering("904400313", "904400302", "904400212", "600"),
                        offering("904400314", "904400303", "904400211", "240"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_CP_WINDOW ")) {
                return List.of(capacity("904400802", "904400211", "2"), capacity("904400803", "904400212", "1"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_OFFER_WINDOW ")) {
                return List.of(window("904400821", "904400311", "ALLOW", "08:00:00", "10:00:00"),
                        window("904400822", "904400312", "ALLOW", "08:00:00", "10:00:00"),
                        window("904400823", "904400312", "BLOCK", "08:30:00", "09:00:00"),
                        window("904400824", "904400313", "ALLOW", "08:15:00", "09:45:00"),
                        window("904400825", "904400314", "ALLOW", "08:00:00", "10:00:00"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_TRAVEL_TIME ")) {
                return List.of(edge("904400420", "904400201", "904400202", "30", "60"),
                        edge("904400421", "904400202", "904400201", "40", "70"));
            }
            if (sql.contains("FROM HEALTH_CHECK_TEST.HC_EXAM_RULE ")) {
                return List.of(row("RULE_ID", n("904400401"), "RULESET_ID", n(RULESET), "RULE_CODE", "SYN-BASE-BEFORE-FOLLOW",
                        "RULE_TYPE", "PRECEDENCE", "FROM_EXAM_ID", n("904400301"), "TO_EXAM_ID", n("904400302"),
                        "APPLIES_VARIANT", "ANY", "FROM_ANCHOR", "END", "TO_ANCHOR", "START", "MIN_LAG_SEC", n("60"),
                        "MAX_LAG_SEC", null, "LOCAL_TIME", null, "STRENGTH", "HARD", "PENALTY", null));
            }
            if (sql.contains("HC_SCHED_EXEC_EVENT_RO")) {
                return List.of(execEvent("904450201", DONE, BASE_TASK, "TASK_COMPLETED", "08:16:00"),
                        execEvent("904450202", DONE, BASE_TASK, "STARTED", "08:11:00"),
                        execEvent("904450203", LIVE, FOLLOW_TASK, "STARTED", "08:20:00"));
            }
            if (sql.contains("HC_SCHED_EXEC_RO")) {
                onExecutionRead.run();
                return List.of(
                        scoped("EXECUTION_ID", n(DONE), "TASK_ID", n(BASE_TASK), "VISIT_ID", n(VISIT),
                                "EXAM_DEF_ID", n("904400301"), "OFFERING_ID", n("904400311"), "ATTEMPT_NO", n("1"),
                                "STATUS", "COMPLETED", "QUEUED_AT", null, "STARTED_AT", text("08:11:00"),
                                "ENDED_AT", text("08:16:00"), "SOURCE_KIND", "LIVE", "ROW_VERSION", n("2")),
                        scoped("EXECUTION_ID", n(LIVE), "TASK_ID", n(FOLLOW_TASK), "VISIT_ID", n(VISIT),
                                "EXAM_DEF_ID", n("904400302"), "OFFERING_ID", n("904400313"), "ATTEMPT_NO", n("1"),
                                "STATUS", "IN_PROGRESS", "QUEUED_AT", null, "STARTED_AT", text("08:20:00"),
                                "ENDED_AT", null, "SOURCE_KIND", "LIVE", "ROW_VERSION", n("1")));
            }
            return List.of();
        }

        private Map<String, Object> exam(String id, String code) {
            return row("EXAM_DEF_ID", n(id), "RULESET_ID", n(RULESET), "EXAM_CODE", code, "FLOW_ROLE", "EXAM",
                    "FASTING_MODE", "UNKNOWN", "MIN_FAST_SEC", null);
        }

        private Map<String, Object> offering(String id, String exam, String checkpoint, String seconds) {
            return row("OFFERING_ID", n(id), "RULESET_ID", n(RULESET), "EXAM_DEF_ID", n(exam), "CHECKPOINT_ID", n(checkpoint),
                    "DURATION_SEC", n(seconds), "RESOURCE_DEMAND", n("1"));
        }

        private Map<String, Object> capacity(String id, String checkpoint, String units) {
            return scoped("CP_WINDOW_ID", n(id), "CAL_REV", n("2"), "CHECKPOINT_ID", n(checkpoint),
                    "OPENS_AT", text("08:00:00"), "CLOSES_AT", text("10:00:00"), "CAPACITY", n(units));
        }

        private Map<String, Object> window(String id, String offering, String kind, String opens, String closes) {
            return scoped("OFFER_WINDOW_ID", n(id), "CAL_REV", n("2"), "OFFERING_ID", n(offering), "WINDOW_KIND", kind,
                    "OPENS_AT", text(opens), "CLOSES_AT", text(closes));
        }

        private Map<String, Object> edge(String id, String from, String to, String min, String max) {
            return row("TRAVEL_ID", n(id), "RULESET_ID", n(RULESET), "RECORD_KIND", "EDGE", "FROM_LOCATION_ID", n(from),
                    "TO_LOCATION_ID", n(to), "MOBILITY_PROFILE", "SYN-WALK", "MIN_SEC", n(min), "MAX_SEC", n(max));
        }

        private Map<String, Object> execEvent(String id, String attempt, String task, String kind, String time) {
            return scoped("EVENT_ID", n(id), "EXECUTION_ID", n(attempt), "BOUND_EXECUTION_ID", n(attempt),
                    "TASK_ID", n(task), "VISIT_ID", n(VISIT), "EVENT_TYPE", kind, "OCCURRED_AT", text(time),
                    "RECORDED_AT", text(time), "SOURCE_KIND", "V2", "PAYLOAD_HASH", "A".repeat(64));
        }
    }

    // ------------------------------------------------------------------ helpers

    private static JsonNode task(JsonNode facts, String id) {
        for (var row : facts.path("tasks")) if (id.equals(row.path("taskId").textValue())) return row;
        return fail("no task " + id);
    }

    private static JsonNode observation(JsonNode facts, String id) {
        for (var row : facts.at("/observations/tasks")) if (id.equals(row.path("taskId").textValue())) return row;
        return fail("no observation " + id);
    }

    private static JsonNode source(JsonNode facts, String kind) {
        for (var row : facts.path("sources")) if (kind.equals(row.path("kind").textValue())) return row;
        return fail("no source " + kind);
    }

    private static void assertRefused(String status, String code, org.junit.jupiter.api.function.Executable call) {
        var failure = assertThrows(SchedulerContractException.class, call);
        assertEquals(status, failure.status(), () -> "code=" + failure.code() + " path=" + failure.path());
        assertEquals(code, failure.code(), () -> "status=" + failure.status() + " path=" + failure.path());
    }

    private static Map<String, Object> scoped(Object... values) {
        var row = row(values);
        row.put("SESSION_ID", n(SESSION));
        row.put("RULESET_ID", n(RULESET));
        return row;
    }

    private static Map<String, Object> row(Object... values) {
        var row = new LinkedHashMap<String, Object>();
        for (int i = 0; i < values.length; i += 2) row.put((String) values[i], values[i + 1]);
        return row;
    }

    private static BigDecimal n(String value) { return new BigDecimal(value); }

    static Instant at(String hhmmss) { return OffsetDateTime.parse("2035-01-15T" + hhmmss + "+08:00").toInstant(); }

    static String text(String hhmmss) { return "2035-01-15T" + hhmmss + ".000000+08:00"; }
}

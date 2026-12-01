package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.visit.VisitReadScope;
import com.healthcheckassistant.v2.visit.VisitScopeResolver;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionOperations;

import java.lang.reflect.Proxy;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

/**
 * 06D-2: the SYNTHETIC_TEST_ONLY registry bundle of {@code v2_1_synthetic_source_spec_for_review.md} for session
 * 904400501, plus (offline only) an in-memory copy of the 02F4C + 5D-2 R2 rows behind the production repository SQL.
 * The same bundle is used against the real Oracle Reader by {@link SyntheticSnapshot501OracleIT}.
 *
 * <p>Profiles: {@link Profile#P01_R1} = patient P01 only (first-round versions); {@link Profile#FULL_R2} = P01 and P02
 * with the policies approved 2026-12-01 15:14 (observation validity 1800 s as OBS-SYN-501-R2, completed-task history
 * range, SKIPPED termination evidence TERM-SYN-501-R1 for task 704, re-plan precondition) and, approved 2026-12-01
 * 15:40, TRAVEL-SYN-501-R2 (L1-L1 and L2-L2 travel 0 s; the Oracle travel rows are unchanged).</p>
 *
 * <p>Contents whose specRef contains {@code TEST-} (for example {@code LOCK-SYN-501-TEST-CAPACITY}) are refusal-test
 * fixtures: they exist only to prove that the existing contract refuses them and are never approved values.</p>
 */
final class Synthetic501World {
    static final ObjectMapper JSON = new ObjectMapper();
    static final String SESSION = "904400501";
    static final String RULESET = "904400101";
    static final String P01 = "SYN02F4C-P01";
    static final String P02 = "SYN02F4C-P02";
    static final String ALIAS1 = "synthetic-subject-1";
    static final String ALIAS2 = "synthetic-subject-2";
    static final String VISIT1 = "904400601";
    static final String VISIT2 = "904400602";
    static final String BASE_TASK = "904400701";
    static final String FOLLOW_TASK = "904400702";
    static final String P02_BASE = "904400703";
    static final String P02_AUX = "904400704";
    static final String DONE = "904450101";
    static final String LIVE = "904450102";
    static final String PRINCIPAL = "SYN-READER-501";
    static final Scope SCOPE = new Scope(SESSION, RULESET, "SYN-SCOPE-501");
    static final OracleSchedulingReadRepository.Version VERSION =
            new OracleSchedulingReadRepository.Version(RULESET, "8", "10", "2", "2", "3");
    /** One synthetic authority per revision kind (the complete validator checks every proof's authority). */
    static final Map<String, Authority> AUTHORITIES = Map.ofEntries(
            Map.entry("baseline", new Authority("SYN-BASELINE-AUTHORITY", "SYN-DISPATCH")),
            Map.entry("session", new Authority("SYN-ORACLE-SESSION-MIRROR", "SYN-READER")),
            Map.entry("ruleset", new Authority("SYN-ORACLE-RULESET-MIRROR", "SYN-READER")),
            Map.entry("calendar", new Authority("SYN-ORACLE-CALENDAR-MIRROR", "SYN-READER")),
            Map.entry("demands", new Authority("SYN-DEMAND-AUTHORITY", "SYN-APPROVER")),
            Map.entry("executions", new Authority("SYN-EXECUTION-AUTHORITY", "SYN-OPERATIONS")),
            Map.entry("observations", new Authority("SYN-OBSERVATION-AUTHORITY", "SYN-SITE")),
            Map.entry("locks", new Authority("SYN-LOCK-AUTHORITY", "SYN-DISPATCH")),
            Map.entry("travel", new Authority("SYN-TRAVEL-AUTHORITY", "SYN-APPROVER")),
            Map.entry("policy", new Authority("SYN-POLICY-AUTHORITY", "SYN-APPROVER")),
            Map.entry("scope", new Authority("SYN-SCOPE-AUTHORITY", "SYN-ISSUER")));
    static final Instant CAPTURE = at("08:22:00");
    static final Instant ESTIMATE_END = at("08:24:00");

    enum Profile { P01_R1, FULL_R2 }

    final Profile profile;
    final SyntheticClock clock = new SyntheticClock(CAPTURE);
    final SyntheticSourceRegistry registry = new SyntheticSourceRegistry(Mode.SYNTHETIC, clock);
    final UsernamePasswordAuthenticationToken principal = UsernamePasswordAuthenticationToken.authenticated(
            PRINCIPAL, null, List.of(new SimpleGrantedAuthority("ROLE_V2_READ")));
    final OracleSchedulingReadRepository repository;
    Runnable onExecutionRead = () -> {};
    boolean p02Arrived = true;
    boolean active;
    int transactions;

    /** Offline: the in-memory 904400501 rows. */
    static Synthetic501World offline(Profile profile, boolean observation1800, boolean sameLocation,
                                     String... missing) {
        return new Synthetic501World(profile, Synthetic501World::offlineRepository, observation1800,
                sameLocation, missing);
    }

    Synthetic501World(Profile profile, Function<Synthetic501World, OracleSchedulingReadRepository> repositories,
                      boolean observation1800, boolean sameLocation, String... missing) {
        this.profile = profile;
        this.repository = repositories.apply(this);
        var skip = Set.of(missing);
        boolean full = profile == Profile.FULL_R2;
        if (!skip.contains("baseline")) publish("baseline", "1", baseline());
        if (!skip.contains("session")) publish("session", "8", session());
        if (!skip.contains("ruleset")) publish("ruleset", "3", content("HC_RULESET/904400101").put("rulesetRowVersion", "3"));
        if (!skip.contains("calendar")) publish("calendar", "2", calendar());
        if (!skip.contains("scope")) publish("scope", full ? "2" : "1", scope());
        if (!skip.contains("demands")) publish("demands", full ? "2" : "1", demands());
        if (!skip.contains("executions")) publish("executions", full ? "2" : "1", executions(), at("08:00:00"), ESTIMATE_END);
        if (!skip.contains("observations")) {
            publish("observations", "1", content("OBS-SYN-501-R1").put("validitySec", 900));
            if (observation1800) publish("observations", "2", content("OBS-SYN-501-R2").put("validitySec", 1800));
        }
        if (!skip.contains("locks")) {
            var locks = content("LOCK-SYN-501-R1");
            locks.putArray("locks");
            publish("locks", "1", locks);
        }
        if (!skip.contains("travel")) {
            publish("travel", "1", travel("SYNTHETIC_MAX"));
            if (sameLocation) publish("travel", "2", sameLocationTravel());
        }
        if (!skip.contains("policy")) publish("policy", full ? "2" : "1", policy());
        transactions = 0;
    }

    Map<String, String> aliases() {
        var aliases = new LinkedHashMap<String, String>();
        aliases.put(P01, ALIAS1);
        if (profile == Profile.FULL_R2) aliases.put(P02, ALIAS2);
        return aliases;
    }

    SyntheticSnapshotAssembler assembler() { return assembler(false); }

    SyntheticSnapshotAssembler assembler(boolean allowProposed) {
        return assembler(resolver(aliases().keySet()), SESSION, allowProposed);
    }

    /** Server-side identity boundary: this principal may read exactly {@code patients} of session 904400501. */
    VisitScopeResolver resolver(Set<String> patients) {
        return caller -> caller == principal
                ? Optional.of(new VisitReadScope(PRINCIPAL, Map.of(SESSION, Set.copyOf(patients)))) : Optional.empty();
    }

    SyntheticSnapshotAssembler assembler(VisitScopeResolver resolver, String sessionId, boolean allowProposed) {
        return new SyntheticSnapshotAssembler(registry, repository, resolver,
                new SyntheticSnapshotAssembler.Config(sessionId, SCOPE, AUTHORITIES, allowProposed));
    }

    SyntheticSourceRegistry.Token publish(String kind, String revision, ObjectNode content) {
        return publish(kind, revision, content, at("08:00:00"), at("10:00:00"));
    }

    SyntheticSourceRegistry.Token publish(String kind, String revision, ObjectNode content, Instant from, Instant until) {
        return registry.publish(kind, AUTHORITIES.get(kind).id(), "SYN-" + kind + "-501", SCOPE.scopeRef(), revision,
                declared(kind, content), from, until);
    }

    /**
     * The authority's own declarations, part of the content and therefore of its digest: {@code dependsOn} (the
     * contract's required edge, at the revision this bundle publishes for the target) and {@code coverage} (how many
     * members of the snapshot this source accounts for in this profile). A content that already carries either is left
     * as the test wrote it, so wrong declarations stay wrong.
     */
    ObjectNode declared(String kind, ObjectNode content) {
        boolean full = profile == Profile.FULL_R2;
        String scopeRev = full ? "2" : "1";
        if (!content.has("dependsOn")) {
            var deps = content.putObject("dependsOn");
            switch (kind) {
                case "baseline", "ruleset", "calendar" -> deps.put("session", "8");
                case "session", "observations" -> deps.put("scope", scopeRev);
                case "demands", "travel", "policy" -> deps.put("ruleset", "3");
                case "executions" -> deps.put("demands", scopeRev);
                case "locks" -> deps.put("baseline", "1");
                default -> { }
            }
        }
        if (!content.has("coverage")) {
            int visits = full ? 2 : 1;
            int members = switch (kind) {
                case "baseline" -> 3;
                case "session", "scope", "observations", "policy" -> visits;
                case "ruleset" -> 4;
                case "calendar" -> 7;
                case "demands", "executions" -> full ? 4 : 2;
                case "locks" -> content.path("locks").size();
                case "travel" -> "ZERO".equals(content.path("sameLocation").textValue()) ? 4 : 2;
                default -> -1;
            };
            content.putObject("coverage").put("complete", true).put("members", members);
        }
        return content;
    }

    // ------------------------------------------------------------------ bundle contents (SYNTHETIC_TEST_ONLY)

    ObjectNode content(String spec) {
        return JSON.createObjectNode().put("approval", SyntheticSourceRegistry.APPROVAL).put("specRef", spec);
    }

    ObjectNode baseline() {
        var root = content("BASELINE-SYN-501-R1").put("runId", "SYN-501-BASE-1");
        var rows = root.putArray("assignments");
        rows.addObject().put("taskId", BASE_TASK).put("offeringId", "904400311").put("startSec", 660).put("endSec", 960);
        rows.addObject().put("taskId", FOLLOW_TASK).put("offeringId", "904400313").put("startSec", 1200).put("endSec", 1800);
        rows.addObject().put("taskId", P02_BASE).put("offeringId", "904400311").put("startSec", 1080).put("endSec", 1380);
        return root;
    }

    ObjectNode session() {
        var root = content("HC_SESSION/904400501");
        root.putObject("oracleVersion").put("rulesetId", RULESET).put("sessionRowVersion", "8").put("stateRev", "10")
                .put("calendarRev", "2").put("calendarRowVersion", "2").put("rulesetRowVersion", "3");
        return root;
    }

    ObjectNode calendar() { return content("HC_CAL_REV/904400501/2").put("activeCalRev", "2"); }

    ObjectNode scope() {
        var root = content(profile == Profile.FULL_R2 ? "SCOPE-SYN-501-R2" : "SCOPE-SYN-501-R1").put("principal", PRINCIPAL);
        var subjects = root.putObject("subjects");
        aliases().forEach(subjects::put);
        return root;
    }

    ObjectNode demands() {
        boolean full = profile == Profile.FULL_R2;
        var root = content(full ? "DEMAND-SYN-501-R2" : "DEMAND-SYN-501-R1").put("d01", "D01-SYN-R1")
                .put("manifestId", "SUPP-SYN-501").put("catalogHash", "c".repeat(64)).put("entryHash", "d".repeat(64));
        var patients = root.putObject("patients");
        var p01 = patients.putObject(P01).put("subjectRef", ALIAS1).put("entryNo", 1).putArray("requirements");
        p01.addObject().put("examCode", "SYN-BASE").put("occurrenceNo", "1").put("variantCode", "GENERAL")
                .put("required", true).putNull("earliestStartAt").putNull("latestEndAt").put("taskId", BASE_TASK)
                .put("decision", "SELECTED").put("evidenceRef", "SYN-SELECTION-701");
        p01.addObject().put("examCode", "SYN-FOLLOW").put("occurrenceNo", "1").put("variantCode", "GENERAL")
                .put("required", true).put("earliestStartAt", text("08:17:00")).put("latestEndAt", text("09:45:00"))
                .put("taskId", FOLLOW_TASK).put("decision", "SELECTED").put("evidenceRef", "SYN-SELECTION-702");
        if (full) {
            var p02 = patients.putObject(P02).put("subjectRef", ALIAS2).put("entryNo", 2).putArray("requirements");
            p02.addObject().put("examCode", "SYN-BASE").put("occurrenceNo", "1").put("variantCode", "GENERAL")
                    .put("required", true).put("earliestStartAt", text("08:17:00")).put("latestEndAt", text("09:45:00"))
                    .put("taskId", P02_BASE).put("decision", "SELECTED").put("evidenceRef", "SYN-SELECTION-703");
            p02.addObject().put("examCode", "SYN-AUX").put("occurrenceNo", "1").put("variantCode", "GENERAL")
                    .put("required", false).putNull("earliestStartAt").putNull("latestEndAt").put("taskId", P02_AUX)
                    .put("decision", "NOT_SELECTED").put("evidenceRef", "SYN-SELECTION-704");
        }
        return root;
    }

    /** EXEC-SYN-501-R1 (P01) or -R2 (P01+P02, with TERM-SYN-501-R1 for 704); digest pinned from the current read. */
    ObjectNode executions() { return executions(terminations()); }

    ObjectNode executions(ObjectNode terminations) {
        boolean full = profile == Profile.FULL_R2;
        var root = content(full ? "EXEC-SYN-501-R2" : "EXEC-SYN-501-R1").put("estimateRef", "EST-SYN-501-R1")
                .put("taskCount", full ? 4 : 2);
        root.putArray("estimates").addObject().put("attemptId", LIVE).put("offeringId", "904400313")
                .put("observedAt", text("08:22:00")).put("expectedEndAt", text("08:30:00"))
                .put("validUntil", "2035-01-15T08:24:00+08:00").put("sourceRef", "SYN-SITE-ESTIMATE:EST-SYN-501-R1")
                .put("methodRef", "SYNTHETIC_FIXED");
        root.set("terminations", terminations);
        if (full) root.put("terminationRef", "TERM-SYN-501-R1");
        var read = repository.readExecution(SESSION, VERSION, aliases());
        assertTrue(read.base().facts().isPresent(), () -> read.base().issues().toString());
        return root.put("factsDigest", SyntheticSnapshotAssembler.executionDigest(read, root));
    }

    /** TERM-SYN-501-R1: 704 (optional AUX, NOT_SELECTED) skipped at P02's check-in, 08:08. Never COMPLETED. */
    ObjectNode terminations() {
        var root = JSON.createObjectNode();
        if (profile == Profile.FULL_R2) {
            root.putObject(P02_AUX).put("state", "SKIPPED").put("occurredAt", text("08:08:00"))
                    .put("reason", "SYN-AUX-NOT-SELECTED").put("sourceRef", "SYN-SITE-TERMINATION:TERM-SYN-501-R1");
        }
        return root;
    }

    /** TRAVEL-SYN-501-R2, approved 2026-12-01 15:40: C2 maximum plus 0-second same-location travel. */
    ObjectNode sameLocationTravel() {
        return travel("SYNTHETIC_MAX").put("specRef", "TRAVEL-SYN-501-R2").put("sameLocation", "ZERO");
    }

    /** A SYNTHETIC_MANUAL_LOCK set (refusal-test fixture when its specRef contains TEST-). */
    ObjectNode manualLock(String spec, String task, String offering, int start, int end) {
        var root = content(spec).put("lockPolicy", "SYNTHETIC_MANUAL_LOCK");
        root.putArray("locks").addObject().put("taskId", task).put("offeringId", offering).put("startSec", start)
                .put("endSec", end);
        return root;
    }

    ObjectNode travel(String selection) {
        return content("TRAVEL-SYN-501-R1").put("selection", selection).put("hint", "EXCLUDED");
    }

    ObjectNode policy() {
        boolean full = profile == Profile.FULL_R2;
        var root = content(full ? "POLICY-SYN-501-R2" : "POLICY-SYN-501-R1").put("d01", "D01-SYN-R1")
                .put("supplementRef", "SUPP-SYN-501-R1").put("contractVersion", "hc-scheduler-dynamic/0.1")
                .put("hashProfile", "JCS-SHA256").put("strategy", "MIN_MAKESPAN").put("acceptFeasible", true)
                .put("departure", "LATEST_VALID_OBSERVATION").put("ruleExpansion", "HARD_PRECEDENCE_PER_VISIT_OCCURRENCE")
                .put("endedTaskWindow", "SYNTHETIC_VERIFIED_HISTORY").put("queued", "POLICY_UNRESOLVED")
                .put("fasting", "NOT_USED");
        if (full) {
            root.put("terminatedTaskWindow", "SYNTHETIC_VERIFIED_TERMINATION")
                    .put("replanPrecondition", "CHECKED_IN_ARRIVED_VALID_OBSERVATION");
        }
        var run = root.putObject("run").put("runId", "SYN-501-RUN-1");
        run.putArray("capabilities").add("DYNAMIC_REPLAN");
        run.putObject("solverLimits").put("wallTimeSec", 5).put("numWorkers", 1).put("randomSeed", 7);
        root.putObject("visitDueSec").put(VISIT1, 7200).put(VISIT2, 7200);
        return root;
    }

    // ------------------------------------------------------------------ offline 904400501 rows (02F4C + 5D-2 R2)

    private static OracleSchedulingReadRepository offlineRepository(Synthetic501World world) {
        var jdbc = (NamedParameterJdbcOperations) Proxy.newProxyInstance(Synthetic501World.class.getClassLoader(),
                new Class<?>[]{NamedParameterJdbcOperations.class}, (proxy, method, args) -> {
                    if (!"queryForList".equals(method.getName()) || args == null || args.length != 2
                            || !(args[0] instanceof String sql) || !(args[1] instanceof Map<?, ?> parameters)) {
                        throw new UnsupportedOperationException(method.getName());
                    }
                    return world.query(sql, parameters);
                });
        return new OracleSchedulingReadRepository(jdbc, new TransactionOperations() {
            @Override public <T> T execute(TransactionCallback<T> action) {
                assertFalse(world.active);
                world.transactions++;
                world.active = true;
                try {
                    return action.doInTransaction(null);
                } finally {
                    world.active = false;
                }
            }
        }, sessionId -> Optional.empty(), OracleSchedulingSchema.HEALTH_CHECK_TEST);
    }

    private List<Map<String, Object>> query(String sql, Map<?, ?> parameters) {
        assertTrue(active, "Every Oracle read must happen inside the single read-only transaction");
        assertFalse(sql.contains("HEALTH_CHECK."), "Production schema must never be queried");
        var patients = parameters.get("patients") instanceof List<?> list ? list : List.of();
        var visits = new ArrayList<String>();
        if (patients.contains(P01)) visits.add(VISIT1);
        if (patients.contains(P02)) visits.add(VISIT2);
        if (sql.contains("FROM HEALTH_CHECK_TEST.HC_SESSION ")) {
            return List.of(row("SESSION_ID", n(SESSION), "RULESET_ID", n(RULESET), "SESSION_ROW_VERSION", n("8"),
                    "STATE_REV", n("10"), "ACTIVE_CAL_REV", n("2"), "CALENDAR_ROW_VERSION", n("2"),
                    "RULESET_ROW_VERSION", n("3"), "RULESET_STATUS", "APPROVED", "CALENDAR_STATUS", "PUBLISHED",
                    "STARTS_AT", text("08:00:00"), "ENDS_AT", text("10:00:00"), "TIMEZONE_REGION", "Asia/Taipei",
                    "VERSION_CODE", "SYNTH-02F4C-R1"));
        }
        if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT ")) {
            var rows = new ArrayList<Map<String, Object>>();
            if (visits.contains(VISIT1)) rows.add(visit(VISIT1, P01, "1", "08:05:00"));
            if (visits.contains(VISIT2)) rows.add(visit(VISIT2, P02, "2", "08:08:00"));
            return rows;
        }
        if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM ")) {
            var rows = new ArrayList<Map<String, Object>>();
            if (visits.contains(VISIT1)) {
                rows.add(task(BASE_TASK, VISIT1, "904400301", "Y", "COMPLETED", null, null, text("08:16:00"), "3"));
                rows.add(task(FOLLOW_TASK, VISIT1, "904400302", "Y", "IN_PROGRESS", "08:17:00", "09:45:00", null, "1"));
            }
            if (visits.contains(VISIT2)) {
                rows.add(task(P02_BASE, VISIT2, "904400301", "Y", "PENDING", "08:17:00", "09:45:00", null, "0"));
                rows.add(task(P02_AUX, VISIT2, "904400303", "N", "SKIPPED", null, null, null, "0"));
            }
            return rows;
        }
        if (sql.contains("FROM HEALTH_CHECK_TEST.HC_VISIT_EVENT ")) {
            var rows = new ArrayList<Map<String, Object>>();
            if (visits.contains(VISIT1)) {
                rows.add(visitEvent("904400901", VISIT1, "ARRIVED", "08:05:00", null));
                rows.add(visitEvent("904400902", VISIT1, "LOCATION_OBSERVED", "08:06:00", "904400201"));
            }
            if (visits.contains(VISIT2)) {
                if (p02Arrived) rows.add(visitEvent("904400903", VISIT2, "ARRIVED", "08:08:00", null));
                rows.add(visitEvent("904400904", VISIT2, "LOCATION_OBSERVED", "08:09:00", "904400202"));
            }
            return rows;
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
            if (!visits.contains(VISIT1)) return List.of();
            return List.of(execEvent("904450201", DONE, BASE_TASK, "TASK_COMPLETED", "08:16:00"),
                    execEvent("904450202", DONE, BASE_TASK, "STARTED", "08:11:00"),
                    execEvent("904450203", LIVE, FOLLOW_TASK, "STARTED", "08:20:00"));
        }
        if (sql.contains("HC_SCHED_EXEC_RO")) {
            onExecutionRead.run();
            if (!visits.contains(VISIT1)) return List.of();
            return List.of(
                    scoped("EXECUTION_ID", n(DONE), "TASK_ID", n(BASE_TASK), "VISIT_ID", n(VISIT1),
                            "EXAM_DEF_ID", n("904400301"), "OFFERING_ID", n("904400311"), "ATTEMPT_NO", n("1"),
                            "STATUS", "COMPLETED", "QUEUED_AT", null, "STARTED_AT", text("08:11:00"),
                            "ENDED_AT", text("08:16:00"), "SOURCE_KIND", "LIVE", "ROW_VERSION", n("2")),
                    scoped("EXECUTION_ID", n(LIVE), "TASK_ID", n(FOLLOW_TASK), "VISIT_ID", n(VISIT1),
                            "EXAM_DEF_ID", n("904400302"), "OFFERING_ID", n("904400313"), "ATTEMPT_NO", n("1"),
                            "STATUS", "IN_PROGRESS", "QUEUED_AT", null, "STARTED_AT", text("08:20:00"),
                            "ENDED_AT", null, "SOURCE_KIND", "LIVE", "ROW_VERSION", n("1")));
        }
        return List.of();
    }

    private static Map<String, Object> visit(String id, String patient, String arrival, String checkedIn) {
        return scoped("VISIT_ID", n(id), "PATIENT_ID", patient, "OCCURRENCE_NO", n("1"), "FLOW_MODE", "ADVANCED",
                "STATUS", "CHECKED_IN", "ARRIVAL_SEQ", n(arrival), "CHECKED_IN_AT", text(checkedIn),
                "RELEASE_AT", text(checkedIn), "DUE_AT", text("10:00:00"), "MOBILITY_PROFILE", "SYN-WALK",
                "ROW_VERSION", n("2"));
    }

    private static Map<String, Object> task(String id, String visit, String exam, String required, String status,
                                            String earliest, String latest, String completed, String rowVersion) {
        return scoped("TASK_ID", n(id), "VISIT_ID", n(visit), "EXAM_DEF_ID", n(exam), "OCCURRENCE_NO", n("1"),
                "VARIANT_CODE", "GENERAL", "REQUIRED", required, "STATUS", status,
                "EARLIEST_START_AT", earliest == null ? null : text(earliest),
                "LATEST_END_AT", latest == null ? null : text(latest), "COMPLETED_AT", completed,
                "SOURCE_KIND", "LIVE", "ROW_VERSION", n(rowVersion));
    }

    private static Map<String, Object> visitEvent(String id, String visit, String type, String time, String location) {
        return row("VISIT_EVENT_ID", n(id), "VISIT_ID", n(visit), "RULESET_ID", n(RULESET), "EVENT_TYPE", type,
                "OCCURRED_AT", text(time), "LOCATION_ID", location == null ? null : n(location));
    }

    private static Map<String, Object> exam(String id, String code) {
        return row("EXAM_DEF_ID", n(id), "RULESET_ID", n(RULESET), "EXAM_CODE", code, "FLOW_ROLE", "EXAM",
                "FASTING_MODE", "UNKNOWN", "MIN_FAST_SEC", null);
    }

    private static Map<String, Object> offering(String id, String exam, String checkpoint, String seconds) {
        return row("OFFERING_ID", n(id), "RULESET_ID", n(RULESET), "EXAM_DEF_ID", n(exam), "CHECKPOINT_ID", n(checkpoint),
                "DURATION_SEC", n(seconds), "RESOURCE_DEMAND", n("1"));
    }

    private static Map<String, Object> capacity(String id, String checkpoint, String units) {
        return scoped("CP_WINDOW_ID", n(id), "CAL_REV", n("2"), "CHECKPOINT_ID", n(checkpoint),
                "OPENS_AT", text("08:00:00"), "CLOSES_AT", text("10:00:00"), "CAPACITY", n(units));
    }

    private static Map<String, Object> window(String id, String offering, String kind, String opens, String closes) {
        return scoped("OFFER_WINDOW_ID", n(id), "CAL_REV", n("2"), "OFFERING_ID", n(offering), "WINDOW_KIND", kind,
                "OPENS_AT", text(opens), "CLOSES_AT", text(closes));
    }

    private static Map<String, Object> edge(String id, String from, String to, String min, String max) {
        return row("TRAVEL_ID", n(id), "RULESET_ID", n(RULESET), "RECORD_KIND", "EDGE", "FROM_LOCATION_ID", n(from),
                "TO_LOCATION_ID", n(to), "MOBILITY_PROFILE", "SYN-WALK", "MIN_SEC", n(min), "MAX_SEC", n(max));
    }

    private static Map<String, Object> execEvent(String id, String attempt, String task, String kind, String time) {
        return scoped("EVENT_ID", n(id), "EXECUTION_ID", n(attempt), "BOUND_EXECUTION_ID", n(attempt),
                "TASK_ID", n(task), "VISIT_ID", n(VISIT1), "EVENT_TYPE", kind, "OCCURRED_AT", text(time),
                "RECORDED_AT", text(time), "SOURCE_KIND", "V2", "PAYLOAD_HASH", "A".repeat(64));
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

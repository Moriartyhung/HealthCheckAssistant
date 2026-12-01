package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.oracle.Synthetic501World.Profile;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.TestMethodOrder;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcOperations;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import javax.sql.DataSource;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import static com.healthcheckassistant.v2.scheduling.oracle.Synthetic501World.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * 06D-2 real JDBC acceptance (authorised 2026-12-01 15:14; remaining refusals and TRAVEL-SYN-501-R2 authorised
 * 15:40): the Option 1 synthetic registry bundle of
 * {@link Synthetic501World} assembled with the <b>real</b> 904400501 facts read by the approved Reader
 * {@code HC_SCHED_TEST_RO} through the product path: {@link OracleSchedulingReadRepository} over a
 * {@link NamedParameterJdbcTemplate} and {@link OracleSchedulingReadRepository#readOnlyTransaction} (SET TRANSACTION
 * READ ONLY). A transparent observer around the template only checks that every statement runs inside that one
 * read-only transaction and lets a test change the in-memory registry while Oracle is being read.
 *
 * <p>Opt-in only: {@code -Dhc.06d2-jdbc-it=R2-904400501} and {@code -Dscheduler.dynamic.python}. READ ONLY: this class
 * holds no write statement and the Reader holds no write privilege (checked first). Real JDBC data and synthetic sources
 * are reported separately; the claim is CROSS_SOURCE_DOUBLE_READ / ORACLE_FACTS_SINGLE_READ_ONLY_TRANSACTION /
 * NOT_SINGLE_SCN, never one Oracle SCN for every source. Results are SYNTHETIC / NOT_PUBLISHED.</p>
 */
@EnabledIfSystemProperty(named = "hc.06d2-jdbc-it", matches = "R2-904400501")
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class SyntheticSnapshot501OracleIT {
    /** 02F4C + 5D-2 R2 inventory of session 904400501 / ruleset 904400101, as the Reader sees it. */
    static final Map<String, Integer> INVENTORY = inventory();

    private DataSource dataSource;
    private NamedParameterJdbcTemplate template;
    private String fingerprintBefore;
    private boolean passed;
    private final Set<Object> transactions = Collections.newSetFromMap(new IdentityHashMap<>());
    private int statements;

    // ------------------------------------------------------------------ 1: target, Reader, privileges, inventory

    @Test @Order(1)
    void readerTargetPrivilegesInventoryAndFingerprint() {
        assertNotNull(System.getProperty("scheduler.dynamic.python"), "scheduler.dynamic.python is required");
        dataSource = OracleSchedulingLiveIT.readerDataSource(new StandardEnvironment());
        template = new NamedParameterJdbcTemplate(dataSource);
        var jdbc = template.getJdbcOperations();
        OracleSchedulingReadRepository.readOnlyTransaction(dataSource).executeWithoutResult(status -> {
            assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly());
            OracleSchedulingLiveIT.verifySession(jdbc);
            assertEquals("1755570891", jdbc.queryForObject("SELECT SYS_CONTEXT('USERENV','CON_DBID') FROM DUAL", String.class));
            assertEquals(List.of("CREATE SESSION"), jdbc.queryForList("SELECT PRIVILEGE FROM SESSION_PRIVS", String.class));
            assertTrue(jdbc.queryForList("SELECT ROLE FROM SESSION_ROLES", String.class).isEmpty());
            assertEquals(0, jdbc.queryForObject("SELECT COUNT(*) FROM ALL_COL_PRIVS_RECD WHERE OWNER IN ('HEALTH_CHECK','HEALTH_CHECK_TEST')", Integer.class));
            var grants = jdbc.queryForList("""
                    SELECT TABLE_SCHEMA || '.' || TABLE_NAME || ':' || PRIVILEGE || ':' || GRANTABLE FROM ALL_TAB_PRIVS
                    WHERE TABLE_SCHEMA IN ('HEALTH_CHECK','HEALTH_CHECK_TEST') AND GRANTEE = USER ORDER BY 1""", String.class);
            assertEquals(16, grants.size(), grants::toString);
            assertTrue(grants.stream().allMatch(g -> g.startsWith("HEALTH_CHECK_TEST.") && g.endsWith(":READ:NO")), grants::toString);

            var counts = new LinkedHashMap<String, Integer>();
            INVENTORY.keySet().forEach(name -> counts.put(name, jdbc.queryForObject(countSql(name), Integer.class)));
            counts.forEach((name, count) -> System.out.println("INVENTORY|" + name + "|" + count + "|expected=" + INVENTORY.get(name)));
            assertEquals(INVENTORY, counts, "904400501 inventory");
            fingerprintBefore = fingerprint(jdbc);
            status.setRollbackOnly();
        });
        System.out.println("PASS: Reader HC_SCHED_TEST_RO, DBID 1755570891, read-only, 16 READ grants, inventory reconciled");
        System.out.println("FINGERPRINT_BEFORE|" + fingerprintBefore);
        passed = true;
    }

    // ------------------------------------------------------------------ 2: real facts = approved rows (P01 + P02)

    @Test @Order(2)
    void realJdbcFactsAreTheApprovedRows() {
        require();
        var w = world(Profile.FULL_R2, true, true);
        var read = w.repository.readExecution(SESSION, VERSION, w.aliases());
        var facts = read.base().facts().orElseThrow(() -> new AssertionError("no facts: " + read.base().issues()));
        assertEquals(VERSION, facts.version());
        var visits = facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS);
        assertEquals(List.of(VISIT1, VISIT2), visits.stream().map(v -> OracleSchedulingReadRepository.number(v, "VISIT_ID")).sorted().toList());
        assertTrue(visits.stream().noneMatch(v -> v.containsKey("PATIENT_ID")), "patient identifier must be masked");
        var tasks = new LinkedHashMap<String, String>();
        for (var t : facts.rows().get(OracleSchedulingReadRepository.Relation.TASKS)) {
            tasks.put(OracleSchedulingReadRepository.number(t, "TASK_ID"), t.get("STATUS") + "|" + t.get("EARLIEST_START_AT") + "|" + t.get("LATEST_END_AT"));
        }
        assertEquals(Map.of(BASE_TASK, "COMPLETED|null|null",
                FOLLOW_TASK, "IN_PROGRESS|" + text("08:17:00") + "|" + text("09:45:00"),
                P02_BASE, "PENDING|" + text("08:17:00") + "|" + text("09:45:00"),
                P02_AUX, "SKIPPED|null|null"), tasks);
        assertEquals(List.of(DONE, LIVE), read.attempts().stream().map(a -> a.id()).sorted().toList());
        assertEquals(3, read.events().size());
        System.out.println("REAL_JDBC|visits=2|tasks=4|attempts=2|events=3|version=" + VERSION.sessionRowVersion() + "/" + VERSION.stateRev());
        passed = true;
    }

    // ------------------------------------------------------------------ 3-7: complete snapshot, solve, hashes

    @Test @Order(3)
    void fullScopeSnapshotWithApprovedSourcesOnly() throws Exception {
        require();
        var w = world(Profile.FULL_R2, true, true);
        var assembler = w.assembler();
        transactions.clear();
        statements = 0;
        var snapshot = assembler.assemble(w.principal, Mode.SYNTHETIC);
        assertEquals(1, transactions.size(), "all Oracle facts in one read-only transaction");
        assertTrue(statements > 0);
        System.out.println("SAME_READ_ONLY_TRANSACTION|transactions=" + transactions.size() + "|statements=" + statements);
        var request = JSON.readTree(snapshot.prepared());
        var facts = request.at("/payload/facts");
        assertWindow(facts, BASE_TASK, "COMPLETED", 660, 960);
        assertWindow(facts, FOLLOW_TASK, "IN_PROGRESS", 1020, 6300);
        assertWindow(facts, P02_BASE, "PENDING", 1020, 6300);
        assertWindow(facts, P02_AUX, "SKIPPED", 480, 480);
        assertEquals(Map.of(BASE_TASK, "VERIFIED_EXECUTION_HISTORY", P02_AUX, "VERIFIED_TERMINATION_POINT"), snapshot.derivedWindows());
        var fixed = facts.path("fixedOccupancies");
        assertEquals(1, fixed.size());
        assertEquals(List.of(FOLLOW_TASK, "904400313", "ACTUAL", "1200", "1800"), List.of(fixed.get(0).path("taskId").textValue(),
                fixed.get(0).path("offeringId").textValue(), fixed.get(0).path("lockKind").textValue(),
                fixed.get(0).path("startSec").asText(), fixed.get(0).path("endSec").asText()));
        var candidates = new TreeSet<String>();
        for (var row : request.at("/payload/candidates")) candidates.add(row.path("taskId").textValue());
        assertEquals(Set.of(P02_BASE), candidates);
        assertHashes(request, snapshot);
        assertTrue(snapshot.proposedKinds().isEmpty());
        assertEquals(SyntheticSnapshotAssembler.CONSISTENCY, snapshot.consistency());
        printSources(snapshot, facts);
        System.out.println("SYN501_JDBC_FULL_DRAFT|PASS|snapshotHash=" + snapshot.snapshotHash() + "|inputHash="
                + snapshot.inputHash() + "|baselineResultHash=" + snapshot.baselineResultHash() + "|revisionHash=" + snapshot.revisionHash());

        var result = new DynamicReplanFlow(SyntheticSnapshot501FullScopeTest.python())
                .solve(snapshot.prepared(), assembler.live(snapshot), Duration.ofSeconds(12));
        System.out.println("SYN501_JDBC_SOLVE_APPROVED|" + result.outcome() + "|" + result.solverStatus() + "|"
                + result.javaValidation() + "|" + result.publicationStatus() + "|" + result.terminationReason());
        assertEquals("CANDIDATE_READY", result.outcome(), "approved sources only, incl. TRAVEL-SYN-501-R2");
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(2, result.assignments().size());
        for (var row : result.assignments()) {
            System.out.println("SYN501_JDBC_APPROVED_ASSIGNMENT|" + row.taskId() + "|" + row.offeringId() + "|"
                    + row.startSec() + "|" + row.endSec() + "|" + row.lockKind());
            if (FOLLOW_TASK.equals(row.taskId())) {
                assertEquals(List.of("904400313", "ACTUAL", "1200", "1800"), List.of(row.offeringId(), row.lockKind(),
                        String.valueOf(row.startSec()), String.valueOf(row.endSec())));
            } else {
                assertEquals(P02_BASE, row.taskId());
                assertTrue(row.startSec() >= 1320);
            }
        }
        passed = true;
    }

    @Test @Order(4)
    void p01ScopeWithApprovedSourcesSolvesAndPassesJavaVerification() throws Exception {
        require();
        var w = world(Profile.P01_R1, true, false);
        var assembler = w.assembler();
        transactions.clear();
        var snapshot = assembler.assemble(w.principal, Mode.SYNTHETIC);
        assertEquals(1, transactions.size());
        var request = JSON.readTree(snapshot.prepared());
        assertHashes(request, snapshot);
        assertTrue(snapshot.proposedKinds().isEmpty());
        var result = new DynamicReplanFlow(SyntheticSnapshot501FullScopeTest.python())
                .solve(snapshot.prepared(), assembler.live(snapshot), Duration.ofSeconds(12));
        System.out.println("SYN501_JDBC_SOLVE_P01|" + result.outcome() + "|" + result.solverStatus() + "|"
                + result.javaValidation() + "|" + result.publicationStatus() + "|" + result.terminationReason());
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(1, result.assignments().size());
        var kept = result.assignments().get(0);
        assertEquals(List.of(FOLLOW_TASK, "904400313", "ACTUAL", "1200", "1800"), List.of(kept.taskId(), kept.offeringId(),
                kept.lockKind(), String.valueOf(kept.startSec()), String.valueOf(kept.endSec())));
        System.out.println("SYN501_JDBC_P01|PASS|snapshotHash=" + snapshot.snapshotHash() + "|inputHash=" + snapshot.inputHash());
        passed = true;
    }

    /** Regression: TRAVEL-SYN-501-R1 alone (no same-location travel) still cannot be solved. */
    @Test @Order(5)
    void travelR1WithoutSameLocationIsStillRefusedBySolverContract() throws Exception {
        assertNotNull(fingerprintBefore);
        var w = world(Profile.FULL_R2, true, false);
        var assembler = w.assembler();
        var snapshot = assembler.assemble(w.principal, Mode.SYNTHETIC);
        assertEquals(2, JSON.readTree(snapshot.prepared()).at("/payload/facts/travelEdges").size());
        var result = new DynamicReplanFlow(SyntheticSnapshot501FullScopeTest.python())
                .solve(snapshot.prepared(), assembler.live(snapshot), Duration.ofSeconds(12));
        System.out.println("SYN501_JDBC_SOLVE_TRAVEL_R1_ONLY|" + result.outcome() + "|" + result.solverStatus() + "|"
                + result.javaValidation() + "|" + result.publicationStatus() + "|" + result.terminationReason());
        assertEquals("DATA_INCOMPLETE", result.outcome());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
    }

    // ------------------------------------------------------------------ 8: refusals on the real read

    @Test @Order(6)
    void refusalsOnTheRealRead() {
        require();
        var formal = world(Profile.FULL_R2, true, true);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE", () -> formal.assembler(true).assemble(formal.principal, Mode.FORMAL));

        for (String kind : List.of("demands", "executions", "travel", "policy", "scope")) {
            var missing = world(Profile.FULL_R2, true, true, kind);
            assertRefused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING", () -> missing.assembler().assemble(missing.principal, Mode.SYNTHETIC));
        }

        var changed = world(Profile.FULL_R2, true, true);
        changed.onExecutionRead = () -> changed.publish("travel", "3", changed.travel("SYNTHETIC_MAX").put("specRef", "TRAVEL-SYN-501-R3"));
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> changed.assembler().assemble(changed.principal, Mode.SYNTHETIC));

        var demand = world(Profile.FULL_R2, true, true);
        demand.onExecutionRead = () -> demand.publish("demands", "3", demand.demands());
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> demand.assembler().assemble(demand.principal, Mode.SYNTHETIC));

        var revoked = world(Profile.FULL_R2, true, true);
        revoked.onExecutionRead = () -> revoked.registry.revoke("executions", "SYN-REVOKED-FOR-TEST");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> revoked.assembler().assemble(revoked.principal, Mode.SYNTHETIC));

        var aba = world(Profile.FULL_R2, true, true);
        aba.onExecutionRead = () -> {
            var original = (ObjectNode) aba.registry.content(aba.registry.current("policy"));
            aba.publish("policy", "3", aba.policy().put("specRef", "POLICY-SYN-501-R3"));
            aba.publish("policy", "2", original);
        };
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> aba.assembler().assemble(aba.principal, Mode.SYNTHETIC));

        var expired = world(Profile.FULL_R2, true, true);
        expired.clock.set(ESTIMATE_END);
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE", () -> expired.assembler().assemble(expired.principal, Mode.SYNTHETIC));

        var observation900 = world(Profile.FULL_R2, false, true);
        assertRefused("DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED",
                () -> observation900.assembler().assemble(observation900.principal, Mode.SYNTHETIC));

        var version = world(Profile.FULL_R2, true, true);
        var session = version.session();
        ((ObjectNode) session.path("oracleVersion")).put("sessionRowVersion", "9");
        version.publish("session", "9", session);
        assertRefused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED", () -> version.assembler().assemble(version.principal, Mode.SYNTHETIC));

        var noTermination = world(Profile.FULL_R2, true, true);
        noTermination.publish("executions", "3", noTermination.executions(JSON.createObjectNode()), at("08:00:00"), ESTIMATE_END);
        assertRefused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING",
                () -> noTermination.assembler().assemble(noTermination.principal, Mode.SYNTHETIC));

        var asCompleted = world(Profile.FULL_R2, true, true);
        var terminations = asCompleted.terminations();
        ((ObjectNode) terminations.path(P02_AUX)).put("state", "COMPLETED");
        asCompleted.publish("executions", "3", asCompleted.executions(terminations), at("08:00:00"), ESTIMATE_END);
        assertRefused("DATA_INCOMPLETE", "EXECUTION_HISTORY_MISSING",
                () -> asCompleted.assembler().assemble(asCompleted.principal, Mode.SYNTHETIC));

        var noPrecondition = world(Profile.FULL_R2, true, true);
        var policy = noPrecondition.policy();
        policy.remove("replanPrecondition");
        noPrecondition.publish("policy", "3", policy);
        assertRefused("POLICY_UNRESOLVED", "REPLAN_PRECONDITION_UNRESOLVED",
                () -> noPrecondition.assembler().assemble(noPrecondition.principal, Mode.SYNTHETIC));
        System.out.println("PASS: refusals FORMAL, missing x5, version change, demand change, revocation, ABA, estimate expiry, "
                + "observation R1 expiry, Oracle version mismatch, 704 without termination, SKIPPED-as-COMPLETED, precondition policy");
        passed = true;
    }

    // ------------------------------------------------------------------ B (15:40): remaining refusals

    /**
     * Cross-scope access. Real JDBC: the product SQL itself only returns the authorised patients' rows. Synthetic
     * triggers: a registry scope wider than the server-side boundary, a scope token of another scopeRef, and a read of
     * another session with 904400501 evidence; all three are refused before any Oracle row is read.
     */
    @Test @Order(7)
    void crossScopeAccessIsRefused() {
        require();
        var p01 = world(Profile.P01_R1, true, false);
        var read = p01.repository.readExecution(SESSION, VERSION, p01.aliases());
        var facts = read.base().facts().orElseThrow();
        assertEquals(1, facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS).size(), "real JDBC: P01 visit only");
        assertEquals(2, facts.rows().get(OracleSchedulingReadRepository.Relation.TASKS).size(), "real JDBC: P01 tasks only");
        assertEquals(2, read.attempts().size());
        System.out.println("REAL_JDBC_SCOPED|P01|visits=1|tasks=2 (session inventory: visits=3, tasks=5)");

        var narrow = world(Profile.FULL_R2, true, true);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE",
                () -> narrow.assembler(narrow.resolver(Set.of(P01)), SESSION, false).assemble(narrow.principal, Mode.SYNTHETIC));
        var other = world(Profile.FULL_R2, true, true);
        other.registry.publish("scope", "SYN-SCOPE-AUTHORITY", "SYN-scope-502", "SYN-SCOPE-502", "3", other.scope(),
                at("08:00:00"), at("10:00:00"));
        assertRefused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH", () -> other.assembler().assemble(other.principal, Mode.SYNTHETIC));
        var session = world(Profile.FULL_R2, true, true);
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE", () -> session.assembler(session.resolver(Set.of(P01, P02)),
                "904400502", false).assemble(session.principal, Mode.SYNTHETIC));
        System.out.println("PASS: cross-scope refused (scope wider than the server boundary, other scopeRef, other session)");
        passed = true;
    }

    /** Scope withdrawn while the real read-only transaction is open: synthetic revoke, narrowed scope, server boundary. */
    @Test @Order(8)
    void scopeWithdrawnDuringTheRealReadIsRefused() {
        require();
        var revoked = world(Profile.FULL_R2, true, true);
        revoked.onExecutionRead = () -> revoked.registry.revoke("scope", "SYN-SCOPE-WITHDRAWN");
        assertRefused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_REVOKED", () -> revoked.assembler().assemble(revoked.principal, Mode.SYNTHETIC));

        var narrowed = world(Profile.FULL_R2, true, true);
        narrowed.onExecutionRead = () -> {
            var p01 = narrowed.content("SCOPE-SYN-501-R3").put("principal", PRINCIPAL);
            p01.putObject("subjects").put(P01, ALIAS1);
            narrowed.publish("scope", "3", p01);
        };
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED", () -> narrowed.assembler().assemble(narrowed.principal, Mode.SYNTHETIC));

        var server = world(Profile.FULL_R2, true, true);
        var allowed = new boolean[]{true};
        com.healthcheckassistant.v2.visit.VisitScopeResolver withdrawable = caller -> allowed[0]
                ? server.resolver(Set.of(P01, P02)).resolve(caller) : java.util.Optional.empty();
        server.onExecutionRead = () -> allowed[0] = false;
        assertRefused("ACCESS_DENIED", "FORMAL_SCOPE_CHANGED",
                () -> server.assembler(withdrawable, SESSION, false).assemble(server.principal, Mode.SYNTHETIC));
        System.out.println("PASS: scope withdrawn during the real read refused (revoked, narrowed, server boundary)");
        passed = true;
    }

    /**
     * Lock and capacity conflicts. Real JDBC: 702 ACTUAL on CP2 (capacity 1) and the calendar rev 2 capacities.
     * Synthetic triggers (refusal-test fixtures, never approved values): a MANUAL lock that is not the baseline slot,
     * and a baseline + lock that put 703 on CP2 next to 702.
     */
    @Test @Order(9)
    void lockAndCapacityConflictsOnTheRealFactsAreRefused() {
        require();
        var lock = world(Profile.FULL_R2, true, true);
        lock.publish("locks", "9", lock.manualLock("LOCK-SYN-501-TEST-BASELINE-MISMATCH", P02_BASE, "904400311", 1320, 1620));
        var la = lock.assembler();
        var locked = la.assemble(lock.principal, Mode.SYNTHETIC);
        var lockResult = new DynamicReplanFlow(SyntheticSnapshot501FullScopeTest.python())
                .solve(locked.prepared(), la.live(locked), Duration.ofSeconds(12));
        System.out.println("SYN501_JDBC_LOCK_CONFLICT|" + lockResult.outcome() + "|" + lockResult.capacityConflict());
        assertEquals("FIXED_ASSIGNMENT_CONFLICT", lockResult.outcome());
        assertNull(lockResult.capacityConflict());
        assertEquals("NOT_PUBLISHED", lockResult.publicationStatus());

        var capacity = world(Profile.FULL_R2, true, true);
        var baseline = capacity.baseline().put("specRef", "BASELINE-SYN-501-TEST-CAPACITY");
        ((ObjectNode) baseline.path("assignments").get(2)).put("offeringId", "904400312").put("startSec", 1320).put("endSec", 1740);
        capacity.publish("baseline", "9", baseline);
        capacity.publish("locks", "9", capacity.manualLock("LOCK-SYN-501-TEST-CAPACITY", P02_BASE, "904400312", 1320, 1740));
        var ca = capacity.assembler();
        var full = ca.assemble(capacity.principal, Mode.SYNTHETIC);
        var capResult = new DynamicReplanFlow(SyntheticSnapshot501FullScopeTest.python())
                .solve(full.prepared(), ca.live(full), Duration.ofSeconds(12));
        System.out.println("SYN501_JDBC_CAPACITY_CONFLICT|" + capResult.outcome() + "|" + capResult.capacityConflict());
        assertEquals("FIXED_ASSIGNMENT_CONFLICT", capResult.outcome());
        assertNotNull(capResult.capacityConflict());
        assertEquals("904400212", capResult.capacityConflict().checkpointId());
        assertEquals("NOT_PUBLISHED", capResult.publicationStatus());
        passed = true;
    }

    // ------------------------------------------------------------------ 16:03: full 11-kind proof, existing validator

    /**
     * Condition 3 (complete proof): the eleven-kind manifest, with the contract's ten required dependency edges and each
     * source's coverage, through the existing OfflineEvidenceSnapshotValidator. Its read re-runs the real JDBC assembly,
     * which must reproduce the pinned hashes; then the existing Stage 05 integration (OR-Tools + Java verification).
     */
    @Test @Order(10)
    void fullElevenKindProofThroughTheExistingValidatorOnTheRealRead() {
        require();
        var w = world(Profile.FULL_R2, true, true);
        var assembler = w.assembler();
        var pinned = assembler.assemble(w.principal, Mode.SYNTHETIC);
        var manifest = assembler.manifest(pinned);
        assertEquals(Set.copyOf(SyntheticSourceRegistry.KINDS), manifest.sources().keySet());
        for (var entry : manifest.sources().entrySet()) {
            var evidence = entry.getValue();
            String edge = SyntheticSnapshot501FullScopeTest.REQUIRED_EDGES.get(entry.getKey());
            assertEquals(edge == null ? Set.of() : Set.of(edge), evidence.dependencies().keySet(), entry.getKey());
            assertTrue(evidence.coverage().complete(), entry.getKey());
            System.out.println("PROOF|" + entry.getKey() + "|rev=" + evidence.proof().revision() + "|deps=" + evidence.dependencies()
                    + "|coverage=" + evidence.coverage().memberCount() + "|complete=" + evidence.coverage().complete()
                    + "|digest=" + evidence.digest() + "|lifecycle=" + evidence.lifecycle().generation());
        }
        transactions.clear();
        var receipt = assembler.validate(w.principal, pinned);
        assertEquals(1, transactions.size(), "the validator's read is one real read-only transaction");
        assertEquals(List.of(pinned.snapshotHash(), pinned.inputHash(), pinned.revisionHash()),
                List.of(receipt.snapshotHash(), receipt.inputHash(), receipt.baseRevisionHash()));
        var result = assembler.integrate(w.principal, pinned,
                new DynamicReplanFlow(SyntheticSnapshot501FullScopeTest.python()), Duration.ofSeconds(12));
        System.out.println("SYN501_JDBC_FULL_PROOF_INTEGRATE|" + result.outcome() + "|" + result.javaValidation() + "|"
                + result.dataClass() + "|" + result.publicationStatus() + "|snapshotHash=" + result.receipt().snapshotHash()
                + "|inputHash=" + result.receipt().inputHash() + "|baseRevisionHash=" + result.receipt().baseRevisionHash());
        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(pinned.snapshotHash(), result.receipt().snapshotHash());

        var dependency = world(Profile.FULL_R2, true, true);
        dependency.publish("scope", "3", dependency.scope().put("specRef", "SCOPE-SYN-501-R3"));
        var da = dependency.assembler();
        var dependencyPinned = da.assemble(dependency.principal, Mode.SYNTHETIC);
        assertRefused("STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED", () -> da.validate(dependency.principal, dependencyPinned));

        var coverage = world(Profile.FULL_R2, true, true);
        var travel = coverage.sameLocationTravel().put("specRef", "TRAVEL-SYN-501-TEST-COVERAGE");
        travel.putObject("coverage").put("complete", true).put("members", 3);
        coverage.publish("travel", "3", travel);
        var ca = coverage.assembler();
        var coveragePinned = ca.assemble(coverage.principal, Mode.SYNTHETIC);
        assertRefused("DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED", () -> ca.validate(coverage.principal, coveragePinned));
        System.out.println("PASS: full 11-kind proof validated and integrated; dependency mismatch and unconfirmed coverage refused");
        passed = true;
    }

    // ------------------------------------------------------------------ 9: nothing changed

    @Test @Order(11)
    void oracleRowsAreUnchanged() {
        assertNotNull(fingerprintBefore);
        var jdbc = template.getJdbcOperations();
        String after = OracleSchedulingReadRepository.readOnlyTransaction(dataSource).execute(status -> {
            status.setRollbackOnly();
            var counts = new LinkedHashMap<String, Integer>();
            INVENTORY.keySet().forEach(name -> counts.put(name, jdbc.queryForObject(countSql(name), Integer.class)));
            assertEquals(INVENTORY, counts);
            return fingerprint(jdbc);
        });
        System.out.println("FINGERPRINT_AFTER|" + after);
        assertEquals(fingerprintBefore, after);
        System.out.println("PASS: Reader-visible 904400501 rows and inventory unchanged");
    }

    // ------------------------------------------------------------------ helpers

    private void require() {
        assertTrue(passed, "an earlier acceptance step failed");
        passed = false;
    }

    private Synthetic501World world(Profile profile, boolean observation1800, boolean proposed, String... missing) {
        return new Synthetic501World(profile, w -> new OracleSchedulingReadRepository(observed(w),
                OracleSchedulingReadRepository.readOnlyTransaction(dataSource), sessionId -> java.util.Optional.empty(),
                OracleSchedulingSchema.HEALTH_CHECK_TEST), observation1800, proposed, missing);
    }

    /** The product template, unchanged; every statement is checked to run inside the one read-only transaction. */
    private NamedParameterJdbcOperations observed(Synthetic501World world) {
        return (NamedParameterJdbcOperations) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[]{NamedParameterJdbcOperations.class}, (proxy, method, args) -> {
                    if (args != null && args.length > 0 && args[0] instanceof String sql) {
                        assertTrue(TransactionSynchronizationManager.isActualTransactionActive(), "outside a transaction");
                        assertTrue(TransactionSynchronizationManager.isCurrentTransactionReadOnly(), "not read-only");
                        assertTrue(sql.stripLeading().toUpperCase(java.util.Locale.ROOT).startsWith("SELECT"), sql);
                        var holder = TransactionSynchronizationManager.getResource(dataSource);
                        assertNotNull(holder, "no connection bound to the read-only transaction");
                        transactions.add(holder);
                        statements++;
                        if (sql.contains("HC_SCHED_EXEC_RO")) world.onExecutionRead.run();
                    }
                    try {
                        return method.invoke(template, args);
                    } catch (InvocationTargetException failure) {
                        throw failure.getCause();
                    }
                });
    }

    private static void assertHashes(JsonNode request, SyntheticSnapshotAssembler.Snapshot snapshot) {
        assertEquals(SchedulerContractHashes.hash(request.at("/payload/baseline/assignments")), snapshot.baselineResultHash());
        assertEquals(request.at("/payload/baseline/baselineResultHash").textValue(), snapshot.baselineResultHash());
        assertEquals(SchedulerContractHashes.inputHash(request), snapshot.inputHash());
        assertEquals(request.path("snapshotHash").textValue(), snapshot.snapshotHash());
        assertEquals(SchedulerContractHashes.hash(request.at("/payload/facts/revisionVector")), snapshot.revisionHash());
        assertEquals(11, request.at("/payload/facts/sources").size());
    }

    /** Separates the real Oracle-bound kinds from the synthetic registry kinds in the log. */
    private static void printSources(SyntheticSnapshotAssembler.Snapshot snapshot, JsonNode facts) {
        for (var row : facts.path("sources")) {
            String kind = row.path("kind").textValue();
            String origin = Set.of("session", "ruleset", "calendar").contains(kind) ? "ORACLE_VERSION_BOUND"
                    : "executions".equals(kind) ? "SYNTHETIC_COMMITMENT_TO_REAL_JDBC_ROWS" : "SYNTHETIC_REGISTRY";
            System.out.println("SOURCE|" + kind + "|" + row.path("revision").textValue() + "|" + origin + "|"
                    + row.path("contentHash").textValue() + "|issueSeq=" + snapshot.tokens().get(kind).issueSeq());
        }
    }

    private static void assertWindow(JsonNode facts, String id, String status, int earliest, int latest) {
        var task = SyntheticSnapshot501FullScopeTest.task(facts, id);
        assertEquals(List.of(status, String.valueOf(earliest), String.valueOf(latest)), List.of(task.path("status").textValue(),
                task.path("earliestSec").asText(), task.path("latestEndSec").asText()), id);
    }

    private static void assertRefused(String status, String code, org.junit.jupiter.api.function.Executable call) {
        SyntheticSnapshot501FullScopeTest.assertRefused(status, code, call);
    }

    private static Map<String, Integer> inventory() {
        var map = new LinkedHashMap<String, Integer>();
        map.put("HC_SESSION", 1);
        map.put("HC_RULESET", 1);
        map.put("HC_CAL_REV", 3);
        map.put("HC_VISIT", 3);
        map.put("HC_VISIT_EXAM", 5);
        map.put("HC_VISIT_EVENT", 5);
        map.put("HC_EXAM_DEF", 3);
        map.put("HC_LOCATION", 2);
        map.put("HC_CHECKPOINT", 2);
        map.put("HC_OFFERING", 4);
        map.put("HC_EXAM_RULE", 1);
        map.put("HC_TRAVEL_TIME", 3);
        map.put("HC_CP_WINDOW", 4);
        map.put("HC_OFFER_WINDOW", 5);
        map.put("HC_SCHED_EXEC_RO", 2);
        map.put("HC_SCHED_EXEC_EVENT_RO", 3);
        return Collections.unmodifiableMap(map);
    }

    private static String countSql(String table) {
        String t = "HEALTH_CHECK_TEST." + table;
        return switch (table) {
            case "HC_RULESET", "HC_EXAM_DEF", "HC_LOCATION", "HC_CHECKPOINT", "HC_OFFERING", "HC_EXAM_RULE", "HC_TRAVEL_TIME" ->
                    "SELECT COUNT(*) FROM " + t + " WHERE RULESET_ID = 904400101";
            case "HC_VISIT_EVENT" -> "SELECT COUNT(*) FROM " + t + " WHERE VISIT_ID IN "
                    + "(SELECT VISIT_ID FROM HEALTH_CHECK_TEST.HC_VISIT WHERE SESSION_ID = 904400501)";
            default -> "SELECT COUNT(*) FROM " + t + " WHERE SESSION_ID = 904400501";
        };
    }

    /** Reader-visible state of 904400501 (header, visits, tasks, visit events, both Views), before and after. */
    private static String fingerprint(JdbcOperations jdbc) {
        String ts = "'YYYY-MM-DD\"T\"HH24:MI:SS.FF6TZH:TZM'";
        var parts = new ArrayList<String>();
        parts.addAll(jdbc.queryForList("SELECT SESSION_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || STATE_REV || '|' || ACTIVE_CAL_REV"
                + " || '|' || TO_CHAR(UPDATED_AT, " + ts + ") FROM HEALTH_CHECK_TEST.HC_SESSION WHERE SESSION_ID = 904400501", String.class));
        parts.addAll(jdbc.queryForList("SELECT VISIT_ID || '|' || STATUS || '|' || ROW_VERSION FROM HEALTH_CHECK_TEST.HC_VISIT"
                + " WHERE SESSION_ID = 904400501 ORDER BY VISIT_ID", String.class));
        parts.addAll(jdbc.queryForList("SELECT TASK_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || TO_CHAR(COMPLETED_AT, " + ts + ")"
                + " FROM HEALTH_CHECK_TEST.HC_VISIT_EXAM WHERE SESSION_ID = 904400501 ORDER BY TASK_ID", String.class));
        parts.addAll(jdbc.queryForList("SELECT VISIT_EVENT_ID || '|' || EVENT_TYPE || '|' || PAYLOAD_HASH FROM HEALTH_CHECK_TEST.HC_VISIT_EVENT"
                + " WHERE VISIT_ID IN (SELECT VISIT_ID FROM HEALTH_CHECK_TEST.HC_VISIT WHERE SESSION_ID = 904400501) ORDER BY VISIT_EVENT_ID", String.class));
        parts.addAll(jdbc.queryForList("SELECT EXECUTION_ID || '|' || STATUS || '|' || ROW_VERSION || '|' || TO_CHAR(STARTED_AT, " + ts + ")"
                + " || '|' || TO_CHAR(ENDED_AT, " + ts + ") FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_RO WHERE SESSION_ID = 904400501 ORDER BY EXECUTION_ID", String.class));
        parts.addAll(jdbc.queryForList("SELECT EVENT_ID || '|' || EXECUTION_ID || '|' || EVENT_TYPE || '|' || PAYLOAD_HASH"
                + " FROM HEALTH_CHECK_TEST.HC_SCHED_EXEC_EVENT_RO WHERE SESSION_ID = 904400501 ORDER BY EVENT_ID", String.class));
        return SchedulerContractHashes.hash(JSON.valueToTree(parts)) + "|rows=" + parts.size();
    }
}

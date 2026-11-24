package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.visit.VisitReadScope;
import com.healthcheckassistant.v2.visit.VisitScopeResolver;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator;
import com.healthcheckassistant.v2.scheduling.contract.PythonSubprocessSolverAdapter;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.Principal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.UnaryOperator;

import static com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.*;
import static org.junit.jupiter.api.Assertions.*;

class OfflineOracleSnapshotIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final String SESSION = "9007199254740993";
    static final Scope SCOPE = new Scope(SESSION, "5", "SYN-ORACLE-SCOPE");
    static final Instant CAPTURE = Instant.parse("2026-11-21T00:00:40Z");
    private static final Duration BUDGET = Duration.ofSeconds(12);
    private static final Map<String, String> REFERENCES = Map.of(
            "baseline", "session", "calendar", "session", "demands", "ruleset",
            "executions", "demands", "observations", "scope", "locks", "baseline",
            "travel", "ruleset", "policy", "ruleset", "ruleset", "session", "session", "scope");

    // Commitments are stored by the test authority before any JDBC/projection read.
    static final Pin VALID = new Pin("461e81448b43f303ced3db0b5265cb9fde94f7d765f7691b91bf655f99d6db69", "422da797b333c4cfc95ded65954c51bad9cea15b56ed3d8faa69e3b25f6e0b8e");
    private static final Pin MISSING_EDGE = new Pin("adbfb7b52af32a216446a30676db4512548d8a0ad8b92a6e130eb3914c5a928c", "f68b1904320574494afbefdb33de6b019b2aeb7ff4c48931401e431d816f548e");
    private static final Pin CAPACITY_CONFLICT = new Pin("bf476ba13486759a5caf0dc2eb669620dd86abf86b5b95252289a6f08d296f95", "c75bcf6d22cb1d326bc16504bcb694aa7ba6cbc8b24ea8ab0d72a357528433ea");
    private static final String VALID_REVISIONS = "6fe977194edd682ec6168830c645b3b44d26c14881a9557cf5f0762aa1fe81e3";

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void projectsOracleRowsThroughEvidenceIntoStage05() throws IOException {
        var sample = new Sample(VALID);
        var calls = new AtomicInteger();
        var adapter = python();
        var result = sample.integrate((bytes, budget) -> {
            calls.incrementAndGet();
            assertEquals(3, sample.manifestsRead, "Both evidence reads and the pre-transport recheck have completed");
            var input = JSON.readTree(bytes);
            assertEquals("SYNTHETIC", input.at("/payload/facts/dataClass").textValue());
            assertEquals("SYN-SUBJECT", input.at("/payload/facts/visits/0/subjectRef").textValue());
            assertFalse(new String(bytes, StandardCharsets.UTF_8).contains("SYN-INTERNAL-VISIT"));
            assertEquals(VALID.snapshot(), input.path("snapshotHash").textValue());
            assertEquals(VALID.input(), SchedulerContractHashes.inputHash(input));
            assertEquals(VALID_REVISIONS, SchedulerContractHashes.baseRevisionHash(input.at("/payload/facts")));
            byte[] replyBytes = adapter.solve(bytes, budget);
            var reply = JSON.readTree(replyBytes);
            assertEquals(VALID.snapshot(), reply.path("snapshotHash").textValue());
            assertEquals(VALID.input(), reply.path("inputHash").textValue());
            assertEquals(VALID_REVISIONS, reply.path("baseRevisionHash").textValue());
            assertEquals(1, reply.path("assignments").size());
            var assigned = reply.at("/assignments/0");
            assertEquals("9007199254740996", assigned.path("taskId").textValue());
            assertTrue(assigned.path("startSec").intValue() >= 50);
            assertTrue(assigned.path("endSec").intValue() <= 80);
            return replyBytes;
        });

        assertEquals("CANDIDATE_READY", result.outcome());
        assertEquals("PASSED", result.javaValidation());
        assertEquals("SYNTHETIC", result.dataClass());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertEquals(new Receipt(VALID.snapshot(), VALID.input(), VALID_REVISIONS), result.receipt());
        assertEquals(1, sample.projections);
        assertEquals(1, calls.get());
        assertEquals(4, sample.manifestsRead);
    }

    @Test void sharedAuthorizationValidatesResolverJdbcAndEvidence() throws IOException {
        var sample = new Sample(VALID);
        VisitScopeResolver resolver = sample.authorization;
        var privateId = OracleDynamicProjectionTest.PRIVATE_ID;
        assertTrue(resolver.resolve(sample.authorization.principal).orElseThrow().allows(SESSION, privateId));
        assertTrue(resolver.resolve(() -> "SYN-PRINCIPAL").isEmpty());

        var receipt = sample.validator().validate(SESSION, Mode.SYNTHETIC);

        assertEquals(new Receipt(VALID.snapshot(), VALID.input(), VALID_REVISIONS), receipt);
        assertEquals(new BigDecimal(SESSION), sample.visitParameters.get("session"));
        assertEquals(List.of(privateId), sample.visitParameters.get("patients"));
        assertEquals(1, sample.projections);
        assertEquals(2, sample.manifestsRead);
    }

    @Test void sharedAuthorizationDeniesAnotherSessionBeforeJdbc() throws IOException {
        var sample = new Sample(VALID);
        reject(sample.validator().integrate("9007199254740994", Mode.SYNTHETIC,
                        new DynamicReplanFlow(noTransport()), BUDGET),
                "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertTrue(sample.authorization.aliases("9007199254740994").isEmpty());
        assertEquals(0, sample.projections);
    }

    @Test void sharedAuthorizationRejectsOutOfScopePatientFromJdbc() throws IOException {
        var sample = new Sample(VALID);
        sample.projectedPatient = "SYN-OTHER-PATIENT";
        assertFalse(sample.authorization.resolve(sample.authorization.principal).orElseThrow()
                .allows(SESSION, sample.projectedPatient));

        reject(sample.integrate(noTransport()), "ACCESS_DENIED", "VISIT_SCOPE_MISMATCH");
        assertEquals(List.of(OracleDynamicProjectionTest.PRIVATE_ID), sample.visitParameters.get("patients"));
        assertEquals(1, sample.projections);
        assertEquals(2, sample.manifestsRead);
    }

    @Test void sharedAuthorizationRejectsRevocationDuringJdbc() throws IOException {
        var sample = new Sample(VALID);
        sample.onVisitRead = sample.authorization::revoke;

        reject(sample.integrate(noTransport()), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        assertTrue(sample.authorization.aliases(SESSION).isEmpty());
        assertEquals(1, sample.projections);
        assertEquals(2, sample.manifestsRead);
    }

    @Test void sharedAuthorizationDoesNotReviveOldSnapshotAfterSameMemberReissue() throws IOException {
        var sample = new Sample(VALID);
        var original = sample.current(SESSION);
        var aliases = sample.authorization.aliases(SESSION).orElseThrow();
        sample.onVisitRead = () -> {
            sample.authorization.revoke();
            assertTrue(sample.authorization.aliases(SESSION).isEmpty());
            sample.authorization.reissue();
        };

        reject(sample.integrate(noTransport()), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        var renewed = sample.current(SESSION);
        assertEquals(aliases, sample.authorization.aliases(SESSION).orElseThrow());
        assertEquals(original.grant().scope(), renewed.grant().scope());
        assertNotEquals(original.grant().revision(), renewed.grant().revision());
        assertNotEquals(original.sources().get("scope").lifecycle().generation(),
                renewed.sources().get("scope").lifecycle().generation());

        sample.onVisitRead = () -> {};
        reject(sample.integrate(noTransport()), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertEquals(2, sample.projections);
    }

    @Test void sharedAuthorizationRejectsGrantAtExpiryBoundary() throws IOException {
        var sample = new Sample(VALID);
        sample.clock.now = sample.authorization.grant().validUntil();

        reject(sample.integrate(noTransport()), "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertTrue(sample.authorization.aliases(SESSION).isEmpty());
        assertEquals(0, sample.projections);
    }

    @ParameterizedTest
    @CsvSource({
            "version,ACCESS_DENIED,FORMAL_SCOPE_CHANGED",
            "coverage,DATA_INCOMPLETE,SOURCE_COVERAGE_UNCONFIRMED",
            "revocation,ACCESS_DENIED,FORMAL_SCOPE_CHANGED",
            "authority,ACCESS_DENIED,SOURCE_AUTHORITY_MISMATCH"
    })
    void sharedAuthorizationRejectsUnprovenEvidence(String missing, String status, String diagnostic) throws IOException {
        var sample = new Sample(VALID);
        sample.authorization.changeEvidence = evidence -> {
            var proof = evidence.proof();
            if ("version".equals(missing)) {
                proof = new FormalSchedulingSource.Evidence(null, proof.approval(), proof.validFrom(), proof.expiresAt());
            }
            var authority = "authority".equals(missing)
                    ? new Authority("SYN-UNTRUSTED-AUTHORITY", evidence.authority().approverRole()) : evidence.authority();
            return new SourceEvidence(proof, authority, true, evidence.scope(), evidence.digest(),
                    evidence.dependencies(), "coverage".equals(missing) ? null : evidence.coverage(),
                    "revocation".equals(missing) ? null : evidence.lifecycle(),
                    evidence.sourceRef(), evidence.approvalRef());
        };

        reject(sample.integrate(noTransport()), status, diagnostic);
        assertEquals(0, sample.projections);
    }

    @Test void deniesAbsentOrFormalAuthorizationWithoutReadingOracleRows() throws IOException {
        var absent = new Sample(VALID);
        absent.authorization.revoke();
        reject(absent.integrate(noTransport()), "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertEquals(0, absent.projections);

        var formal = new Sample(VALID);
        reject(formal.validator().integrate(SESSION, Mode.FORMAL, new DynamicReplanFlow(noTransport()), BUDGET),
                "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        assertEquals(0, formal.manifestsRead);
        assertEquals(0, formal.projections);
    }

    @Test void givesRevocationPriorityOverAChangedVersionAndMissingProjection() throws IOException {
        var sample = new Sample(VALID);
        sample.afterProjection = () -> {
            sample.changeVersion("demands");
            sample.authorization.revoke();
            throw new SchedulerContractException("DATA_INCOMPLETE", "ORACLE_PROJECTION_MISSING", "$/projection");
        };
        reject(sample.integrate(noTransport()), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        assertEquals(2, sample.manifestsRead);
    }

    @ParameterizedTest
    @CsvSource({
            "absent,DATA_INCOMPLETE,SOURCE_EVIDENCE_MISSING",
            "unconfirmed,DATA_INCOMPLETE,SOURCE_COVERAGE_UNCONFIRMED",
            "expired,STALE_SNAPSHOT,SOURCE_EVIDENCE_INACTIVE",
            "revoked,STALE_SNAPSHOT,SOURCE_EVIDENCE_INACTIVE",
            "policy,STALE_SNAPSHOT,SOURCE_DEPENDENCY_CHANGED"
    })
    void refusesInvalidEvidenceBeforeProjection(String scenario, String status, String reason) throws IOException {
        var sample = new Sample(VALID);
        var proof = sample.evidence.get("observations");
        switch (scenario) {
            case "absent" -> sample.evidence.remove("demands");
            case "unconfirmed" -> sample.evidence.put("observations", new SourceEvidence(proof.proof(),
                    proof.authority(), true, SCOPE, proof.digest(), proof.dependencies(),
                    new Coverage("SYN-COVER", "1", false, 1), proof.lifecycle(), proof.sourceRef(), proof.approvalRef()));
            case "expired" -> sample.replaceProof("observations", proof.proof().revision(),
                    proof.proof().approval(), CAPTURE);
            case "revoked" -> sample.replaceProof("observations", proof.proof().revision(),
                    FormalSchedulingSource.Approval.REVOKED, proof.proof().expiresAt());
            case "policy" -> {
                var policy = sample.evidence.get("policy");
                sample.evidence.put("policy", new SourceEvidence(policy.proof(), policy.authority(), true, SCOPE,
                        policy.digest(), Map.of("ruleset", "SYN-REPLACED"), policy.coverage(),
                        policy.lifecycle(), policy.sourceRef(), policy.approvalRef()));
            }
            default -> fail("Unknown test scenario");
        }
        reject(sample.integrate(noTransport()), status, reason);
        assertEquals(0, sample.projections);
    }

    @ParameterizedTest
    @ValueSource(strings = {"demands", "observations", "locks", "baseline"})
    void rejectsBothTheInterruptedReadAndAnOldProjectionUnderTheNewVersion(String source) throws IOException {
        var sample = new Sample(VALID);
        sample.afterProjection = () -> sample.changeVersion(source);
        reject(sample.integrate(noTransport()), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");

        sample.afterProjection = () -> {};
        if ("baseline".equals(source)) {
            // Lock authority now references the new baseline; its own facts did not move with the pointer.
            var locks = sample.evidence.get("locks");
            sample.evidence.put("locks", new SourceEvidence(locks.proof(), locks.authority(), true, SCOPE,
                    locks.digest(), Map.of("baseline", "SYN-NEXT"), locks.coverage(), locks.lifecycle(),
                    locks.sourceRef(), locks.approvalRef()));
        }
        if ("demands".equals(source)) {
            var executions = sample.evidence.get("executions");
            sample.evidence.put("executions", new SourceEvidence(executions.proof(), executions.authority(), true,
                    SCOPE, executions.digest(), Map.of("demands", "SYN-NEXT"), executions.coverage(),
                    executions.lifecycle(), executions.sourceRef(), executions.approvalRef()));
        }
        reject(sample.integrate(noTransport()), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertEquals(2, sample.projections);
    }

    @Test void refusesDifferentCaptureIntervalsEvenWhenAllHashesMatch() throws IOException {
        var sample = new Sample(VALID);
        sample.clock.now = CAPTURE.plusSeconds(1);
        reject(sample.integrate(noTransport()), "STALE_SNAPSHOT", "SNAPSHOT_READ_WINDOW_MISMATCH");
    }

    @Test void refusesARehashedProjectionThatTheAuthorityDidNotCommit() throws IOException {
        var sample = new Sample(VALID);
        sample.mutate = draft -> ((ObjectNode) draft.at("/payload/facts/observations/visits/0"))
                .put("availableAtSec", 41);
        reject(sample.integrate(noTransport()), "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
    }

    @Test void refusesCrossSessionProjection() throws IOException {
        var sample = new Sample(VALID);
        sample.mutate = draft -> {
            ((ObjectNode) draft.at("/payload/facts")).put("sessionId", "SYN-OTHER");
            ((ObjectNode) draft.at("/payload/baseline")).put("sessionId", "SYN-OTHER");
        };
        reject(sample.integrate(noTransport()), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
    }

    @Test void refusesActualOccupancyOverCapacityBeforeTransport() throws IOException {
        var sample = new Sample(CAPACITY_CONFLICT);
        sample.mutate = OfflineOracleSnapshotIntegrationTest::overbookActualOccupancy;
        reject(sample.integrate(noTransport()), "FIXED_ASSIGNMENT_CONFLICT", "FIXED_CAPACITY_CONFLICT");
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void committedInputWithAMissingDirectedEdgeIsStillRejectedByStage05() throws IOException {
        var sample = new Sample(MISSING_EDGE);
        sample.mutate = draft -> ((ArrayNode) draft.at("/payload/facts/travelEdges")).remove(0);
        var calls = new AtomicInteger();
        var adapter = python();
        reject(sample.integrate((bytes, budget) -> {
            calls.incrementAndGet();
            return adapter.solve(bytes, budget);
        }), "DATA_INCOMPLETE", "DATA_INCOMPLETE");
        assertEquals(1, calls.get());
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void discardsAValidReplyIfAuthorizationIsRevokedAfterTransport() throws IOException {
        var sample = new Sample(VALID);
        var adapter = python();
        reject(sample.integrate((bytes, budget) -> {
            byte[] answer = adapter.solve(bytes, budget);
            assertEquals("CANDIDATE_READY", JSON.readTree(answer).path("outcome").textValue());
            sample.authorization.revoke();
            return answer;
        }), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
        assertEquals(4, sample.manifestsRead);
    }

    @Test void projectionFailuresRetainTheirDiagnosticsWhenAuthorizationIsStillValid() throws IOException {
        var sample = new Sample(VALID);
        sample.afterProjection = () -> {
            throw new SchedulerContractException("DATA_INCOMPLETE", "ORACLE_PROJECTION_MISSING", "$/projection");
        };
        reject(sample.integrate(noTransport()), "DATA_INCOMPLETE", "ORACLE_PROJECTION_MISSING");
        assertEquals(2, sample.manifestsRead);
    }

    @Test void catchesSourceChangesBetweenAssemblyAndTransport() throws IOException {
        var sample = new Sample(VALID);
        sample.afterManifest = () -> {
            if (sample.manifestsRead == 2) sample.changeVersion("observations");
        };
        reject(sample.integrate(noTransport()), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        assertEquals(3, sample.manifestsRead);
    }

    @Test void rechecksAuthorizationAfterTransportFailure() throws IOException {
        var sample = new Sample(VALID);
        reject(sample.integrate((bytes, budget) -> {
            sample.authorization.revoke();
            throw new IOException("Synthetic adapter failure");
        }), "ACCESS_DENIED", "FORMAL_SCOPE_CHANGED");
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void javaRejectsATransportReplyThatViolatesTheProjectedHardRule() throws IOException {
        var sample = new Sample(VALID);
        var adapter = python();
        reject(sample.integrate((bytes, budget) -> {
            var reply = JSON.readTree(adapter.solve(bytes, budget));
            assertEquals("CANDIDATE_READY", reply.path("outcome").textValue());
            // The completion at 40 plus the projected minimum lag of 10 requires a start >= 50.
            ((ObjectNode) reply.at("/assignments/0")).put("startSec", 49).put("endSec", 69);
            return JSON.writeValueAsBytes(reply);
        }), "CHECK_FAILED", "CHECK_FAILED");
    }

    @Test
    @EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
    void anExecutionEstimateThatExpiresDuringTransportInvalidatesTheReply() throws IOException {
        // Prepare the authority's fixed synthetic view before rehearsing the separate read.
        var trusted = JSON.readTree(OracleDynamicProjectionTest.preparedSnapshot(
                OfflineOracleSnapshotIntegrationTest::projectActualOccupancy));
        var sample = new Sample(new Pin(trusted.path("snapshotHash").textValue(), trusted.path("inputHash").textValue()));
        sample.mutate = OfflineOracleSnapshotIntegrationTest::projectActualOccupancy;
        var adapter = python();

        reject(sample.integrate((bytes, budget) -> {
            byte[] reply = adapter.solve(bytes, budget);
            assertEquals("CANDIDATE_READY", JSON.readTree(reply).path("outcome").textValue());
            sample.clock.now = CAPTURE.plusSeconds(15);
            return reply;
        }), "STALE_SNAPSHOT", "EXECUTION_ESTIMATE_INACTIVE");
    }

    private static void overbookActualOccupancy(ObjectNode draft) {
        projectActualOccupancy(draft);
        ((ObjectNode) draft.at("/payload/facts/offerings/0")).put("resourceDemand", 2);
    }

    private static void projectActualOccupancy(ObjectNode draft) {
        var facts = (ObjectNode) draft.at("/payload/facts");
        ((ObjectNode) facts.at("/tasks/0")).put("status", "IN_PROGRESS");
        ((ObjectNode) facts.at("/observations/tasks/0")).putNull("actualEndSec").put("expectedEndSec", 55);
        facts.putArray("fixedOccupancies").addObject().put("taskId", "9007199254740995")
                .put("offeringId", "61").put("startSec", 20).put("endSec", 55).put("lockKind", "ACTUAL");
    }

    private static SolverAdapter noTransport() {
        return (bytes, budget) -> fail("Rejected snapshot reached the synthetic transport");
    }

    static SolverAdapter python() {
        return PythonSubprocessSolverAdapter.isolatedScript(Path.of(System.getProperty("scheduler.dynamic.python")),
                Path.of("../scheduler-offline"), Path.of("dynamic_replan.py"), null,
                new PythonSubprocessSolverAdapter.Limits(512_000, 512_000, 32_000));
    }

    static void reject(IntegrationResult result, String outcome, String diagnostic) {
        assertEquals(outcome, result.outcome());
        assertEquals(diagnostic, result.diagnostic());
        assertEquals("NOT_PUBLISHED", result.publicationStatus());
        assertNull(result.receipt());
    }

    record Pin(String snapshot, String input) {}

    private static final class MutableClock extends Clock {
        Instant now = CAPTURE;

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return Clock.fixed(now, zone); }
        @Override public Instant instant() { return now; }
    }

    private static final class SyntheticAuthorization implements VisitScopeResolver {
        private final Principal principal = () -> "SYN-PRINCIPAL";
        private final Map<String, String> members = Map.of(
                OracleDynamicProjectionTest.PRIVATE_ID, OracleDynamicProjectionTest.SUBJECT_ALIAS);
        private final MutableClock clock;
        private final SourceEvidence template;
        private int generation = 1;
        private boolean authorized = true;
        private final Instant validUntil = CAPTURE.plusSeconds(30);
        private UnaryOperator<SourceEvidence> changeEvidence = UnaryOperator.identity();

        SyntheticAuthorization(MutableClock clock, SourceEvidence template) {
            this.clock = clock;
            this.template = template;
        }

        void revoke() {
            generation++;
            authorized = false;
        }

        void reissue() {
            generation++;
            authorized = true;
        }

        Grant grant() {
            return new Grant(template.scope(), principal.getName(), Integer.toString(generation), authorized,
                    CAPTURE.minusSeconds(5), validUntil);
        }

        SourceEvidence evidence(Grant grant) {
            var templateProof = template.proof();
            var proof = new FormalSchedulingSource.Evidence(grant.revision(), grant.authorized()
                    ? templateProof.approval() : FormalSchedulingSource.Approval.REVOKED,
                    templateProof.validFrom(), templateProof.expiresAt());
            var coverage = new Coverage(template.coverage().evidenceRef(), grant.revision(), true, members.size());
            var lifecycle = new Lifecycle(template.lifecycle().ref(), grant.revision(), null);
            return changeEvidence.apply(new SourceEvidence(proof, template.authority(), true, grant.scope(),
                    template.digest(), template.dependencies(), coverage, lifecycle, template.sourceRef(),
                    template.approvalRef()));
        }

        @Override public Optional<VisitReadScope> resolve(Principal requested) {
            var grant = grant();
            var now = clock.instant();
            if (requested != principal || !grant.authorized()
                    || now.isBefore(grant.validFrom()) || !now.isBefore(grant.validUntil())) {
                return Optional.empty();
            }
            return Optional.of(new VisitReadScope(grant.principalRef(), Map.of(grant.scope().sessionId(), members.keySet())));
        }

        Optional<Map<String, String>> aliases(String sessionId) {
            return resolve(principal).filter(scope -> scope.patients(sessionId).equals(members.keySet()))
                    .map(scope -> members);
        }
    }

    static final class Sample implements Source {
        Pin pin;
        final Map<String, SourceEvidence> evidence = new LinkedHashMap<>();
        final Map<String, Authority> authorities = new HashMap<>();
        final MutableClock clock = new MutableClock();
        Consumer<ObjectNode> mutate = draft -> {};
        Consumer<List<Map<String, Object>>> editTasks = tasks -> {};
        Function<OracleSchedulingReadRepository.Facts, Map<String, String>> demandSelection;
        BiConsumer<ObjectNode, OracleSchedulingReadRepository.Facts> liveProjection = (draft, facts) -> {};
        Runnable afterProjection = () -> {};
        Runnable afterManifest = () -> {};
        final SyntheticAuthorization authorization;
        Runnable onVisitRead = () -> {};
        Map<String, ?> visitParameters = Map.of();
        String projectedPatient = OracleDynamicProjectionTest.PRIVATE_ID;
        int projections;
        int manifestsRead;

        Sample(Pin pin) throws IOException {
            this.pin = pin;
            JsonNode stage05;
            try (var fixture = getClass().getResourceAsStream("/scheduler-demo-dynamic.json")) {
                stage05 = JSON.readTree(fixture).at("/0/steps/0/input/payload/facts");
            }
            var revisions = (ObjectNode) stage05.path("revisionVector").deepCopy();
            revisions.put("session", "7").put("ruleset", "3").put("calendar", "11");
            for (var row : stage05.path("sources")) {
                String kind = row.path("kind").textValue();
                var authority = new Authority("SYN-ORACLE-" + kind, "SYN-APPROVER");
                authorities.put(kind, authority);
                String dependency = REFERENCES.get(kind);
                var proof = new FormalSchedulingSource.Evidence(revisions.path(kind).textValue(),
                        FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, CAPTURE.minusSeconds(2), CAPTURE.plusSeconds(20));
                evidence.put(kind, new SourceEvidence(proof, authority, true, SCOPE, row.path("contentHash").textValue(),
                        dependency == null ? Map.of() : Map.of(dependency, revisions.path(dependency).textValue()),
                        new Coverage("SYN-COVER-" + kind, "1", true, "locks".equals(kind) ? 0 : 1),
                        new Lifecycle(row.path("revocationRef").textValue(), "1", null),
                        row.path("sourceRef").textValue(), "SYN-APPROVAL"));
            }
            authorization = new SyntheticAuthorization(clock, evidence.remove("scope"));
        }

        void changeVersion(String kind) {
            var existing = evidence.get(kind).proof();
            replaceProof(kind, "SYN-NEXT", existing.approval(), existing.expiresAt());
        }

        void replaceProof(String kind, String revision, FormalSchedulingSource.Approval approval, Instant expires) {
            var previous = evidence.get(kind);
            var proof = new FormalSchedulingSource.Evidence(revision, approval, previous.proof().validFrom(), expires);
            evidence.put(kind, new SourceEvidence(proof, previous.authority(), true, SCOPE, previous.digest(),
                    previous.dependencies(), previous.coverage(), previous.lifecycle(), previous.sourceRef(),
                    previous.approvalRef()));
        }

        @Override public Manifest current(String sessionId) {
            manifestsRead++;
            if (!SCOPE.sessionId().equals(sessionId)) return null;

            var grant = authorization.grant();
            var sources = new LinkedHashMap<>(evidence);
            sources.put("scope", authorization.evidence(grant));
            for (String kind : List.of("session", "observations")) {
                var row = sources.get(kind);
                sources.put(kind, new SourceEvidence(row.proof(), row.authority(), row.synthetic(), row.scope(),
                        row.digest(), Map.of("scope", grant.revision()), row.coverage(), row.lifecycle(),
                        row.sourceRef(), row.approvalRef()));
            }

            var manifest = new Manifest(grant, pin.snapshot(), pin.input(), sources);
            afterManifest.run();
            return manifest;
        }

        @Override public byte[] read(String sessionId, Manifest expected) {
            assertEquals(SESSION, sessionId);
            assertEquals(SCOPE, expected.grant().scope());
            projections++;
            try {
                Consumer<Map<String, ?>> visitRead = parameters -> {
                    visitParameters = Map.copyOf(parameters);
                    onVisitRead.run();
                };
                byte[] bytes = project(visitRead);
                afterProjection.run();
                return bytes;
            } catch (IOException failure) {
                throw new UncheckedIOException(failure);
            }
        }

        byte[] project(Consumer<Map<String, ?>> visitRead) throws IOException {
            Function<OracleSchedulingReadRepository.Facts, Map<String, String>> selection = demandSelection == null
                    ? OracleDynamicProjectionTest::selectedFixtureTasks : demandSelection;
            return OracleDynamicProjectionTest.preparedSnapshot(mutate, authorization::aliases, visitRead,
                    projectedPatient, editTasks, selection, liveProjection);
        }

        Optional<String> authorizedAlias(String patient) {
            return authorization.aliases(SESSION).map(aliases -> aliases.get(patient));
        }

        void advanceClock(Instant now) {
            clock.now = now;
        }

        OfflineEvidenceSnapshotValidator validator() {
            return new OfflineEvidenceSnapshotValidator(clock, this, authorities);
        }

        IntegrationResult integrate(SolverAdapter adapter) {
            return validator().integrate(SESSION, Mode.SYNTHETIC, new DynamicReplanFlow(adapter), BUDGET);
        }
    }
}

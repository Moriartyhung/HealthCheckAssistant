package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.FormalSchedulingSource;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Authority;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Coverage;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Grant;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Lifecycle;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Manifest;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Mode;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.Scope;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerTimeBounds;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.Decision;
import com.healthcheckassistant.v2.scheduling.oracle.OracleDemandSelectionReconciler.EntryRef;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.DemandVerification;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.Estimate;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.ReadEvidence;
import com.healthcheckassistant.v2.scheduling.oracle.OracleExecutionSnapshotService.Termination;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.EndedTaskWindow;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.TerminatedTaskWindow;
import com.healthcheckassistant.v2.scheduling.oracle.OracleStage05DraftProjection.TravelSelection;
import com.healthcheckassistant.v2.scheduling.oracle.SyntheticSourceRegistry.Token;
import com.healthcheckassistant.v2.visit.VisitScopeResolver;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.security.Principal;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.number;

/**
 * 06D-2 Option 1: assembles a complete SYNTHETIC Stage 05 draft from the {@link SyntheticSourceRegistry} and one
 * Oracle read, following the 06C-1 common-read-view protocol as far as Option 1 allows:
 *
 * <ol>
 *   <li>first read of all eleven registry tokens (missing, revoked, expired or altered refuses);</li>
 *   <li>the existing evidence-gated execution read ({@link OracleExecutionSnapshotService}): Oracle facts in one
 *       read-only transaction, its own before/after recheck of the scope, demand and execution proofs, which are
 *       built from the registry on every call;</li>
 *   <li>the full projection, observation expiry, revision binding and {@link OracleStage05DraftProjection#prepare};</li>
 *   <li>second read of all eleven tokens, which must equal the first (a changed, revoked or restored-ABA source refuses).</li>
 * </ol>
 *
 * <p><b>Consistency claim:</b> {@value #CONSISTENCY}. The registry is not an Oracle object, so the synthetic sources and
 * the Oracle facts are <i>not</i> read at one Oracle SCN; the double read only proves that no registry token changed
 * while the Oracle transaction ran. Every content must be SYNTHETIC_TEST_ONLY; FORMAL is refused. The result is never
 * published.</p>
 */
public final class SyntheticSnapshotAssembler {
    public static final String CONSISTENCY =
            "CROSS_SOURCE_DOUBLE_READ / ORACLE_FACTS_SINGLE_READ_ONLY_TRANSACTION / NOT_SINGLE_SCN";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter WIRE = DateTimeFormatter.ofPattern("uuuu-MM-dd'T'HH:mm:ssxxx");
    private static final String PATH = "sources";
    /** Content marker of a synthetic value that is proposed but not yet approved by the developer. */
    public static final String PROPOSED = "PROPOSED_PENDING_APPROVAL";

    /**
     * Fixed configuration of one synthetic scope; authorities verify the scope, demand and execution tokens.
     * {@code allowProposed} admits contents marked {@value #PROPOSED}; off by default, so an unapproved synthetic value
     * refuses {@code POLICY_UNRESOLVED / SOURCE_UNAPPROVED} unless a test explicitly opts in and labels its result.
     */
    public record Config(String sessionId, Scope scope, Map<String, Authority> authorities, boolean allowProposed) {
        public Config {
            Objects.requireNonNull(sessionId);
            Objects.requireNonNull(scope);
            authorities = Map.copyOf(authorities);
        }

        public Config(String sessionId, Scope scope, Map<String, Authority> authorities) {
            this(sessionId, scope, authorities, false);
        }
    }

    public record Snapshot(Map<String, Token> tokens, ObjectNode draft, byte[] prepared, String snapshotHash,
                           String inputHash, String baselineResultHash, String revisionHash, Instant capturedAt,
                           int capturedSec, String epochAt, int baselineOutOfScope, Map<String, String> derivedWindows,
                           List<String> proposedKinds, String consistency) {
        public Snapshot {
            tokens = Map.copyOf(tokens);
            derivedWindows = Map.copyOf(derivedWindows);
            proposedKinds = List.copyOf(proposedKinds);
            draft = draft.deepCopy();
            prepared = prepared.clone();
        }

        @Override public byte[] prepared() { return prepared.clone(); }

        @Override public ObjectNode draft() { return draft.deepCopy(); }

        @Override public String toString() { return "SyntheticSnapshot[SYNTHETIC_TEST_ONLY, " + consistency + "]"; }
    }

    private final SyntheticSourceRegistry registry;
    private final OracleSchedulingReadRepository repository;
    private final VisitScopeResolver resolver;
    private final Config config;

    public SyntheticSnapshotAssembler(SyntheticSourceRegistry registry, OracleSchedulingReadRepository repository,
                                      VisitScopeResolver resolver, Config config) {
        this.registry = Objects.requireNonNull(registry);
        this.repository = Objects.requireNonNull(repository);
        this.resolver = Objects.requireNonNull(resolver);
        this.config = Objects.requireNonNull(config);
    }

    public Snapshot assemble(Principal principal, Mode mode) {
        check(mode == Mode.SYNTHETIC, "ACCESS_DENIED", "FORMAL_SCOPE_UNAVAILABLE");
        var first = registry.currentAll();
        var contents = new LinkedHashMap<String, JsonNode>();
        first.forEach((kind, token) -> contents.put(kind, registry.content(token)));
        var proposed = new ArrayList<String>();
        contents.forEach((kind, content) -> {
            if (PROPOSED.equals(content.path("status").textValue())) proposed.add(kind);
        });
        check(proposed.isEmpty() || config.allowProposed(), "POLICY_UNRESOLVED", "SOURCE_UNAPPROVED");
        bindOracleTokens(first, contents);
        Instant captured = registry.clock().instant();

        var service = new OracleExecutionSnapshotService(repository, resolver, this::evidence, registry.clock(),
                config.authorities(), demandVerification());
        var execution = service.read(principal, config.sessionId(), Mode.SYNTHETIC);
        var facts = execution.facts();

        var header = facts.session();
        String starts = OracleSchedulingReadRepository.string(header, "STARTS_AT");
        String ends = OracleSchedulingReadRepository.string(header, "ENDS_AT");
        String region = OracleSchedulingReadRepository.string(header, "TIMEZONE_REGION");
        check(starts != null && ends != null && region != null, "DATA_INCOMPLETE", "SESSION_WINDOW_MISSING");
        var epoch = SchedulerTimeBounds.timestamp(starts);
        int horizon = seconds(epoch.toInstant(), SchedulerTimeBounds.timestamp(ends).toInstant());
        int capturedSec = seconds(epoch.toInstant(), captured);
        check(capturedSec >= 0 && capturedSec <= horizon, "INPUT_INVALID", "TIME_WINDOW_INVALID");

        var scopedTasks = new HashSet<String>();
        for (var task : facts.rows().get(OracleSchedulingReadRepository.Relation.TASKS)) {
            scopedTasks.add(number(task, "TASK_ID"));
        }
        var scopedVisits = new HashSet<String>();
        for (var visit : facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS)) {
            scopedVisits.add(number(visit, "VISIT_ID"));
        }

        var baselineContent = contents.get("baseline");
        var assignments = JSON.createArrayNode();
        int outOfScope = 0;
        check(baselineContent.path("assignments").isArray(), "DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");
        for (var row : baselineContent.path("assignments")) {
            if (scopedTasks.contains(row.path("taskId").textValue())) assignments.add(row.deepCopy());
            else outOfScope++;
        }

        var policy = contents.get("policy");
        var due = new LinkedHashMap<String, Integer>();
        policy.path("visitDueSec").fields().forEachRemaining(entry -> {
            if (scopedVisits.contains(entry.getKey())) {
                check(entry.getValue().isInt(), "INPUT_INVALID", "TIME_WINDOW_INVALID");
                due.put(entry.getKey(), entry.getValue().intValue());
            }
        });
        check(due.keySet().equals(scopedVisits), "DATA_INCOMPLETE", "BASELINE_ASSIGNMENT_MISSING");
        check("LATEST_VALID_OBSERVATION".equals(policy.path("departure").textValue()),
                "POLICY_UNRESOLVED", "DEPARTURE_POLICY_UNRESOLVED");
        check("HARD_PRECEDENCE_PER_VISIT_OCCURRENCE".equals(policy.path("ruleExpansion").textValue()),
                "POLICY_UNRESOLVED", "RULE_EXPANSION_UNRESOLVED");
        var travel = "SYNTHETIC_MAX".equals(contents.get("travel").path("selection").textValue())
                ? TravelSelection.SYNTHETIC_MAX : TravelSelection.NONE;
        var ended = "SYNTHETIC_VERIFIED_HISTORY".equals(policy.path("endedTaskWindow").textValue())
                ? EndedTaskWindow.SYNTHETIC_VERIFIED_HISTORY : EndedTaskWindow.REQUIRED;
        var terminated = "SYNTHETIC_VERIFIED_TERMINATION".equals(policy.path("terminatedTaskWindow").textValue())
                ? TerminatedTaskWindow.SYNTHETIC_VERIFIED_TERMINATION : TerminatedTaskWindow.REQUIRED;

        var template = template(first, contents, epoch, ZoneId.of(region), horizon, captured, capturedSec);
        var supplement = new OracleStage05DraftProjection.Supplement(template, SyntheticSnapshotAssembler::expand,
                (visitId, observedAtSec) -> observedAtSec, assignments, due, travel, ended, terminated);
        var draft = OracleStage05DraftProjection.project(execution, supplement);

        int validity = contents.get("observations").path("validitySec").asInt(-1);
        requireObservationsActive(draft, validity, capturedSec);
        requireReplanPreconditions(draft, facts, policy);
        addSameLocationTravel(draft, contents.get("travel"));
        var derived = derivedWindows(draft, facts);
        var vector = draft.at("/payload/facts/revisionVector");
        for (var entry : first.entrySet()) {
            check(entry.getValue().revision().equals(vector.path(entry.getKey()).textValue()),
                    "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
        }

        byte[] prepared = OracleStage05DraftProjection.prepare(draft);
        var second = registry.currentAll();
        check(first.equals(second), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");

        JsonNode request;
        try {
            request = JSON.readTree(prepared);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return new Snapshot(first, draft, prepared, request.path("snapshotHash").textValue(),
                request.path("inputHash").textValue(), request.at("/payload/baseline/baselineResultHash").textValue(),
                SchedulerContractHashes.hash(request.at("/payload/facts/revisionVector")), captured, capturedSec,
                epoch.format(WIRE), outOfScope, derived, proposed, CONSISTENCY);
    }

    /**
     * The live evidence for {@link DynamicReplanFlow#solve}: the snapshot's revision hash only while every registry
     * token is still exactly the one assembled; otherwise a value that cannot match, so the flow refuses
     * {@code STALE_SNAPSHOT}. Time is the registry's synthetic clock.
     */
    public Supplier<DynamicReplanFlow.SnapshotEvidence> live(Snapshot snapshot) {
        Objects.requireNonNull(snapshot);
        var epoch = SchedulerTimeBounds.timestamp(snapshot.epochAt()).toInstant();
        return () -> {
            int now = seconds(epoch, registry.clock().instant());
            String revisionHash;
            try {
                revisionHash = registry.currentAll().equals(snapshot.tokens()) ? snapshot.revisionHash() : "SOURCE_VERSION_CHANGED";
            } catch (SchedulerContractException inactive) {
                revisionHash = inactive.code();
            }
            return new DynamicReplanFlow.SnapshotEvidence(snapshot.inputHash(), revisionHash, now, true);
        };
    }

    /**
     * OBS-SYN-501 rule (SYNTHETIC_TEST_ONLY): a location observation is usable while
     * {@code observedAtSec + validitySec > capturedSec} (half-open). This is the position observation's validity, not
     * an execution estimate's, which the gated execution read judges separately.
     */
    static void requireObservationsActive(JsonNode draft, int validitySec, int capturedSec) {
        check(validitySec > 0, "POLICY_UNRESOLVED", "OBSERVATION_POLICY_UNRESOLVED");
        for (var observed : draft.at("/payload/facts/observations/visits")) {
            check(observed.path("observedAtSec").intValue() + validitySec > capturedSec,
                    "DATA_INCOMPLETE", "OBSERVATION_EVIDENCE_EXPIRED");
        }
    }

    /**
     * POLICY-SYN-501-R2 precondition (SYNTHETIC_TEST_ONLY): a SELECTED PENDING task may be re-planned only when the policy
     * names {@code CHECKED_IN_ARRIVED_VALID_OBSERVATION} and its visit is CHECKED_IN in Oracle, has an ARRIVED event and
     * a valid location observation in the draft. Without pending work nothing is required.
     */
    private static void requireReplanPreconditions(JsonNode draft, OracleSchedulingReadRepository.Facts facts,
                                                   JsonNode policy) {
        var pendingVisits = new HashSet<String>();
        for (var task : draft.at("/payload/facts/tasks")) {
            if ("PENDING".equals(task.path("status").textValue())
                    && "SELECTED".equals(task.path("selectionDecision").textValue())) {
                pendingVisits.add(task.path("visitId").textValue());
            }
        }
        if (pendingVisits.isEmpty()) return;
        check("CHECKED_IN_ARRIVED_VALID_OBSERVATION".equals(policy.path("replanPrecondition").textValue()),
                "POLICY_UNRESOLVED", "REPLAN_PRECONDITION_UNRESOLVED");
        var observed = new HashSet<String>();
        for (var row : draft.at("/payload/facts/observations/visits")) observed.add(row.path("visitId").textValue());
        for (String visitId : pendingVisits) {
            boolean checkedIn = facts.rows().get(OracleSchedulingReadRepository.Relation.VISITS).stream()
                    .anyMatch(v -> visitId.equals(number(v, "VISIT_ID")) && "CHECKED_IN".equals(v.get("STATUS")));
            boolean arrived = facts.rows().get(OracleSchedulingReadRepository.Relation.EVENTS).stream()
                    .anyMatch(e -> visitId.equals(number(e, "VISIT_ID")) && "ARRIVED".equals(e.get("EVENT_TYPE")));
            check(checkedIn && arrived && observed.contains(visitId), "DATA_INCOMPLETE", "REPLAN_PRECONDITION_UNMET");
        }
    }

    /**
     * Same-location travel. Oracle has no L-to-L rows; the Stage 05 route model needs one for every location a visit
     * may stay at. Only {@code "sameLocation":"ZERO"} in the travel content adds 0-second self edges (never over an
     * Oracle edge); otherwise nothing is added and the solver decides whether the facts suffice.
     */
    private static void addSameLocationTravel(ObjectNode draft, JsonNode travel) {
        String mode = travel.path("sameLocation").textValue();
        if (mode == null) return;
        check("ZERO".equals(mode), "POLICY_UNRESOLVED", "TRAVEL_SELECTION_UNRESOLVED");
        var facts = draft.at("/payload/facts");
        var locations = new java.util.TreeSet<String>();
        for (var offer : facts.path("offerings")) locations.add(offer.path("locationId").textValue());
        for (var row : facts.at("/observations/visits")) locations.add(row.path("locationId").textValue());
        var profiles = new java.util.TreeSet<String>();
        for (var visit : facts.path("visits")) profiles.add(visit.path("mobilityProfile").textValue());
        var edges = (ArrayNode) facts.path("travelEdges");
        var existing = new HashSet<String>();
        for (var edge : edges) {
            existing.add(edge.path("fromLocationId").textValue() + "|" + edge.path("toLocationId").textValue() + "|"
                    + edge.path("mobilityProfile").textValue());
        }
        for (String location : locations) {
            for (String profile : profiles) {
                if (existing.add(location + "|" + location + "|" + profile)) {
                    edges.addObject().put("fromLocationId", location).put("toLocationId", location)
                            .put("mobilityProfile", profile).put("selectedSec", 0);
                }
            }
        }
    }

    /**
     * Tasks whose wire window was derived by an approved synthetic policy, so no reader mistakes it for an allowed
     * exam window: {@code VERIFIED_EXECUTION_HISTORY} (COMPLETED) or {@code VERIFIED_TERMINATION_POINT} (SKIPPED).
     */
    private static Map<String, String> derivedWindows(JsonNode draft, OracleSchedulingReadRepository.Facts facts) {
        var withoutWindow = new HashSet<String>();
        for (var task : facts.rows().get(OracleSchedulingReadRepository.Relation.TASKS)) {
            if (task.get("EARLIEST_START_AT") == null && task.get("LATEST_END_AT") == null) {
                withoutWindow.add(number(task, "TASK_ID"));
            }
        }
        var result = new java.util.TreeMap<String, String>();
        for (var task : draft.at("/payload/facts/tasks")) {
            String id = task.path("taskId").textValue();
            if (!withoutWindow.contains(id)) continue;
            String status = task.path("status").textValue();
            result.put(id, "COMPLETED".equals(status) ? "VERIFIED_EXECUTION_HISTORY" : "VERIFIED_TERMINATION_POINT");
        }
        return result;
    }

    // ------------------------------------------------------------------ full 11-kind proof, existing validator

    /**
     * The existing complete validator ({@link OfflineEvidenceSnapshotValidator}) over this registry: its
     * {@code current} is the eleven-kind manifest of {@link #manifest}; its {@code read} re-runs the whole assembly
     * (first token read, Oracle read-only transaction, projection, second token read), whose bytes must reproduce the
     * pinned snapshot hashes. No parallel validation: refusals are the validator's own diagnostics.
     */
    public OfflineEvidenceSnapshotValidator validator(Principal principal, Snapshot pinned) {
        Objects.requireNonNull(principal);
        Objects.requireNonNull(pinned);
        var source = new OfflineEvidenceSnapshotValidator.Source() {
            @Override public Manifest current(String sessionId) {
                check(config.sessionId().equals(sessionId), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
                return manifest(pinned);
            }

            @Override public byte[] read(String sessionId, Manifest expected) {
                check(config.sessionId().equals(sessionId), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
                return assemble(principal, Mode.SYNTHETIC).prepared();
            }
        };
        return new OfflineEvidenceSnapshotValidator(registry.clock(), source, config.authorities());
    }

    public OfflineEvidenceSnapshotValidator.Receipt validate(Principal principal, Snapshot pinned) {
        return validator(principal, pinned).validate(config.sessionId(), Mode.SYNTHETIC);
    }

    public OfflineEvidenceSnapshotValidator.IntegrationResult integrate(Principal principal, Snapshot pinned,
                                                                       DynamicReplanFlow stage05, Duration budget) {
        return validator(principal, pinned).integrate(config.sessionId(), Mode.SYNTHETIC, stage05, budget);
    }

    /**
     * Eleven {@link SourceEvidence} built from the current registry tokens and their contents:
     * <ul>
     *   <li>proof revision, validity, lifecycle (ref + issueSeq.revocationGeneration), sourceRef: the token's;</li>
     *   <li>digest: the same content binding as the wire source row (demands commitment, executions facts digest,
     *       otherwise the token's JCS content digest);</li>
     *   <li>dependencies: exactly the content's {@code dependsOn} declaration; the validator checks each against the
     *       target's actual revision and the contract's required edges;</li>
     *   <li>coverage: the content's {@code coverage} declaration, complete only when its member count equals what the
     *       pinned snapshot actually holds for that source ({@link #covered}).</li>
     * </ul>
     */
    Manifest manifest(Snapshot pinned) {
        var tokens = registry.currentAll();
        var contents = new LinkedHashMap<String, JsonNode>();
        tokens.forEach((kind, token) -> contents.put(kind, registry.content(token)));
        var scope = tokens.get("scope");
        var grant = new Grant(config.scope(), contents.get("scope").path("principal").textValue(), scope.revision(), true,
                scope.validFrom(), scope.validUntil());
        var sources = new LinkedHashMap<String, SourceEvidence>();
        for (String kind : SyntheticSourceRegistry.KINDS) {
            var token = tokens.get(kind);
            var content = contents.get(kind);
            var authority = config.authorities().get(kind);
            check(authority != null && authority.id().equals(token.authorityId()), "ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH");
            check(config.scope().scopeRef().equals(token.scopeRef()), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            String digest = switch (kind) {
                case "executions" -> text(content, "factsDigest");
                case "demands" -> commitment(content, token.revision());
                default -> token.contentDigest();
            };
            var dependencies = new java.util.TreeMap<String, String>();
            content.path("dependsOn").fields().forEachRemaining(e -> dependencies.put(e.getKey(), e.getValue().textValue()));
            int counted = covered(kind, pinned);
            var declared = content.path("coverage");
            boolean complete = declared.path("complete").asBoolean(false) && declared.path("members").isInt()
                    && declared.path("members").intValue() == counted;
            sources.put(kind, new SourceEvidence(new FormalSchedulingSource.Evidence(token.revision(),
                    FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, token.validFrom(), token.validUntil()),
                    authority, true, config.scope(), digest, dependencies,
                    new Coverage(token.sourceRef() + ":coverage", token.revision() + "@" + token.issueSeq(), complete, counted),
                    new Lifecycle(lifecycleRef(token), token.issueSeq() + "." + token.revocationGeneration(), null),
                    token.sourceRef(), token.sourceRef() + ":approval"));
        }
        return new Manifest(grant, pinned.snapshotHash(), pinned.inputHash(), sources);
    }

    /** Members of each source actually present in the pinned snapshot (the coverage the declaration must match). */
    static int covered(String kind, Snapshot pinned) {
        var payload = pinned.draft().path("payload");
        var facts = payload.path("facts");
        return switch (kind) {
            case "baseline" -> payload.at("/baseline/assignments").size() + pinned.baselineOutOfScope();
            case "session", "scope" -> facts.path("visits").size();
            case "ruleset" -> facts.path("offerings").size();
            case "calendar" -> facts.path("capacityWindows").size() + facts.path("offerWindows").size();
            case "demands", "executions" -> facts.path("tasks").size();
            case "observations" -> facts.at("/observations/visits").size();
            case "locks" -> facts.path("locks").size();
            case "travel" -> facts.path("travelEdges").size();
            case "policy" -> payload.at("/objectivePolicy/visitDueSec").size();
            default -> throw new SchedulerContractException("INPUT_INVALID", "SOURCE_KIND_UNSUPPORTED", PATH);
        };
    }

    /** What the synthetic execution authority commits to: the 06D-5B digest of the read and the content's estimates. */
    static String executionDigest(OracleSchedulingReadRepository.ExecutionRead read, JsonNode executionsContent) {
        return OracleExecutionProjection.digest(read, estimates(executionsContent), terminations(executionsContent));
    }

    // ------------------------------------------------------------------ trusted evidence, rebuilt per call

    private Optional<ReadEvidence> evidence(Principal principal, String purpose, String sessionId) {
        check(config.sessionId().equals(sessionId), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        var scope = registry.current("scope");
        var demands = registry.current("demands");
        var executions = registry.current("executions");
        var session = registry.current("session");
        var ruleset = registry.current("ruleset");
        var scopeContent = registry.content(scope);
        var demandContent = registry.content(demands);
        var executionContent = registry.content(executions);
        var version = version(registry.content(session));

        var aliases = new LinkedHashMap<String, String>();
        scopeContent.path("subjects").fields().forEachRemaining(e -> aliases.put(e.getKey(), e.getValue().textValue()));
        check(!aliases.isEmpty() && config.scope().scopeRef().equals(scope.scopeRef()),
                "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        var grant = new Grant(config.scope(), scopeContent.path("principal").textValue(), scope.revision(), true,
                scope.validFrom(), scope.validUntil());
        var proofs = new LinkedHashMap<String, SourceEvidence>();
        proofs.put("scope", proof(scope, scope.contentDigest(), aliases.size(), Map.of()));
        proofs.put("demands", proof(demands, commitment(demandContent, demands.revision()),
                requirementCount(demandContent), Map.of("ruleset", ruleset.revision())));
        proofs.put("executions", proof(executions, text(executionContent, "factsDigest"),
                executionContent.path("taskCount").asInt(-1), Map.of("demands", demands.revision())));
        return Optional.of(new ReadEvidence(new Manifest(grant, null, null, proofs), version, aliases,
                estimates(executionContent), terminations(executionContent)));
    }

    private SourceEvidence proof(Token token, String digest, int count, Map<String, String> dependencies) {
        var authority = config.authorities().get(token.kind());
        check(authority != null && authority.id().equals(token.authorityId()), "ACCESS_DENIED", "SOURCE_AUTHORITY_MISMATCH");
        check(config.scope().scopeRef().equals(token.scopeRef()), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
        return new SourceEvidence(new FormalSchedulingSource.Evidence(token.revision(),
                FormalSchedulingSource.Approval.SYNTHETIC_TEST_ONLY, token.validFrom(), token.validUntil()),
                authority, true, config.scope(), digest, dependencies,
                new Coverage(token.sourceRef(), token.revision(), true, count),
                new Lifecycle(lifecycleRef(token), token.issueSeq() + "." + token.revocationGeneration(), null),
                token.sourceRef(), token.sourceRef() + ":approval");
    }

    /** The 06D-6B demand gate, built only from the current demands token's content. */
    private DemandVerification demandVerification() {
        DemandSource catalog = new DemandSource() {
            @Override public Optional<DemandSource.Snapshot> resolve(DemandSource.Query query) { return Optional.empty(); }

            @Override public DemandSource.Resolution check(DemandSource.Query query) {
                var token = registry.current("demands");
                var content = registry.content(token);
                var patient = content.path("patients").path(query.patientId());
                var ruleset = registry.current("ruleset");
                if (!patient.isObject() || !OracleDemandSelectionReconciler.reference(new EntryRef(
                        text(content, "manifestId"), patient.path("entryNo").asInt()), token.revision()).equals(query.reference())) {
                    return new DemandSource.Resolution(null, "DEMAND_SOURCE_UNAVAILABLE", null);
                }
                return new DemandSource.Resolution(new DemandSource.Snapshot(query.reference(), token.revision(), text(content, "entryHash"),
                        config.sessionId(), config.scope().rulesetId(), query.versionCode(), ruleset.revision(),
                        query.patientId(), true, requirements(patient)), null, text(content, "catalogHash"));
            }
        };
        OracleDemandSelectionReconciler.SelectionSource selections = (sessionId, subjectRef, revision) -> {
            var token = registry.current("demands");
            if (!token.revision().equals(revision) || !config.sessionId().equals(sessionId)) return Optional.empty();
            var content = registry.content(token);
            for (var patient : content.path("patients")) {
                if (subjectRef.equals(patient.path("subjectRef").textValue())) return Optional.of(decisions(patient, revision));
            }
            return Optional.empty();
        };
        return new DemandVerification(new OracleDemandSelectionReconciler(catalog, selections),
                (principal, purpose, sessionId) -> {
                    var content = registry.content(registry.current("demands"));
                    var entries = new LinkedHashMap<String, EntryRef>();
                    content.path("patients").fields().forEachRemaining(e -> entries.put(e.getKey(),
                            new EntryRef(text(content, "manifestId"), e.getValue().path("entryNo").asInt())));
                    return Optional.of(entries);
                });
    }

    private static List<ExamRequirement> requirements(JsonNode patient) {
        var result = new ArrayList<ExamRequirement>();
        for (var row : patient.path("requirements")) result.add(requirement(row));
        return result;
    }

    private static ExamRequirement requirement(JsonNode row) {
        return new ExamRequirement(row.path("examCode").textValue(), row.path("occurrenceNo").textValue(),
                row.path("variantCode").textValue(), row.path("required").booleanValue(),
                row.path("earliestStartAt").textValue(), row.path("latestEndAt").textValue());
    }

    private static List<Decision> decisions(JsonNode patient, String revision) {
        var result = new ArrayList<Decision>();
        for (var row : patient.path("requirements")) {
            result.add(new Decision(requirement(row), row.path("taskId").textValue(), row.path("decision").textValue(),
                    row.path("evidenceRef").textValue(), revision));
        }
        return result;
    }

    private static int requirementCount(JsonNode content) {
        int count = 0;
        for (var patient : content.path("patients")) count += patient.path("requirements").size();
        return count;
    }

    /** The 06D-6A commitment over the content's decisions, in checklist order. */
    private static String commitment(JsonNode content, String revision) {
        var root = JSON.createObjectNode().put("catalogHash", text(content, "catalogHash"));
        var choices = root.putArray("choices");
        for (var patient : content.path("patients")) {
            for (var row : patient.path("requirements")) {
                choices.addObject().put("taskId", row.path("taskId").textValue())
                        .put("decision", row.path("decision").textValue())
                        .put("evidenceRef", row.path("evidenceRef").textValue()).put("revision", revision);
            }
        }
        return SchedulerContractHashes.hash(root);
    }

    private static Map<String, Estimate> estimates(JsonNode content) {
        var result = new LinkedHashMap<String, Estimate>();
        for (var row : content.path("estimates")) {
            String attempt = row.path("attemptId").textValue();
            String until = row.path("validUntil").textValue();
            result.put(attempt, new Estimate(attempt, row.path("offeringId").textValue(),
                    row.path("observedAt").textValue(), row.path("expectedEndAt").textValue(),
                    until == null ? null : SchedulerTimeBounds.timestamp(until).toInstant(),
                    row.path("sourceRef").textValue(), row.path("methodRef").textValue()));
        }
        return result;
    }

    private static Map<String, Termination> terminations(JsonNode content) {
        var result = new LinkedHashMap<String, Termination>();
        content.path("terminations").fields().forEachRemaining(e -> result.put(e.getKey(), new Termination(
                e.getValue().path("state").textValue(), e.getValue().path("occurredAt").textValue(),
                e.getValue().path("reason").textValue(), e.getValue().path("sourceRef").textValue())));
        return result;
    }

    // ------------------------------------------------------------------ Oracle version binding

    private static OracleSchedulingReadRepository.Version version(JsonNode session) {
        var v = session.path("oracleVersion");
        return new OracleSchedulingReadRepository.Version(v.path("rulesetId").textValue(),
                v.path("sessionRowVersion").textValue(), v.path("stateRev").textValue(), v.path("calendarRev").textValue(),
                v.path("calendarRowVersion").textValue(), v.path("rulesetRowVersion").textValue());
    }

    /** session, ruleset and calendar tokens must name exactly the Oracle version the read is pinned to. */
    private static void bindOracleTokens(Map<String, Token> tokens, Map<String, JsonNode> contents) {
        var version = version(contents.get("session"));
        check(version.valid(), "DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
        check(tokens.get("session").revision().equals(version.sessionRowVersion())
                        && tokens.get("ruleset").revision().equals(version.rulesetRowVersion())
                        && tokens.get("calendar").revision().equals(version.calendarRev())
                        && version.rulesetRowVersion().equals(contents.get("ruleset").path("rulesetRowVersion").textValue())
                        && version.calendarRev().equals(contents.get("calendar").path("activeCalRev").textValue()),
                "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
    }

    // ------------------------------------------------------------------ Stage 05 template from the registry

    private ObjectNode template(Map<String, Token> tokens, Map<String, JsonNode> contents, OffsetDateTime epoch,
                                ZoneId zone, int horizon, Instant captured, int capturedSec) {
        var policy = contents.get("policy");
        var baseline = contents.get("baseline");
        var lockContent = contents.get("locks");
        var locks = lockContent.path("locks");
        check(locks.isArray(), "DATA_INCOMPLETE", "LOCK_EVIDENCE_MISSING");
        // LOCK-SYN-501-R1 is an explicit empty set. A non-empty lock set is projected only when its content names the
        // SYNTHETIC_MANUAL_LOCK form; the Stage 05 contract then judges it (baseline match, capacity, windows).
        check(locks.isEmpty() || "SYNTHETIC_MANUAL_LOCK".equals(lockContent.path("lockPolicy").textValue()),
                "POLICY_UNRESOLVED", "LOCK_POLICY_UNRESOLVED");

        var root = JSON.createObjectNode();
        root.put("contractVersion", text(policy, "contractVersion")).put("hashProfile", text(policy, "hashProfile"))
                .put("correlationId", "SYN-" + config.sessionId() + "-" + capturedSec)
                .put("snapshotId", "SYN-SNAPSHOT-" + config.sessionId() + "-" + capturedSec);
        var payload = root.putObject("payload").put("executionMode", "DYNAMIC_REPLAN");
        payload.putObject("baseline").put("baselineRunId", text(baseline, "runId"))
                .put("baselineRevision", tokens.get("baseline").revision()).put("baselineKind", "SYNTHETIC_REFERENCE");
        var facts = payload.putObject("facts").put("dataClass", "SYNTHETIC")
                .put("capturedAt", captured.atZone(zone).toOffsetDateTime().format(WIRE)).put("replanAtSec", capturedSec);
        facts.putObject("observations").putArray("visits");
        var fixed = facts.putArray("fixedOccupancies");
        var lockRows = facts.putArray("locks");
        var lockToken = tokens.get("locks");
        int lockFrom = Math.max(0, Math.min(horizon, seconds(epoch.toInstant(), lockToken.validFrom())));
        int lockUntil = Math.min(horizon + 1, seconds(epoch.toInstant(), lockToken.validUntil()));
        for (var lock : locks) {
            check(lock.path("taskId").isTextual() && lock.path("offeringId").isTextual() && lock.path("startSec").isInt()
                    && lock.path("endSec").isInt(), "DATA_INCOMPLETE", "LOCK_EVIDENCE_MISSING");
            lockRows.addObject().put("taskId", lock.path("taskId").textValue()).put("baselineRunId", text(baseline, "runId"))
                    .put("offeringId", lock.path("offeringId").textValue()).put("startSec", lock.path("startSec").intValue())
                    .put("endSec", lock.path("endSec").intValue()).put("lockRevision", lockToken.revision())
                    .put("validFromSec", lockFrom).put("validUntilSec", lockUntil);
            fixed.addObject().put("taskId", lock.path("taskId").textValue())
                    .put("offeringId", lock.path("offeringId").textValue()).put("startSec", lock.path("startSec").intValue())
                    .put("endSec", lock.path("endSec").intValue()).put("lockKind", "MANUAL");
        }
        var vector = facts.putObject("revisionVector");
        var sources = facts.putArray("sources");
        String executionsDigest = text(contents.get("executions"), "factsDigest");
        String demandsDigest = commitment(contents.get("demands"), tokens.get("demands").revision());
        for (String kind : SyntheticSourceRegistry.KINDS) {
            var token = tokens.get(kind);
            vector.put(kind, token.revision());
            String digest = switch (kind) {
                case "executions" -> executionsDigest;
                case "demands" -> demandsDigest;
                default -> token.contentDigest();
            };
            int from = Math.max(0, Math.min(horizon, seconds(epoch.toInstant(), token.validFrom())));
            int until = Math.min(horizon + 1, seconds(epoch.toInstant(), token.validUntil()));
            check(until >= 1, "STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
            sources.addObject().put("kind", kind).put("sourceRef", token.sourceRef()).put("revision", token.revision())
                    .put("contentHash", digest).put("sessionId", config.sessionId()).put("validFromSec", from)
                    .put("validUntilSec", until).put("complete", true).put("revocationRef", lifecycleRef(token));
        }
        var run = policy.path("run");
        payload.putObject("run").put("runId", text(run, "runId")).put("parentRunId", text(baseline, "runId"))
                .set("capabilities", run.path("capabilities").deepCopy());
        ((ObjectNode) payload.path("run")).set("solverLimits", run.path("solverLimits").deepCopy());
        payload.put("strategy", text(policy, "strategy"));
        payload.putObject("objectivePolicy").put("acceptFeasible", policy.path("acceptFeasible").asBoolean(false));
        return root;
    }

    /**
     * SUPP-SYN-501-R1 rule expansion (SYNTHETIC_TEST_ONLY): each approved HARD precedence rule with APPLIES_VARIANT ANY
     * becomes one edge per visit between the SELECTED occurrence-1 tasks of its two exams. Anything else is unresolved.
     */
    static ArrayNode expand(OracleSchedulingReadRepository.Facts facts, ArrayNode tasks) {
        var constraints = JSON.createArrayNode();
        for (var rule : facts.rows().get(OracleSchedulingReadRepository.Relation.RULES)) {
            check("PRECEDENCE".equals(rule.get("RULE_TYPE")) && "HARD".equals(rule.get("STRENGTH"))
                            && "ANY".equals(rule.get("APPLIES_VARIANT")),
                    "POLICY_UNRESOLVED", "RULE_EXPANSION_UNRESOLVED");
            String fromExam = number(rule, "FROM_EXAM_ID");
            String toExam = number(rule, "TO_EXAM_ID");
            String min = number(rule, "MIN_LAG_SEC");
            String max = number(rule, "MAX_LAG_SEC");
            check(fromExam != null && toExam != null && min != null, "POLICY_UNRESOLVED", "RULE_EXPANSION_UNRESOLVED");
            for (var from : tasks) {
                if (!selectedFirst(from, fromExam)) continue;
                for (var to : tasks) {
                    if (!selectedFirst(to, toExam) || !from.path("visitId").equals(to.path("visitId"))) continue;
                    var edge = constraints.addObject().put("fromTaskId", from.path("taskId").textValue())
                            .put("toTaskId", to.path("taskId").textValue())
                            .put("fromAnchor", (String) rule.get("FROM_ANCHOR")).put("toAnchor", (String) rule.get("TO_ANCHOR"))
                            .put("minLagSec", Integer.parseInt(min));
                    if (max == null) edge.putNull("maxLagSec");
                    else edge.put("maxLagSec", Integer.parseInt(max));
                }
            }
        }
        return constraints;
    }

    private static boolean selectedFirst(JsonNode task, String exam) {
        return exam.equals(task.path("examDefId").textValue()) && task.path("occurrenceNo").asInt() == 1
                && "SELECTED".equals(task.path("selectionDecision").textValue());
    }

    /** A wire identifier: the Python contract allows only {@code [A-Za-z0-9_.:-]{1,128}}. */
    private static String lifecycleRef(Token token) {
        return token.sourceRef() + ":revocation-g" + token.revocationGeneration();
    }

    private static int seconds(Instant from, Instant to) {
        var elapsed = Duration.between(from, to);
        check(elapsed.getNano() == 0, "INPUT_INVALID", "TIME_PRECISION_UNSUPPORTED");
        return Math.toIntExact(elapsed.getSeconds());
    }

    private static String text(JsonNode node, String field) {
        String value = node.path(field).textValue();
        check(value != null && !value.isBlank(), "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        return value;
    }

    private static void check(boolean valid, String status, String code) {
        if (!valid) throw new SchedulerContractException(status, code, PATH);
    }
}

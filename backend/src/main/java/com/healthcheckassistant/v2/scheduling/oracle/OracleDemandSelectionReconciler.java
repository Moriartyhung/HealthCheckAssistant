package com.healthcheckassistant.v2.scheduling.oracle;

import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.healthcheckassistant.v2.registration.DemandSource;
import com.healthcheckassistant.v2.registration.VisitRegistrationRequest.ExamRequirement;
import com.healthcheckassistant.v2.scheduling.contract.OfflineEvidenceSnapshotValidator.SourceEvidence;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.EXAMS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.TASKS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.Relation.VISITS;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.number;
import static com.healthcheckassistant.v2.scheduling.oracle.OracleSchedulingReadRepository.string;

/**
 * Stage 06 source 2 (personal demands and per-occurrence selection): reconciles the Task rows of one
 * read-only Oracle read with the registry-approved personal checklist ({@link DemandSource}) and the
 * trusted per-occurrence selection decisions ({@link SelectionSource}).
 *
 * <p>It never infers a decision from {@code REQUIRED}, never fills gaps from WS1/WS2 or V1 data, and grants
 * no approval: every input arrives through injected trusted ports and the result only states which pinned
 * revision and commitment it reconciled. There is no default authority and no Spring wiring.</p>
 *
 * <p>The commitment digest is {@code hash({catalogHash, choices[]})} with each choice
 * {@code {taskId, decision, evidenceRef, revision}} in visit then checklist order, using the contract's
 * canonical JSON hash. It must equal the digest pinned on the {@code demands} source evidence.</p>
 */
public final class OracleDemandSelectionReconciler {
    public static final String KIND = "demands";
    static final int MAX_REQUIREMENTS = 10_000;
    private static final Set<String> DECISIONS = Set.of("SELECTED", "NOT_SELECTED");

    /** Trusted, read-only per-occurrence decision port. Empty means the decisions are unavailable. */
    @FunctionalInterface
    public interface SelectionSource {
        Optional<List<Decision>> decisions(String sessionId, String subjectRef, String demandRevision);
    }

    /** One decision for one approved checklist occurrence, recorded against a demand revision. */
    public record Decision(ExamRequirement requirement, String taskId, String decision, String evidenceRef,
                           String revision) {
        @Override public String toString() { return "SelectionDecision[redacted]"; }
    }

    /** Catalog entry coordinates. The revision always comes from the pinned evidence, never the caller. */
    public record EntryRef(String manifestId, int entryNo) {}

    /**
     * @param aliases   authorized internal patient ID to scoped alias for this session (from the trusted grant)
     * @param entries   internal patient ID to catalog entry for each patient whose demands are reconciled
     * @param pinned    the {@code demands} source evidence from the same manifest that authorized the read
     */
    public record Request(Map<String, String> aliases, Map<String, EntryRef> entries, SourceEvidence pinned) {
        public Request {
            aliases = Map.copyOf(aliases);
            entries = Collections.unmodifiableMap(new LinkedHashMap<>(entries));
        }
        @Override public String toString() { return "DemandReconcileRequest[redacted]"; }
    }

    /** Selection keyed by Task ID. Contains no patient identifiers. */
    public record Result(String demandRevision, String digest, Map<String, String> selection, int requirementCount) {
        public Result {
            selection = Collections.unmodifiableMap(new LinkedHashMap<>(selection));
        }
        @Override public String toString() { return "DemandReconcileResult[redacted]"; }
    }

    private final DemandSource demands;
    private final SelectionSource selections;

    public OracleDemandSelectionReconciler(DemandSource demands, SelectionSource selections) {
        this.demands = Objects.requireNonNull(demands);
        this.selections = Objects.requireNonNull(selections);
    }

    public Result reconcile(OracleSchedulingReadRepository.Facts facts, Request request) {
        Objects.requireNonNull(facts);
        Objects.requireNonNull(request);
        var pinned = request.pinned();
        check(pinned != null && pinned.proof() != null && present(pinned.proof().revision()) && digest(pinned.digest()),
                "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        String revision = pinned.proof().revision();
        String sessionId = number(facts.session(), "SESSION_ID");
        String rulesetId = facts.version().rulesetId();
        check(present(sessionId) && present(rulesetId), "DATA_INCOMPLETE", "SOURCE_VERSION_MISSING");
        check(pinned.scope() == null || (sessionId.equals(pinned.scope().sessionId())
                && rulesetId.equals(pinned.scope().rulesetId())), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");

        // Authorization pre-pass: every requested patient must be in the grant before any source is read.
        check(!request.entries().isEmpty(), "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        var aliasToPatient = new HashMap<String, String>();
        for (String patient : request.entries().keySet()) {
            String alias = request.aliases().get(patient);
            check(present(alias) && aliasToPatient.putIfAbsent(alias, patient) == null,
                    "ACCESS_DENIED", "SUBJECT_SCOPE_MISMATCH");
        }
        var visitsByPatient = new LinkedHashMap<String, Map<String, Object>>();
        for (var visit : facts.rows().getOrDefault(VISITS, List.of())) {
            String patient = aliasToPatient.get(string(visit, "SUBJECT_REF"));
            check(patient != null, "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
            check(sessionId.equals(number(visit, "SESSION_ID")) && rulesetId.equals(number(visit, "RULESET_ID")),
                    "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            check(visitsByPatient.putIfAbsent(patient, visit) == null, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
        }
        check(visitsByPatient.keySet().equals(request.entries().keySet()),
                "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");

        var examCodes = new HashMap<String, String>();
        for (var exam : facts.rows().getOrDefault(EXAMS, List.of())) {
            examCodes.put(number(exam, "EXAM_DEF_ID"), string(exam, "EXAM_CODE"));
        }
        var tasksByVisit = new HashMap<String, List<Map<String, Object>>>();
        for (var task : facts.rows().getOrDefault(TASKS, List.of())) {
            tasksByVisit.computeIfAbsent(number(task, "VISIT_ID"), key -> new ArrayList<>()).add(task);
        }

        String catalogHash = null;
        var choices = JsonNodeFactory.instance.arrayNode();
        var selection = new LinkedHashMap<String, String>();
        int requirementCount = 0;
        int reconciledTasks = 0;
        for (var pair : visitsByPatient.entrySet()) {
            String patient = pair.getKey();
            var visit = pair.getValue();
            String visitId = number(visit, "VISIT_ID");
            String subjectRef = string(visit, "SUBJECT_REF");
            var entry = request.entries().get(patient);
            check(entry != null && entry.entryNo() >= 1 && entry.entryNo() <= 1000 && present(entry.manifestId()),
                    "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");

            var query = new DemandSource.Query(reference(entry, revision), sessionId, rulesetId,
                    string(facts.session(), "VERSION_CODE"), patient);
            var resolution = demands.check(query);
            if (resolution == null || !resolution.valid()) throw sourceDenied(resolution == null ? null : resolution.code());
            var snapshot = resolution.snapshot();
            check(snapshot.confirmed(), "DATA_INCOMPLETE", "DEMAND_UNAPPROVED");
            check(digest(resolution.approvedCatalogHash()), "DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
            check(revision.equals(snapshot.revision()), "STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
            check(sessionId.equals(snapshot.sessionId()) && rulesetId.equals(snapshot.rulesetId())
                    && patient.equals(snapshot.patientId()), "ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            check(Objects.equals(facts.version().rulesetRowVersion(), snapshot.rulesetRowVersion()),
                    "STALE_SNAPSHOT", "SOURCE_DEPENDENCY_CHANGED");
            String approved = resolution.approvedCatalogHash().toLowerCase(Locale.ROOT);
            check(catalogHash == null || catalogHash.equals(approved), "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
            catalogHash = approved;
            // The approved catalog supports one visit occurrence per patient.
            check("1".equals(number(visit, "OCCURRENCE_NO")), "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

            var checklist = snapshot.requirements();
            check(checklist != null && !checklist.isEmpty() && new HashSet<>(checklist).size() == checklist.size(),
                    "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
            requirementCount += checklist.size();
            check(requirementCount <= MAX_REQUIREMENTS, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");

            var tasks = tasksByVisit.getOrDefault(visitId, List.of());
            var taskByRequirement = new HashMap<ExamRequirement, String>();
            for (var task : tasks) {
                var requirement = new ExamRequirement(examCodes.get(number(task, "EXAM_DEF_ID")),
                        number(task, "OCCURRENCE_NO"), string(task, "VARIANT_CODE"), "Y".equals(task.get("REQUIRED")),
                        string(task, "EARLIEST_START_AT"), string(task, "LATEST_END_AT"));
                String taskId = number(task, "TASK_ID");
                check(present(taskId) && checklist.contains(requirement)
                                && taskByRequirement.putIfAbsent(requirement, taskId) == null,
                        "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
            }
            check(taskByRequirement.size() == checklist.size(), "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
            reconciledTasks += tasks.size();

            var decided = selections.decisions(sessionId, subjectRef, revision).orElse(null);
            check(decided != null, "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
            var byRequirement = new HashMap<ExamRequirement, Decision>();
            for (var decision : decided) {
                check(decision != null && decision.requirement() != null
                                && byRequirement.putIfAbsent(decision.requirement(), decision) == null,
                        "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
            }
            for (var requirement : checklist) {
                var decision = byRequirement.remove(requirement);
                check(decision != null && present(decision.evidenceRef()) && revision.equals(decision.revision())
                                && decision.decision() != null && DECISIONS.contains(decision.decision()),
                        "DATA_INCOMPLETE", "SELECTION_EVIDENCE_MISSING");
                String taskId = taskByRequirement.get(requirement);
                check(taskId.equals(decision.taskId()) && selection.putIfAbsent(taskId, decision.decision()) == null,
                        "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
                // A required occurrence cannot be declined; only optional ones carry NOT_SELECTED.
                check(!(Boolean.TRUE.equals(requirement.required()) && "NOT_SELECTED".equals(decision.decision())),
                        "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
                choices.addObject().put("taskId", taskId).put("decision", decision.decision())
                        .put("evidenceRef", decision.evidenceRef()).put("revision", decision.revision());
            }
            check(byRequirement.isEmpty(), "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
        }
        // Tasks attached to no reconciled visit cannot be silently ignored.
        int allTasks = facts.rows().getOrDefault(TASKS, List.of()).size();
        check(reconciledTasks == allTasks, "INPUT_INVALID", "TASK_DEMAND_MISMATCH");
        if (pinned.coverage() != null) {
            check(pinned.coverage().memberCount() == requirementCount, "DATA_INCOMPLETE", "SOURCE_COVERAGE_UNCONFIRMED");
        }

        var commitment = JsonNodeFactory.instance.objectNode().put("catalogHash", catalogHash);
        commitment.set("choices", choices);
        String committed = SchedulerContractHashes.hash(commitment);
        check(committed.equals(pinned.digest()), "STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
        return new Result(revision, committed, selection, requirementCount);
    }

    /** The catalog reference is always bound to the pinned revision so a newer catalog cannot be substituted. */
    static String reference(EntryRef entry, String revision) {
        return "demand:" + entry.manifestId() + "/r" + revision + "/entry-" + String.format(Locale.ROOT, "%04d", entry.entryNo());
    }

    /** Maps the existing {@code CatalogDemandSource} denial codes onto the five Stage 06 diagnostics. */
    static SchedulerContractException sourceDenied(String code) {
        if (code == null) return refused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        return switch (code) {
            case "SOURCE_NOT_APPROVED" -> refused("DATA_INCOMPLETE", "DEMAND_UNAPPROVED");
            case "SOURCE_REVOKED" -> refused("STALE_SNAPSHOT", "SOURCE_EVIDENCE_INACTIVE");
            case "SOURCE_SUPERSEDED", "SOURCE_GENERATION_CHANGED", "SOURCE_EVIDENCE_CHANGED" ->
                    refused("STALE_SNAPSHOT", "SOURCE_VERSION_CHANGED");
            case "HASH_MISMATCH", "SOURCE_EVIDENCE_MISMATCH" -> refused("STALE_SNAPSHOT", "SOURCE_CONTENT_CHANGED");
            case "SOURCE_CONTEXT_MISMATCH", "DEMAND_SOURCE_MISMATCH" -> refused("ACCESS_DENIED", "SOURCE_SCOPE_MISMATCH");
            default -> refused("DATA_INCOMPLETE", "SOURCE_EVIDENCE_MISSING");
        };
    }

    private static void check(boolean valid, String status, String code) {
        if (!valid) throw refused(status, code);
    }

    static SchedulerContractException refused(String status, String code) {
        return new SchedulerContractException(status, code, KIND);
    }

    private static boolean present(String value) { return value != null && !value.isBlank(); }

    private static boolean digest(String value) { return value != null && value.matches("[0-9a-fA-F]{64}"); }
}

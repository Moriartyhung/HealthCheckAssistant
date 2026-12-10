
package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.healthcheckassistant.common.exam.ExamEligibility;
import com.healthcheckassistant.patient.dto.ExamStatus;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow.SnapshotEvidence;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.OfflineStrategyValidator;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractException;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.ws1.dto.RemainingExamResponse;
import com.healthcheckassistant.ws1.dto.Ws1CheckResponse;
import com.healthcheckassistant.ws2.dto.Ws2CompleteResponse;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeoutException;

import static com.healthcheckassistant.v2.scheduling.demo.IntegratedDemoFixture.*;

final class IntegratedDemoService {
    private static final int SIMULATED_OVERRUN_SEC = 15;

    record Assignment(String patientId, String taskId, int occurrenceNo, String offeringId, String examId, String examName,
                      String stationId, String stationName, int startSec, int endSec) {}
    record Completed(Assignment assignment, int completedSec) {}
    record Patient(String patientId, String patientName, int completedCount, int totalCount, List<ExamEntry> exams,
                   List<ExamEntry> declinedOptional) {}
    /** V2.1 W1: {@code sessionId} (appended) lets the Web call P1–P6 for this synthetic session. */
    record View(String dataClass, String publicationStatus, String epochAt,
                String status, String errorCode, String planVersion, String candidateVersion, int completedCount,
                int totalCount, List<Patient> patients, List<Station> stations, List<Assignment> assignments, List<Assignment> candidate,
                List<Completed> completed, String solverStatus, String javaValidation, ProgressView progress,
                String sessionId, String replanPolicy, Integer replanThresholdSec, int replansSkipped) {}
    /**
     * V2.1 U2: the latest scheduling job as it really ran. {@code kind} INITIAL, REPLAN (automatic, after a completion) or
     * CANDIDATE (P5). {@code phase} SUBMITTED (handed to the single solving slot, not yet running), SOLVING, VALIDATING
     * (Java verification), DONE or FAILED; there is no queue (a busy slot refuses with 429). Times are server times;
     * {@code elapsedMs} is computed by the server (finished minus started, or now minus started while running).
     */
    record ProgressView(String kind, String phase, String startedAt, String finishedAt, long elapsedMs, String serverTime,
                        String solverStatus, String javaValidation, String outcome, String currentStrategy,
                        Integer completedStrategies, Integer totalStrategies) {}
    record InitialOption(String candidateVersion, InitialPlanComparison.Result result, List<Assignment> assignments) {}
    /**
     * {@code snapshotHash} identifies the synthetic facts; analytics experiments on the same fixture carry the same
     * value, so their data can be traced to the plan applied here. {@code solverWorkers} is the CP-SAT worker count.
     */
    record ComparisonView(String status, String errorCode, String inputHash, String snapshotHash, int solverWorkers,
                          ProgressView progress, List<InitialOption> candidates) {}
    /** One exam of one visit for the mobile read model. Schedule fields are null unless guidance is available. */
    record MobileExam(String taskId, String examId, String examName, String state, String stationId,
                      String stationName, Integer startSec, Integer endSec, Integer completedSec) {}
    /** Patient-scoped read model: never contains another visit's exams, assignments or progress. */
    record MobilePatient(String dataClass, String publicationStatus, String epochAt, String status, String errorCode,
                         String planVersion, boolean guidanceAvailable, String patientId, String patientName,
                         int completedCount, int totalCount, Assignment next, List<MobileExam> exams,
                         List<ExamEntry> declinedOptional, String solverStatus, String javaValidation,
                         ProgressView progress, String nextStationStatus, String previousPlanVersion) {}
    /** Station-scoped read model for staff: the applied assignments at one station only. */
    record MobileStation(String dataClass, String publicationStatus, String epochAt, String status, String errorCode,
                         String planVersion, boolean guidanceAvailable, Station station, List<Assignment> assignments,
                         int completedHere, String solverStatus, String javaValidation, ProgressView progress) {}
    /** Identifiers needed to pick a synthetic visit or station; no names or progress. */
    /** V2.1 M1: {@code sessionId} (appended) lets the Staff App call P1–P6 for this synthetic session. */
    record MobileDirectory(String dataClass, String publicationStatus, List<String> patientIds, List<Station> stations,
                           String sessionId) {}
    private record Plan(String runId, String version, List<Slot> slots, String solverStatus) {
        Plan { slots = List.copyOf(slots); }

        static Plan initial(String runId, String version, JsonNode assignments, String solverStatus) {
            var slots = new ArrayList<Slot>();
            assignments.forEach(row -> slots.add(new Slot(row.path("taskId").asText(),
                    row.path("offeringId").asText(), row.path("startSec").asInt(), row.path("endSec").asInt())));
            return new Plan(runId, version, slots, solverStatus);
        }
    }
    private record InitialCandidate(String runId, String version, OfflineStrategyValidator.Verified verified) {
        String solverStatus() { return verified.result().at("/solver/solveStatus").asText(); }

        Plan plan() {
            return Plan.initial(runId, version, verified.result().path("assignments"), solverStatus());
        }
    }
    private record Confirmation(String code, String patientId, String stationId, String version, Slot slot) {}
    private enum Status { NEW, INITIAL_RUNNING, INITIAL_FAILED, INITIAL_READY, ACTIVE, REPLANNING, REPLAN_FAILED, COMPLETE }

    private final IntegratedDemoFixture fixture;
    private final SolverAdapter initialSolver;
    /** V2.3: the engine also decides the replan protocol (V2.2 keeps its original one unchanged). */
    private final SchedulerEngine engine;
    /**
     * V2.3 trigger: a completion within this many seconds of its planned end keeps the applied plan (the right shift
     * of the plan absorbs it); a larger deviation replans. Chosen from the dynamic experiment (report §7).
     */
    static final int V23_REPLAN_THRESHOLD_SEC = 120;
    /** V2.3: completions that kept the plan because they were on time (shown for traceability). */
    private int replansSkipped;
    /** V2.3: completions since the active plan was stored that kept it (on time); they are covered by that plan. */
    private int keptSinceBasis;
    private final InitialPlanComparison initialComparison;
    private final DynamicRouteAnalysis analysis;
    private final SchedulerDemoWorker worker;
    private final Map<String, Completion> completions = new LinkedHashMap<>();
    private final Set<String> usedCodes = new HashSet<>();
    /** A completion happened while other work was in progress; its replan starts when the last one completes. */
    private boolean replanWaiting;
    /** V2.1 A3: the verified P5 candidate waiting for P6, with the state it was computed from. */
    private ApiCandidate apiCandidate;

    private record ApiCandidate(Plan plan, Plan baseline, long baseRevision, long observationRevision) {}

    /** P5 result: a verified, unpublished candidate over the applied plan at {@code baseRevision}. */
    record ReplanProposal(String sessionId, long baseRevision, String baseVersion, Plan candidate) {
        String candidateVersion() { return candidate.version(); }
        String solverStatus() { return candidate.solverStatus(); }
        List<PlanStore.Slot> slots() {
            return candidate.slots().stream()
                    .map(slot -> new PlanStore.Slot(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec())).toList();
        }
    }

    /** P6 result. */
    record ActivatedPlan(String sessionId, String version, String parentVersion, long revision) {}
    private Status status = Status.NEW;
    private Plan applied;
    private String previousPlanVersion;
    private InitialCandidate candidate;
    private final Map<String, Plan> comparisonPlans = new LinkedHashMap<>();
    private final List<InitialOption> comparisonOptions = new ArrayList<>();
    private ProgressView finishedComparisonProgress;
    private String comparisonStatus = "NOT_REQUESTED";
    private final Map<String, Confirmation> confirmations = new LinkedHashMap<>();
    private String errorCode;
    private long observationRevision;
    private final PlanStore store;
    private final String scope;
    /** Revision of {@link #store} this instance last wrote or restored; every write is checked against it. */
    private long revision;
    /**
     * V2.1 F1: the session's simulated clock, in seconds from the fixture epoch. The synthetic demo has no device clock,
     * so every start and completion (WS2, P2, P3) is recorded on this clock, and it only moves forward, whatever order
     * staff finish concurrent work in. It is not the plan's time (assignments keep their planned times) and not the
     * server's wall clock (U2 progress uses that); none of these is a clinical measurement.
     */
    private int simulatedNowSec;

    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker) {
        this(initialSolver, analysis, worker, false);
    }

    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                          boolean cohort) {
        this(initialSolver, analysis, worker, cohort ? IntegratedDemoFixture.Cohort.COHORT_10
                : IntegratedDemoFixture.Cohort.SINGLE);
    }

    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                          IntegratedDemoFixture.Cohort size) {
        this(initialSolver, analysis, worker, size, new InMemoryPlanStore());
    }

    /**
     * {@code store} keeps the applied plan and completions; a new instance on the same store resumes from them.
     * A verified candidate that was never applied, WS1 confirmation codes and an in-flight solve are not stored:
     * after a restart the candidate must be solved again, WS1 repeated, and an owed replan retried.
     */
    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                          IntegratedDemoFixture.Cohort size, PlanStore store) {
        this(initialSolver, analysis, worker, size, store, (input, timeout) -> { throw new SolverAdapter.Unavailable(); });
    }

    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                          IntegratedDemoFixture.Cohort size, PlanStore store, SolverAdapter dispatch) {
        this(initialSolver, analysis, worker, size, store, dispatch, null, 1);
    }

    /**
     * V2.2 initial comparison: {@code warmStart} (analytics_warm_start.py) receives the Java-verified dispatch
     * baseline as a CP-SAT solution hint, and {@code initialWorkers} CP-SAT workers search each strategy.
     * A null {@code warmStart} keeps the cold start.
     */
    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                          IntegratedDemoFixture.Cohort size, PlanStore store, SolverAdapter dispatch,
                          SolverAdapter warmStart, int initialWorkers) {
        this(initialSolver, analysis, worker, size, store, dispatch, warmStart, initialWorkers, SchedulerEngine.V22, 1);
    }

    /**
     * V2.3: {@code engine} names the scheduler behind {@code initialSolver}, {@code analysis} and {@code warmStart}
     * (reported with every comparison row) and {@code replanWorkers} is the CP-SAT worker count of a dynamic replan.
     */
    IntegratedDemoService(SolverAdapter initialSolver, DynamicRouteAnalysis analysis, SchedulerDemoWorker worker,
                          IntegratedDemoFixture.Cohort size, PlanStore store, SolverAdapter dispatch,
                          SolverAdapter warmStart, int initialWorkers, SchedulerEngine engine, int replanWorkers) {
        this.fixture = new IntegratedDemoFixture(size, initialWorkers, replanWorkers);
        this.engine = engine;
        this.initialSolver = initialSolver;
        this.initialComparison = new InitialPlanComparison(dispatch, initialSolver, warmStart, engine.label);
        this.analysis = analysis;
        this.worker = worker;
        this.store = store;
        this.scope = "integrated-demo:" + size.name();
        restore();
    }

    /** Rebuild the applied plan and completions from the store, refusing anything the fixture does not contain. */
    private void restore() {
        var state = store.load(scope);
        revision = state.revision();
        if (state.active() == null) {
            if (!state.completed().isEmpty() || !state.inProgress().isEmpty())
                throw new IllegalStateException("Stored execution without a plan");
            return;
        }
        var plan = state.active();
        previousPlanVersion = plan.parentVersion();
        for (var slot : plan.slots()) {
            if (!fixture.initial.tasks().containsKey(slot.taskId())) throw new IllegalStateException("Stored plan has an unknown task");
            fixture.station(new Slot(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec())); // unknown offering throws
        }
        applied = new Plan(plan.runId(), plan.version(), plan.slots().stream()
                .map(slot -> new Slot(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec())).toList(),
                plan.solverStatus());
        for (var done : state.completed()) {
            var slot = done.completion().slot();
            if (!fixture.initial.tasks().containsKey(slot.taskId())) throw new IllegalStateException("Stored completion has an unknown task");
            completions.put(done.taskId(), new Completion(new Slot(slot.taskId(), slot.offeringId(), slot.startSec(),
                    slot.endSec()), done.start().startedSec(), done.completion().completedSec()));
            usedCodes.add(done.completion().requestKey());
            advance(done.completion().completedSec());
        }
        state.inProgress().forEach(open -> advance(open.startedSec()));
        // An open start (stopped between WS2's start and completion) stays pending; repeating WS1/WS2 completes it.
        observationRevision = completions.size();
        if (completions.size() == fixture.selectedCount) {
            status = Status.COMPLETE;
        } else if (state.replanPending() && !(engine == SchedulerEngine.V23 && onlyKeptAfterBasis(state))) {
            // The process stopped after a completion and before its replan was stored: guidance stays paused.
            status = Status.REPLAN_FAILED;
            errorCode = "REPLAN_INTERRUPTED";
        } else {
            status = Status.ACTIVE;
        }
    }

    /**
     * V2.3 restart: the completions after the stored plan basis owe a replan only if one of them was off its planned end
     * by the replan threshold; on-time ones kept the plan before the stop, so the plan stays active.
     */
    private boolean onlyKeptAfterBasis(PlanStore.State state) {
        var after = state.completed().subList(state.planBasis(), state.completed().size());
        boolean onTime = after.stream().allMatch(done -> Math.abs(done.completion().completedSec()
                - done.completion().slot().endSec()) < V23_REPLAN_THRESHOLD_SEC);
        if (onTime) keptSinceBasis = after.size();
        return onTime;
    }

    private PlanStore.Plan stored(Plan plan, String parent) {
        return new PlanStore.Plan(plan.version(), parent, plan.runId(), plan.solverStatus(), "PASSED", plan.slots().stream()
                .map(slot -> new PlanStore.Slot(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec())).toList());
    }

    synchronized View view() {
        var patients = fixture.visits.stream().map(visit -> new Patient(visit.patientId(), visit.name(),
                (int) visit.exams().stream().filter(exam -> completions.containsKey(exam.taskId())).count(),
                visit.exams().size(), visit.exams(), visit.declined())).toList();
        return new View("SYNTHETIC", "NOT_PUBLISHED", fixture.timestamp(0),
                status.name(), errorCode, applied == null ? null : applied.version(),
                candidate == null ? null : candidate.version(), completions.size(), fixture.selectedCount,
                patients, fixture.stations(), status == Status.ACTIVE ? assignments(applied) : List.of(),
                candidate == null ? List.of() : assignments(candidate.plan()), completions.values().stream()
                        .map(done -> new Completed(assignment(done.slot()), done.completedSec())).toList(),
                candidate != null ? candidate.solverStatus() : status == Status.ACTIVE ? applied.solverStatus() : null,
                candidate != null || status == Status.ACTIVE ? "PASSED" : "CHECK_FAILED".equals(errorCode) ? "FAILED" : null,
                progressView(), fixture.sessionId,
                engine == SchedulerEngine.V23 ? "DEVIATION" : "EVERY_COMPLETION",
                engine == SchedulerEngine.V23 ? V23_REPLAN_THRESHOLD_SEC : null, replansSkipped);
    }

    /** V2.1 U1: whether a synthetic patient account belongs to this cohort. */
    boolean hasPatient(String patientId) { return fixture.patient(patientId) != null; }

    synchronized MobileDirectory directory() {
        return new MobileDirectory("SYNTHETIC", "NOT_PUBLISHED",
                fixture.visits.stream().map(Visit::patientId).toList(), fixture.stations(), fixture.sessionId);
    }

    synchronized MobilePatient patient(String patientId) {
        var visit = fixture.patient(patientId);
        if (visit == null) throw new V2ApiException(404, "PATIENT_NOT_FOUND", "找不到展示受檢者");
        boolean active = status == Status.ACTIVE;
        var planned = new LinkedHashMap<String, Slot>();
        if (active) applied.slots().forEach(slot -> planned.put(slot.taskId(), slot));
        var exams = new ArrayList<MobileExam>();
        int done = 0;
        for (var exam : visit.exams()) {
            var completion = completions.get(exam.taskId());
            if (completion != null) {
                done++;
                var station = fixture.station(completion.slot());
                exams.add(new MobileExam(exam.taskId(), exam.examId(), exam.examName(), "COMPLETED", station.id(),
                        station.name(), completion.slot().startSec(), completion.slot().endSec(),
                        completion.completedSec()));
                continue;
            }
            var slot = planned.get(exam.taskId());
            var station = slot == null ? null : fixture.station(slot);
            exams.add(new MobileExam(exam.taskId(), exam.examId(), exam.examName(), "PENDING",
                    station == null ? null : station.id(), station == null ? null : station.name(),
                    slot == null ? null : slot.startSec(), slot == null ? null : slot.endSec(), null));
        }
        var next = active ? pending(visit).stream().findFirst().map(this::assignment).orElse(null) : null;
        return new MobilePatient("SYNTHETIC", "NOT_PUBLISHED", fixture.timestamp(0), status.name(), errorCode,
                applied == null ? null : applied.version(), active, visit.patientId(), visit.name(), done,
                visit.exams().size(), next, exams, visit.declined(), active ? applied.solverStatus() : null,
                active ? "PASSED" : null, progressView(), nextStationStatus(), previousPlanVersion);
    }

    private String nextStationStatus() {
        if (status == Status.COMPLETE) return "COMPLETE";
        if (applied == null) return "NO_ACTIVE_PLAN";
        if (status == Status.REPLAN_FAILED) return "FAILED_PLAN_RETAINED";
        if (status == Status.REPLANNING) {
            return job != null && job.phase == Phase.SUBMITTED ? "WAITING_FOR_REPLAN" : "REPLANNING";
        }
        if (replanWaiting) return "WAITING_FOR_REPLAN";
        return previousPlanVersion == null ? "CURRENT_PLAN" : "NEW_PLAN_ACTIVE";
    }

    synchronized MobileStation station(String stationId) {
        var station = fixture.stations().stream().filter(row -> row.id().equals(stationId)).findFirst()
                .orElseThrow(() -> new V2ApiException(404, "STATION_NOT_FOUND", "找不到展示站點"));
        boolean active = status == Status.ACTIVE;
        var rows = active ? assignments(applied).stream().filter(row -> row.stationId().equals(stationId)).toList()
                : List.<Assignment>of();
        int completedHere = (int) completions.values().stream()
                .filter(done -> fixture.station(done.slot()).id().equals(stationId)).count();
        return new MobileStation("SYNTHETIC", "NOT_PUBLISHED", fixture.timestamp(0), status.name(), errorCode,
                applied == null ? null : applied.version(), active, station, rows, completedHere,
                active ? applied.solverStatus() : null, active ? "PASSED" : null, progressView());
    }

    // ---------------------------------------------------------------- V2.1 U2: real job progress

    private enum JobKind { INITIAL, INITIAL_COMPARISON, REPLAN, CANDIDATE }
    private enum Phase { SUBMITTED, PREPARING, SOLVING, VALIDATING, DONE, FAILED }

    /** The latest job; replaced when a new one starts. Guarded by this instance's lock. */
    private static final class Job {
        final long id;
        final JobKind kind;
        final Instant startedAt;
        Phase phase = Phase.SUBMITTED;
        Instant finishedAt;
        String solverStatus;
        String javaValidation;
        String outcome;
        String currentStrategy;
        int completedStrategies;

        Job(long id, JobKind kind, Instant startedAt) { this.id = id; this.kind = kind; this.startedAt = startedAt; }
    }

    private Clock clock = Clock.systemUTC();
    private Job job;
    private long jobSeq;

    /** Tests only: a controllable server clock. */
    synchronized void clock(Clock replacement) { this.clock = replacement; }

    /** A new job; the caller holds the lock and has already reserved the solving slot. */
    private long beginJob(JobKind kind) {
        job = new Job(++jobSeq, kind, clock.instant());
        return job.id;
    }

    /** Moves the job forward, ignoring a job that is no longer the latest. */
    private synchronized void phase(long id, Phase phase, String solverStatus) {
        if (job == null || job.id != id || job.finishedAt != null) return;
        job.phase = phase;
        if (solverStatus != null) job.solverStatus = solverStatus;
    }

    /** Terminal state; the caller holds the lock. */
    private void endJob(long id, boolean done, String solverStatus, String javaValidation, String outcome) {
        if (job == null || job.id != id || job.finishedAt != null) return;
        job.phase = done ? Phase.DONE : Phase.FAILED;
        job.finishedAt = clock.instant();
        if (solverStatus != null) job.solverStatus = solverStatus;
        job.javaValidation = javaValidation;
        job.outcome = outcome;
    }

    private ProgressView progressView() {
        if (job == null) return null;
        var now = clock.instant();
        var end = job.finishedAt == null ? now : job.finishedAt;
        long elapsed = Math.max(0, Duration.between(job.startedAt, end).toMillis());
        return new ProgressView(job.kind.name(), job.phase.name(), job.startedAt.toString(),
                job.finishedAt == null ? null : job.finishedAt.toString(), elapsed, now.toString(), job.solverStatus,
                job.javaValidation, job.outcome, job.currentStrategy,
                job.kind == JobKind.INITIAL_COMPARISON ? job.completedStrategies : null,
                job.kind == JobKind.INITIAL_COMPARISON ? InitialPlanComparison.STRATEGIES.size() : null);
    }

    synchronized ComparisonView comparison() {
        var progress = job != null && job.kind == JobKind.INITIAL_COMPARISON ? progressView() : finishedComparisonProgress;
        return new ComparisonView(comparisonStatus, "FAILED".equals(comparisonStatus) ? progress.outcome() : null,
                fixture.initial.evidence().inputHash(), fixture.initial.evidence().snapshotHash(),
                fixture.initial.input().at("/payload/run/solverLimits/numWorkers").asInt(), progress,
                List.copyOf(comparisonOptions));
    }

    synchronized ComparisonView compareInitial() {
        if (applied != null || status == Status.INITIAL_RUNNING) throw conflict("PLAN_STATE_CHANGED");
        long id = jobSeq + 1;
        worker.start(() -> solveComparison(id));
        beginJob(JobKind.INITIAL_COMPARISON);
        candidate = null;
        comparisonOptions.clear();
        comparisonPlans.clear();
        comparisonStatus = "RUNNING";
        status = Status.INITIAL_RUNNING;
        errorCode = null;
        return comparison();
    }

    private void solveComparison(long id) {
        String failure = "NO_VALID_CANDIDATE";
        try {
            var scenario = fixture.initial;
            Runnable solving = () -> phase(id, Phase.SOLVING, null);
            Runnable validating = () -> phase(id, Phase.VALIDATING, null);
            comparisonPhase(InitialPlanComparison.BASELINE);
            var baseline = initialComparison.baseline(scenario, initialBudget(), solving, validating);
            addInitialOption(baseline);
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                comparisonPhase(strategy);
                addInitialOption(initialComparison.strategy(scenario, strategy, baseline, initialBudget(), solving, validating));
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            failure = "SOLVER_INTERRUPTED";
        } catch (RuntimeException unexpected) {
            failure = "SOLVER_ERROR";
        } finally {
            synchronized (this) {
                boolean ready = job.completedStrategies == InitialPlanComparison.STRATEGIES.size()
                        && !comparisonPlans.isEmpty();
                if (!ready) {
                    comparisonPlans.clear();
                    comparisonOptions.replaceAll(option -> new InitialOption(null, option.result(), option.assignments()));
                }
                comparisonStatus = ready ? "READY" : "FAILED";
                status = ready ? Status.INITIAL_READY : Status.INITIAL_FAILED;
                errorCode = ready ? null : failure;
                job.currentStrategy = null;
                endJob(id, ready, null, ready ? "PASSED" : null, ready ? "CANDIDATES_READY" : failure);
                finishedComparisonProgress = progressView();
                worker.finish();
            }
        }
    }

    private synchronized void comparisonPhase(String strategy) {
        job.currentStrategy = strategy;
        job.phase = Phase.PREPARING;
    }

    private synchronized void addInitialOption(InitialPlanComparison.Result result) {
        Plan plan = null;
        if (result.metrics() != null && "PASSED".equals(result.javaValidation()) && result.errorCode() == null) {
            String run = fixture.initial.input().at("/payload/run/runId").asText();
            String status = InitialPlanComparison.BASELINE.equals(result.strategy()) ? "FEASIBLE" : result.status();
            plan = Plan.initial(run, version(), result.slots(), status);
            comparisonPlans.put(plan.version(), plan);
        }
        comparisonOptions.add(new InitialOption(plan == null ? null : plan.version(), result,
                plan == null ? List.of() : assignments(plan)));
        job.completedStrategies++;
    }

    synchronized View initial() {
        if (status != Status.NEW && status != Status.INITIAL_FAILED) throw conflict("PLAN_STATE_CHANGED");
        long id = jobSeq + 1;
        worker.start(() -> solveInitial(id));
        beginJob(JobKind.INITIAL);
        status = Status.INITIAL_RUNNING;
        errorCode = null;
        return view();
    }

    private void solveInitial(long id) {
        InitialCandidate result = null;
        String failure = "SOLVER_ERROR";
        try {
            phase(id, Phase.SOLVING, null);
            var initial = SchedulerDemoService.prepareInitial(fixture.initial, STRATEGY);
            var solved = initialSolver.solve(initial.input(), initialBudget());
            phase(id, Phase.VALIDATING, null);
            var verified = initial.verifier().verify(solved);
            String run = fixture.initial.input().at("/payload/run/runId").asText();
            result = new InitialCandidate(run, version(), verified);
        } catch (SchedulerContractException rejected) {
            failure = "CHECK_FAILED";
        } catch (TimeoutException timeout) {
            failure = "SOLVER_TIMEOUT";
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (IOException | SolverAdapter.Unavailable | RuntimeException unavailable) {
            // No unchecked solver or projection failure can promote a candidate.
        } finally {
            synchronized (this) {
                candidate = result;
                status = result == null ? Status.INITIAL_FAILED : Status.INITIAL_READY;
                errorCode = result == null ? failure : null;
                endJob(id, result != null, result == null ? null : result.solverStatus(),
                        result != null ? "PASSED" : "CHECK_FAILED".equals(failure) ? "FAILED" : null,
                        result != null ? "CANDIDATE_READY" : failure);
                worker.finish();
            }
        }
    }

    synchronized View apply(String expected) {
        if (status != Status.INITIAL_READY || applied != null) throw conflict("STALE_PLAN");
        var plan = candidate != null && candidate.version().equals(expected) ? candidate.plan()
                : comparisonPlans.get(expected);
        if (plan == null) throw conflict("STALE_PLAN");
        try {
            revision = store.activate(scope, stored(plan, applied == null ? null : applied.version()), revision);
            keptSinceBasis = 0;
        } catch (PlanStore.Stale changed) {
            throw conflict("STALE_PLAN");
        }
        applied = plan;
        candidate = null;
        comparisonPlans.clear();
        if ("READY".equals(comparisonStatus)) comparisonStatus = "APPLIED";
        status = Status.ACTIVE;
        return view();
    }

    synchronized Ws1CheckResponse check(String patient, String station, String expectedVersion) {
        var visit = fixture.patient(patient);
        if (visit == null) throw new V2ApiException(404, "PATIENT_NOT_FOUND", "找不到展示受檢者");
        if (applied == null || !applied.version().equals(expectedVersion)) throw conflict("STALE_PLAN");
        if (status != Status.ACTIVE) throw conflict("PLAN_NOT_ACTIVE");
        var pending = pending(visit);
        if (pending.isEmpty()) return new Ws1CheckResponse(false, "此受檢者已完成檢查", null, null, List.of(), null);
        var next = pending.get(0);
        var remaining = pending.stream().map(row -> remaining(row.taskId())).toList();
        if (!fixture.station(next).id().equals(station)) {
            return new Ws1CheckResponse(false, "此站點不是目前安排的下一站", null, null, remaining, null);
        }
        String denial = eligibility(next, next.startSec());
        if (denial != null) return new Ws1CheckResponse(false, denial, null, null, remaining, null);
        var confirmation = confirmations.get(patient);
        if (confirmation == null || !confirmation.version().equals(expectedVersion)) {
            confirmation = new Confirmation(UUID.randomUUID().toString(), patient, station, expectedVersion, next);
            confirmations.put(patient, confirmation);
        }
        var exam = fixture.exam(next.taskId());
        return new Ws1CheckResponse(true, "可以進行展示檢查", exam.id(), exam.name(),
                remaining.subList(1, remaining.size()), confirmation.code());
    }

    synchronized Ws2CompleteResponse complete(String code, String patient, String station, String expectedVersion) {
        if (usedCodes.contains(code)) throw conflict("CODE_ALREADY_USED");
        var confirmation = confirmations.get(patient);
        if (confirmation == null || !confirmation.code().equals(code) || !confirmation.patientId().equals(patient)
                || !confirmation.stationId().equals(station)) {
            throw conflict("CONFIRMATION_MISMATCH");
        }
        if (applied == null || !applied.version().equals(expectedVersion)
                || !expectedVersion.equals(confirmation.version())) throw conflict("STALE_PLAN");
        if (status != Status.ACTIVE) throw conflict("PLAN_NOT_ACTIVE");
        var slot = confirmation.slot();
        // taskId is unique per occurrence. Recheck the same owner's current first assignment.
        var pending = pending(fixture.patient(patient));
        if (pending.isEmpty() || !pending.get(0).equals(slot)) throw conflict("STALE_PLAN");

        // WS1 is a qualification check. WS2 simulates one completed occurrence on the session's simulated clock (F1).
        // Write first: memory changes only after the store accepted both events. The start is recorded as its own event
        // (never as the plan); a start already recorded through P2 keeps its recorded time.
        var planned = new PlanStore.Slot(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec());
        String payload = patient + '|' + station + '|' + expectedVersion + '|' + slot.taskId();
        int startedAt = openStart(slot.taskId()).orElse(simulatedStart(slot));
        var started = store.start(scope, new PlanStore.Start(slot.taskId(), planned, startedAt, expectedVersion,
                code + "#S", sha256("START|" + payload), "integrated-demo"), revision);
        switch (started.outcome()) {
            case APPLIED -> revision = started.revision();
            case ALREADY_STARTED, REPLAYED -> startedAt = openStart(slot.taskId()).orElse(startedAt);
            case KEY_REUSED -> throw conflict("CODE_ALREADY_USED");
            default -> throw conflict("STALE_PLAN");
        }
        advance(startedAt);
        int completedAt = simulatedEnd(slot, startedAt);
        var written = store.complete(scope, new PlanStore.Completion(slot.taskId(), planned, completedAt, expectedVersion,
                code, sha256("COMPLETE|" + payload), "integrated-demo"), revision);
        switch (written.outcome()) {
            case APPLIED -> revision = written.revision();
            case REPLAYED, KEY_REUSED -> throw conflict("CODE_ALREADY_USED");
            default -> throw conflict("STALE_PLAN");
        }
        recordCompletion(slot, startedAt, completedAt, code, patient);
        return new Ws2CompleteResponse(true, "展示檢查完成狀態已更新");
    }

    /** The planned simulated end of one occurrence: the planned end (cohort) or a fixed overrun (single patient). */
    private int simulatedCompletionSec(Slot slot) {
        return fixture.cohort ? slot.endSec() : Math.min(fixture.horizon, slot.endSec() + SIMULATED_OVERRUN_SEC);
    }

    /**
     * V2.1 F1: the simulated start of a task. The planned start, unless the session clock is already past it or a hard
     * precedence rule from a completed predecessor needs it later: a start is never recorded before an earlier event.
     */
    private int simulatedStart(Slot slot) {
        return Math.max(Math.max(slot.startSec(), simulatedNowSec),
                fixture.precedenceFloor(slot.taskId(), true, completions));
    }

    private String eligibility(Slot slot, int at) {
        return ExamEligibility.denial(ExamStatus.PENDING, fixture.epoch.toLocalTime(),
                fixture.epoch.plusSeconds(fixture.horizon).toLocalTime(),
                fixture.epoch.plusSeconds(at).toLocalTime(),
                () -> fixture.prerequisitesMet(slot.taskId(), completions));
    }

    /**
     * V2.1 F1: the simulated end of a task started at {@code startedAt}. The planned (A2) end when the work started on
     * time; a delayed start keeps the planned duration; never before the session clock, and always after the start.
     */
    private int simulatedEnd(Slot slot, int startedAt) {
        int at = Math.max(simulatedCompletionSec(slot), startedAt + (slot.endSec() - slot.startSec()));
        at = Math.max(Math.max(at, simulatedNowSec), fixture.precedenceFloor(slot.taskId(), false, completions));
        return Math.max(Math.min(at, fixture.horizon), startedAt + 1);
    }

    /** V2.1 F1: moves the session clock to an event the store accepted; it never moves back. */
    private void advance(int at) { simulatedNowSec = Math.max(simulatedNowSec, at); }

    /** V2.1 F1: the recorded start of a task that is in progress, if any. */
    private OptionalInt openStart(String taskId) {
        return store.load(scope).inProgress().stream().filter(open -> open.taskId().equals(taskId))
                .mapToInt(PlanStore.Start::startedSec).findFirst();
    }

    /** V2.1 F1: the session's simulated clock (seconds from the fixture epoch). */
    synchronized int simulatedNowSec() { return simulatedNowSec; }

    /**
     * Memory follows a completion the store accepted (WS2 or P3). A replan is never started around a started task: the
     * replan input carries completions only, so it could move a task that is already in progress and the store would
     * refuse to activate it. While any task is in progress the replan waits; the completion of the last one starts it.
     */
    private void recordCompletion(Slot slot, int startedAt, int completedAt, String key, String patientToClear) {
        apiCandidate = null; // a P5 candidate does not include this completion
        completions.put(slot.taskId(), new Completion(slot, startedAt, completedAt));
        advance(completedAt);
        usedCodes.add(key);
        if (patientToClear != null) confirmations.remove(patientToClear);
        observationRevision++;
        if (completions.size() == fixture.selectedCount) {
            status = Status.COMPLETE;
        } else if (engine == SchedulerEngine.V23) {
            // V2.3: services in progress are sent to the replan as fixed occupancies, so a replan never waits for
            // them; and a completion close to its planned end keeps the plan instead of rerouting everyone.
            if (Math.abs(completedAt - slot.endSec()) < V23_REPLAN_THRESHOLD_SEC) {
                replansSkipped++;
                keptSinceBasis++;
            } else {
                queueReplan();
            }
        } else if (!store.load(scope).inProgress().isEmpty()) {
            replanWaiting = true;
        } else {
            queueReplan();
        }
    }

    // ---------------------------------------------------------------- V2.1 A2: plan-store API (P1–P4) on this state

    String sessionId() { return fixture.sessionId; }

    OffsetDateTime epoch() { return fixture.epoch; }

    boolean ownsTask(String taskId) { return fixture.initial.tasks().containsKey(taskId); }

    /**
     * The same simulated times as WS2 (F1): what a start or completion of {@code planned} would be recorded at now.
     * P2/P3 recompute it under this instance's lock when the command is applied ({@link #apiStart}, {@link #apiComplete}).
     */
    synchronized int simulatedSec(PlanStore.Slot planned, boolean start) {
        var slot = new Slot(planned.taskId(), planned.offeringId(), planned.startSec(), planned.endSec());
        return start ? simulatedStart(slot) : simulatedEnd(slot, openStart(slot.taskId()).orElse(simulatedStart(slot)));
    }

    /** P1/P4 read the store this instance writes; its revision is the one every command must present. */
    /**
     * The stored state for the plan-store API. V2.3: an on-time completion keeps the active plan, so the plan covers it
     * and the state does not report a replan as pending (V2.2 counts every completion after the plan as owed).
     */
    synchronized PlanStore.State storedState() {
        var state = store.load(scope);
        if (keptSinceBasis == 0 || state.active() == null) return state;
        int basis = Math.min(state.completed().size(), state.planBasis() + keptSinceBasis);
        return new PlanStore.State(state.revision(), state.active(), basis, state.completed(), state.inProgress());
    }

    /** True while a completion is waiting for in-progress work before its replan can start. */
    synchronized boolean replanWaiting() { return replanWaiting; }

    /** V2.3: on-time completions that kept the applied plan instead of replanning. */
    synchronized int replansSkipped() { return replansSkipped; }

    /** V2.3: the scheduler engine of this service. */
    SchedulerEngine engine() { return engine; }

    /** P2. Only the visit's next planned task, only while guidance is active; replays are left to the store. */
    synchronized PlanStore.Result apiStart(PlanStore.Start start, long expectedRevision) {
        if (hasExecutionKey(start.requestKey())) return store.start(scope, start, expectedRevision);
        var refusal = apiGate(start.taskId());
        if (refusal != null) return new PlanStore.Result(refusal, revision);
        // F1: the time is taken on the session clock here, under the lock, so concurrent commands cannot record it
        // out of order. The request key and payload hash are the caller's, so replays still answer REPLAYED.
        var planned = start.slot();
        var slot = new Slot(planned.taskId(), planned.offeringId(), planned.startSec(), planned.endSec());
        int at = simulatedStart(slot);
        if (!completions.containsKey(start.taskId()) && openStart(start.taskId()).isEmpty()
                && expectedRevision == revision && applied != null && applied.version().equals(start.planVersion())
                && applied.slots().contains(slot)) {
            if (!fixture.prerequisitesMet(start.taskId(), completions)) {
                return new PlanStore.Result(PlanStore.Outcome.PREREQUISITES_NOT_MET, revision);
            }
            if (at >= fixture.horizon || !fixture.allowsStart(slot, at) || eligibility(slot, at) != null) {
                return new PlanStore.Result(PlanStore.Outcome.INVALID_TIME, revision);
            }
        }
        var result = store.start(scope, new PlanStore.Start(start.taskId(), planned, at, start.planVersion(),
                start.requestKey(), start.payloadHash(), start.actor()), expectedRevision);
        if (result.outcome() == PlanStore.Outcome.APPLIED) {
            revision = result.revision();
            advance(at);
        }
        return result;
    }

    /** P3. Same rules as {@link #apiStart}; an accepted completion updates memory exactly like WS2. */
    synchronized PlanStore.Result apiComplete(PlanStore.Completion completion, long expectedRevision) {
        if (hasExecutionKey(completion.requestKey())) return store.complete(scope, completion, expectedRevision);
        var refusal = apiGate(completion.taskId());
        if (refusal != null) return new PlanStore.Result(refusal, revision);
        // F1: completed on the session clock, after the recorded start; the order of completions does not matter.
        var planned = completion.slot();
        var slot = new Slot(planned.taskId(), planned.offeringId(), planned.startSec(), planned.endSec());
        var open = openStart(slot.taskId());
        int at = open.isPresent() ? simulatedEnd(slot, open.getAsInt()) : completion.completedSec();
        var result = store.complete(scope, new PlanStore.Completion(completion.taskId(), planned, at,
                completion.planVersion(), completion.requestKey(), completion.payloadHash(), completion.actor()),
                expectedRevision);
        if (result.outcome() == PlanStore.Outcome.APPLIED) {
            revision = result.revision();
            String owner = fixture.owner(slot.taskId()).patientId();
            var confirmation = confirmations.get(owner);
            boolean clear = confirmation != null && confirmation.slot().taskId().equals(slot.taskId());
            recordCompletion(slot, open.orElseThrow(), at, completion.requestKey(), clear ? owner : null);
        }
        return result;
    }

    /** Let the store resolve original replays and key collisions before evaluating a new execution. */
    private boolean hasExecutionKey(String key) {
        var state = store.load(scope);
        return state.inProgress().stream().anyMatch(start -> start.requestKey().equals(key))
                || state.completed().stream().anyMatch(done -> done.start().requestKey().equals(key)
                        || done.completion().requestKey().equals(key));
    }

    // ---------------------------------------------------------------- V2.1 A3: P5 replan candidate, P6 activation

    /**
     * P5. Solves and Java-verifies a replan from the applied plan and every completion, with the same solver and verifier
     * as the automatic replan, and keeps it as an unpublished candidate; nothing is activated. Needs active guidance or an
     * owed replan, at least one completion, no work in progress and the caller's current revision. Guidance pauses while
     * solving (status REPLANNING) exactly like an automatic replan, and the shared single solving slot is used.
     */
    ReplanProposal proposeReplan(long expectedRevision) throws InterruptedException {
        var done = new java.util.concurrent.CompletableFuture<ReplanRun>();
        Plan baseline;
        long observation;
        synchronized (this) {
            if (applied == null || (status != Status.ACTIVE && status != Status.REPLAN_FAILED)) throw conflict("PLAN_NOT_ACTIVE");
            if (expectedRevision != revision) throw conflict("STALE_PLAN");
            if (completions.isEmpty()) throw conflict("NOTHING_TO_REPLAN");
            if (!store.load(scope).inProgress().isEmpty()) throw conflict("WORK_IN_PROGRESS");
            baseline = applied;
            observation = observationRevision;
            var completed = new LinkedHashMap<>(completions);
            var resume = status;
            long id = jobSeq + 1;
            worker.start(() -> solveCandidate(baseline, completed, observation, resume, done, id));
            beginJob(JobKind.CANDIDATE);
            status = Status.REPLANNING;
            apiCandidate = null;
        }
        ReplanRun run;
        try {
            run = done.get(replanBudget().plusSeconds(10).toMillis(), java.util.concurrent.TimeUnit.MILLISECONDS);
        } catch (java.util.concurrent.TimeoutException | java.util.concurrent.ExecutionException late) {
            throw new V2ApiException(503, "SOLVER_TIMEOUT", "重排求解逾時");
        }
        synchronized (this) {
            if (run.next() == null) throw new V2ApiException(422, run.failure(), "重排沒有產生可驗算通過的候選");
            var candidate = apiCandidate;
            if (candidate == null || candidate.plan() != run.next()) throw conflict("STALE_PLAN");
            return new ReplanProposal(fixture.sessionId, candidate.baseRevision(), baseline.version(), candidate.plan());
        }
    }

    private void solveCandidate(Plan baseline, Map<String, Completion> completed, long observation, Status resume,
                                java.util.concurrent.CompletableFuture<ReplanRun> done, long id) {
        var run = new ReplanRun(null, "SOLVER_ERROR");
        try {
            run = computeReplan(baseline, completed, List.of(), observation, id);
        } finally {
            synchronized (this) {
                if (activeReplan(baseline, observation)) {
                    status = resume; // guidance continues on the applied plan until P6
                    apiCandidate = run.next() == null ? null : new ApiCandidate(run.next(), baseline, revision, observation);
                    endJob(id, run.next() != null, run.next() == null ? null : run.next().solverStatus(),
                            run.next() != null ? "PASSED" : null, run.next() != null ? "CANDIDATE_READY" : run.failure());
                } else {
                    endJob(id, false, null, null, "SUPERSEDED");
                }
                worker.finish();
            }
            done.complete(run);
        }
    }

    /**
     * P6. Activates the P5 candidate through the store, only if it is the current candidate, the caller's revision is
     * current and nothing was started or completed since it was computed. The client never sends slots.
     */
    synchronized ActivatedPlan activateCandidate(String version, long expectedRevision) {
        var candidate = apiCandidate;
        if (candidate == null || !candidate.plan().version().equals(version)) {
            throw new V2ApiException(404, "CANDIDATE_NOT_FOUND", "找不到此重排候選");
        }
        if (status != Status.ACTIVE && status != Status.REPLAN_FAILED) throw conflict("PLAN_NOT_ACTIVE");
        if (expectedRevision != revision || candidate.baseRevision() != revision || applied != candidate.baseline()
                || observationRevision != candidate.observationRevision()) throw conflict("STALE_PLAN");
        try {
            revision = store.activate(scope, stored(candidate.plan(), applied.version()), revision);
            keptSinceBasis = 0;
        } catch (RuntimeException refused) {
            throw conflict("STALE_PLAN");
        }
        String parent = applied.version();
        applied = candidate.plan();
        previousPlanVersion = parent;
        apiCandidate = null;
        status = Status.ACTIVE;
        errorCode = null;
        replanWaiting = false;
        return new ActivatedPlan(fixture.sessionId, applied.version(), parent, revision);
    }

    /**
     * Refusal before the store is asked, or null to let the store decide. Work already started or completed always goes
     * to the store, so replays answer REPLAYED and repeats ALREADY_STARTED / ALREADY_COMPLETED. New work needs active
     * guidance and must be the visit's first pending task of the applied plan (the order WS1 enforces); otherwise the
     * caller is told to reload (STALE_PLAN).
     */
    private PlanStore.Outcome apiGate(String taskId) {
        if (completions.containsKey(taskId)) return null;
        if (store.load(scope).inProgress().stream().anyMatch(open -> open.taskId().equals(taskId))) return null;
        if (status != Status.ACTIVE || applied == null) return PlanStore.Outcome.STALE_PLAN;
        var visit = fixture.owner(taskId);
        if (visit == null) return PlanStore.Outcome.NOT_IN_PLAN;
        var next = pending(visit);
        if (next.isEmpty() || !next.get(0).taskId().equals(taskId)) return PlanStore.Outcome.STALE_PLAN;
        return null;
    }

    synchronized View retry() {
        if (status != Status.REPLAN_FAILED) throw conflict("PLAN_STATE_CHANGED");
        queueReplan();
        return view();
    }

    private void queueReplan() {
        replanWaiting = false;
        apiCandidate = null;
        var baseline = applied;
        var completed = new LinkedHashMap<>(completions);
        var started = engine == SchedulerEngine.V23 ? List.copyOf(store.load(scope).inProgress()) : List.<PlanStore.Start>of();
        long revision = observationRevision;
        long id = jobSeq + 1;
        try {
            worker.start(() -> solveReplan(baseline, completed, started, revision, id));
            beginJob(JobKind.REPLAN);
            status = Status.REPLANNING;
            errorCode = null;
        } catch (V2ApiException refusal) {
            status = Status.REPLAN_FAILED;
            errorCode = refusal.code();
        }
    }

    /** The automatic replan after a completion: solve, verify and activate. */
    private void solveReplan(Plan baseline, Map<String, Completion> completed, List<PlanStore.Start> started,
                             long revision, long id) {
        var run = new ReplanRun(null, "SOLVER_ERROR");
        try {
            run = computeReplan(baseline, completed, started, revision, id);
        } finally {
            synchronized (this) {
                Plan next = run.next();
                String failure = run.failure();
                if (activeReplan(baseline, revision)) {
                    if (next != null) {
                        try {
                            this.revision = store.activate(scope, stored(next, baseline.version()), this.revision);
                            keptSinceBasis = 0;
                        } catch (RuntimeException rejected) {
                            // Any store failure (stale revision, invalid plan, I/O) must not skip worker.finish().
                            next = null;
                            failure = "PERSISTENCE_CONFLICT";
                        }
                    }
                    if (next != null) {
                        previousPlanVersion = applied.version();
                        applied = next;
                    }
                    status = next == null ? Status.REPLAN_FAILED : Status.ACTIVE;
                    errorCode = next == null ? failure : null;
                    endJob(id, next != null, run.next() == null ? null : run.next().solverStatus(),
                            next != null ? "PASSED" : run.next() != null ? "PASSED" : null,
                            next != null ? "ACTIVATED" : failure);
                } else {
                    endJob(id, false, null, null, "SUPERSEDED");
                }
                worker.finish();
            }
        }
    }

    /** A verified replan candidate ({@code next}) or the reason there is none ({@code failure}). */
    private record ReplanRun(Plan next, String failure) {}

    /** Solve and Java-verify a replan from {@code baseline} and the completions; activates nothing. */
    private ReplanRun computeReplan(Plan baseline, Map<String, Completion> completed, List<PlanStore.Start> started,
                                    long revision, long id) {
        Plan next = null;
        String failure = "SOLVER_ERROR";
        try {
            var last = completed.values().stream().reduce((first, second) -> second).orElseThrow();
            String runId = version();
            byte[] draft = fixture.prepare(baseline.runId(), baseline.version(), runId, revision, baseline.slots(),
                    completed, last, started);
            var pinned = fixture.evidence(draft, IntegratedDemoFixture.replanAt(completed, started));
            phase(id, Phase.SOLVING, null);
            var run = analysis.solve(draft, () -> evidence(baseline, revision, pinned), replanBudget());
            failure = run.outcome();
            if ("CANDIDATE_READY".equals(run.outcome())) {
                phase(id, Phase.VALIDATING, run.solverStatus());
                var report = analysis.read(run, () -> evidence(baseline, revision, pinned), fixture.owner(last.slot().taskId()).id());
                failure = report.outcome();
                if ("CANDIDATE_READY".equals(report.outcome())) {
                    var slots = new ArrayList<Slot>();
                    var running = new java.util.HashSet<String>();
                    started.forEach(open -> running.add(open.taskId()));
                    for (var slot : baseline.slots()) {
                        // completed work and (V2.3) work in progress keep the slot they were started from
                        if (completed.containsKey(slot.taskId()) || running.contains(slot.taskId())) slots.add(slot);
                    }
                    report.comparison().candidate().byVisit().forEach(group -> group.assignments().forEach(row -> {
                        if (!running.contains(row.taskId()))
                            slots.add(new Slot(row.taskId(), row.offeringId(), row.startSec(), row.endSec()));
                    }));
                    next = new Plan(runId, report.comparison().versions().candidateRevision(), slots, run.solverStatus());
                }
            }
        } catch (IOException | RuntimeException invalid) {
            failure = "INPUT_INVALID";
        }
        return new ReplanRun(next, next == null ? failure : null);
    }

    private synchronized SnapshotEvidence evidence(Plan baseline, long revision, SnapshotEvidence pinned) {
        if (activeReplan(baseline, revision)) return pinned;
        return new SnapshotEvidence(null, null, pinned.currentSec(), true);
    }

    private boolean activeReplan(Plan baseline, long revision) {
        return status == Status.REPLANNING && applied == baseline && observationRevision == revision;
    }

    private List<Slot> pending(Visit visit) {
        return applied.slots().stream().filter(row -> fixture.owner(row.taskId()).equals(visit))
                .filter(row -> !completions.containsKey(row.taskId()))
                .sorted(Comparator.comparingInt(Slot::startSec)).toList();
    }

    private List<Assignment> assignments(Plan plan) {
        return plan.slots().stream().filter(row -> !completions.containsKey(row.taskId()))
                .sorted(Comparator.comparingInt(Slot::startSec)).map(this::assignment).toList();
    }

    private Assignment assignment(Slot row) {
        var exam = fixture.exam(row.taskId());
        var station = fixture.station(row);
        return new Assignment(fixture.owner(row.taskId()).patientId(), row.taskId(), fixture.initial.tasks().get(row.taskId()).path("occurrenceNo").asInt(),
                row.offeringId(), exam.id(), exam.name(), station.id(), station.name(), row.startSec(), row.endSec());
    }

    private RemainingExamResponse remaining(String taskId) {
        var exam = fixture.exam(taskId);
        return new RemainingExamResponse(exam.id(), exam.name());
    }

    /** Subprocess ceiling for the initial solve: the fixture's CP-SAT wall time plus a fixed transport margin. */
    Duration initialBudget() {
        return Duration.ofSeconds(fixture.initialWallSec).plus(IntegratedDemoFixture.Cohort.TRANSPORT_MARGIN);
    }

    /** Subprocess ceiling for a dynamic replan, bounded the same way. */
    Duration replanBudget() {
        return Duration.ofSeconds(fixture.size.replanWallSec).plus(IntegratedDemoFixture.Cohort.TRANSPORT_MARGIN);
    }

    private static String version() { return "SYN-" + UUID.randomUUID(); }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    private static V2ApiException conflict(String code) {
        return new V2ApiException(409, code, switch (code) {
            case "CODE_ALREADY_USED" -> "確認碼已使用，請勿重複提交";
            case "CONFIRMATION_MISMATCH" -> "確認碼不屬於目前的受檢者或站點";
            case "STALE_PLAN" -> "展示排程版本已變更，請重新查詢";
            default -> "目前的展示狀態不允許此操作";
        });
    }
}

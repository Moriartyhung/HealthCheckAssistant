package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore.Outcome;
import org.springframework.dao.DataAccessException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import java.util.regex.Pattern;

/**
 * Stage 07B W1: the plan-store API over one {@link PlanStore} (in the isolated test environment, {@link OraclePlanStore}
 * on {@code HEALTH_CHECK_TEST}). It is not itself a {@link PlanStore}, so the store can never be injected elsewhere.
 *
 * <ul>
 *   <li>Actual start and completion times are taken from the directory clock (Oracle {@code SYSTIMESTAMP}); the client
 *       cannot send a time.</li>
 *   <li>{@code X-HC-State-Rev} is the optimistic revision; any change since the client read it is {@code STALE_PLAN}.</li>
 *   <li>The client's {@code Idempotency-Key} is the request key. The payload hash covers only what the client sent
 *       (action, session, task, revision, optional plan version), so a retry of the same request is {@code REPLAYED} and
 *       the same key with different content is refused with 409.</li>
 *   <li>Every {@link Outcome} is mapped explicitly; nothing falls back to a default.</li>
 * </ul>
 * Re-planning, queueing, cancelling, skipping and check-in are not part of this API.
 */
final class OraclePlanStoreApiService {
    private static final Pattern ID = Pattern.compile("[1-9][0-9]{0,18}");
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{1,64}");
    private static final Pattern VERSION = Pattern.compile("[A-Za-z0-9._:-]{1,80}");
    private static final Pattern REVISION = Pattern.compile("0|[1-9][0-9]{0,17}");
    private static final Pattern ACTOR = Pattern.compile("[A-Za-z0-9._@-]{1,64}");

    record SlotView(String taskId, String offeringId, int startSec, int endSec) {
        static SlotView of(PlanStore.Slot slot) {
            return new SlotView(slot.taskId(), slot.offeringId(), slot.startSec(), slot.endSec());
        }
    }

    record PlanView(String version, String parentVersion, String runId, String solverStatus, String javaValidation,
                    List<SlotView> slots) {}

    /** One execution: the planned slot it ran in and its actual times (seconds from the session epoch). */
    record ExecutionView(String taskId, String status, String planVersion, SlotView plannedSlot, int startedSec,
                         Integer completedSec) {}

    record PlanStateResponse(String sessionId, long revision, String epochAt, PlanView active, int planBasis,
                             boolean replanPending, List<ExecutionView> completed, List<ExecutionView> inProgress) {}

    record TaskExecutionsResponse(String taskId, String sessionId, long revision, String status,
                                  List<ExecutionView> executions) {}

    record CommandResponse(String sessionId, String taskId, String outcome, long revision, int actualSec) {}

    private enum Action { START, COMPLETE }

    private final PlanStore store;
    private final PlanStoreDirectory directory;

    OraclePlanStoreApiService(PlanStore store, PlanStoreDirectory directory) {
        this.store = Objects.requireNonNull(store);
        this.directory = Objects.requireNonNull(directory);
    }

    // ---------------------------------------------------------------- reads

    PlanStateResponse planState(String sessionId) {
        id(sessionId);
        var clock = call(() -> directory.session(sessionId)).orElseThrow(OraclePlanStoreApiService::sessionNotFound);
        var state = call(() -> store.load(sessionId));
        var active = state.active() == null ? null : new PlanView(state.active().version(), state.active().parentVersion(),
                state.active().runId(), state.active().solverStatus(), state.active().javaValidation(),
                state.active().slots().stream().map(SlotView::of).toList());
        return new PlanStateResponse(sessionId, state.revision(), clock.startsAt() == null ? null : clock.startsAt().toString(),
                active, state.planBasis(), state.replanPending(), state.completed().stream().map(OraclePlanStoreApiService::view).toList(),
                state.inProgress().stream().map(OraclePlanStoreApiService::view).toList());
    }

    TaskExecutionsResponse executions(String taskId) {
        id(taskId);
        var sessionId = call(() -> directory.sessionOfTask(taskId)).orElseThrow(OraclePlanStoreApiService::taskNotFound);
        var state = call(() -> store.load(sessionId));
        var rows = new ArrayList<ExecutionView>();
        state.completed().stream().filter(done -> done.taskId().equals(taskId)).map(OraclePlanStoreApiService::view).forEach(rows::add);
        state.inProgress().stream().filter(open -> open.taskId().equals(taskId)).map(OraclePlanStoreApiService::view).forEach(rows::add);
        String status = rows.isEmpty() ? "PENDING" : rows.stream().anyMatch(row -> row.status().equals("IN_PROGRESS"))
                ? "IN_PROGRESS" : "COMPLETED";
        return new TaskExecutionsResponse(taskId, sessionId, state.revision(), status, List.copyOf(rows));
    }

    // ---------------------------------------------------------------- commands

    CommandResponse start(String sessionId, String taskId, String idempotencyKey, String stateRev, String planVersion,
                          String principal) {
        return command(Action.START, sessionId, taskId, idempotencyKey, stateRev, planVersion, principal);
    }

    CommandResponse complete(String sessionId, String taskId, String idempotencyKey, String stateRev, String planVersion,
                             String principal) {
        return command(Action.COMPLETE, sessionId, taskId, idempotencyKey, stateRev, planVersion, principal);
    }

    private CommandResponse command(Action action, String sessionId, String taskId, String key, String stateRev,
                                    String planVersion, String principal) {
        id(sessionId);
        id(taskId);
        if (key == null || !KEY.matcher(key).matches()) throw V2ApiException.invalid();
        if (stateRev == null || !REVISION.matcher(stateRev).matches()) throw V2ApiException.invalid();
        if (planVersion != null && !VERSION.matcher(planVersion).matches()) throw V2ApiException.invalid();
        long expected = Long.parseLong(stateRev);

        var clock = call(() -> directory.session(sessionId)).orElseThrow(OraclePlanStoreApiService::sessionNotFound);
        var owner = call(() -> directory.sessionOfTask(taskId));
        if (owner.isEmpty() || !owner.get().equals(sessionId)) throw taskNotFound();
        var state = call(() -> store.load(sessionId));
        var slot = slot(state, taskId);
        if (state.active() == null) throw new V2ApiException(409, "PLAN_NOT_ACTIVE", "此場次尚無已套用的排程");
        if (slot == null) throw failure(Outcome.NOT_IN_PLAN);
        String version = planVersion != null ? planVersion : state.active().version();
        var simulated = directory.simulatedActualSec(sessionId, slot, action == Action.START);
        int actual = simulated.isPresent() ? simulated.getAsInt() : actualSec(clock);

        String hash = sha256(action + "|" + sessionId + "|" + taskId + "|" + expected + "|" + (planVersion == null ? "" : planVersion));
        String actor = actor(principal);
        var result = call(() -> action == Action.START
                ? store.start(sessionId, new PlanStore.Start(taskId, slot, actual, version, key, hash, actor), expected)
                : store.complete(sessionId, new PlanStore.Completion(taskId, slot, actual, version, key, hash, actor), expected));
        return switch (result.outcome()) {
            // V2.1 F1: the synthetic demo takes the simulated time under its own lock when it applies the command, so the
            // response reports what was recorded. Oracle mode has no simulated time and is unchanged.
            case APPLIED -> new CommandResponse(sessionId, taskId, Outcome.APPLIED.name(), result.revision(),
                    simulated.isPresent() ? recorded(action, sessionId, taskId) : actual);
            case REPLAYED -> new CommandResponse(sessionId, taskId, Outcome.REPLAYED.name(), result.revision(),
                    recorded(action, sessionId, taskId));
            case KEY_REUSED, ALREADY_STARTED, ALREADY_COMPLETED, NOT_STARTED, STALE_PLAN, NOT_IN_PLAN, INVALID_TIME,
                 PREREQUISITES_NOT_MET, SESSION_NOT_OPEN, VISIT_NOT_ELIGIBLE -> throw failure(result.outcome());
        };
    }

    /** The actual time the replayed request recorded the first time. */
    private int recorded(Action action, String sessionId, String taskId) {
        var state = call(() -> store.load(sessionId));
        for (var done : state.completed()) {
            if (done.taskId().equals(taskId))
                return action == Action.START ? done.start().startedSec() : done.completion().completedSec();
        }
        for (var open : state.inProgress()) {
            if (open.taskId().equals(taskId) && action == Action.START) return open.startedSec();
        }
        throw new IllegalStateException("Replayed request has no recorded event");
    }

    // ---------------------------------------------------------------- mapping

    /** HTTP status and error code for every refusal outcome (Stage 07B §5, D-11). */
    static V2ApiException failure(Outcome outcome) {
        return switch (outcome) {
            case KEY_REUSED -> new V2ApiException(409, "IDEMPOTENCY_KEY_REUSED", "此冪等鍵已用於不同的請求");
            case ALREADY_STARTED -> new V2ApiException(409, "ALREADY_STARTED", "此檢查已開始");
            case ALREADY_COMPLETED -> new V2ApiException(409, "ALREADY_COMPLETED", "此檢查已完成");
            case NOT_STARTED -> new V2ApiException(409, "NOT_STARTED", "此檢查尚未開始");
            case STALE_PLAN -> new V2ApiException(409, "STALE_PLAN", "排程狀態已變更，請重新查詢");
            case NOT_IN_PLAN -> new V2ApiException(409, "NOT_IN_PLAN", "此檢查不在目前的排程中");
            case INVALID_TIME -> new V2ApiException(422, "INVALID_TIME", "實際時間不合法");
            case PREREQUISITES_NOT_MET -> new V2ApiException(409, "PREREQUISITES_NOT_MET", "前置檢查尚未完成");
            case SESSION_NOT_OPEN -> new V2ApiException(409, "SESSION_NOT_OPEN", "場次未開放");
            case VISIT_NOT_ELIGIBLE -> new V2ApiException(409, "VISIT_NOT_ELIGIBLE", "受檢者尚未報到或已結束");
            case APPLIED, REPLAYED -> throw new IllegalArgumentException("Not a refusal: " + outcome);
        };
    }

    /** Store and directory failures: stale reads, refused stored data, invalid identifiers and database errors. */
    private static <T> T call(Supplier<T> body) {
        try {
            return body.get();
        } catch (PlanStore.Stale stale) {
            throw failure(Outcome.STALE_PLAN);
        } catch (PlanStore.Refused refused) {
            throw new V2ApiException(409, refused.issue(), "儲存的執行資料無法使用（" + refused.status() + "）");
        } catch (DataAccessException unavailable) {
            var error = new V2ApiException(503, "PERSISTENCE_UNAVAILABLE", "排程資料暫時無法存取");
            error.initCause(unavailable); // the V2 handler logs the type and SQL error code, never the message
            throw error;
        }
    }

    // ---------------------------------------------------------------- helpers

    private static PlanStore.Slot slot(PlanStore.State state, String taskId) {
        if (state.active() != null) {
            for (var slot : state.active().slots()) if (slot.taskId().equals(taskId)) return slot;
        }
        // A replay after a re-plan: the executed slot is kept, so it is still found through its recorded events.
        for (var open : state.inProgress()) if (open.taskId().equals(taskId)) return open.slot();
        for (var done : state.completed()) if (done.taskId().equals(taskId)) return done.completion().slot();
        return null;
    }

    /** Whole seconds from the session epoch to the database clock, never in the future. */
    private static int actualSec(PlanStoreDirectory.SessionClock clock) {
        if (clock.startsAt() == null) throw new V2ApiException(409, "SESSION_WINDOW_MISSING", "場次缺少開始時間");
        long seconds = Duration.between(clock.startsAt(), clock.now()).getSeconds();
        if (seconds < 0 || seconds > Integer.MAX_VALUE) throw failure(Outcome.INVALID_TIME);
        return (int) seconds;
    }

    private static ExecutionView view(PlanStore.Done done) {
        return new ExecutionView(done.taskId(), "COMPLETED", done.start().planVersion(), SlotView.of(done.start().slot()),
                done.start().startedSec(), done.completion().completedSec());
    }

    private static ExecutionView view(PlanStore.Start open) {
        return new ExecutionView(open.taskId(), "IN_PROGRESS", open.planVersion(), SlotView.of(open.slot()), open.startedSec(), null);
    }

    private static void id(String value) {
        if (value == null || !ID.matcher(value).matches()) throw V2ApiException.invalid();
    }

    private static String actor(String principal) {
        return principal != null && ACTOR.matcher(principal).matches() ? "v2-api:" + principal : "v2-api";
    }

    private static V2ApiException sessionNotFound() { return new V2ApiException(404, "SESSION_NOT_FOUND", "找不到場次"); }

    private static V2ApiException taskNotFound() { return new V2ApiException(404, "TASK_NOT_FOUND", "找不到此場次的檢查項目"); }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }
}

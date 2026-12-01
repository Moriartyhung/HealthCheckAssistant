package com.healthcheckassistant.v2.scheduling.oracle;

import com.healthcheckassistant.v2.common.V2ExceptionHandler;
import com.healthcheckassistant.v2.scheduling.persistence.InMemoryPlanStore;
import com.healthcheckassistant.v2.scheduling.persistence.PlanStore;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Stage 07B W1 HTTP shape over the in-memory reference store; no database and no security filters. */
class OraclePlanStoreApiControllerTest {
    private static final OffsetDateTime EPOCH = OffsetDateTime.parse("2026-11-21T08:00:00+08:00");
    private final InMemoryPlanStore store = new InMemoryPlanStore();
    private OffsetDateTime now = EPOCH.plusMinutes(10);
    private final MockMvc mvc;

    OraclePlanStoreApiControllerTest() {
        var directory = new PlanStoreDirectory() {
            @Override public Optional<SessionClock> session(String id) {
                return "1".equals(id) ? Optional.of(new SessionClock(EPOCH, now)) : Optional.empty();
            }
            @Override public Optional<String> sessionOfTask(String taskId) {
                return List.of("101", "102").contains(taskId) ? Optional.of("1") : Optional.empty();
            }
        };
        mvc = MockMvcBuilders.standaloneSetup(new OraclePlanStoreApiController(new OraclePlanStoreApiService(store, directory)))
                .setControllerAdvice(new V2ExceptionHandler()).build();
        store.activate("1", new PlanStore.Plan("SYN-V1", null, "RUN-1", "OPTIMAL", "PASSED",
                List.of(new PlanStore.Slot("101", "11", 60, 180), new PlanStore.Slot("102", "12", 240, 360))), 0);
    }

    @Test void planStateCarriesTheRevisionHeaderAndNoStore() throws Exception {
        mvc.perform(get("/api/v2/sessions/1/plan-state"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-HC-State-Rev", "1"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.sessionId").value("1"))
                .andExpect(jsonPath("$.revision").value(1))
                .andExpect(jsonPath("$.active.version").value("SYN-V1"))
                .andExpect(jsonPath("$.active.slots.length()").value(2))
                .andExpect(jsonPath("$.replanPending").value(false));
    }

    @Test void startCompleteAndExecutions() throws Exception {
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "1"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-HC-State-Rev", "2"))
                .andExpect(jsonPath("$.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.actualSec").value(600));
        // D-11: same key and content returns the original result.
        now = now.plusSeconds(30);
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("REPLAYED"))
                .andExpect(jsonPath("$.revision").value(2))
                .andExpect(jsonPath("$.actualSec").value(600));
        // D-11: same key, different content.
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "2"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("IDEMPOTENCY_KEY_REUSED"))
                .andExpect(jsonPath("$.requestId").isNotEmpty());
        mvc.perform(post("/api/v2/sessions/1/tasks/101/complete").header("Idempotency-Key", "k-2").header("X-HC-State-Rev", "2")
                        .header("X-HC-Plan-Version", "SYN-V1"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.outcome").value("APPLIED"))
                .andExpect(jsonPath("$.actualSec").value(630));
        mvc.perform(get("/api/v2/tasks/101/executions"))
                .andExpect(status().isOk())
                .andExpect(header().string("X-HC-State-Rev", "3"))
                .andExpect(jsonPath("$.status").value("COMPLETED"))
                .andExpect(jsonPath("$.executions[0].startedSec").value(600))
                .andExpect(jsonPath("$.executions[0].completedSec").value(630))
                .andExpect(jsonPath("$.executions[0].plannedSlot.startSec").value(60));
        mvc.perform(get("/api/v2/tasks/102/executions")).andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test void conflictsAndInvalidTimes() throws Exception {
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "0"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("STALE_PLAN"));
        mvc.perform(post("/api/v2/sessions/1/tasks/101/complete").header("Idempotency-Key", "k-2").header("X-HC-State-Rev", "1"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("NOT_STARTED"));
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-3").header("X-HC-State-Rev", "1"))
                .andExpect(status().isOk());
        mvc.perform(post("/api/v2/sessions/1/tasks/101/complete").header("Idempotency-Key", "k-4").header("X-HC-State-Rev", "2"))
                .andExpect(status().isUnprocessableEntity()).andExpect(jsonPath("$.code").value("INVALID_TIME"));
    }

    @Test void malformedOrUnknownRequestsWriteNothing() throws Exception {
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("X-HC-State-Rev", "1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-1"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        // The client cannot send a time, a slot or an actor.
        mvc.perform(post("/api/v2/sessions/1/tasks/101/start").header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "1")
                        .contentType("application/json").content("{\"startedSec\":1}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.code").value("INVALID_INPUT"));
        mvc.perform(post("/api/v2/sessions/abc/tasks/101/start").header("Idempotency-Key", "k-1").header("X-HC-State-Rev", "1"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/sessions/integrated-demo:SCALE_100/plan-state")).andExpect(status().isBadRequest());
        mvc.perform(get("/api/v2/sessions/2/plan-state"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("SESSION_NOT_FOUND"));
        mvc.perform(get("/api/v2/tasks/999/executions"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("TASK_NOT_FOUND"));
        mvc.perform(get("/api/v2/sessions/1/plan-state")).andExpect(header().string("X-HC-State-Rev", "1"));
    }
}

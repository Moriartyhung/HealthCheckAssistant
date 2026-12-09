package com.healthcheckassistant.v2.scheduling.demo;

import com.healthcheckassistant.v2.scheduling.SchedulerTestEngine;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.common.V2ApiException;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static com.healthcheckassistant.v2.scheduling.demo.IntegratedDemoFixture.Cohort.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Real Python CP-SAT and the independent Java verifier on the integrated synthetic cohorts. Enabled with
 * -Dscheduler.cohort.python=&lt;python&gt;; metrics go to target/cohort-scale-benchmark.jsonl.
 */
@EnabledIfSystemProperty(named = "scheduler.cohort.python", matches = ".+")
class IntegratedCohortScaleTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Path OUTPUT = Path.of("target/cohort-scale-benchmark.jsonl");

    /** Records every exchange and can inject one failure for the next dynamic call. */
    private static final class Recorder implements SolverAdapter {
        final SolverAdapter real;
        final List<byte[]> inputs = new CopyOnWriteArrayList<>();
        final List<byte[]> replies = new CopyOnWriteArrayList<>();
        final AtomicReference<String> inject = new AtomicReference<>();
        final String name;

        Recorder(SolverAdapter real, String name) {
            this.real = real;
            this.name = name;
        }

        @Override
        public byte[] solve(byte[] input, Duration timeout) throws java.io.IOException,
                java.util.concurrent.TimeoutException, InterruptedException, SolverAdapter.Unavailable {
            inputs.add(input);
            if (name != null) {
                Files.createDirectories(Path.of("target/cohort100"));
                Files.write(Path.of("target/cohort100/" + name + "-" + inputs.size() + ".json"), input);
            }
            String mode = inject.getAndSet(null);
            if ("UNAVAILABLE".equals(mode)) throw new SolverAdapter.Unavailable();
            if ("TIMEOUT".equals(mode)) throw new java.util.concurrent.TimeoutException();
            byte[] reply = real.solve(input, timeout);
            if ("TAMPER".equals(mode)) {
                var tree = JSON.readTree(reply);
                var first = (ObjectNode) tree.at("/proposal/assignments/0");
                // A one-second service interval contradicts every offering's duration.
                first.put("endSec", first.path("startSec").asInt() + 1);
                reply = JSON.writeValueAsBytes(tree);
            }
            replies.add(reply);
            return reply;
        }
    }

    @Test
    void scaleBenchmarkTenThirtyFifty() throws Exception {
        for (var size : List.of(SCALE_10, SCALE_30, SCALE_50)) run(size, 3, false);
    }

    @Test
    void hundredVisitsShareOneVerifiedScheduleAndReplanAfterEveryCompletion() throws Exception {
        run(SCALE_100, 3, true);
    }

    private void run(IntegratedDemoFixture.Cohort size, int completions, boolean failures) throws Exception {
        var initial = new Recorder(adapter(SchedulerTestEngine.strategy()), null);
        var dynamic = new Recorder(adapter(SchedulerTestEngine.dynamicAnalysis()), "replan-input-" + size.visits);
        var fixture = new IntegratedDemoFixture(size);
        try (var worker = new SchedulerDemoWorker()) {
            var demo = new IntegratedDemoService(initial, new DynamicRouteAnalysis(dynamic), worker, size);
            long started = System.nanoTime();
            demo.initial();
            var candidate = await(demo, view -> !"INITIAL_RUNNING".equals(view.status()), demo.initialBudget());
            double initialSec = seconds(started);
            var initialReply = initial.replies.isEmpty() ? null : JSON.readTree(initial.replies.get(0));
            var record = new LinkedHashMap<String, Object>();
            record.put("step", "initial");
            record.put("visits", size.visits);
            record.put("tasks", fixture.selectedCount);
            record.put("status", candidate.status());
            record.put("errorCode", candidate.errorCode());
            record.put("solverStatus", candidate.solverStatus());
            record.put("javaValidation", candidate.javaValidation());
            record.put("solverWallSec", initialReply == null ? null : initialReply.at("/result/solver/diagnostics/wallTimeSec").asText(null));
            record.put("objective", initialReply == null ? null : initialReply.at("/result/solver/objectiveValue").asText(null));
            record.put("bound", initialReply == null ? null : initialReply.at("/result/solver/bestObjectiveBound").asText(null));
            record.put("endToEndSec", initialSec);
            record.put("inputBytes", initial.inputs.get(0).length);
            record.put("outputBytes", initialReply == null ? null : initial.replies.get(0).length);
            write(size, record);
            assertEquals("INITIAL_READY", candidate.status(), candidate::toString);
            assertTrue(Set.of("OPTIMAL", "FEASIBLE").contains(candidate.solverStatus()), candidate.solverStatus());
            assertEquals("PASSED", candidate.javaValidation());
            assertTrue(candidate.assignments().isEmpty(), "a candidate is not guidance before it is applied");
            assertEquals(fixture.selectedCount, candidate.candidate().size());
            assertEquals("STALE_PLAN", assertThrows(V2ApiException.class, () -> demo.apply("SYN-expired")).code());

            var plan = demo.apply(candidate.candidateVersion());
            assertPlan(fixture, plan, record);
            record.replace("step", "initial-metrics");
            write(size, record);

            // Wrong station, expired version and cross-visit confirmation codes are refused.
            var first = plan.assignments().get(0);
            var other = plan.assignments().stream().filter(row -> !row.patientId().equals(first.patientId())
                    && !row.stationId().equals(first.stationId())).findFirst().orElseThrow();
            assertFalse(demo.check(first.patientId(), other.stationId(), plan.planVersion()).allowed());
            assertEquals("STALE_PLAN", assertThrows(V2ApiException.class,
                    () -> demo.check(first.patientId(), first.stationId(), "SYN-expired")).code());

            var view = plan;
            var completedTasks = new ArrayList<String>();
            var completedPatients = new ArrayList<String>();
            for (int step = 1; step <= completions; step++) {
                final var before0 = view;
                // Each completion comes from a visit that has not completed anything yet.
                var next = before0.assignments().stream().filter(row -> !completedPatients.contains(row.patientId()))
                        .filter(row -> firstOf(before0, row.patientId()).taskId().equals(row.taskId()))
                        .findFirst().orElseThrow();
                var check = demo.check(next.patientId(), next.stationId(), before0.planVersion());
                assertTrue(check.allowed(), check.message());
                var otherVisit = before0.assignments().stream().filter(row -> !row.patientId().equals(next.patientId()))
                        .findFirst().orElseThrow();
                assertEquals("CONFIRMATION_MISMATCH", assertThrows(V2ApiException.class,
                        () -> demo.complete(check.code1(), otherVisit.patientId(), otherVisit.stationId(),
                                before0.planVersion())).code());
                int before = dynamic.inputs.size();
                started = System.nanoTime();
                demo.complete(check.code1(), next.patientId(), next.stationId(), before0.planVersion());
                assertEquals("CODE_ALREADY_USED", assertThrows(V2ApiException.class,
                        () -> demo.complete(check.code1(), next.patientId(), next.stationId(), before0.planVersion())).code());
                var after = await(demo, row -> !"REPLANNING".equals(row.status()), demo.replanBudget());
                double replanSec = seconds(started);
                completedTasks.add(next.taskId());
                completedPatients.add(next.patientId());
                var input = JSON.readTree(dynamic.inputs.get(before));
                var reply = dynamic.replies.size() > before ? JSON.readTree(dynamic.replies.get(before)) : null;
                var row = new LinkedHashMap<String, Object>();
                row.put("step", "replan-" + step);
                row.put("visits", size.visits);
                row.put("tasks", fixture.selectedCount);
                row.put("status", after.status());
                row.put("errorCode", after.errorCode());
                row.put("solverStatus", after.solverStatus());
                row.put("javaValidation", after.javaValidation());
                row.put("endToEndSec", replanSec);
                row.put("inputBytes", dynamic.inputs.get(before).length);
                row.put("outputBytes", reply == null ? null : dynamic.replies.get(before).length);
                row.put("remainingTasks", after.assignments().size());
                if (reply != null && reply.path("metrics").isObject()) {
                    row.put("solverMakespanSec", reply.at("/metrics/makespanSec").asInt());
                    row.put("solverTotalWaitingSec", reply.at("/metrics/totalWaitingSec").asLong());
                }
                row.put("changedAssignments", changed(before0, after));
                write(size, row);
                assertEquals("ACTIVE", after.status(), after::toString);
                assertEquals("PASSED", after.javaValidation());
                assertNotEquals(before0.planVersion(), after.planVersion());
                assertEquals(step, after.completedCount());
                assertEquals(fixture.selectedCount - step, after.assignments().size());
                assertEquals(Set.copyOf(completedTasks), after.completed().stream()
                        .map(done -> done.assignment().taskId()).collect(Collectors.toSet()));
                assertTrue(after.assignments().stream().noneMatch(slot -> completedTasks.contains(slot.taskId())),
                        "a completed occurrence is never reassigned");
                for (var person : after.patients()) {
                    assertEquals(completedPatients.contains(person.patientId()) ? 1 : 0, person.completedCount(),
                            person.patientId());
                }
                // The draft holds every visit, every task and every completion so far.
                var facts = input.at("/payload/facts");
                assertEquals(size.visits, facts.path("visits").size());
                assertEquals(size.visits, facts.at("/observations/visits").size());
                assertEquals(step, facts.at("/observations/tasks").size());
                long pending = 0;
                for (var task : facts.path("tasks")) {
                    if ("PENDING".equals(task.path("status").asText())
                            && "SELECTED".equals(task.path("selectionDecision").asText())) pending++;
                }
                assertEquals(fixture.selectedCount - step, pending);
                assertPlan(fixture, after, row);
                // A code issued against the replaced version cannot complete anything.
                assertEquals("STALE_PLAN", assertThrows(V2ApiException.class,
                        () -> demo.check(next.patientId(), next.stationId(), before0.planVersion())).code());
                view = after;
                write(size, row);
            }
            if (failures) failures(demo, dynamic, view, size);
            if (size == SCALE_100) {
                Files.createDirectories(Path.of("target/cohort100"));
                Files.write(Path.of("target/cohort100/replan-input-100.json"), dynamic.inputs.get(0));
            }
        }
    }

    /** Java rejection, unavailable solver and timeout keep completions and never expose stale guidance. */
    private void failures(IntegratedDemoService demo, Recorder dynamic, IntegratedDemoService.View view,
                          IntegratedDemoFixture.Cohort size) throws Exception {
        for (String mode : List.of("TAMPER", "UNAVAILABLE", "TIMEOUT")) {
            final var current = view;
            var next = current.assignments().get(0);
            var code = demo.check(next.patientId(), next.stationId(), view.planVersion()).code1();
            assertNotNull(code);
            int done = view.completedCount();
            dynamic.inject.set(mode);
            demo.complete(code, next.patientId(), next.stationId(), view.planVersion());
            var failed = await(demo, row -> !"REPLANNING".equals(row.status()), demo.replanBudget());
            var row = new LinkedHashMap<String, Object>();
            row.put("step", "failure-" + mode);
            row.put("visits", size.visits);
            row.put("status", failed.status());
            row.put("errorCode", failed.errorCode());
            row.put("javaValidation", failed.javaValidation());
            write(size, row);
            assertEquals("REPLAN_FAILED", failed.status(), failed::toString);
            assertEquals(Map.of("TAMPER", "CHECK_FAILED", "UNAVAILABLE", "SOLVER_ERROR", "TIMEOUT", "SOLVER_TIMEOUT")
                    .get(mode), failed.errorCode());
            assertEquals(done + 1, failed.completedCount(), "the completion event is kept");
            assertEquals(view.planVersion(), failed.planVersion(), "an unsafe result is never applied");
            assertTrue(failed.assignments().isEmpty(), "no stale next-station guidance");
            var stale = failed.patients().stream().filter(person -> person.patientId().equals(next.patientId()))
                    .findFirst().orElseThrow();
            assertEquals("PLAN_NOT_ACTIVE", assertThrows(V2ApiException.class,
                    () -> demo.check(stale.patientId(), next.stationId(), failed.planVersion())).code());
            long started = System.nanoTime();
            demo.retry();
            var recovered = await(demo, rowView -> !"REPLANNING".equals(rowView.status()), demo.replanBudget());
            var retry = new LinkedHashMap<String, Object>();
            retry.put("step", "retry-after-" + mode);
            retry.put("visits", size.visits);
            retry.put("status", recovered.status());
            retry.put("solverStatus", recovered.solverStatus());
            retry.put("javaValidation", recovered.javaValidation());
            retry.put("endToEndSec", seconds(started));
            write(size, retry);
            assertEquals("ACTIVE", recovered.status(), recovered::toString);
            assertEquals(done + 1, recovered.completedCount());
            assertNotEquals(view.planVersion(), recovered.planVersion());
            assertPlan(new IntegratedDemoFixture(size), recovered, retry);
            view = recovered;
        }
    }

    private static IntegratedDemoService.Assignment firstOf(IntegratedDemoService.View view, String patient) {
        return view.assignments().stream().filter(row -> row.patientId().equals(patient)).findFirst().orElseThrow();
    }

    /** Independent capacity, precedence and per-visit overlap checks, plus waiting and completion metrics. */
    private static void assertPlan(IntegratedDemoFixture fixture, IntegratedDemoService.View view, Map<String, Object> record) {
        var payload = fixture.initial.input().path("payload");
        var capacity = new HashMap<String, Integer>();
        var location = new HashMap<String, String>();
        var stationCheckpoint = new HashMap<String, String>();
        for (int i = 0; i < payload.path("offerings").size(); i++) {
            var offer = payload.path("offerings").path(i);
            String station = fixture.stations().get(i).id();
            capacity.put(station, payload.path("capacityWindows").path(i).path("capacity").asInt());
            stationCheckpoint.put(station, offer.path("checkpointId").asText());
        }
        for (var station : payload.path("stations")) {
            location.put(station.path("checkpointId").asText(), station.path("locationId").asText());
        }
        var timeline = new ArrayList<IntegratedDemoService.Assignment>(view.assignments());
        view.completed().forEach(done -> timeline.add(done.assignment()));
        assertEquals(fixture.selectedCount, timeline.size(), "every selected task is planned or completed");
        assertEquals(fixture.selectedCount, timeline.stream().map(IntegratedDemoService.Assignment::taskId).distinct().count());
        var byStation = timeline.stream().collect(Collectors.groupingBy(IntegratedDemoService.Assignment::stationId));
        for (var entry : byStation.entrySet()) {
            var events = new ArrayList<int[]>();
            entry.getValue().forEach(row -> { events.add(new int[]{row.startSec(), 1}); events.add(new int[]{row.endSec(), -1}); });
            events.sort((a, b) -> a[0] != b[0] ? Integer.compare(a[0], b[0]) : Integer.compare(a[1], b[1]));
            int load = 0;
            for (var event : events) {
                load += event[1];
                assertTrue(load <= capacity.get(entry.getKey()), "capacity at " + entry.getKey() + " " + event[0]);
            }
        }
        var bySlot = timeline.stream().collect(Collectors.toMap(IntegratedDemoService.Assignment::taskId, row -> row));
        for (var rule : payload.path("constraints")) {
            var before = bySlot.get(rule.path("fromTaskId").asText());
            var after = bySlot.get(rule.path("toTaskId").asText());
            assertTrue(after.startSec() - before.endSec() >= rule.path("minLagSec").asInt(), rule.toString());
        }
        var travel = new HashMap<String, Integer>();
        payload.path("travelEdges").forEach(edge -> travel.put(edge.path("fromLocationId").asText() + ">"
                + edge.path("toLocationId").asText(), edge.path("selectedSec").asInt()));
        long totalWait = 0;
        long maxWait = 0;
        int makespan = 0;
        var visits = timeline.stream().collect(Collectors.groupingBy(IntegratedDemoService.Assignment::patientId));
        for (var visit : fixture.visits) {
            var route = new ArrayList<>(visits.get(visit.patientId()));
            route.sort((a, b) -> Integer.compare(a.startSec(), b.startSec()));
            var source = fixture.initial.visits().get(visit.id());
            int at = source.at("/initialObservation/atSec").asInt();
            String here = source.at("/initialObservation/locationId").asText();
            long wait = 0;
            for (var slot : route) {
                String there = location.get(stationCheckpoint.get(slot.stationId()));
                int ready = at + travel.get(here + ">" + there);
                assertTrue(slot.startSec() >= ready, "route timing " + slot.taskId());
                wait += slot.startSec() - ready;
                at = slot.endSec();
                here = there;
            }
            totalWait += wait;
            maxWait = Math.max(maxWait, wait);
            makespan = Math.max(makespan, at);
        }
        record.put("makespanSec", makespan);
        record.put("totalWaitingSec", totalWait);
        record.put("averageWaitingSec", Math.round(totalWait * 10.0 / fixture.visits.size()) / 10.0);
        record.put("maxWaitingSec", maxWait);
    }

    private static long changed(IntegratedDemoService.View before, IntegratedDemoService.View after) {
        var previous = before.assignments().stream().collect(Collectors.toMap(IntegratedDemoService.Assignment::taskId, row -> row));
        return after.assignments().stream().filter(row -> {
            var old = previous.get(row.taskId());
            return old == null || old.startSec() != row.startSec() || !old.stationId().equals(row.stationId());
        }).count();
    }

    private static void write(IntegratedDemoFixture.Cohort size, Map<String, Object> record) throws Exception {
        var line = new LinkedHashMap<String, Object>();
        line.put("cohort", size.name());
        line.putAll(record);
        String text = JSON.writeValueAsString(line);
        System.out.println("COHORT-BENCHMARK " + text);
        Files.createDirectories(OUTPUT.toAbsolutePath().getParent());
        Files.writeString(OUTPUT, text + System.lineSeparator(), StandardOpenOption.CREATE, StandardOpenOption.APPEND);
    }

    private static double seconds(long started) {
        return Math.round((System.nanoTime() - started) / 1_000_000.0) / 1000.0;
    }

    private static IntegratedDemoService.View await(IntegratedDemoService demo, Predicate<IntegratedDemoService.View> ready,
                                                     Duration budget) throws Exception {
        long limit = System.nanoTime() + budget.plusSeconds(10).toNanos();
        var view = demo.view();
        while (!ready.test(view) && System.nanoTime() < limit) {
            Thread.sleep(50);
            view = demo.view();
        }
        assertTrue(ready.test(view), view.status());
        return view;
    }

    private static SolverAdapter adapter(String script) {
        return SchedulerDemoConfiguration.adapter(script, System.getProperty("scheduler.cohort.python"),
                Path.of("../scheduler-offline").toAbsolutePath().normalize().toString(), null,
                SchedulerDemoConfiguration.INTEGRATED_LIMITS);
    }
}

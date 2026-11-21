package com.healthcheckassistant.v2.scheduling.demo;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.NullNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.healthcheckassistant.v2.scheduling.contract.DynamicReplanFlow;
import com.healthcheckassistant.v2.scheduling.contract.DynamicRouteAnalysis;
import com.healthcheckassistant.v2.scheduling.contract.SchedulerContractHashes;
import com.healthcheckassistant.v2.scheduling.contract.SolverAdapter;
import com.healthcheckassistant.v2.security.SchedulerDemoAccess;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.ContextConfiguration;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static com.healthcheckassistant.v2.security.V2TestIdentity.PASSWORD;
import static com.healthcheckassistant.v2.security.V2TestIdentity.USERNAME;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Opt-in, local-only benchmark; the bundled catalog and production service remain unmodified. */
@EnabledIfSystemProperty(named = "scheduler.dynamic.python", matches = ".+")
@EnabledIfSystemProperty(named = "scheduler.dynamic.benchmark", matches = "true")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.autoconfigure.exclude=org.springframework.boot.autoconfigure.jdbc.DataSourceAutoConfiguration",
        "server.address=127.0.0.1", "server.forward-headers-strategy=none"
})
@ActiveProfiles("v2-local-dev")
@ContextConfiguration(initializers = DynamicDemoApiTest.DemoEnvironment.class)
@Import(Stage05fDynamicBenchmarkTest.Fixtures.class)
class Stage05fDynamicBenchmarkTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Duration BUDGET = Duration.ofSeconds(12);
    private static final Path OUTPUT = Path.of("target", "stage05f-dynamic-benchmark").toAbsolutePath().normalize();
    private static final String API = "/api/v2/scheduler-demo";
    private static final String SCENARIO = "synthetic-scale";
    private static final int REPLAN_AT_SEC = 1000;
    private static final int HORIZON_SEC = 3600;
    private static final List<Integer> COHORTS = List.of(5, 20, 50);

    @LocalServerPort int port;
    @Autowired Controls controls;

    @Test
    void measureAllCohortsAndStrategies() throws Exception {
        var client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(Duration.ofSeconds(3)).build();
        var catalog = exchange(client, request("/dynamic/scenarios"), 200);
        assertEquals(SCENARIO, catalog.at("/0/id").asText());
        var results = JSON.createArrayNode();
        for (int size : COHORTS) {
            var step = controls.steps.get("cohort-" + size);
            var label = step.label();
            assertEquals(size, label.visitAliases().size());
            for (String strategy : SchedulerDemoService.STRATEGIES) {
                controls.transport.set(null);
                Files.deleteIfExists(OUTPUT.resolve("python-timing.json"));
                var csrfResponse = send(client, request("/csrf"), 200);
                var csrf = JSON.readTree(csrfResponse.body()).path("token").asText();
                assertFalse(csrf.isBlank());
                var csrfCookie = csrfResponse.headers().firstValue("Set-Cookie").orElseThrow().split(";", 2)[0];
                assertTrue(csrfCookie.startsWith("HC_V2_SCHEDULER_CSRF="));
                var post = request("/scenarios/" + SCENARIO + "/replans/" + label.id() + "/" + strategy)
                        .header("Origin", "http://127.0.0.1:5173")
                        .header("Cookie", csrfCookie)
                        .header("X-HC-SCHEDULER-CSRF", csrf)
                        .header("X-HC-Scheduler-Visit", "SYN-V1")
                        .header("X-HC-Scheduler-Baseline-Run", label.baselineRunId())
                        .header("X-HC-Scheduler-Baseline-Revision", label.baselineRevision())
                        .header("X-HC-Scheduler-Snapshot", label.snapshotHash())
                        .POST(HttpRequest.BodyPublishers.noBody());
                long started = System.nanoTime();
                var job = exchange(client, post, 202);
                String id = job.path("id").asText();
                int pollCount = 0;
                do {
                    assertTrue(System.nanoTime() - started < Duration.ofSeconds(16).toNanos(),
                            "No terminal dynamic job response");
                    Thread.sleep(25);
                    job = exchange(client, request("/dynamic/jobs/" + id), 200);
                    pollCount++;
                } while (!"COMPLETED".equals(job.path("status").asText()));
                double elapsed = millisSince(started);

                var prepared = step.request(strategy);
                var transport = controls.transport.get();
                assertNotNull(transport, job::toString);
                assertArrayEquals(prepared.input(), transport.request());
                var python = JSON.readTree(OUTPUT.resolve("python-timing.json").toFile());
                assertEquals(prepared.inputHash(), python.path("inputHash").asText());

                var replay = new DynamicRouteAnalysis((bytes, duration) -> transport.reply());
                var evidence = prepared.evidence(REPLAN_AT_SEC);
                long javaStarted = System.nanoTime();
                var validated = replay.solve(transport.request(), () -> evidence, BUDGET);
                double validationElapsed = millisSince(javaStarted);
                var result = job.path("result");
                assertEquals("CANDIDATE_READY", result.path("outcome").asText(), job::toString);
                assertEquals(validated.outcome(), result.path("outcome").asText());
                assertEquals(validated.solverStatus(), result.path("solverStatus").asText());
                assertEquals("PASSED", result.path("javaValidation").asText());
                assertEquals("PASSED", validated.javaValidation());
                assertEquals("NOT_PUBLISHED", job.path("publicationStatus").asText());
                assertEquals("NOT_PUBLISHED", result.path("publicationStatus").asText());
                assertEquals(size, result.at("/comparison/candidate/metrics/visitCount").asInt());

                var row = results.addObject().put("visitCount", size).put("strategy", strategy)
                        .put("solverStatus", validated.solverStatus()).put("outcome", validated.outcome())
                        .put("javaValidation", validated.javaValidation()).put("publicationStatus", "NOT_PUBLISHED")
                        .put("cpSatWallMs", python.path("cpSatWallMs").doubleValue())
                        .put("pythonAnalysisMs", python.path("pythonAnalysisMs").doubleValue())
                        .put("subprocessRoundTripMs", transport.elapsedMs())
                        .put("javaValidationReplayMs", validationElapsed).put("fullApiElapsedMs", elapsed)
                        .put("pollCount", pollCount).put("inputHash", prepared.inputHash())
                        .put("snapshotHash", label.snapshotHash());
                row.set("candidateMetrics", result.at("/comparison/candidate/metrics"));
                System.out.println("STAGE05F_DYNAMIC_BENCHMARK " + row);
                JSON.writerWithDefaultPrettyPrinter().writeValue(OUTPUT.resolve("results.json").toFile(), results);
            }
        }
        assertEquals(12, results.size());
    }

    private HttpRequest.Builder request(String path) {
        String basic = Base64.getEncoder().encodeToString(
                (USERNAME + ":" + PASSWORD).getBytes(StandardCharsets.UTF_8));
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + API + path))
                .timeout(Duration.ofSeconds(8)).header("Authorization", "Basic " + basic);
    }

    private static JsonNode exchange(HttpClient client, HttpRequest.Builder request, int status)
            throws IOException, InterruptedException {
        return JSON.readTree(send(client, request, status).body());
    }

    private static HttpResponse<byte[]> send(HttpClient client, HttpRequest.Builder request, int status)
            throws IOException, InterruptedException {
        var response = client.send(request.build(), HttpResponse.BodyHandlers.ofByteArray());
        assertEquals(status, response.statusCode(), () -> new String(response.body(), StandardCharsets.UTF_8));
        assertEquals("no-store", response.headers().firstValue("Cache-Control").orElse(""));
        return response;
    }

    private static double millisSince(long started) { return (System.nanoTime() - started) / 1_000_000.0; }

    @TestConfiguration(proxyBeanMethods = false)
    static class Fixtures {
        @Bean JdbcTemplate jdbcTemplate() { return new JdbcTemplate(new DriverManagerDataSource()); }
        @Bean Controls controls() throws IOException { return new Controls(); }
        @Bean @Primary
        DynamicDemoService benchmarkService(Controls controls, SchedulerDemoWorker worker, SchedulerDemoAccess access) {
            return new DynamicDemoService(controls.catalog, new DynamicRouteAnalysis(controls.measuredAdapter()),
                    worker, Duration.ofMinutes(15), System::nanoTime, access::enabled);
        }
    }

    private record Transport(byte[] request, byte[] reply, double elapsedMs) {}

    static final class Controls {
        final DynamicDemoCatalog catalog = mock(DynamicDemoCatalog.class);
        final Map<String, DynamicDemoCatalog.Step> steps = new LinkedHashMap<>();
        final SolverAdapter real;
        final AtomicReference<Transport> transport = new AtomicReference<>();

        Controls() throws IOException {
            var source = new DynamicDemoCatalog().get("routine", "after-first");
            var template = (ObjectNode) JSON.readTree(source.request("MIN_MAKESPAN").input());
            for (int size : COHORTS) {
                String id = "cohort-" + size;
                steps.put(id, new DynamicDemoCatalog.Step(id, id, scaled(template, size), NullNode.getInstance()));
            }
            when(catalog.labels()).thenReturn(List.of(new DynamicDemoCatalog.ScenarioLabel(SCENARIO, SCENARIO,
                    steps.values().stream().map(DynamicDemoCatalog.Step::label).toList())));
            when(catalog.get(anyString(), anyString())).thenAnswer(call -> {
                assertEquals(SCENARIO, call.getArgument(0));
                return steps.get(call.<String>getArgument(1));
            });
            Files.createDirectories(OUTPUT);
            Files.deleteIfExists(OUTPUT.resolve("results.json"));
            var sourceDirectory = Path.of("../scheduler-offline").toAbsolutePath().normalize();
            String solverDirectory = JSON.writeValueAsString(sourceDirectory.toString());
            Files.writeString(OUTPUT.resolve("timed_dynamic_analysis.py"), """
                    import json
                    from pathlib import Path
                    import sys
                    from time import perf_counter

                    sys.dont_write_bytecode = True
                    sys.path.insert(0, %s)
                    from dynamic_analysis import MAX_BYTES, analyze
                    from ortools.sat.python import cp_model

                    original_solve = cp_model.CpSolver.solve
                    timings = {}

                    def solve(solver, *args, **kwargs):
                        status = original_solve(solver, *args, **kwargs)
                        timings["cpSatWallMs"] = solver.wall_time * 1000
                        return status

                    cp_model.CpSolver.solve = solve
                    raw = sys.stdin.buffer.read(MAX_BYTES + 1)
                    started = perf_counter()
                    result = analyze(raw)
                    timings["pythonAnalysisMs"] = (perf_counter() - started) * 1000
                    timings["inputHash"] = result["proposal"]["inputHash"]
                    Path(__file__).with_name("python-timing.json").write_text(json.dumps(timings), encoding="utf-8")
                    print(json.dumps(result, separators=(",", ":"), ensure_ascii=True, allow_nan=False))
                    """.formatted(solverDirectory), StandardCharsets.UTF_8);
            real = SchedulerDemoConfiguration.adapter("timed_dynamic_analysis.py",
                    System.getProperty("scheduler.dynamic.python"), OUTPUT.toString(), null);
        }

        SolverAdapter measuredAdapter() {
            return (request, budget) -> {
                long started = System.nanoTime();
                byte[] reply = real.solve(request, budget);
                double elapsed = millisSince(started);
                transport.set(new Transport(request.clone(), reply.clone(), elapsed));
                return reply;
            };
        }
    }

    private static ObjectNode scaled(ObjectNode template, int size) {
        var draft = template.deepCopy();
        var payload = object(draft, "/payload");
        var baseline = object(draft, "/payload/baseline");
        var facts = object(draft, "/payload/facts");
        var baselineId = "SYN-BASE-COHORT-" + size;
        draft.put("correlationId", "SYN-COHORT-" + size).put("snapshotId", "SYN-SNAPSHOT-COHORT-" + size);
        baseline.put("baselineRunId", baselineId);
        object(draft, "/payload/run").put("parentRunId", baselineId);
        object(draft, "/payload/baseline/time").put("horizonSec", HORIZON_SEC);
        object(draft, "/payload/facts/time").put("horizonSec", HORIZON_SEC);
        facts.put("capturedAt", "2026-11-21T08:16:40+08:00").put("replanAtSec", REPLAN_AT_SEC);
        for (var row : facts.path("sources")) ((ObjectNode) row).put("validUntilSec", HORIZON_SEC);
        for (String windows : List.of("capacityWindows", "offerWindows")) {
            for (var row : facts.path(windows)) ((ObjectNode) row).put("endSec", HORIZON_SEC);
        }

        var visits = facts.putArray("visits");
        var tasks = facts.putArray("tasks");
        var slots = baseline.putArray("assignments");
        var constraints = facts.putArray("constraints");
        var visitObservations = object(facts, "/observations").putArray("visits");
        var completedObservations = object(facts, "/observations").putArray("tasks");
        var due = object(payload, "/objectivePolicy").putObject("visitDueSec");

        // Observed first occurrences use a shared station in history. Pending second occurrences
        // can move between two shared stations after the captured observation time.
        for (int index = 1; index <= size; index++) {
            String visit = "V" + index, done = "A" + index, pending = "B" + index;
            int historicalStart = 20 * (index - 1);
            int baselineStart = 1150 + 20 * (index - 1);
            visits.add(copy(template, "/payload/facts/visits/0").put("visitId", visit)
                    .put("subjectRef", "SYN-" + visit).put("deadlineSec", HORIZON_SEC));
            tasks.add(copy(template, "/payload/facts/tasks/0").put("taskId", done).put("visitId", visit)
                    .put("latestEndSec", HORIZON_SEC));
            tasks.add(copy(template, "/payload/facts/tasks/1").put("taskId", pending).put("visitId", visit)
                    .put("latestEndSec", HORIZON_SEC));
            slots.add(copy(template, "/payload/baseline/assignments/0").put("taskId", done)
                    .put("startSec", historicalStart).put("endSec", historicalStart + 20));
            slots.add(copy(template, "/payload/baseline/assignments/1").put("taskId", pending)
                    .put("startSec", baselineStart).put("endSec", baselineStart + 20));
            visitObservations.add(copy(template, "/payload/facts/observations/visits/0").put("visitId", visit)
                    .put("observedAtSec", REPLAN_AT_SEC).put("availableAtSec", REPLAN_AT_SEC + (index % 5) * 20));
            completedObservations.add(copy(template, "/payload/facts/observations/tasks/0").put("taskId", done)
                    .put("attemptId", "SYN-ATT-" + done).put("observedAtSec", historicalStart + 20)
                    .put("actualStartSec", historicalStart).put("actualEndSec", historicalStart + 20));
            constraints.add(copy(template, "/payload/facts/constraints/0").put("fromTaskId", done)
                    .put("toTaskId", pending));
            due.put(visit, 1110 + (index % 7) * 20);
        }
        try {
            return (ObjectNode) JSON.readTree(DynamicReplanFlow.prepare(SchedulerContractHashes.canonical(draft)));
        } catch (IOException error) {
            throw new IllegalStateException("Failed to read prepared synthetic fixture", error);
        }
    }

    private static ObjectNode object(JsonNode root, String pointer) { return (ObjectNode) root.at(pointer); }
    private static ObjectNode copy(JsonNode root, String pointer) { return object(root, pointer).deepCopy(); }
}

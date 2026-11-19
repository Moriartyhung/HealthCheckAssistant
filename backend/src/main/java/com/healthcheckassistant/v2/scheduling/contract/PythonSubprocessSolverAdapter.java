package com.healthcheckassistant.v2.scheduling.contract;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicReference;

/** One isolated stdio exchange per invocation. JSON verification belongs to OfflineSolverFlow. */
public final class PythonSubprocessSolverAdapter implements SolverAdapter {
    public record Limits(int inputBytes, int stdoutBytes, int stderrBytes) {
        public Limits {
            if (inputBytes <= 0 || stdoutBytes <= 0 || stderrBytes <= 0) {
                throw new IllegalArgumentException("Byte limits must be positive");
            }
        }
    }

    public enum Failure {
        SOLVER_INPUT_LIMIT, SOLVER_STDOUT_LIMIT, SOLVER_STDERR_LIMIT, SOLVER_START_DENIED,
        SOLVER_START_FAILED, SOLVER_NONZERO_EXIT, SOLVER_STDIN_FAILED, SOLVER_PIPE_FAILED
    }

    public static final class ProcessFailure extends IOException {
        private final Failure failure;
        private final Integer exitCode;

        private ProcessFailure(Failure failure, Integer exitCode) {
            super(failure.name());
            this.failure = failure;
            this.exitCode = exitCode;
        }

        public Failure failure() { return failure; }
        public Integer exitCode() { return exitCode; }
    }

    private final Path executable;
    private final Path directory;
    private final List<String> command;
    private final Limits limits;
    private final Map<String, String> isolatedEnvironment;

    public static PythonSubprocessSolverAdapter script(Path executable, Path directory, Path script, Limits limits) {
        Path cwd = directory.toAbsolutePath().normalize();
        return new PythonSubprocessSolverAdapter(executable, cwd,
                List.of("--", cwd.resolve(script).normalize().toString()), limits);
    }

    /** Local exhibition subprocesses receive runtime paths only, without the server environment. */
    public static PythonSubprocessSolverAdapter isolatedScript(Path executable, Path directory, Path script,
                                                               Path prototypeSource, Limits limits) {
        Path cwd = directory.toAbsolutePath().normalize();
        var environment = new java.util.HashMap<String, String>();
        for (String name : List.of("SystemRoot", "WINDIR", "TEMP", "TMP", "TMPDIR")) {
            String value = System.getenv(name);
            if (value != null) environment.put(name, value);
        }
        if (prototypeSource != null) environment.put("PYTHONPATH", prototypeSource.toAbsolutePath().normalize().toString());
        return new PythonSubprocessSolverAdapter(executable, cwd,
                List.of("-B", "--", cwd.resolve(script).normalize().toString()), limits, Map.copyOf(environment));
    }

    public static PythonSubprocessSolverAdapter module(Path executable, Path directory, String module, Limits limits) {
        if (!module.matches("[A-Za-z_][A-Za-z_0-9]*(\\.[A-Za-z_][A-Za-z_0-9]*)*")) {
            throw new IllegalArgumentException("Expected a dotted Python module name");
        }
        return new PythonSubprocessSolverAdapter(executable, directory, List.of("-m", module), limits);
    }

    private PythonSubprocessSolverAdapter(Path executable, Path directory, List<String> entry, Limits limits) {
        this(executable, directory, entry, limits, null);
    }

    private PythonSubprocessSolverAdapter(Path executable, Path directory, List<String> entry, Limits limits,
                                         Map<String, String> isolatedEnvironment) {
        this.executable = executable.toAbsolutePath().normalize();
        if (java.io.File.separatorChar == '\\' && !this.executable.toString()
                .toLowerCase(java.util.Locale.ROOT).endsWith(".exe")) {
            throw new IllegalArgumentException("Python executable must be an .exe on Windows");
        }
        this.directory = directory.toAbsolutePath().normalize();
        var arguments = new java.util.ArrayList<>(List.of(this.executable.toString(), "-u"));
        arguments.addAll(entry);
        command = List.copyOf(arguments);
        this.limits = Objects.requireNonNull(limits);
        this.isolatedEnvironment = isolatedEnvironment;
    }

    @Override
    public byte[] solve(byte[] inputJson, Duration budget) throws Unavailable, IOException, InterruptedException, TimeoutException {
        long timeout = budget.toNanos();
        if (timeout <= 0) throw new IllegalArgumentException("Solver budget must be positive");
        if (inputJson.length > limits.inputBytes()) throw failure(Failure.SOLVER_INPUT_LIMIT);
        if (Thread.interrupted()) throw new InterruptedException();
        long start = System.nanoTime();
        Process process = startProcess();
        var descendants = new HashSet<ProcessHandle>();
        var workers = Executors.newFixedThreadPool(3, task -> {
            Thread worker = new Thread(task, "scheduler-python-stdio");
            worker.setDaemon(true);
            return worker;
        });
        boolean completed = false;
        try {
            var io = new ExecutorCompletionService<PipeResult>(workers);
            var limitFailure = new AtomicReference<Failure>();
            io.submit(() -> drain(process.getInputStream(), limits.stdoutBytes(), Failure.SOLVER_STDOUT_LIMIT, true, limitFailure));
            io.submit(() -> drain(process.getErrorStream(), limits.stderrBytes(), Failure.SOLVER_STDERR_LIMIT, false, limitFailure));
            io.submit(writeInput(process, inputJson.clone()));

            byte[] stdout = null;
            boolean stdinFailed = false;
            int pending = 3;
            while (true) {
                process.descendants().forEach(descendants::add);
                long remaining = timeout - (System.nanoTime() - start);
                if (remaining <= 0) throw new TimeoutException("Solver process deadline exceeded");
                if (!process.isAlive()) {
                    int exit = process.exitValue();
                    // A reader detecting overflow can close its pipe and cause the child to fail.
                    Failure observedLimit = limitFailure.get();
                    if (observedLimit != null) throw failure(observedLimit);
                    if (exit != 0) throw new ProcessFailure(Failure.SOLVER_NONZERO_EXIT, exit);
                    if (pending == 0) {
                        if (stdinFailed) throw failure(Failure.SOLVER_STDIN_FAILED);
                        completed = true;
                        return stdout;
                    }
                }

                long interval = Math.min(remaining, TimeUnit.MILLISECONDS.toNanos(10));
                if (pending == 0) {
                    process.waitFor(interval, TimeUnit.NANOSECONDS);
                    continue;
                }
                var done = io.poll(interval, TimeUnit.NANOSECONDS);
                if (done != null) {
                    PipeResult result = pipeResult(done);
                    pending--;
                    if (result.stdout() != null) stdout = result.stdout();
                    stdinFailed |= result.stdinFailed();
                }
            }
        } finally {
            try {
                if (!completed || descendants.stream().anyMatch(ProcessHandle::isAlive)) {
                    terminate(process, descendants);
                }
            } finally {
                workers.shutdownNow();
            }
        }
    }

    private Process startProcess() throws Unavailable, ProcessFailure {
        if (Files.notExists(executable)) throw new Unavailable();
        try {
            var builder = new ProcessBuilder(command).directory(directory.toFile());
            if (isolatedEnvironment != null) {
                builder.environment().clear();
                builder.environment().putAll(isolatedEnvironment);
            }
            return builder.start();
        } catch (AccessDeniedException | SecurityException denied) {
            throw failure(Failure.SOLVER_START_DENIED);
        } catch (IOException unavailable) {
            if (Files.notExists(executable)) throw new Unavailable();
            if (!Files.isExecutable(executable)) throw failure(Failure.SOLVER_START_DENIED);
            throw failure(Failure.SOLVER_START_FAILED);
        }
    }

    private record PipeResult(byte[] stdout, boolean stdinFailed) {}

    private static Callable<PipeResult> writeInput(Process process, byte[] input) {
        return () -> {
            try (var stdin = process.getOutputStream()) {
                stdin.write(input);
            } catch (IOException closedEarly) {
                // A nonzero child exit takes precedence over a simultaneous broken stdin pipe.
                return new PipeResult(null, true);
            }
            return new PipeResult(null, false);
        };
    }

    private static PipeResult drain(InputStream stream, int max, Failure overflow, boolean keep,
                                    AtomicReference<Failure> limitFailure) throws IOException {
        try (stream) {
            var collected = keep ? new ByteArrayOutputStream(Math.min(8192, max)) : null;
            var buffer = new byte[8192];
            int remaining = max;
            int count;
            while ((count = stream.read(buffer, 0, Math.min(buffer.length,
                    (int) Math.min(Integer.MAX_VALUE, (long) remaining + 1)))) != -1) {
                if (count > remaining) {
                    limitFailure.compareAndSet(null, overflow);
                    throw failure(limitFailure.get());
                }
                remaining -= count;
                if (collected != null) collected.write(buffer, 0, count);
            }
            return new PipeResult(collected == null ? null : collected.toByteArray(), false);
        }
    }

    private static PipeResult pipeResult(java.util.concurrent.Future<PipeResult> done)
            throws ProcessFailure, InterruptedException {
        try {
            return done.get();
        } catch (ExecutionException workerFailure) {
            if (workerFailure.getCause() instanceof ProcessFailure failure) throw failure;
            if (workerFailure.getCause() instanceof Error error) throw error;
            throw failure(Failure.SOLVER_PIPE_FAILED);
        }
    }

    private static void terminate(Process process, Set<ProcessHandle> descendants) {
        process.descendants().forEach(descendants::add);
        process.destroyForcibly();
        descendants.forEach(child -> {
            if (child.isAlive()) child.destroyForcibly();
        });

        // Bound cleanup even if an OS process fails to terminate. Preserve caller interruption.
        long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(1);
        boolean interrupted = Thread.interrupted();
        try {
            while ((process.isAlive() || descendants.stream().anyMatch(ProcessHandle::isAlive))
                    && System.nanoTime() - until < 0) {
                try {
                    TimeUnit.MILLISECONDS.sleep(10);
                } catch (InterruptedException cancellation) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }

    private static ProcessFailure failure(Failure failure) {
        return new ProcessFailure(failure, null);
    }
}

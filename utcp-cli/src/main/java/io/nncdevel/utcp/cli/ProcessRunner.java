package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

/**
 * Runs a program to completion with a time limit and a limit on the size of its output.
 *
 * <p>
 * Standard output and standard error are read concurrently on virtual threads, so that a full pipe never blocks the
 * program. Standard input is closed at once, so that a program reading it sees the end of input instead of waiting. On
 * timeout or excess output the program and all its descendants are killed. An output file the program writes to is
 * checked against the size limit while it runs.
 */
final class ProcessRunner {

    /** How long to wait for the output readers after the process ended or was killed. */
    private static final Duration READER_GRACE = Duration.ofSeconds(5);

    /** How often the size of an output file is checked while the process runs. */
    private static final Duration POLL_INTERVAL = Duration.ofMillis(50);

    private final Duration timeout;
    private final int maxOutputBytes;

    /**
     * Creates a runner.
     *
     * @param timeout the time limit of one run; positive
     * @param maxOutputBytes the limit for each of standard output and standard error; positive
     */
    ProcessRunner(Duration timeout, int maxOutputBytes) {
        this.timeout = timeout;
        this.maxOutputBytes = maxOutputBytes;
    }

    /**
     * Runs a program.
     *
     * @param commandLine the program and its arguments
     * @param environment the complete environment of the process; nothing else is inherited
     * @param workingDir the working directory, or {@code null} for the working directory of this JVM
     * @param outputFile a file the program writes output to, held to the same size limit, or {@code null}
     * @return the exit code and the decoded output
     * @throws UtcpException if the program cannot start, exceeds the time limit, or writes too much output
     */
    Result run(List<String> commandLine, Map<String, String> environment, @Nullable String workingDir,
            @Nullable Path outputFile) {
        ProcessBuilder builder = new ProcessBuilder(commandLine);
        builder.environment().clear();
        builder.environment().putAll(environment);
        if (workingDir != null) {
            builder.directory(new java.io.File(workingDir));
        }
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new UtcpException("Cannot start '" + commandLine.get(0) + "': " + e.getMessage(), e);
        }
        AtomicBoolean overflow = new AtomicBoolean();
        Reader stdout = new Reader(process.getInputStream(), process, overflow);
        Reader stderr = new Reader(process.getErrorStream(), process, overflow);
        Thread stdoutThread = Thread.ofVirtual().name("utcp-cli-stdout").start(stdout);
        Thread stderrThread = Thread.ofVirtual().name("utcp-cli-stderr").start(stderr);
        try {
            process.getOutputStream().close();
            waitFor(process, outputFile, overflow);
            if (!stdoutThread.join(READER_GRACE) || !stderrThread.join(READER_GRACE)) {
                throw new UtcpException("The command exited, but its output stays open; a background process it"
                        + " started may still hold it");
            }
        } catch (InterruptedException e) {
            kill(process);
            Thread.currentThread().interrupt();
            throw new UtcpException("Interrupted while waiting for the command", e);
        } catch (IOException e) {
            kill(process);
            throw new UtcpException("Cannot close the standard input of the command", e);
        }
        if (overflow.get()) {
            throw new UtcpException("Command output exceeded " + maxOutputBytes + " bytes");
        }
        if (stdout.failed() || stderr.failed()) {
            throw new UtcpException("Cannot read the output of the command");
        }
        return new Result(process.exitValue(), stdout.text(), stderr.text());
    }

    /** Waits for the process to end, killing it on timeout or when the output file grows beyond the limit. */
    private void waitFor(Process process, @Nullable Path outputFile, AtomicBoolean overflow)
            throws InterruptedException {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                kill(process);
                throw new UtcpException("Command timed out after " + timeout.toMillis() + " ms");
            }
            if (process.waitFor(Math.min(remaining, POLL_INTERVAL.toNanos()), TimeUnit.NANOSECONDS)) {
                return;
            }
            if (outputFile != null && fileSize(outputFile) > maxOutputBytes) {
                overflow.set(true);
                kill(process);
                process.waitFor();
                return;
            }
        }
    }

    private static long fileSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new UtcpException("Cannot read the size of " + file, e);
        }
    }

    private static void kill(Process process) {
        process.descendants().forEach(ProcessHandle::destroyForcibly);
        process.destroyForcibly();
    }

    /**
     * The outcome of a run.
     *
     * @param exitCode the exit code
     * @param stdout the standard output, decoded as UTF-8
     * @param stderr the standard error, decoded as UTF-8
     */
    record Result(int exitCode, String stdout, String stderr) {
    }

    /** Reads one stream into memory up to the limit, and kills the process when the limit is exceeded. */
    private final class Reader implements Runnable {
        private static final int BUFFER_SIZE = 8192;

        private final InputStream in;
        private final Process process;
        private final AtomicBoolean overflow;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile boolean failed;

        Reader(InputStream in, Process process, AtomicBoolean overflow) {
            this.in = in;
            this.process = process;
            this.overflow = overflow;
        }

        @Override
        public void run() {
            try (in) {
                drain();
            } catch (IOException e) {
                // The stream also fails when the process is killed; the run then reports timeout or overflow.
                failed = true;
            }
        }

        /** Reads the stream to its end, or kills the process when the output exceeds the limit. */
        private void drain() throws IOException {
            byte[] chunk = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                if (buffer.size() + read > maxOutputBytes) {
                    overflow.set(true);
                    kill(process);
                    return;
                }
                buffer.write(chunk, 0, read);
            }
        }

        boolean failed() {
            return failed;
        }

        String text() {
            return buffer.toString(StandardCharsets.UTF_8);
        }
    }
}

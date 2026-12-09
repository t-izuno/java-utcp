package io.nncdevel.utcp.cli;

import io.nncdevel.utcp.exception.UtcpException;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jspecify.annotations.Nullable;

/**
 * Runs a program to completion with a time limit and a limit on the size of its output.
 *
 * <p>
 * Standard output and standard error are read concurrently on virtual threads, so that a full pipe never blocks the
 * program. Standard input is closed at once, so that a program reading it sees the end of input instead of waiting. On
 * timeout, on excess output, and on any other failure while the runner waits, the program and all its descendants are
 * killed, and the runner waits for the program to end before it throws. An output file the program writes to is checked
 * against the size limit while it runs and once more after it ends.
 *
 * <p>
 * A background process that outlives the program and keeps its output open is killed when the output stays open longer
 * than a grace period. The operating system lists a process as a descendant only while its parent chain leads back to
 * the program, so the runner records the descendants each time it polls the running program. A process is not found
 * when its parent exits less than one poll interval after starting it (the process is then re-parented outside the
 * tree), or when it detached into a new session. Killing the program's process group instead would need the program to
 * run as a group leader, which {@link ProcessBuilder} cannot request.
 */
final class ProcessRunner {

    /** How long to wait for the output readers after the process ended or was killed. */
    private static final Duration READER_GRACE = Duration.ofSeconds(5);

    /** How often the process is polled for its descendants and the size of its output file. */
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
     * @throws UtcpException if the working directory is not a directory, the program cannot start, exceeds the time
     *     limit, writes too much output, or leaves a background process that keeps its output open
     */
    Result run(List<String> commandLine, Map<String, String> environment, @Nullable String workingDir,
            @Nullable Path outputFile) {
        ProcessBuilder builder = new ProcessBuilder(commandLine);
        builder.environment().clear();
        builder.environment().putAll(environment);
        if (workingDir != null) {
            builder.directory(existingDirectory(workingDir));
        }
        Process process;
        try {
            process = builder.start();
        } catch (IOException e) {
            throw new UtcpException("Cannot start '" + commandLine.get(0) + "': " + e.getMessage(), e);
        }
        ProcessTree tree = new ProcessTree(process);
        AtomicBoolean overflow = new AtomicBoolean();
        BoundedStreamCollector stdout = new BoundedStreamCollector(process.getInputStream(), tree, overflow);
        BoundedStreamCollector stderr = new BoundedStreamCollector(process.getErrorStream(), tree, overflow);
        Thread stdoutThread = Thread.ofVirtual().name("utcp-cli-stdout").start(stdout);
        Thread stderrThread = Thread.ofVirtual().name("utcp-cli-stderr").start(stderr);
        boolean finished = false;
        try {
            process.getOutputStream().close();
            waitFor(tree, outputFile, overflow);
            awaitCollectors(tree, stdoutThread, stderrThread);
            finished = true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new UtcpException("Interrupted while waiting for the command", e);
        } catch (IOException e) {
            throw new UtcpException("Cannot close the standard input of the command", e);
        } finally {
            if (!finished) {
                tree.killAndAwaitExit();
            }
        }
        if (overflow.get()) {
            throw new UtcpException("Command output exceeded " + maxOutputBytes + " bytes");
        }
        if (stdout.failed() || stderr.failed()) {
            throw new UtcpException("Cannot read the output of the command");
        }
        return new Result(process.exitValue(), stdout.text(), stderr.text());
    }

    /**
     * Checks the working directory before the start, because a missing directory makes the start fail with a message
     * that names only the program.
     */
    private static File existingDirectory(String workingDir) {
        Path directory = Path.of(workingDir);
        if (!Files.isDirectory(directory)) {
            throw new UtcpException("The working directory '" + workingDir + "' does not exist or is not a directory");
        }
        return directory.toFile();
    }

    /**
     * Waits for the process to end, killing it on timeout or when the output file grows beyond the limit, and records
     * its descendants on each poll.
     */
    private void waitFor(ProcessTree tree, @Nullable Path outputFile, AtomicBoolean overflow)
            throws InterruptedException {
        Process process = tree.process();
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            long remaining = deadline - System.nanoTime();
            if (remaining <= 0) {
                throw new UtcpException("Command timed out after " + timeout.toMillis() + " ms");
            }
            tree.recordDescendants();
            boolean exited = process.waitFor(Math.min(remaining, POLL_INTERVAL.toNanos()), TimeUnit.NANOSECONDS);
            boolean fileTooLarge = outputFile != null && fileSize(outputFile) > maxOutputBytes;
            if (fileTooLarge) {
                overflow.set(true);
                tree.killAndAwaitExit();
                return;
            }
            if (exited) {
                return;
            }
        }
    }

    /**
     * Waits for both output streams to reach their end. A background process that inherited them keeps them open after
     * the program exits; it is killed, so that its streams close.
     */
    private static void awaitCollectors(ProcessTree tree, Thread stdoutThread, Thread stderrThread)
            throws InterruptedException {
        if (stdoutThread.join(READER_GRACE) && stderrThread.join(READER_GRACE)) {
            return;
        }
        tree.kill();
        stdoutThread.interrupt();
        stderrThread.interrupt();
        throw new UtcpException("The command exited, but a background process it started kept its output open for "
                + READER_GRACE.toSeconds() + " s; the processes it started were killed");
    }

    private static long fileSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException e) {
            throw new UtcpException("Cannot read the size of " + file, e);
        }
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

    /** A running process and the descendants seen while it ran, which are killed together. */
    private static final class ProcessTree {
        private final Process process;
        private final Set<ProcessHandle> descendants = ConcurrentHashMap.newKeySet();

        ProcessTree(Process process) {
            this.process = process;
        }

        Process process() {
            return process;
        }

        void recordDescendants() {
            process.descendants().forEach(descendants::add);
        }

        void kill() {
            recordDescendants();
            descendants.forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
        }

        /**
         * Kills the tree and waits until the program has ended, so that it no longer runs when the caller reports the
         * failure. The wait ignores interrupts and keeps a pending one: the forced kill cannot be ignored, so the wait
         * is short, and returning earlier would leave the program running behind the exception.
         */
        void killAndAwaitExit() {
            kill();
            process.onExit().join();
        }
    }

    /** Collects one stream into memory up to the limit, and kills the process tree when the limit is exceeded. */
    private final class BoundedStreamCollector implements Runnable {
        private static final int BUFFER_SIZE = 8192;

        private final InputStream in;
        private final ProcessTree tree;
        private final AtomicBoolean overflow;
        private final ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        private volatile boolean failed;

        BoundedStreamCollector(InputStream in, ProcessTree tree, AtomicBoolean overflow) {
            this.in = in;
            this.tree = tree;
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

        /** Reads the stream to its end, or kills the process tree when the output exceeds the limit. */
        private void drain() throws IOException {
            byte[] chunk = new byte[BUFFER_SIZE];
            int read;
            while ((read = in.read(chunk)) >= 0) {
                if (buffer.size() + read > maxOutputBytes) {
                    overflow.set(true);
                    tree.kill();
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

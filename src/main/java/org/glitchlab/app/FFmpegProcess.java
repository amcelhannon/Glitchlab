package org.glitchlab.app;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** Executes explicitly constructed local FFmpeg or FFprobe commands, without a shell. */
final class FFmpegProcess {
    /** Maximum retained diagnostics for an ordinary codec command. */
    static final int DIAGNOSTIC_LIMIT_BYTES = 1_048_576;
    /** Default whole-command deadline, including output draining and exit. */
    private static final long DEFAULT_TIMEOUT_SECONDS = 1800;
    /** Maximum time allowed for a forcibly terminated process to exit during cleanup. */
    private static final long TERMINATION_WAIT_SECONDS = 5;
    /** Stateless subprocess utility. */
    private FFmpegProcess() { }

    /** Resolves the caller-configurable encoder/decoder executable.
     * @return executable path or PATH-resolved command name
     */
    static String getFFmpegExecutable() { return System.getProperty("glitchlab.ffmpeg", "ffmpeg"); }

    /** Resolves the caller-configurable media inspection executable.
     * @return executable path or PATH-resolved command name
     */
    static String getFFprobeExecutable() { return System.getProperty("glitchlab.ffprobe", "ffprobe"); }

    /** Reads the command deadline, rejecting nonpositive and excessively large values.
     * @return whole-command timeout in seconds
     */
    private static long readCommandTimeoutSeconds() {
        long seconds = Long.parseLong(System.getProperty("glitchlab.mediaTimeoutSeconds", Long.toString(DEFAULT_TIMEOUT_SECONDS)));
        if (seconds < 1 || seconds > TimeUnit.DAYS.toSeconds(7)) throw new IllegalArgumentException("Invalid media command timeout");
        return seconds;
    }

    /**
     * Runs a command with closed stdin and bounded combined output. A separate reader
     * drains the pipe while the calling thread waits interruptibly, so a silent or
     * blocked child cannot indefinitely hide interruption or the configured deadline.
     * @param command executable and individual arguments, never a shell string
     * @param outputLimit maximum bytes retained from standard output and diagnostics
     * @return UTF-8 command output after a successful exit
     * @throws IOException if the command cannot start, fails, times out or is interrupted
     */
    static String runCommand(List<String> command, int outputLimit) throws IOException {
        if (outputLimit < 0 || outputLimit == Integer.MAX_VALUE) throw new IllegalArgumentException("Invalid media output limit");
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(readCommandTimeoutSeconds());
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        var reader = new FutureTask<>(() -> {
            try (var stream = process.getInputStream()) {
                return stream.readNBytes(outputLimit + 1);
            }
        });
        try {
            process.getOutputStream().close();
            Thread.startVirtualThread(reader);
            byte[] bytes = reader.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
            if (bytes.length > outputLimit) throw new IOException("Media command exceeded its output limit");
            if (!process.waitFor(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS)) {
                throw new IOException("Media command timed out");
            }
            String output = new String(bytes, StandardCharsets.UTF_8);
            int exitCode = process.exitValue();
            if (exitCode != 0) throw new IOException("Media command failed (" + exitCode + "): " + output.strip());
            return output;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IOException("Media command interrupted", interrupted);
        } catch (TimeoutException timeout) {
            throw new IOException("Media command timed out", timeout);
        } catch (ExecutionException failure) {
            throw new IOException("Cannot read media command output", failure.getCause());
        } finally {
            terminateProcess(process);
            reader.cancel(true);
        }
    }

    /** Requests forced termination and waits briefly for the root process to exit.
     * Preserve interruption across cleanup; child discovery is necessarily best-effort.
     * @param process subprocess owned by the command runner
     */
    private static void terminateProcess(Process process) {
        if (!process.isAlive()) return;
        boolean interrupted = Thread.interrupted();
        try {
            process.descendants().forEach(ProcessHandle::destroyForcibly);
            process.destroyForcibly();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TERMINATION_WAIT_SECONDS);
            while (process.isAlive() && deadline - System.nanoTime() > 0) {
                try {
                    process.waitFor(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS);
                } catch (InterruptedException cancellation) {
                    interrupted = true;
                }
            }
        } finally {
            if (interrupted) Thread.currentThread().interrupt();
        }
    }
}

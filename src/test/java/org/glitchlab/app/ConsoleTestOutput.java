package org.glitchlab.app;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

/** Captures console text for sequential application regression tests. */
final class ConsoleTestOutput {
    /** Prevents construction of this stateless test utility. */
    private ConsoleTestOutput() { }

    /**
     * Captures standard output while running an interaction and restores the previous
     * stream even when an assertion fails. The test suite is sequential because
     * System.out is process-wide; concurrent capture is not supported.
     * @param interaction console operation to execute
     * @return the captured UTF-8 console text
     */
    static String capture(Runnable interaction) {
        PrintStream originalOutput = System.out;
        var capturedOutput = new ByteArrayOutputStream();
        try (var output = new PrintStream(capturedOutput, true, StandardCharsets.UTF_8)) {
            System.setOut(output);
            interaction.run();
        } finally {
            System.setOut(originalOutput);
        }
        return capturedOutput.toString(StandardCharsets.UTF_8);
    }
}

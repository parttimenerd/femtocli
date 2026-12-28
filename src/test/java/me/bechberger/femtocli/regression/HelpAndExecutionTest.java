package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HelpAndExecutionTest {

    @Command(name = "required-parent", subcommands = RequiredChild.class)
    static class RequiredParentCmd implements Runnable {
        @Option(names = "--token", required = true)
        String token;

        @Override public void run() {}
    }

    @Command(name = "child")
    static class RequiredChild implements Runnable {
        @Override public void run() {}
    }

    @Test
    void subcommandHelpIgnoresMissingRequiredParentOption() {
        RunResult result = FemtoCli.runCaptured(new RequiredParentCmd(), "child", "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Usage: required-parent child"), result.out());
        assertFalse(result.err().contains("Missing required option"), result.err());
    }

    @Test
    void subcommandVersionIgnoresMissingRequiredParentOption() {
        RunResult result = FemtoCli.runCaptured(new RequiredParentCmd(), "child", "--version");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("unknown", result.out().trim());
    }

    @Command(name = "help-assignment")
    static class HelpAssignmentCmd implements Runnable {
        @Override public void run() {}
    }

    @CommandLine.Command(name = "pico-help-assignment", mixinStandardHelpOptions = true)
    static class PicoHelpAssignmentCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void standardHelpOptionAcceptsExplicitTrueValue() {
        CommandLine pico = new CommandLine(new PicoHelpAssignmentCmd());
        StringWriterCaptures picoCapture = new StringWriterCaptures();
        pico.setOut(new PrintWriter(picoCapture.out, true));
        pico.setErr(new PrintWriter(picoCapture.err, true));
        int picoExit = pico.execute("--help=true");
        assertEquals(0, picoExit, picoCapture.err.toString());
        assertTrue(picoCapture.out.toString().contains("Usage: pico-help-assignment"),
                picoCapture.out.toString());

        RunResult result = FemtoCli.runCaptured(new HelpAssignmentCmd(), "--help=true");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Usage: help-assignment"), result.out());
    }

    private static final class StringWriterCaptures {
        private final java.io.StringWriter out = new java.io.StringWriter();
        private final java.io.StringWriter err = new java.io.StringWriter();
    }

    @Command(name = "builtin-suggestion")
    static class BuiltinSuggestionCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void typoOfBuiltInHelpOptionGetsSuggestion() {
        RunResult result = FemtoCli.runCaptured(new BuiltinSuggestionCmd(), "--hepl");

        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("Unknown option: --hepl"), result.err());
        assertTrue(result.err().contains("'--help'"), result.err());
    }

    enum Mode { FAST, SAFE }

    @Command(name = "enum-list-help")
    static class EnumListHelpCmd implements Runnable {
        @Option(names = "--modes", description = "Modes: ${COMPLETION-CANDIDATES}")
        List<Mode> modes;

        @Override public void run() {}
    }

    @Test
    void enumListHelpListsElementCandidates() {
        RunResult result = FemtoCli.runCaptured(new EnumListHelpCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Modes: FAST, SAFE"), result.out());
    }

    @Command(name = "enum-array-help")
    static class EnumArrayHelpCmd implements Runnable {
        @Option(names = "--modes", description = "Modes: ${COMPLETION-CANDIDATES}")
        Mode[] modes;

        @Override public void run() {}
    }

    @Test
    void enumArrayHelpListsElementCandidates() {
        RunResult result = FemtoCli.runCaptured(new EnumArrayHelpCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Modes: FAST, SAFE"), result.out());
    }

    @Command(name = "illegal-argument")
    static class IllegalArgumentCmd implements Runnable {
        @Override public void run() {
            throw new IllegalArgumentException("application illegal argument");
        }
    }

    @Test
    void applicationIllegalArgumentBecomesExecutionFailure() {
        RunResult result = FemtoCli.runCaptured(new IllegalArgumentCmd());

        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("application illegal argument"), result.err());
        assertTrue(result.out().isEmpty(), result.out());
    }

    @Command(name = "illegal-state")
    static class IllegalStateCmd implements Callable<Integer> {
        @Override public Integer call() {
            throw new IllegalStateException("application illegal state");
        }
    }

    @Test
    void applicationIllegalStateBecomesExecutionFailure() {
        RunResult result = FemtoCli.runCaptured(new IllegalStateCmd());

        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("application illegal state"), result.err());
        assertTrue(result.out().isEmpty(), result.out());
    }

    @Command(name = "checked-failure")
    static class CheckedFailureCmd implements Callable<Integer> {
        @Override public Integer call() throws Exception {
            throw new Exception("checked application failure");
        }
    }

    @Test
    void checkedApplicationExceptionReturnsOneOnStderr() {
        RunResult result = FemtoCli.runCaptured(new CheckedFailureCmd());

        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("checked application failure"), result.err());
        assertTrue(result.out().isEmpty(), result.out());
    }

    @Command(name = "error-failure")
    static class ErrorFailureCmd implements Runnable {
        @Override public void run() {
            throw new AssertionError("application assertion");
        }
    }

    @Test
    void applicationErrorsPropagateRatherThanReturningSuccess() {
        AssertionError error = assertThrows(AssertionError.class,
                () -> FemtoCli.runCaptured(new ErrorFailureCmd()));
        assertEquals("application assertion", error.getMessage());
    }

    @Command(name = "reused-spec")
    static class ReusedSpecCmd implements Runnable {
        Spec spec;

        @Override public void run() {
            spec.out().println("CURRENT_RUN");
        }
    }

    @Test
    void reusedCommandGetsFreshSpecStreams() {
        ReusedSpecCmd cmd = new ReusedSpecCmd();
        ByteArrayOutputStream firstOut = new ByteArrayOutputStream();
        ByteArrayOutputStream firstErr = new ByteArrayOutputStream();
        ByteArrayOutputStream secondOut = new ByteArrayOutputStream();
        ByteArrayOutputStream secondErr = new ByteArrayOutputStream();

        int firstExit = FemtoCli.run(cmd, new PrintStream(firstOut), new PrintStream(firstErr));
        int secondExit = FemtoCli.run(cmd, new PrintStream(secondOut), new PrintStream(secondErr));

        assertEquals(0, firstExit);
        assertEquals(0, secondExit);
        assertEquals("CURRENT_RUN" + System.lineSeparator(), secondOut.toString(),
                "the second run must not write to the first run's retired output stream");
        assertEquals("", secondErr.toString());
    }

    @Command(name = "reused-list")
    static class ReusedListCmd implements Runnable {
        @Option(names = "--values")
        List<String> values;

        @Override public void run() {}
    }

    @Test
    void explicitListValuesFromSeparateRunsDoNotAccumulate() {
        ReusedListCmd cmd = new ReusedListCmd();
        assertEquals(0, FemtoCli.runCaptured(cmd, "--values=a").exitCode());
        assertEquals(List.of("a"), cmd.values);

        assertEquals(0, FemtoCli.runCaptured(cmd, "--values=b").exitCode());
        assertEquals(List.of("b"), cmd.values);
    }

    @Command(name = "long-word")
    static class LongWordHelpCmd implements Runnable {
        @Option(names = "--url", description = "Location: https://example.com/aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa")
        String url;

        @Override public void run() {}
    }


    @Command(name = "long-subcommands", subcommands = LongDescriptionChild.class)
    static class LongSubcommandsCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "child", description = "word word word word word word word word word word word word word word word word word word word word word word word word word word word word word word ")
    static class LongDescriptionChild implements Runnable {
        @Override public void run() {}
    }


    @Command(name = "unicode-width")
    static class UnicodeWidthHelpCmd implements Runnable {
        @Option(names = "--wide", description = "界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 界 ")
        String wide;

        @Override public void run() {}
    }


    private static int terminalWidthForReproducer(String line) {
        return line.codePoints().map(cp -> cp == '界' ? 2 : 1).sum();
    }

    @Command(name = "reused-mode")
    static class ReusedModeCmd implements Runnable {
        Spec spec;

        @Override public void run() {
            spec.usage();
        }
    }

    @Test
    void reusedCommandGetsFreshAgentAndNormalUsageContext() {
        ReusedModeCmd cmd = new ReusedModeCmd();
        RunResult first = FemtoCli.runAgentCaptured(cmd, "");
        assertEquals(0, first.exitCode(), first.err());
        assertTrue(first.out().contains("Usage: reused-mode,[hV]"), first.out());

        RunResult second = FemtoCli.runCaptured(cmd);
        assertEquals(0, second.exitCode(), second.err());
        assertTrue(second.out().contains("Usage: reused-mode [-hV]"), second.out());
    }

    @Command(name = "long-command-description",
            description = "alpha beta gamma delta epsilon zeta eta theta iota kappa lambda mu nu xi omicron pi rho sigma tau upsilon phi chi psi omega")
    static class LongCommandDescriptionCmd implements Runnable {
        @Override public void run() {}
    }


    @Test
    void helpWithOtherArgumentsStillUsesStdoutAndSucceeds() {
        RunResult result = FemtoCli.runCaptured(new HelpAssignmentCmd(),
                "ignored-positional", "--help", "ignored-after-help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Usage: help-assignment"), result.out());
        assertEquals("", result.err());
    }

    @Test
    void versionWithOtherArgumentsStillUsesStdoutAndSucceeds() {
        RunResult result = FemtoCli.runCaptured(new HelpAssignmentCmd(),
                "ignored-positional", "--version", "ignored-after-version");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("unknown", result.out().trim());
        assertEquals("", result.err());
    }

    @Command(name = "error-root", subcommands = ErrorChild.class)
    static class ErrorRootCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "child", subcommands = ErrorLeaf.class)
    static class ErrorChild implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "leaf")
    static class ErrorLeaf implements Runnable {
        @Option(names = "--port") int port;
        @Override public void run() {}
    }

    @Test
    void nestedWrongTypeUsesFullUsagePathAndStderrOnly() {
        RunResult result = FemtoCli.runCaptured(new ErrorRootCmd(),
                "child", "leaf", "--port=not-a-number");

        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("Invalid value for --port"), result.err());
        assertTrue(result.err().contains("Usage: error-root child leaf"), result.err());
        assertEquals("", result.out());
    }

    @Test
    void unknownSubcommandIsAnErrorOnStderrOnly() {
        RunResult result = FemtoCli.runCaptured(new ErrorRootCmd(), "chidl");

        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("Unexpected parameter: chidl"), result.err());
        assertEquals("", result.out());
    }

    @Command(name = "emoji-help")
    static class EmojiHelpCmd implements Runnable {
        @Option(names = "--emoji", description = "Family: 👨\u200D👩\u200D👧\u200D👦; done")
        String emoji;

        @Override public void run() {}
    }

    @Test
    void multiCodePointEmojiDescriptionIsNotCorrupted() {
        RunResult result = FemtoCli.runCaptured(new EmojiHelpCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Family: 👨\u200D👩\u200D👧\u200D👦; done"), result.out());
    }

    @Command(name = "long-option-name")
    static class VeryLongOptionNameCmd implements Runnable {
        @Option(names = "--this-is-an-extremely-long-option-name-that-cannot-possibly-fit-in-the-normal-help-label-column",
                description = "The description must remain visible")
        String value;

        @Override public void run() {}
    }

    @Test
    void veryLongOptionNameDoesNotDropItsDescription() {
        RunResult result = FemtoCli.runCaptured(new VeryLongOptionNameCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("--this-is-an-extremely-long-option-name-that-cannot-possibly-fit-in-the-normal-help-label-column"),
                result.out());
        assertTrue(result.out().contains("The description must remain visible"), result.out());
    }

    static final class ParallelCmd implements Callable<Integer> {
        private final CountDownLatch rendezvous;
        @Option(names = "--id") String id;
        Spec spec;

        ParallelCmd(CountDownLatch rendezvous) {
            this.rendezvous = rendezvous;
        }

        @Override public Integer call() throws Exception {
            rendezvous.countDown();
            if (!rendezvous.await(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("parallel executions did not overlap");
            }
            spec.out().println("ID=" + id);
            return 7;
        }
    }

    private record ParallelOutcome(int exitCode, String out, String err) {}

    private static ParallelOutcome parallelRun(ParallelCmd cmd, String id) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.run(cmd, new PrintStream(out), new PrintStream(err), "--id=" + id);
        return new ParallelOutcome(exit, out.toString(), err.toString());
    }

    @Test
    void independentNonCapturingParsersCanRunInParallel() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(2);
        try {
            CountDownLatch rendezvous = new CountDownLatch(2);
            Future<ParallelOutcome> first = executor.submit(() -> parallelRun(
                    new ParallelCmd(rendezvous), "A"));
            Future<ParallelOutcome> second = executor.submit(() -> parallelRun(
                    new ParallelCmd(rendezvous), "B"));

            ParallelOutcome a = first.get(15, TimeUnit.SECONDS);
            ParallelOutcome b = second.get(15, TimeUnit.SECONDS);
            assertEquals(7, a.exitCode(), a.err());
            assertEquals(7, b.exitCode(), b.err());
            assertEquals("ID=A" + System.lineSeparator(), a.out());
            assertEquals("ID=B" + System.lineSeparator(), b.out());
            assertEquals("", a.err());
            assertEquals("", b.err());
        } finally {
            executor.shutdownNow();
        }
    }

    @Command(name = "reads-stdin")
    static class ReadsStdinCmd implements Callable<Integer> {
        Spec spec;

        @Override public Integer call() throws Exception {
            spec.out().println("in=" + System.in.read());
            return 0;
        }
    }

    @Test
    void commandCanReadTheCurrentStandardInputDuringCapture() {
        java.io.InputStream original = System.in;
        try {
            System.setIn(new ByteArrayInputStream("x".getBytes(StandardCharsets.UTF_8)));
            RunResult result = FemtoCli.runCaptured(new ReadsStdinCmd());
            assertEquals(0, result.exitCode(), result.err());
            assertEquals("in=120" + System.lineSeparator(), result.out());
        } finally {
            System.setIn(original);
        }
    }

    @Test
    void subcommandDescriptionsAreWrappedToEightyColumns() {
        RunResult result = FemtoCli.runCaptured(new LongSubcommandsCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().lines().allMatch(line -> line.stripTrailing().length() <= 80),
                () -> "help has over-wide lines: " + result.out());
        assertTrue(result.out().lines().filter(l -> l.startsWith("      ")).count() >= 1,
                () -> "wrapped lines are indented under the description column: " + result.out());
    }

    @Test
    void commandDescriptionIsWrappedToEightyColumns() {
        RunResult result = FemtoCli.runCaptured(new LongCommandDescriptionCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().lines().allMatch(line -> line.length() <= 80),
                () -> "help has over-wide lines: " + result.out());
    }
}

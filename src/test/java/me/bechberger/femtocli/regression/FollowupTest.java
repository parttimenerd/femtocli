package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Mixin;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/** Additional source-derived sibling probes completed after the first round-12 batch. */
class FollowupTest {

    @Command(name = "number-list")
    @CommandLine.Command(name = "number-list", mixinStandardHelpOptions = true)
    static class NumberListCmd implements Runnable {
        @Option(names = "--numbers", split = ",")
        @CommandLine.Option(names = "--numbers", split = ",")
        List<Integer> numbers;
        @Override public void run() {}
    }

    @Test
    void malformedListOptionBeforeHelpIsRejected() {
        StringWriter picoOut = new StringWriter();
        StringWriter picoErr = new StringWriter();
        CommandLine pico = new CommandLine(new NumberListCmd());
        pico.setOut(new PrintWriter(picoOut));
        pico.setErr(new PrintWriter(picoErr));
        assertEquals(2, pico.execute("--numbers=bad", "--help"), "picocli shared-semantics control");
        assertEquals("", picoOut.toString());

        RunResult result = FemtoCli.runCaptured(new NumberListCmd(), "--numbers=bad", "--help");
        assertEquals(2, result.exitCode(), result.out());
        assertEquals("", result.out());
        assertTrue(result.err().contains("Invalid value for --numbers"), result.err());
    }

    @Command(name = "number-array", version = "2.0")
    @CommandLine.Command(name = "number-array", version = "2.0", mixinStandardHelpOptions = true)
    static class NumberArrayCmd implements Runnable {
        @Option(names = "--numbers", split = ",")
        @CommandLine.Option(names = "--numbers", split = ",")
        Integer[] numbers;
        @Override public void run() {}
    }

    @Test
    void malformedArrayOptionBeforeVersionIsRejected() {
        StringWriter picoOut = new StringWriter();
        StringWriter picoErr = new StringWriter();
        CommandLine pico = new CommandLine(new NumberArrayCmd());
        pico.setOut(new PrintWriter(picoOut));
        pico.setErr(new PrintWriter(picoErr));
        assertEquals(2, pico.execute("--numbers=bad", "--version"), "picocli shared-semantics control");
        assertEquals("", picoOut.toString());

        RunResult result = FemtoCli.runCaptured(new NumberArrayCmd(), "--numbers=bad", "--version");
        assertEquals(2, result.exitCode(), result.out());
        assertEquals("", result.out());
        assertTrue(result.err().contains("Invalid value for --numbers"), result.err());
    }

    @Command(name = "leaf-pid", version = "3.0")
    @CommandLine.Command(name = "leaf-pid", version = "3.0", mixinStandardHelpOptions = true)
    static class LeafPidCmd implements Runnable {
        @Parameters(index = "0")
        @CommandLine.Parameters(index = "0")
        int pid;
        @Override public void run() {}
    }

    @Test
    void malformedLeafPositionalBeforeHelpIsRejected() {
        StringWriter picoOut = new StringWriter();
        StringWriter picoErr = new StringWriter();
        CommandLine pico = new CommandLine(new LeafPidCmd());
        pico.setOut(new PrintWriter(picoOut));
        pico.setErr(new PrintWriter(picoErr));
        assertEquals(2, pico.execute("not-a-pid", "--help"), "picocli shared-semantics control");
        assertEquals("", picoOut.toString());

        RunResult result = FemtoCli.runCaptured(new LeafPidCmd(), "not-a-pid", "--help");
        assertEquals(2, result.exitCode(), result.out());
        assertEquals("", result.out());
        assertTrue(result.err().startsWith("Error: Invalid value for <pid>:"), result.err());
    }

    @Test
    void malformedLeafPositionalBeforeVersionIsRejected() {
        StringWriter picoOut = new StringWriter();
        StringWriter picoErr = new StringWriter();
        CommandLine pico = new CommandLine(new LeafPidCmd());
        pico.setOut(new PrintWriter(picoOut));
        pico.setErr(new PrintWriter(picoErr));
        assertEquals(2, pico.execute("not-a-pid", "--version"), "picocli shared-semantics control");
        assertEquals("", picoOut.toString());

        RunResult result = FemtoCli.runCaptured(new LeafPidCmd(), "not-a-pid", "--version");
        assertEquals(2, result.exitCode(), result.out());
        assertEquals("", result.out());
        assertTrue(result.err().startsWith("Error: Invalid value for <pid>:"), result.err());
    }

    @Command(name = "effective-overlap", mixinStandardHelpOptions = false)
    static class EffectiveOverlapCmd implements Runnable {
        @Parameters(index = "0") List<String> values;
        @Parameters(index = "1") String second;
        @Override public void run() {}
    }

    @Test
    void effectiveSingleIndexVarargsRangeCannotOverlapFollowingParameter() {
        assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new EffectiveOverlapCmd(), "a", "b"));
    }

    static class ShadowedHelperMixin {
        @Option(names = "--converted", converterMethod = "convert") String converted;
        @Option(names = "--verified", verifierMethod = "check") int verified;
        boolean mixinVerifierCalled;
        String convert(String raw) { return "mixin:" + raw; }
        void check(Integer value) { mixinVerifierCalled = true; }
    }

    @Command(name = "shadowed-mixin", mixinStandardHelpOptions = false)
    static class ShadowedHelperRoot implements Runnable {
        @Mixin ShadowedHelperMixin mixin;
        boolean rootVerifierCalled;
        String convert(String raw) { return "root:" + raw; }
        void check(Integer value) { rootVerifierCalled = true; }
        @Override public void run() {}
    }

    @Test
    void unrelatedRootConverterDoesNotShadowMixinHelper() {
        ShadowedHelperRoot command = new ShadowedHelperRoot();
        RunResult result = FemtoCli.runCaptured(command, "--converted=x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("mixin:x", command.mixin.converted);
    }

    @Test
    void unrelatedRootVerifierDoesNotShadowMixinHelper() {
        ShadowedHelperRoot command = new ShadowedHelperRoot();
        RunResult result = FemtoCli.runCaptured(command, "--verified=7");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(command.mixin.mixinVerifierCalled);
        assertFalse(command.rootVerifierCalled);
    }

    enum DisplayMode {
        FAST, SAFE;
        @Override public String toString() { return "not-a-legal-mode"; }
    }

    @Command(name = "enum-display")
    static class EnumDisplayCmd implements Runnable {
        @Option(names = "--mode", description = "Modes: ${COMPLETION-CANDIDATES}") DisplayMode mode;
        @Override public void run() {}
    }

    @Test
    void plainEnumCandidatesUseParseableNamesRatherThanToString() {
        RunResult help = FemtoCli.runCaptured(new EnumDisplayCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Modes: FAST, SAFE"), help.out());
        assertFalse(help.out().contains("not-a-legal-mode"), help.out());
    }

    @Command(name = "one-list-item")
    static class OneListItemCmd implements Runnable {
        @Parameters(index = "0", arity = "1", paramLabel = "FILE") List<String> files;
        @Override public void run() {}
    }

    @Test
    void exactlyOneListPositionalDoesNotRenderOptionalVariadicLabel() {
        assertEquals(2, FemtoCli.runCaptured(new OneListItemCmd()).exitCode());
        assertEquals(2, FemtoCli.runCaptured(new OneListItemCmd(), "a", "b").exitCode());
        RunResult help = FemtoCli.runCaptured(new OneListItemCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Usage: one-list-item [-hV] FILE" + System.lineSeparator()), help.out());
    }

    @Command(name = "one-array-item")
    static class OneArrayItemCmd implements Runnable {
        @Parameters(index = "0", arity = "1", paramLabel = "FILE") String[] files;
        @Override public void run() {}
    }

    @Test
    void exactlyOneArrayPositionalDoesNotRenderOptionalVariadicLabel() {
        assertEquals(2, FemtoCli.runCaptured(new OneArrayItemCmd()).exitCode());
        assertEquals(2, FemtoCli.runCaptured(new OneArrayItemCmd(), "a", "b").exitCode());
        RunResult help = FemtoCli.runCaptured(new OneArrayItemCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Usage: one-array-item [-hV] FILE" + System.lineSeparator()), help.out());
    }

    static class UnannotatedDefaultChild implements Callable<Integer> {
        @Parameters(index = "0") String input;
        @Override public Integer call() { return 42; }
    }

    @Command(name = "invalid-default", subcommands = UnannotatedDefaultChild.class,
            defaultSubcommand = UnannotatedDefaultChild.class, mixinStandardHelpOptions = false)
    static class UnannotatedDefaultRoot implements Runnable {
        @Override public void run() {}
    }

    @Test
    void defaultSubcommandMustCarryCommandAnnotation() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new UnannotatedDefaultRoot(), "payload"));
        assertTrue(failure.getMessage().contains("@Command"), failure.getMessage());
    }

    @Command(name = "agent-explicit-info", version = "12.0")
    static class AgentExplicitInfoCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void bareAgentHelpAcceptsExplicitTrue() {
        RunResult result = FemtoCli.runAgentCaptured(new AgentExplicitInfoCmd(), "help=true");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().startsWith("Usage: agent-explicit-info"), result.out());
    }

    @Test
    void bareAgentVersionAcceptsExplicitTrue() {
        RunResult result = FemtoCli.runAgentCaptured(new AgentExplicitInfoCmd(), "version=true");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("12.0" + System.lineSeparator(), result.out());
    }

    @Command(name = "method-hint-root")
    static class MethodHintRoot implements Runnable {
        @Option(names = "--verbose") boolean verbose;
        @Command(name = "status") int status() { return 23; }
        @Override public void run() {}
    }

    @Test
    void mixedStyleHintRecognizesMethodSubcommands() {
        RunResult replay = FemtoCli.runAgentCaptured(new MethodHintRoot(), "--verbose,status");
        assertEquals(23, replay.exitCode(), replay.err());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().alertOnMixedStyleInAgent(true)
                .runAgent(new MethodHintRoot(), new PrintStream(out), new PrintStream(err),
                        new String[]{"--verbose status"});
        String error = err.toString();
        assertEquals(2, exit, error);
        assertTrue(error.contains("try the agent form: --verbose,status"), error);
    }

    @Command(name = "builtin-hint-root")
    static class BuiltinHintRoot implements Runnable {
        @Option(names = "--verbose") boolean verbose;
        @Override public void run() {}
    }

    @Test
    void mixedStyleHintRecognizesGeneratedHelpOption() {
        RunResult replay = FemtoCli.runAgentCaptured(new BuiltinHintRoot(), "--verbose,--help");
        assertEquals(0, replay.exitCode(), replay.err());
        assertTrue(replay.out().startsWith("Usage: builtin-hint-root"), replay.out());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().alertOnMixedStyleInAgent(true)
                .runAgent(new BuiltinHintRoot(), new PrintStream(out), new PrintStream(err),
                        new String[]{"--verbose --help"});
        String error = err.toString();
        assertEquals(2, exit, error);
        assertTrue(error.contains("try the agent form: --verbose,--help"), error);
    }
}

package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Mixin;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/** Additional realistic execution paths identified by the baseline coverage gaps. */
class ExecutionTest {

    @Command(name = "parse-custom-help", mixinStandardHelpOptions = false)
    static class ParseCustomHelpCmd implements Runnable {
        @Option(names = "--help") String help;
        @Override public void run() {}
    }

    @Test
    void parseOnlyHonorsCustomHelpOptionWhenBuiltinsAreDisabled() {
        var builder = FemtoCli.builder().commandConfig(config -> config.mixinStandardHelpOptions = false);
        ParseCustomHelpCmd runCommand = new ParseCustomHelpCmd();
        RunResult control = builder.runCaptured(runCommand, "--help", "custom");
        assertEquals(0, control.exitCode(), control.err());
        assertEquals("custom", runCommand.help);

        ParseCustomHelpCmd parseCommand = new ParseCustomHelpCmd();
        Object parsed = builder.parse(parseCommand, "--help", "custom");
        assertSame(parseCommand, parsed);
        assertEquals("custom", parseCommand.help);
    }

    @Command(name = "method-status", mixinStandardHelpOptions = false)
    static class MethodStatusCmd implements Callable<Integer> {
        @Override public Integer call() { return 23; }
    }

    @Command(name = "method-nesting", mixinStandardHelpOptions = false)
    static class MethodNestingRootCmd implements Runnable {
        @Command(name = "admin", subcommands = MethodStatusCmd.class, mixinStandardHelpOptions = false)
        int admin() { return 1; }
        @Override public void run() {}
    }

    @Test
    void methodSubcommandCanRouteToDeclaredClassChild() {
        RunResult result = FemtoCli.runCaptured(new MethodNestingRootCmd(), "admin", "method-status");
        assertEquals(23, result.exitCode(), result.err());
    }

    @Command(name = "method-spec", mixinStandardHelpOptions = false)
    static class MethodSpecRootCmd implements Runnable {
        Spec spec;
        List<String> observedPath;

        @Command(name = "status", mixinStandardHelpOptions = false)
        int status() {
            observedPath = spec.commandPath();
            spec.usage();
            return 0;
        }

        @Override public void run() {}
    }

    @Test
    void methodSubcommandSpecReflectsResolvedCommandPath() {
        MethodSpecRootCmd command = new MethodSpecRootCmd();
        RunResult result = FemtoCli.runCaptured(command, "status");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("method-spec", "status"), command.observedPath);
        assertTrue(result.out().startsWith("Usage: method-spec status"), result.out());
    }

    @Command(name = "typed-verifier", mixinStandardHelpOptions = false)
    static class TypedVerifierOverloadCmd implements Runnable {
        @Option(names = "--port", verifierMethod = "check") int port;
        String invokedOverload;

        void check(String value) { invokedOverload = "String"; }
        void check(int value) { invokedOverload = "int"; }

        @Override public void run() {}
    }

    @Test
    void verifierOverloadMatchingConvertedTargetTypeIsSelected() {
        TypedVerifierOverloadCmd command = new TypedVerifierOverloadCmd();
        RunResult result = FemtoCli.runCaptured(command, "--port=8080");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("int", command.invokedOverload);
        assertEquals(8080, command.port);
    }

    static class BaseProtectedConverter {
        @Option(names = "--number", converterMethod = "parseNumber") int number;
        protected int parseNumber(String value) { return Integer.parseInt(value) + 1; }
    }

    @Command(name = "inherited-converter", mixinStandardHelpOptions = false)
    static class InheritedProtectedConverterCmd extends BaseProtectedConverter implements Runnable {
        @Override public void run() {}
    }

    @Test
    void inheritedProtectedConverterMethodCanBeResolved() {
        InheritedProtectedConverterCmd command = new InheritedProtectedConverterCmd();
        RunResult result = FemtoCli.runCaptured(command, "--number=7");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(8, command.number);
    }

    @Command(name = "unused-child", mixinStandardHelpOptions = false)
    static class UnusedChildCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "default-conversion", subcommands = UnusedChildCmd.class, mixinStandardHelpOptions = false)
    static class DefaultConversionRootCmd implements Runnable {
        @Option(names = "--value", defaultValue = "x", converterMethod = "next") String value;
        @Parameters(index = "0..*") List<String> inputs;
        int conversions;

        String next(String raw) { return raw + (++conversions); }
        @Override public void run() {}
    }

    @Test
    void rootDefaultIsConvertedOnlyOnceWhenFallingThroughToRoot() {
        DefaultConversionRootCmd command = new DefaultConversionRootCmd();
        RunResult result = FemtoCli.runCaptured(command, "file.txt");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1, command.conversions);
        assertEquals("x1", command.value);
        assertEquals(List.of("file.txt"), command.inputs);
    }

    @Command(name = "agent-short-flags", version = "6.7.8")
    static class AgentShortFlagsCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void agentShortHelpSpellingShownInHelpWorks() {
        RunResult result = FemtoCli.runAgentCaptured(new AgentShortFlagsCmd(), "h");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().startsWith("Usage: agent-short-flags"), result.out());
    }

    @Test
    void agentShortVersionSpellingShownInHelpWorks() {
        RunResult result = FemtoCli.runAgentCaptured(new AgentShortFlagsCmd(), "V");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("6.7.8" + System.lineSeparator(), result.out());
    }

    @Command(name = "hint-start", mixinStandardHelpOptions = false)
    static class HintStartCmd implements Runnable {
        @Option(names = "--text") String text;
        @Override public void run() {}
    }

    @Command(name = "hint-root", subcommands = HintStartCmd.class, mixinStandardHelpOptions = false)
    static class HintRootCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void mixedStyleHintEscapesDelimitersSoItCanBeReplayed() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().alertOnMixedStyleInAgent(true)
                .runAgent(new HintRootCmd(), new PrintStream(out), new PrintStream(err),
                        new String[]{"hint-start --text=a,b"});
        String error = err.toString();
        assertEquals(2, exit, error);
        assertTrue(error.contains("try the agent form: hint-start,--text=a\\,b"), error);
    }

    @Command(name = "ordinary-hints", mixinStandardHelpOptions = false)
    static class OrdinaryHintsCmd implements Runnable {
        @Option(names = "--alpha") boolean alpha;
        @Option(names = "--beta") boolean beta;
        @Override public void run() {}
    }

    @Test
    void mixedStyleAgentHintIsNotPrintedForOrdinaryExecution() {
        RunResult result = FemtoCli.builder().alertOnMixedStyleInAgent(true)
                .runCaptured(new OrdinaryHintsCmd(), "--alpha --beta");
        assertEquals(2, result.exitCode());
        assertFalse(result.err().contains("try the agent form"), result.err());
    }

    static class QualifiedHelperMixin {
        static class Converters {
            static String parse(String raw) { return "mixin:" + raw; }
        }

        @Option(names = "--value", converterMethod = "Converters#parse") String value;
    }

    @Command(name = "qualified-mixin-helper", mixinStandardHelpOptions = false)
    static class QualifiedMixinHelperCmd implements Runnable {
        @Mixin QualifiedHelperMixin mixin;
        @Override public void run() {}
    }

    @Test
    void qualifiedNestedConverterIsResolvedRelativeToMixin() {
        QualifiedMixinHelperCmd command = new QualifiedMixinHelperCmd();
        RunResult result = FemtoCli.runCaptured(command, "--value=x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("mixin:x", command.mixin.value);
    }
}

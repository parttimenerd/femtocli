package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.TypeConverter;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Additional regression checks for changelog claims not covered by existing tests. */
class ChangelogRegressionTest {

    @Command(name = "agent", subcommands = AgentStart.class)
    static class AgentRoot implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "start")
    public static class AgentStart implements Runnable {
        public AgentStart() {}
        @Option(names = "--config")
        String config;
        @Override public void run() {}
    }

    @Test
    void preparsedBuilderAgentInputProducesDocumentedMixedStyleHint() {
        ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream errBytes = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().alertOnMixedStyleInAgent(true)
                .runAgent(new AgentRoot(), new PrintStream(outBytes), new PrintStream(errBytes),
                        FemtoCli.toArgv("start --config=lossless"));
        assertEquals(2, exit);
        assertTrue(errBytes.toString().contains("Error: Unexpected parameter: start --config=lossless"), errBytes.toString());
        assertTrue(errBytes.toString().contains("try the agent form: start,--config=lossless"), errBytes.toString());
    }

    @Command(name = "raw-agent")
    static class RawAgentCmd implements Runnable {
        @Option(names = "--config")
        String config;
        @Override public void run() {}
    }

    @Test
    void rawStringBuilderAgentOverloadParsesOptions() {
        RawAgentCmd command = new RawAgentCmd();
        int exit = FemtoCli.builder().runAgent(command, "config=lossless");
        assertEquals(0, exit);
        assertEquals("lossless", command.config);
    }

    @Command(name = "method-help")
    static class MethodHelpRoot implements Runnable {
        @Command(name = "status", header = "METHOD HEADER", customSynopsis = "custom status INPUT",
                description = "METHOD DESCRIPTION", footer = "METHOD FOOTER")
        int status() { return 0; }
        @Override public void run() {}
    }

    @Test
    void methodSubcommandHelpUsesEveryDocumentedAnnotationSection() {
        RunResult result = FemtoCli.runCaptured(new MethodHelpRoot(), "status", "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().startsWith("METHOD HEADER\nUsage: custom status INPUT\nMETHOD DESCRIPTION\n"), result.out());
        assertTrue(result.out().endsWith("METHOD FOOTER\n"), result.out());
    }

    @Command(name = "method-result")
    static class NonIntegerMethodRoot implements Runnable {
        @Command(name = "invalid")
        String invalid() { return "not-an-exit-code"; }
        @Override public void run() {}
    }

    @Test
    void nonIntegerMethodResultIsNotSilentlySuccessful() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(new NonIntegerMethodRoot(), "invalid"));
        assertTrue(error.getMessage().contains("must return Integer or void"), error.getMessage());
    }

    @Command(name = "empty-synopsis", customSynopsis = "")
    static class EmptySynopsisCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void emptyCustomSynopsisFallsBackToCommandInformation() {
        RunResult result = FemtoCli.runCaptured(new EmptySynopsisCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().startsWith("Usage: empty-synopsis [-hV]\n"), result.out());
    }

    @Command(name = "duration")
    static class ExactDurationCmd implements Runnable {
        @Option(names = "--value")
        Duration value;
        @Override public void run() {}
    }

    @Test
    void integerDurationBeyondDoublePrecisionRemainsExact() {
        ExactDurationCmd command = new ExactDurationCmd();
        RunResult result = FemtoCli.runCaptured(command, "--value=9007199254740993ns");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(Duration.ofNanos(9_007_199_254_740_993L), command.value);
    }

    @Command(name = "app", subcommands = ForwardStart.class)
    static class ForwardRoot implements Runnable {
        @Parameters(index = "0", paramLabel = "PID")
        int pid;
        @Override public void run() {}
    }

    @Command(name = "start")
    static class ForwardStart implements Callable<Integer> {
        @Option(names = "--verbose")
        boolean verbose;
        @Override public Integer call() { return verbose ? 42 : 0; }
    }

    @Test
    void parentPositionalAndChildOptionFollowChangelogExample() {
        ForwardRoot command = new ForwardRoot();
        RunResult result = FemtoCli.runCaptured(command, "123", "start", "--verbose");
        assertEquals(42, result.exitCode(), result.err());
        assertEquals(123, command.pid);
    }

    @Test
    void scalarPositionalPrecedesCommandInSynopsisAndBareHelpIsEquivalent() {
        RunResult longHelp = FemtoCli.runCaptured(new ForwardRoot(), "--help");
        RunResult bareHelp = FemtoCli.runCaptured(new ForwardRoot(), "help");
        assertEquals(0, longHelp.exitCode(), longHelp.err());
        assertTrue(longHelp.out().startsWith("Usage: app [-hV] PID [COMMAND]\n"), longHelp.out());
        assertEquals(longHelp.out(), bareHelp.out());
        assertEquals(longHelp.exitCode(), bareHelp.exitCode());
    }

    @Command(name = "suggestions")
    static class SuggestionCmd implements Runnable {
        @Option(names = "--input-file")
        String inputFile;
        @Override public void run() {}
    }

    @Test
    void documentedSuggestionDisableSwitchSuppressesOnlyTheTip() {
        RunResult result = FemtoCli.builder().commandConfig(c -> c.suggestSimilarOptions = false)
                .runCaptured(new SuggestionCmd(), "--input_file", "test.txt");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("Error: Unknown option: --input_file"), result.err());
        assertTrue(!result.err().contains("tip:"), result.err());
    }

    @Command(name = "removed-default", subcommands = RemovedDefaultChild.class,
            defaultSubcommand = RemovedDefaultChild.class)
    static class RemovedDefaultRoot implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "experimental")
    static class RemovedDefaultChild implements Runnable {
        @Override public void run() {}
    }

    @Test
    void removedDefaultSubcommandIsIgnoredForRoutingAndHelp() {
        RunResult routed = FemtoCli.builder().removeCommands(RemovedDefaultChild.class)
                .runCaptured(new RemovedDefaultRoot(), "positional");
        assertEquals(2, routed.exitCode(), routed.out());
        assertTrue(routed.err().contains("Unexpected parameter: positional"), routed.err());
        RunResult help = FemtoCli.builder().removeCommands(RemovedDefaultChild.class)
                .runCaptured(new RemovedDefaultRoot(), "--help");
        assertTrue(!help.out().contains("experimental"), help.out());
    }

    @Command(name = "parse-method")
    static class ParseMethodRoot implements Runnable {
        boolean called;
        @Command(name = "status")
        int status() { called = true; return 7; }
        @Override public void run() { called = true; }
    }

    @Test
    void parseOnlyMethodSubcommandDoesNotInvokeCallbacks() {
        ParseMethodRoot command = new ParseMethodRoot();
        Object parsed = FemtoCli.parse(command, "status");
        assertEquals(command, parsed);
        assertTrue(!command.called);
    }

    public static class UpperConverter implements TypeConverter<String> {
        @Override public String convert(String value) { return value.toUpperCase(java.util.Locale.ROOT); }
    }

    @Command(name = "parameter-converters")
    static class ParameterConverterListCmd implements Runnable {
        @Parameters(index = "0..*", converter = UpperConverter.class)
        List<String> values;
        @Override public void run() {}
    }

    @Test
    void parameterConverterClassAppliesToEveryListElement() {
        ParameterConverterListCmd command = new ParameterConverterListCmd();
        RunResult result = FemtoCli.runCaptured(command, "alpha", "beta");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("ALPHA", "BETA"), command.values);
    }

    @Command(name = "parse-agent-root", subcommands = ParseAgentChild.class)
    static class ParseAgentRoot implements Runnable {
        boolean called;
        @Override public void run() { called = true; }
    }

    @Command(name = "server")
    static class ParseAgentChild implements Callable<Integer> {
        @Option(names = "--config")
        String config;
        @Option(names = "--count")
        int count;
        boolean called;
        @Override public Integer call() { called = true; return 7; }
    }

    @Test
    void staticParseAgentSelectsChildWithoutCallbacksAndPreservesEscapedComma() {
        ParseAgentRoot root = new ParseAgentRoot();
        Object value = FemtoCli.parseAgent(root, "server,config=a\\,b");
        ParseAgentChild child = (ParseAgentChild) value;
        assertEquals("a,b", child.config);
        assertTrue(!root.called);
        assertTrue(!child.called);
    }

    @Test
    void builderParseAgentUsesConvertersAndDoesNotInvokeSelectedChild() {
        ParseAgentRoot root = new ParseAgentRoot();
        Object value = FemtoCli.builder().registerType(int.class, raw -> Integer.parseInt(raw) * 2)
                .parseAgent(root, "server,count=21");
        ParseAgentChild child = (ParseAgentChild) value;
        assertEquals(42, child.count);
        assertTrue(!root.called);
        assertTrue(!child.called);
    }

    @Command(name = "boxed-builtins")
    static class BoxedBuiltinsCmd implements Runnable {
        @Option(names = "--short") Short shortValue;
        @Option(names = "--byte") Byte byteValue;
        @Option(names = "--char") Character charValue;
        @Override public void run() {}
    }

    @Test
    void boxedShortByteAndCharacterConvertersWork() {
        BoxedBuiltinsCmd command = new BoxedBuiltinsCmd();
        RunResult result = FemtoCli.runCaptured(command, "--short=12", "--byte=7", "--char=x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(Short.valueOf((short) 12), command.shortValue);
        assertEquals(Byte.valueOf((byte) 7), command.byteValue);
        assertEquals(Character.valueOf('x'), command.charValue);
    }

    @Command(name = "registered-booleans")
    static class RegisteredBooleansCmd implements Runnable {
        @Option(names = "--primitive") boolean primitive;
        @Option(names = "--boxed") Boolean boxed;
        @Override public void run() {}
    }

    private static FemtoCli.Builder registeredBooleanBuilder() {
        return FemtoCli.builder()
                .registerType(boolean.class, value -> value.equalsIgnoreCase("on"))
                .registerType(Boolean.class, value -> value.equalsIgnoreCase("on"));
    }

    @Test
    void globallyRegisteredBooleanConvertersTakeSeparateValues() {
        RegisteredBooleansCmd command = new RegisteredBooleansCmd();
        RunResult result = registeredBooleanBuilder().runCaptured(command, "--primitive", "on", "--boxed", "off");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(command.primitive);
        assertTrue(!command.boxed);
        RunResult missing = registeredBooleanBuilder().runCaptured(new RegisteredBooleansCmd(), "--primitive");
        assertEquals(2, missing.exitCode(), missing.out());
    }

    enum ParameterMode { fast, safe }

    @Command(name = "parameter-placeholders")
    static class ParameterPlaceholderCmd implements Runnable {
        @Parameters(index = "0", arity = "0..1", defaultValue = "safe", paramLabel = "MODE",
                description = "Mode: ${COMPLETION-CANDIDATES}; default: ${DEFAULT-VALUE}")
        ParameterMode mode;
        @Override public void run() {}
    }

    @Test
    void positionalEnumPlaceholdersAndDefaultBothWork() {
        ParameterPlaceholderCmd command = new ParameterPlaceholderCmd();
        RunResult parsed = FemtoCli.runCaptured(command);
        assertEquals(0, parsed.exitCode(), parsed.err());
        assertEquals(ParameterMode.safe, command.mode);
        RunResult help = FemtoCli.runCaptured(new ParameterPlaceholderCmd(), "--help");
        assertTrue(help.out().contains("Mode: fast, safe; default: safe"), help.out());
    }
}

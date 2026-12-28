package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.CommandConfig;
import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.annotations.Command;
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

/** Coverage-guided round-5 probes. Failing reproducers are disabled after verification. */
class CoverageTest {

    @Command(name = "copy-files", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "copy-files", mixinStandardHelpOptions = false)
    static class RequiredFilesCmd implements Runnable {
        @Parameters(index = "0..*", arity = "1..*", paramLabel = "FILE")
        @CommandLine.Parameters(index = "0..*", arity = "1..*", paramLabel = "FILE")
        List<String> files;

        @Override public void run() {}
    }

    @Test
    void requiredVariadicParameterIsNotShownAsOptional() {
        var picocli = new CommandLine(new RequiredFilesCmd());
        String picocliUsage = picocli.getUsageMessage();
        assertTrue(picocliUsage.contains(" FILE..."), picocliUsage);
        assertFalse(picocliUsage.contains("[FILE...]"), picocliUsage);

        RunResult omitted = FemtoCli.runCaptured(new RequiredFilesCmd());
        assertEquals(2, omitted.exitCode());
        assertTrue(omitted.err().contains("Missing required parameter"), omitted.err());

        RunResult result = FemtoCli.runCaptured(new RequiredFilesCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains(" FILE..."), result.out());
        assertFalse(result.out().contains("[FILE...]"), result.out());
    }

    @Command(name = "first", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "first", mixinStandardHelpOptions = false)
    static class FirstDuplicateCmd implements Callable<Integer> {
        @Override public Integer call() { return 11; }
    }

    @Command(name = "second", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "second", mixinStandardHelpOptions = false)
    static class SecondDuplicateCmd implements Callable<Integer> {
        @Override public Integer call() { return 22; }
    }

    @Command(name = "first", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "first", mixinStandardHelpOptions = false)
    static class OtherFirstDuplicateCmd implements Callable<Integer> {
        @Override public Integer call() { return 33; }
    }

    @Command(name = "duplicates", subcommands = {FirstDuplicateCmd.class, OtherFirstDuplicateCmd.class}, mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "duplicates", subcommands = {FirstDuplicateCmd.class, OtherFirstDuplicateCmd.class}, mixinStandardHelpOptions = false)
    static class DuplicateSubcommandsCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void duplicateSubcommandNamesAreRejectedInsteadOfMakingOneUnreachable() {
        CommandLine.DuplicateNameException picocliFailure = assertThrows(
                CommandLine.DuplicateNameException.class,
                () -> new CommandLine(new DuplicateSubcommandsCmd()));
        assertTrue(picocliFailure.getMessage().contains("first"), picocliFailure.getMessage());

        assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new DuplicateSubcommandsCmd(), "first"));
    }

    @Command(name = "removed-child", mixinStandardHelpOptions = false)
    static class RemovedChildCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "removing-root", subcommands = RemovedChildCmd.class, mixinStandardHelpOptions = false)
    static class RemovingRootCmd implements Runnable {
        @Option(names = "--flag")
        boolean flag;

        @Override public void run() {}
    }

    private static RunResult removingRootAgentResult() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder()
                .removeCommands(RemovedChildCmd.class)
                .alertOnMixedStyleInAgent(true)
                .runAgent(new RemovingRootCmd(), new PrintStream(out), new PrintStream(err),
                        new String[]{"removed-child --flag"});
        return new RunResult(out.toString(), err.toString(), exit);
    }

    @Test
    void mixedStyleHintDoesNotRecommendRemovedSubcommand() {
        RunResult result = removingRootAgentResult();
        assertEquals(2, result.exitCode());
        assertFalse(result.err().contains("try the agent form"), result.err());
        assertFalse(result.err().contains("removed-child,--flag"), result.err());
    }

    interface Described {
        default String getDescription() { return "described value"; }
    }

    enum InterfaceDescribedMode implements Described { FAST }

    @Command(name = "interface-enum")
    static class InterfaceDescribedEnumCmd implements Runnable {
        @Option(names = "--mode", showEnumDescriptions = true,
                description = "Mode: ${COMPLETION-CANDIDATES}")
        InterfaceDescribedMode mode;

        @Override public void run() {}
    }

    @Test
    void enumDescriptionCanComeFromImplementedInterface() {
        RunResult result = FemtoCli.runCaptured(new InterfaceDescribedEnumCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("FAST (described value)"), result.out());
    }

    @Command(name = "method-help", subcommands = FirstDuplicateCmd.class,
            header = "METHOD HEADER", footer = "METHOD FOOTER")
    static class MethodHelpRootCmd implements Runnable {
        @Command(name = "method-child", description = "Method description")
        int methodChild() { return 17; }

        @Override public void run() {}
    }

    @Test
    void classAndMethodSubcommandsBothAppearInHelp() {
        RunResult result = FemtoCli.runCaptured(new MethodHelpRootCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().startsWith("METHOD HEADER\n"), result.out());
        assertTrue(result.out().contains("first"), result.out());
        assertTrue(result.out().contains("method-child"), result.out());
        assertTrue(result.out().contains("Method description"), result.out());
        assertTrue(result.out().endsWith("METHOD FOOTER\n"), result.out());
    }

    @Command(name = "method-child-result")
    static class VoidMethodRootCmd implements Runnable {
        boolean called;

        @Command(name = "ping")
        void ping() { called = true; }

        @Override public void run() {}
    }

    @Test
    void voidMethodSubcommandReturnsSuccess() {
        VoidMethodRootCmd command = new VoidMethodRootCmd();
        RunResult result = FemtoCli.runCaptured(command, "ping");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(command.called);
    }

    @Command(name = "spec-accessors")
    static class SpecAccessorsCmd implements Runnable {
        Spec spec;

        @Override public void run() {
            spec.outWriter().println("writer-out");
            spec.errWriter().println("writer-err");
        }
    }

    @Test
    void specWritersAndConfigSnapshotUseCurrentExecution() {
        CommandConfig config = new CommandConfig();
        config.helpExitCode = 19;
        SpecAccessorsCmd command = new SpecAccessorsCmd();
        RunResult result = FemtoCli.builder().commandConfig(config).runCaptured(command);
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("writer-out"), result.out());
        assertTrue(result.err().contains("writer-err"), result.err());
        assertEquals(List.of("spec-accessors"), command.spec.commandPath());
        assertEquals(19, command.spec.commandConfig().helpExitCode);
        config.helpExitCode = 23;
        assertEquals(19, command.spec.commandConfig().helpExitCode);
    }

    @Command(name = "parse-agent-default")
    static class ParseAgentDefaultCmd {
        @Option(names = "--count", defaultValue = "2")
        int count;
    }

    @Test
    void builderParseAgentAppliesDefaultsAndRegisteredConverter() {
        ParseAgentDefaultCmd command = new ParseAgentDefaultCmd();
        Object parsed = FemtoCli.builder()
                .registerType(int.class, value -> Integer.parseInt(value) * 3)
                .parseAgent(command, "");
        assertSame(command, parsed);
        assertEquals(6, command.count);
    }

    @Command(name = "default-help")
    static class BareDefaultHelpCmd implements Runnable {
        @Option(names = "--output", defaultValue = "out.txt", defaultValueOnNewLine = true)
        String output;

        @Override public void run() {}
    }

    @Test
    void defaultOnlyHelpTextStartsOnItsOwnIndentedLine() {
        CommandConfig config = new CommandConfig();
        config.defaultValueHelpTemplate = "   ";
        RunResult result = FemtoCli.builder().commandConfig(config)
                .runCaptured(new BareDefaultHelpCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("(default out.txt)"), result.out());
    }

    @Command(name = "converter-primitives", mixinStandardHelpOptions = false)
    static class PrimitiveConverterMethodsCmd implements Runnable {
        @Option(names = "--long", converterMethod = "longValue") long longValue;
        @Option(names = "--double", converterMethod = "doubleValue") double doubleValue;
        @Option(names = "--float", converterMethod = "floatValue") float floatValue;
        @Option(names = "--boolean", converterMethod = "booleanValue") boolean booleanValue;
        @Option(names = "--short", converterMethod = "shortValue") short shortValue;
        @Option(names = "--byte", converterMethod = "byteValue") byte byteValue;
        @Option(names = "--char", converterMethod = "charValue") char charValue;

        static long longValue(String value) { return Long.parseLong(value); }
        static double doubleValue(String value) { return Double.parseDouble(value); }
        static float floatValue(String value) { return Float.parseFloat(value); }
        static boolean booleanValue(String value) { return Boolean.parseBoolean(value); }
        static short shortValue(String value) { return Short.parseShort(value); }
        static byte byteValue(String value) { return Byte.parseByte(value); }
        static char charValue(String value) { return value.charAt(0); }

        @Override public void run() {}
    }

    @Test
    void converterMethodsSupportEveryPrimitiveTargetType() {
        PrimitiveConverterMethodsCmd command = new PrimitiveConverterMethodsCmd();
        RunResult result = FemtoCli.runCaptured(command,
                "--long=12", "--double=1.25", "--float=2.5", "--boolean=true",
                "--short=7", "--byte=3", "--char=x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(12L, command.longValue);
        assertEquals(1.25, command.doubleValue);
        assertEquals(2.5F, command.floatValue);
        assertTrue(command.booleanValue);
        assertEquals((short) 7, command.shortValue);
        assertEquals((byte) 3, command.byteValue);
        assertEquals('x', command.charValue);
    }

    @Command(name = "bad-converter-result", mixinStandardHelpOptions = false)
    static class BadConverterResultCmd implements Runnable {
        @Option(names = "--number", converterMethod = "convert") int number;
        static String convert(String value) { return value; }
        @Override public void run() {}
    }

    @Test
    void converterMethodRejectsMismatchedResultTypeClearly() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(new BadConverterResultCmd(), "--number=1"));
        assertTrue(error.getMessage().contains("Converter result type mismatch"), error.getMessage());
    }

    @Command(name = "checked-method-failure", mixinStandardHelpOptions = false)
    static class CheckedMethodFailureCmd implements Runnable {
        @Command(name = "fail")
        int fail() throws Exception { throw new Exception("checked method boom"); }
        @Override public void run() {}
    }

    @Test
    void methodSubcommandCheckedExceptionUsesNormalExecutionError() {
        RunResult result = FemtoCli.runCaptured(new CheckedMethodFailureCmd(), "fail");
        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("checked method boom"), result.err());
        assertTrue(result.out().isEmpty(), result.out());
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    static class WrongCallableResult {
        static Callable rawCallable() { return (Callable<String>) () -> "not-an-exit-code"; }
    }

    @Test
    void nonIntegerCallableResultIsRejectedClearly() {
        Callable<?> command = WrongCallableResult.rawCallable();
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(command));
        assertTrue(error.getMessage().contains("must return Integer"), error.getMessage());
    }

    @Command(name = "unlisted-default", defaultSubcommand = SecondDuplicateCmd.class,
            mixinStandardHelpOptions = false)
    static class UnlistedDefaultCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void unreachableDefaultSubcommandDeclarationFailsClearly() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new UnlistedDefaultCmd()));
        assertTrue(error.getMessage().contains("must be listed in subcommands"), error.getMessage());
    }

    @Command(name = "enable-default-help", showDefaultValuesInHelp = Command.ShowDefaultValuesInHelp.ENABLE)
    static class EnableDefaultHelpCmd implements Runnable {
        @Option(names = "--value", defaultValue = "x") String value;
        @Override public void run() {}
    }

    @Command(name = "disable-default-help", showDefaultValuesInHelp = Command.ShowDefaultValuesInHelp.DISABLE)
    static class DisableDefaultHelpCmd implements Runnable {
        @Option(names = "--value", defaultValue = "x") String value;
        @Override public void run() {}
    }

    @Test
    void perCommandDefaultVisibilityOverridesGlobalConfiguration() {
        CommandConfig disabled = new CommandConfig();
        disabled.showDefaultValuesInHelp = false;
        RunResult enabledResult = FemtoCli.builder().commandConfig(disabled)
                .runCaptured(new EnableDefaultHelpCmd(), "--help");
        assertTrue(enabledResult.out().contains("default x"), enabledResult.out());

        CommandConfig enabled = new CommandConfig();
        enabled.showDefaultValuesInHelp = true;
        RunResult disabledResult = FemtoCli.builder().commandConfig(enabled)
                .runCaptured(new DisableDefaultHelpCmd(), "--help");
        assertFalse(disabledResult.out().contains("default x"), disabledResult.out());
    }

    enum PlaceholderMode { FIRST, SECOND }

    @Command(name = "placeholder-layout", customSynopsis = {"tool FIRST", "tool SECOND"}, footer = "last line")
    static class PlaceholderLayoutCmd implements Runnable {
        @Option(names = "--mode", description = "A=${COMPLETION-CANDIDATES}; "
                + "B=${COMPLETION-CANDIDATES:\\t}; C=${COMPLETION-CANDIDATES")
        PlaceholderMode mode;
        @Override public void run() {}
    }

    @Test
    void customSynopsisLinesAndUnterminatedPlaceholderArePreserved() {
        RunResult result = FemtoCli.runCaptured(new PlaceholderLayoutCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Usage: tool FIRST\ntool SECOND\n"), result.out());
        assertTrue(result.out().contains("A=FIRST, SECOND"), result.out());
        assertTrue(result.out().contains("B=FIRST\tSECOND"), result.out());
        assertTrue(result.out().contains("C=${COMPLETION-CANDIDATES"), result.out());
        assertTrue(result.out().endsWith("last line\n"), result.out());
    }

    @Command(name = "direct-render", version = "2.3.4")
    static class DirectRenderCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void directUsageAndVersionDoNotRequireAnExecutionContext() {
        ByteArrayOutputStream usageBytes = new ByteArrayOutputStream();
        ByteArrayOutputStream versionBytes = new ByteArrayOutputStream();
        FemtoCli.usage(new DirectRenderCmd(), new PrintStream(usageBytes));
        FemtoCli.version(new DirectRenderCmd(), new PrintStream(versionBytes));
        assertTrue(usageBytes.toString().startsWith("Usage: direct-render"), usageBytes.toString());
        assertEquals("2.3.4" + System.lineSeparator(), versionBytes.toString());
    }
}

package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.TypeConverter;
import me.bechberger.femtocli.Verifier;
import me.bechberger.femtocli.VerifierException;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Mixin;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/** Round-12 probes for the same root causes as earlier confirmed findings in sibling code paths. */
class SiblingTest {

    @Command(name = "boxed-flag", mixinStandardHelpOptions = false)
    static class BoxedFlagVerifierCmd implements Runnable {
        @Option(names = "--flag", verifierMethod = "rejectTrue") Boolean flag;
        void rejectTrue(Boolean value) throws VerifierException {
            if (Boolean.TRUE.equals(value)) throw new VerifierException("true is forbidden");
        }
        @Override public void run() {}
    }

    @Test
    void bareBoxedBooleanFlagRunsVerifierMethod() {
        RunResult result = FemtoCli.runCaptured(new BoxedFlagVerifierCmd(), "--flag");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("true is forbidden"), result.err());
    }

    @Command(name = "array-valueless-default", mixinStandardHelpOptions = false)
    static class ValuelessArrayDefaultCmd implements Runnable {
        @Option(names = "--values", arity = "0..1", defaultValue = "default", split = ",")
        String[] values;
        @Override public void run() {}
    }

    @Test
    void explicitArrayValueAfterValuelessOccurrenceIsNotReplacedByDefault() {
        ValuelessArrayDefaultCmd command = new ValuelessArrayDefaultCmd();
        RunResult result = FemtoCli.runCaptured(command, "--values", "--values=explicit");
        assertEquals(0, result.exitCode(), result.err());
        assertArrayEquals(new String[]{"explicit"}, command.values);
    }

    @Command(name = "read", mixinStandardHelpOptions = false)
    static class ReadChild implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "array-parent", subcommands = ReadChild.class, mixinStandardHelpOptions = false)
    static class OptionalArrayParent implements Runnable {
        @Parameters(index = "0", arity = "0..1", defaultValue = "fallback") String[] profiles;
        @Override public void run() {}
    }

    @Test
    void selectedChildDoesNotSkipOptionalParentArrayDefault() {
        OptionalArrayParent command = new OptionalArrayParent();
        RunResult result = FemtoCli.runCaptured(command, "read");
        assertEquals(0, result.exitCode(), result.err());
        assertArrayEquals(new String[]{"fallback"}, command.profiles);
    }

    @Command(name = "list-parent", subcommands = ReadChild.class, mixinStandardHelpOptions = false)
    static class OptionalListParent implements Runnable {
        @Parameters(index = "0", arity = "0..1", defaultValue = "fallback") List<String> profiles;
        @Override public void run() {}
    }

    @Test
    void selectedChildDoesNotSkipOptionalParentListDefault() {
        OptionalListParent command = new OptionalListParent();
        RunResult result = FemtoCli.runCaptured(command, "read");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("fallback"), command.profiles);
    }

    @Command(name = "list-minimum", mixinStandardHelpOptions = false)
    static class ListMinimumArityCmd implements Runnable {
        @Option(names = "--pair", arity = "2", split = ",") List<String> pair;
        @Override public void run() {}
    }

    @Test
    void listOptionArityMinimumIsEnforced() {
        RunResult result = FemtoCli.runCaptured(new ListMinimumArityCmd(), "--pair=only-one");
        assertEquals(2, result.exitCode(), result.out());
    }

    @Command(name = "array-maximum", mixinStandardHelpOptions = false)
    static class ArrayMaximumArityCmd implements Runnable {
        @Option(names = "--values", arity = "1..2", split = ",") String[] values;
        @Override public void run() {}
    }

    @Test
    void arrayOptionArityMaximumIsEnforcedWithinOneOccurrence() {
        RunResult result = FemtoCli.runCaptured(new ArrayMaximumArityCmd(), "--values=a,b,c");
        assertEquals(2, result.exitCode(), result.out());
    }

    @Command(name = "list-zero-minimum", mixinStandardHelpOptions = false)
    static class ListZeroMinimumArityCmd implements Runnable {
        @Option(names = "--values", arity = "0..*") List<String> values;
        @Override public void run() {}
    }

    @Test
    void zeroMinimumListOptionAllowsValuelessOccurrence() {
        ListZeroMinimumArityCmd command = new ListZeroMinimumArityCmd();
        RunResult result = FemtoCli.runCaptured(command, "--values");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of(), command.values);
    }

    @Command(name = "same", mixinStandardHelpOptions = false)
    static class DuplicateClassChild implements Callable<Integer> {
        @Override public Integer call() { return 11; }
    }

    @Command(name = "mixed-duplicates", subcommands = DuplicateClassChild.class, mixinStandardHelpOptions = false)
    static class MixedDuplicateRoot implements Runnable {
        @Command(name = "same") int same() { return 22; }
        @Override public void run() {}
    }

    @Test
    void duplicateClassAndMethodSubcommandNamesAreRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new MixedDuplicateRoot(), "same"));
    }

    @Command(name = "required-array")
    static class RequiredVariadicArrayCmd implements Runnable {
        @Parameters(index = "0..*", arity = "1..*", paramLabel = "FILE") String[] files;
        @Override public void run() {}
    }

    @Test
    void requiredVariadicArrayIsNotShownAsOptional() {
        assertEquals(2, FemtoCli.runCaptured(new RequiredVariadicArrayCmd()).exitCode());
        RunResult help = FemtoCli.runCaptured(new RequiredVariadicArrayCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Usage: required-array [-hV] FILE..."), help.out());
    }

    enum Mode { FAST, SAFE }

    @Command(name = "enum-list-positional")
    static class EnumListPositionalCmd implements Runnable {
        @Parameters(index = "0..*", description = "Modes: ${COMPLETION-CANDIDATES}") List<Mode> modes;
        @Override public void run() {}
    }

    @Test
    void enumListPositionalHelpListsElementCandidates() {
        RunResult help = FemtoCli.runCaptured(new EnumListPositionalCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Modes: FAST, SAFE"), help.out());
    }

    @Command(name = "enum-array-positional")
    static class EnumArrayPositionalCmd implements Runnable {
        @Parameters(index = "0..*", description = "Modes: ${COMPLETION-CANDIDATES}") Mode[] modes;
        @Override public void run() {}
    }

    @Test
    void enumArrayPositionalHelpListsElementCandidates() {
        RunResult help = FemtoCli.runCaptured(new EnumArrayPositionalCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Modes: FAST, SAFE"), help.out());
    }

    @Command(name = "parse-custom-version", mixinStandardHelpOptions = false)
    static class ParseCustomVersionCmd implements Runnable {
        @Option(names = "--version") String version;
        @Override public void run() {}
    }

    @Test
    void parseOnlyHonorsCustomVersionOptionWhenBuiltinsAreDisabled() {
        var builder = FemtoCli.builder().commandConfig(config -> config.mixinStandardHelpOptions = false);
        ParseCustomVersionCmd runCommand = new ParseCustomVersionCmd();
        RunResult control = builder.runCaptured(runCommand, "--version", "custom");
        assertEquals(0, control.exitCode(), control.err());
        assertEquals("custom", runCommand.version);

        ParseCustomVersionCmd parseCommand = new ParseCustomVersionCmd();
        assertSame(parseCommand, builder.parse(parseCommand, "--version", "custom"));
        assertEquals("custom", parseCommand.version);
    }

    static class ProtectedVerifierBase {
        @Option(names = "--number", verifierMethod = "checkPositive") int number;
        boolean verified;
        protected void checkPositive(int value) throws VerifierException {
            verified = true;
            if (value <= 0) throw new VerifierException("must be positive");
        }
    }

    @Command(name = "inherited-verifier", mixinStandardHelpOptions = false)
    static class InheritedProtectedVerifierCmd extends ProtectedVerifierBase implements Runnable {
        @Override public void run() {}
    }

    @Test
    void inheritedProtectedVerifierMethodCanBeResolved() {
        InheritedProtectedVerifierCmd command = new InheritedProtectedVerifierCmd();
        RunResult result = FemtoCli.runCaptured(command, "--number=7");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(command.verified);
        assertEquals(7, command.number);
    }

    @Command(name = "unused-child", mixinStandardHelpOptions = false)
    static class UnusedChild implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "array-default", subcommands = UnusedChild.class, mixinStandardHelpOptions = false)
    static class ArrayDefaultConversionRoot implements Runnable {
        @Option(names = "--values", defaultValue = "x", converterMethod = "next") String[] values;
        @Parameters(index = "0..*") List<String> inputs;
        int conversions;
        String next(String raw) { return raw + (++conversions); }
        @Override public void run() {}
    }

    @Test
    void rootArrayDefaultIsConvertedOnlyOnceOnPositionalFallthrough() {
        ArrayDefaultConversionRoot command = new ArrayDefaultConversionRoot();
        RunResult result = FemtoCli.runCaptured(command, "input.txt");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1, command.conversions);
        assertArrayEquals(new String[]{"x1"}, command.values);
    }

    @Command(name = "list-default", subcommands = UnusedChild.class, mixinStandardHelpOptions = false)
    static class ListDefaultConversionRoot implements Runnable {
        @Option(names = "--values", defaultValue = "x", converterMethod = "next") List<String> values;
        @Parameters(index = "0..*") List<String> inputs;
        int conversions;
        String next(String raw) { return raw + (++conversions); }
        @Override public void run() {}
    }

    @Test
    void rootListDefaultIsConvertedOnlyOnceOnPositionalFallthrough() {
        ListDefaultConversionRoot command = new ListDefaultConversionRoot();
        RunResult result = FemtoCli.runCaptured(command, "input.txt");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1, command.conversions);
        assertEquals(List.of("x1"), command.values);
    }

    static class QualifiedVerifierMixin {
        static class Validators {
            static void check(Integer value) throws VerifierException {
                if (value < 0) throw new VerifierException("negative");
            }
        }
        @Option(names = "--value", verifierMethod = "Validators#check") int value;
    }

    @Command(name = "qualified-mixin-verifier", mixinStandardHelpOptions = false)
    static class QualifiedMixinVerifierCmd implements Runnable {
        @Mixin QualifiedVerifierMixin mixin;
        @Override public void run() {}
    }

    @Test
    void qualifiedNestedVerifierIsResolvedRelativeToMixin() {
        QualifiedMixinVerifierCmd command = new QualifiedMixinVerifierCmd();
        RunResult result = FemtoCli.runCaptured(command, "--value=7");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(7, command.mixin.value);
    }

    @Command(name = "linked-positional", mixinStandardHelpOptions = false)
    static class LinkedListPositionalCmd implements Runnable {
        @Parameters(index = "0..*") LinkedList<String> values;
        @Override public void run() {}
    }

    @Test
    void concreteListImplementationCanBePopulatedFromPositionals() {
        LinkedListPositionalCmd command = new LinkedListPositionalCmd();
        RunResult result = FemtoCli.runCaptured(command, "x", "y");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(new LinkedList<>(List.of("x", "y")), command.values);
    }

    @Command(name = "wildcard-positional", mixinStandardHelpOptions = false)
    static class WildcardPositionalCmd implements Runnable {
        @Parameters(index = "0..*") List<? extends Integer> numbers;
        @Override public void run() {}
    }

    @Test
    void upperBoundedWildcardPositionalListUsesItsElementConversionType() {
        WildcardPositionalCmd command = new WildcardPositionalCmd();
        RunResult result = FemtoCli.runCaptured(command, "1", "2");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of(1, 2), command.numbers);
    }

    @Command(name = "explicit-version", version = "12.0")
    static class ExplicitVersionCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void standardVersionOptionAcceptsExplicitTrueValue() {
        RunResult result = FemtoCli.runCaptured(new ExplicitVersionCmd(), "--version=true");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("12.0" + System.lineSeparator(), result.out());
    }

    @Test
    void typoOfBuiltInVersionOptionGetsSuggestion() {
        RunResult result = FemtoCli.runCaptured(new ExplicitVersionCmd(), "--versio");
        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("'--version'"), result.err());
    }

    public static class OnOffConverter implements TypeConverter<Boolean> {
        @Override public Boolean convert(String value) { return value.equalsIgnoreCase("on"); }
    }

    @Command(name = "class-converted-boolean")
    static class ClassConvertedBooleanHelpCmd implements Runnable {
        @Option(names = "--turn", converter = OnOffConverter.class) boolean turn;
        @Override public void run() {}
    }

    @Test
    void converterClassBooleanHelpShowsItsRequiredValue() {
        RunResult bare = FemtoCli.runCaptured(new ClassConvertedBooleanHelpCmd(), "--turn");
        assertEquals(2, bare.exitCode(), bare.out());
        RunResult help = FemtoCli.runCaptured(new ClassConvertedBooleanHelpCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("--turn=<turn>"), help.out());
    }

    @Command(name = "version-pid-root", version = "8.2", subcommands = ReadChild.class)
    static class VersionPidRoot implements Runnable {
        @Parameters(index = "0") int pid;
        @Override public void run() {}
    }

    @Test
    void failedParentVersionDoesNotLeakVersionToStdout() {
        RunResult result = FemtoCli.runCaptured(new VersionPidRoot(), "not-a-pid", "--version");
        assertEquals(2, result.exitCode(), result.out());
        assertEquals("", result.out(), "failed invocation must not first emit normal version output");
        assertTrue(result.err().startsWith("Error: Invalid value for <pid>:"), result.err());
    }

    private static class PrivateParameterConverter implements TypeConverter<String> {
        private PrivateParameterConverter() {}
        @Override public String convert(String value) { return "converted:" + value; }
    }

    @Command(name = "private-param-converter", mixinStandardHelpOptions = false)
    static class PrivateParameterConverterCmd implements Runnable {
        @Parameters(index = "0", converter = PrivateParameterConverter.class) String value;
        @Override public void run() {}
    }

    @Test
    void privateNoArgParameterConverterClassCanBeInstantiated() {
        PrivateParameterConverterCmd command = new PrivateParameterConverterCmd();
        RunResult result = FemtoCli.runCaptured(command, "x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("converted:x", command.value);
    }

    private static class PrivateParameterVerifier implements Verifier<String> {
        private PrivateParameterVerifier() {}
        @Override public void verify(String value) {}
    }

    @Command(name = "private-param-verifier", mixinStandardHelpOptions = false)
    static class PrivateParameterVerifierCmd implements Runnable {
        @Parameters(index = "0", verifier = PrivateParameterVerifier.class) String value;
        @Override public void run() {}
    }

    @Test
    void privateNoArgParameterVerifierClassCanBeInstantiated() {
        PrivateParameterVerifierCmd command = new PrivateParameterVerifierCmd();
        RunResult result = FemtoCli.runCaptured(command, "x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("x", command.value);
    }

    static class ReusedSpecMixin {
        Spec spec;
        void print(String value) { spec.out().println(value); }
    }

    @Command(name = "reused-mixin-spec", mixinStandardHelpOptions = false)
    static class ReusedMixinSpecCmd implements Runnable {
        @Mixin ReusedSpecMixin mixin = new ReusedSpecMixin();
        String value = "unset";
        @Override public void run() { mixin.print(value); }
    }

    @Test
    void reusedCommandMixinGetsFreshSpecStreams() {
        ReusedMixinSpecCmd command = new ReusedMixinSpecCmd();
        command.value = "first";
        RunResult first = FemtoCli.runCaptured(command);
        assertEquals(0, first.exitCode(), first.err());
        assertEquals("first" + System.lineSeparator(), first.out());

        command.value = "second";
        RunResult second = FemtoCli.runCaptured(command);
        assertEquals(0, second.exitCode(), second.err());
        assertEquals("second" + System.lineSeparator(), second.out());
    }

    static class GenericArrayBase<T> {
        @Option(names = "--numbers", split = ",") T[] numbers;
    }

    @Command(name = "generic-array", mixinStandardHelpOptions = false)
    static class GenericArrayCmd extends GenericArrayBase<Integer> implements Runnable {
        @Override public void run() {}
    }

    @Test
    void inheritedGenericArrayUsesActualComponentType() {
        GenericArrayCmd command = new GenericArrayCmd();
        RunResult result = FemtoCli.runCaptured(command, "--numbers=1,2");
        assertEquals(0, result.exitCode(), result.err());
        assertArrayEquals(new Integer[]{1, 2}, command.numbers);
    }

    @Command(name = "list-overload", mixinStandardHelpOptions = false)
    static class ListVerifierOverloadCmd implements Runnable {
        @Option(names = "--ports", split = ",", verifierMethod = "check") List<Integer> ports;
        int checks;
        void check(String value) { throw new AssertionError("wrong overload"); }
        void check(Integer value) { checks++; }
        @Override public void run() {}
    }

    @Test
    void listElementVerifierOverloadMatchingConvertedTypeIsSelected() {
        ListVerifierOverloadCmd command = new ListVerifierOverloadCmd();
        RunResult result = FemtoCli.runCaptured(command, "--ports=80,443");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of(80, 443), command.ports);
        assertEquals(2, command.checks);
    }

    @Command(name = "method-failure", mixinStandardHelpOptions = false)
    static class MethodFailureRoot implements Runnable {
        @Command(name = "fail") int fail() { throw new IllegalArgumentException("method boom"); }
        @Override public void run() {}
    }

    @Test
    void methodSubcommandIllegalArgumentBecomesExecutionFailure() {
        RunResult result = FemtoCli.runCaptured(new MethodFailureRoot(), "fail");
        assertEquals(1, result.exitCode(), result.out());
        assertEquals("", result.out());
        assertTrue(result.err().contains("method boom"), result.err());
    }

    @Command(name = "method-interrupt", mixinStandardHelpOptions = false)
    static class MethodInterruptRoot implements Runnable {
        @Command(name = "wait") int await() throws InterruptedException {
            Thread.currentThread().interrupt();
            Thread.sleep(60_000);
            return 0;
        }
        @Override public void run() {}
    }

    @Test
    void interruptedMethodSubcommandLeavesCallingThreadInterrupted() {
        Thread.currentThread().interrupt();
        try {
            RunResult result = FemtoCli.runCaptured(new MethodInterruptRoot(), "wait");
            assertEquals(1, result.exitCode(), result.out());
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }
}

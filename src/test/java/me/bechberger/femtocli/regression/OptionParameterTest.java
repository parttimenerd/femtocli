package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Verifier;
import me.bechberger.femtocli.VerifierException;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.time.Duration;
import java.util.LinkedList;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OptionParameterTest {

    public static class RejectTrueVerifier implements Verifier<Boolean> {
        @Override public void verify(Boolean value) throws VerifierException {
            if (value) throw new VerifierException("true is forbidden");
        }
    }

    @Command(name = "boolean-verifier", mixinStandardHelpOptions = false)
    static class BareBooleanVerifierCmd implements Runnable {
        @Option(names = "--flag", verifier = RejectTrueVerifier.class)
        boolean flag;

        @Override public void run() {}
    }

    @Test
    void bareBooleanFlagRunsVerifier() {
        RunResult result = FemtoCli.runCaptured(new BareBooleanVerifierCmd(), "--flag");
        assertEquals(2, result.exitCode(), "the declared verifier must reject the implicit true value");
        assertTrue(result.err().contains("true is forbidden"), result.err());
    }

    @Command(name = "optional-list", mixinStandardHelpOptions = false)
    static class OptionalListCmd implements Runnable {
        @Option(names = "--values", arity = "0..1", defaultValue = "default", split = ",")
        List<String> values;

        @Override public void run() {}
    }

    @Test
    void explicitListValueAfterValuelessOccurrenceIsNotReplacedByDefault() {
        OptionalListCmd cmd = new OptionalListCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--values", "--values=explicit");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("explicit"), cmd.values);
    }

    @Command(name = "varargs-default", mixinStandardHelpOptions = false)
    static class VarargsDefaultCmd implements Runnable {
        @Parameters(index = "0..*", arity = "0..*", defaultValue = "fallback")
        List<String> values;

        @Override public void run() {}
    }

    @Test
    void omittedOptionalVarargsParameterUsesDefaultValue() {
        VarargsDefaultCmd cmd = new VarargsDefaultCmd();
        RunResult result = FemtoCli.runCaptured(cmd);
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("fallback"), cmd.values);
    }

    @Command(name = "minimum-arity", mixinStandardHelpOptions = false)
    static class MinimumArityCmd implements Runnable {
        @Option(names = "--pair", arity = "2")
        String[] pair;

        @Override public void run() {}
    }

    @Test
    void optionArityMinimumIsEnforced() {
        RunResult result = FemtoCli.runCaptured(new MinimumArityCmd(), "--pair=only-one");
        assertEquals(2, result.exitCode(), "arity=2 must reject a single supplied value");
    }

    @Command(name = "maximum-arity", mixinStandardHelpOptions = false)
    static class MaximumArityCmd implements Runnable {
        @Option(names = "--values", arity = "1..2", split = ",")
        List<String> values;

        @Override public void run() {}
    }

    @Test
    void optionArityMaximumIsEnforced() {
        // Arity is per occurrence (repeated occurrences do not share a maximum): one occurrence with three values.
        RunResult result = FemtoCli.runCaptured(new MaximumArityCmd(),
                "--values=a,b,c");
        assertEquals(2, result.exitCode(), "arity=1..2 must reject three supplied values");
    }

    @Command(name = "zero-varargs", mixinStandardHelpOptions = false)
    static class ZeroVarargsOptionCmd implements Runnable {
        @Option(names = "--values", arity = "0..*")
        String[] values;

        @Override public void run() {}
    }

    @Test
    void zeroMinimumOptionArityAllowsValuelessOccurrence() {
        RunResult result = FemtoCli.runCaptured(new ZeroVarargsOptionCmd(), "--values");
        assertEquals(0, result.exitCode(), "arity=0..* must allow zero values");
    }

    @Command(name = "duplicate", mixinStandardHelpOptions = false)
    static class DuplicateOptionCmd implements Callable<Integer> {
        @Option(names = "--value")
        String first;
        @Option(names = "--value")
        String second;

        @Override public Integer call() { return 0; }
    }

    @CommandLine.Command(name = "duplicate")
    static class PicoDuplicateOptionCmd {
        @CommandLine.Option(names = "--value")
        String first;
        @CommandLine.Option(names = "--value")
        String second;
    }

    @Test
    void duplicateOptionDeclarationFailsFast() {
        assertThrows(CommandLine.InitializationException.class,
                () -> new CommandLine(new PicoDuplicateOptionCmd()));
        assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new DuplicateOptionCmd(), "--value=x"));
    }

    @Command(name = "dashed-value", mixinStandardHelpOptions = false)
    static class DashedValueCmd implements Runnable {
        @Option(names = "--name")
        String name;
        @Option(names = "--other")
        boolean other;

        @Override public void run() {}
    }

    @CommandLine.Command(name = "dashed-value")
    static class PicoDashedValueCmd {
        @CommandLine.Option(names = "--name")
        String name;
        @CommandLine.Option(names = "--other")
        boolean other;
    }

    @Test
    void optionDoesNotConsumeFollowingOptionAsItsValue() {
        assertThrows(CommandLine.ParameterException.class,
                () -> CommandLine.populateCommand(new PicoDashedValueCmd(), "--name", "--other"));

        DashedValueCmd cmd = new DashedValueCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--name", "--other");
        assertEquals(2, result.exitCode(), "the --name value is missing; --other must not be swallowed");
    }

    @Test
    void optionDoesNotConsumeEndOfOptionsMarkerAsItsValue() {
        assertThrows(CommandLine.ParameterException.class,
                () -> CommandLine.populateCommand(new PicoDashedValueCmd(), "--name", "--"));

        RunResult result = FemtoCli.runCaptured(new DashedValueCmd(), "--name", "--");
        assertEquals(2, result.exitCode(), "the --name value is missing; -- must remain the terminator");
    }

    static class GenericBase<T> implements Runnable {
        @Option(names = "--numbers")
        List<T> numbers;

        @Override public void run() {}
    }

    @Command(name = "generic-integers", mixinStandardHelpOptions = false)
    static class GenericIntegerCmd extends GenericBase<Integer> {}

    @Test
    void inheritedGenericListUsesActualElementType() {
        GenericIntegerCmd cmd = new GenericIntegerCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--numbers=42");
        assertEquals(0, result.exitCode(), result.err());
        Object element = ((List<?>) cmd.numbers).get(0);
        assertEquals(Integer.class, element.getClass());
        assertEquals(42, element);
    }

    @Command(name = "linked-list", mixinStandardHelpOptions = false)
    static class LinkedListCmd implements Runnable {
        @Option(names = "--values")
        LinkedList<String> values;

        @Override public void run() {}
    }

    @Test
    void concreteListImplementationCanBePopulated() {
        LinkedListCmd cmd = new LinkedListCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--values=x");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(new LinkedList<>(List.of("x")), cmd.values);
    }

    enum CaseCollidingMode { FAST, fast }

    @Command(name = "case-collision", mixinStandardHelpOptions = false)
    static class CaseCollidingEnumCmd implements Runnable {
        @Option(names = "--mode")
        CaseCollidingMode mode;

        @Override public void run() {}
    }

    @Test
    void exactEnumConstantWinsOverCaseInsensitiveCollision() {
        CaseCollidingEnumCmd cmd = new CaseCollidingEnumCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--mode=fast");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(CaseCollidingMode.fast, cmd.mode);
    }

    @Command(name = "scientific-duration", mixinStandardHelpOptions = false)
    static class ScientificDurationCmd implements Runnable {
        @Option(names = "--duration")
        Duration duration;

        @Override public void run() {}
    }

    @Test
    void durationAcceptsScientificNotation() {
        ScientificDurationCmd cmd = new ScientificDurationCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--duration=1e3ms");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(Duration.ofSeconds(1), cmd.duration);
    }

    @Command(name = "default-array", mixinStandardHelpOptions = false)
    static class VarargsArrayDefaultCmd implements Runnable {
        @Parameters(index = "0..*", arity = "0..*", defaultValue = "fallback")
        String[] values;

        @Override public void run() {}
    }

    @Test
    void omittedOptionalVarargsArrayUsesDefaultValue() {
        VarargsArrayDefaultCmd cmd = new VarargsArrayDefaultCmd();
        RunResult result = FemtoCli.runCaptured(cmd);
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1, cmd.values.length);
        assertEquals("fallback", cmd.values[0]);
    }

    @Command(name = "child", mixinStandardHelpOptions = false)
    static class DefaultChildCmd implements Callable<Integer> {
        static String receivedMessage;
        static String receivedInput;

        @Option(names = "--message")
        String message;
        @Parameters(index = "0")
        String input;

        @Override public Integer call() {
            receivedMessage = message;
            receivedInput = input;
            return 0;
        }
    }

    @Command(name = "root", mixinStandardHelpOptions = false,
            subcommands = DefaultChildCmd.class, defaultSubcommand = DefaultChildCmd.class)
    static class DefaultChildRootCmd implements Runnable {
        @Override public void run() {}
    }

}

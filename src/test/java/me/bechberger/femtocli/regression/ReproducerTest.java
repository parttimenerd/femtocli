package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.TypeConverter;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Minimal reproducers distilled from the generated round-4 differential corpus. */
class ReproducerTest {

    @Command(name = "required-after-input", subcommands = UnusedChild.class, mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "required-after-input", subcommands = UnusedChild.class, mixinStandardHelpOptions = false)
    static class RequiredAfterInputCmd implements Runnable {
        @Option(names = "--token", required = true)
        @CommandLine.Option(names = "--token", required = true)
        String token;

        @Parameters(index = "0..*", arity = "0..*")
        @CommandLine.Parameters(index = "0..*", arity = "0..*")
        List<String> inputs;

        @Override public void run() {}
    }

    @Command(name = "child", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "child", mixinStandardHelpOptions = false)
    static class UnusedChild implements Runnable {
        @Override public void run() {}
    }

    @Test
    void requiredOptionAfterRootPositionalIsValidated() {
        String[] args = {"input.txt", "--token=secret"};
        RequiredAfterInputCmd picoCommand = new RequiredAfterInputCmd();
        int picoExit = new CommandLine(picoCommand).execute(args);
        assertEquals(0, picoExit, "picocli shared-semantics control");

        RequiredAfterInputCmd command = new RequiredAfterInputCmd();
        RunResult result = FemtoCli.runCaptured(command, args);
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("secret", command.token);
        assertEquals(List.of("input.txt"), command.inputs);
    }

    @Command(name = "route-after-input", subcommands = SelectedChild.class, mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "route-after-input", subcommands = SelectedChild.class, mixinStandardHelpOptions = false)
    static class RouteAfterInputCmd implements Runnable {
        @Option(names = "--verbose")
        @CommandLine.Option(names = "--verbose")
        boolean verbose;

        @Parameters(index = "0")
        @CommandLine.Parameters(index = "0")
        String input;

        @Parameters(index = "1..*", arity = "0..*")
        @CommandLine.Parameters(index = "1..*", arity = "0..*")
        List<String> remaining;

        @Override public void run() {}
    }

    @Command(name = "child", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "child", mixinStandardHelpOptions = false)
    static class SelectedChild implements Callable<Integer> {
        @Override public Integer call() { return 42; }
    }

    @Test
    void optionBetweenRootPositionalAndSubcommandStillRoutes() {
        String[] args = {"input.txt", "--verbose", "child"};
        RouteAfterInputCmd picoCommand = new RouteAfterInputCmd();
        int picoExit = new CommandLine(picoCommand).execute(args);
        assertEquals(42, picoExit, "picocli shared-semantics control");

        RouteAfterInputCmd command = new RouteAfterInputCmd();
        RunResult result = FemtoCli.runCaptured(command, args);
        assertEquals(42, result.exitCode(), result.err());
    }

    public static class CountingConverter implements TypeConverter<String>, CommandLine.ITypeConverter<String> {
        static int calls;

        @Override
        public String convert(String value) {
            return value + "@" + ++calls;
        }
    }

    @Command(name = "convert-once", subcommands = UnusedChild.class, mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "convert-once", subcommands = UnusedChild.class, mixinStandardHelpOptions = false)
    static class ConvertOnceCmd implements Runnable {
        @Option(names = "--value", converter = CountingConverter.class)
        @CommandLine.Option(names = "--value", converter = CountingConverter.class)
        String value;

        @Parameters(index = "0..*", arity = "0..*")
        @CommandLine.Parameters(index = "0..*", arity = "0..*")
        List<String> inputs;

        @Override public void run() {}
    }

    @Test
    void scalarOptionBeforeRootPositionalIsConvertedOnlyOnce() {
        String[] args = {"--value=x", "input.txt"};
        CountingConverter.calls = 0;
        ConvertOnceCmd picoCommand = new ConvertOnceCmd();
        int picoExit = new CommandLine(picoCommand).execute(args);
        assertEquals(0, picoExit, "picocli shared-semantics control");
        assertEquals(1, CountingConverter.calls);
        assertEquals("x@1", picoCommand.value);

        CountingConverter.calls = 0;
        ConvertOnceCmd command = new ConvertOnceCmd();
        RunResult result = FemtoCli.runCaptured(command, args);
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1, CountingConverter.calls);
        assertEquals("x@1", command.value);
    }
}

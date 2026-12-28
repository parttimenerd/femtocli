package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.util.List;
import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Deterministic probes derived from the cjfr and jstall command-line declaration shapes. */
class RealConsumerTest {

    @Command(name = "default-dash-root", subcommands = DashDefaultChild.class,
            defaultSubcommand = DashDefaultChild.class, mixinStandardHelpOptions = false)
    static class DefaultDashRoot implements Callable<Integer> {
        @Override
        public Integer call() {
            return 7;
        }
    }

    @Command(name = "status", mixinStandardHelpOptions = false)
    static class DashDefaultChild implements Callable<Integer> {
        @Parameters(index = "0..*")
        List<String> targets;

        @Override
        public Integer call() {
            return List.of("-draft recording.cjfr").equals(targets) ? 42 : 43;
        }
    }

    @Test
    void defaultSubcommandEndOfOptionsPreservesDashPrefixedPath() {
        RunResult result = FemtoCli.runCaptured(
                new DefaultDashRoot(), "--", "-draft recording.cjfr");

        assertEquals(42, result.exitCode(), result.err());
    }

    @Test
    void explicitSubcommandEndOfOptionsPreservesDashPrefixedPath() {
        RunResult result = FemtoCli.runCaptured(
                new DefaultDashRoot(), "status", "--", "-draft recording.cjfr");

        assertEquals(42, result.exitCode(), result.err());
    }

    @Command(name = "pid-root", subcommands = PidChild.class, mixinStandardHelpOptions = true)
    @CommandLine.Command(name = "pid-root", subcommands = PidChild.class, mixinStandardHelpOptions = true)
    static class PidRoot implements Runnable {
        @Parameters(index = "0")
        @CommandLine.Parameters(index = "0")
        int pid;

        @Override
        public void run() {
        }
    }

    @Command(name = "summary", mixinStandardHelpOptions = true)
    @CommandLine.Command(name = "summary", mixinStandardHelpOptions = true)
    static class PidChild implements Runnable {
        @Override
        public void run() {
        }
    }

    @Test
    void failedParentHelpDoesNotLeakNormalHelpToStdout() {
        StringWriter picoOut = new StringWriter();
        StringWriter picoErr = new StringWriter();
        CommandLine pico = new CommandLine(new PidRoot());
        pico.setOut(new PrintWriter(picoOut));
        pico.setErr(new PrintWriter(picoErr));
        int picoExit = pico.execute("not-a-pid", "--help");
        assertEquals(2, picoExit, "picocli shared-semantics control");
        assertEquals("", picoOut.toString(), "picocli sends the usage error and usage only to stderr");
        assertEquals(0, picoErr.toString().indexOf("Invalid value for positional parameter"));

        RunResult result = FemtoCli.runCaptured(new PidRoot(), "not-a-pid", "--help");

        assertEquals(2, result.exitCode());
        assertEquals("", result.out(), "failed invocation must not first emit normal help to stdout");
        assertEquals(0, result.err().indexOf("Error: Invalid value for <pid>:"), result.err());
    }

    @Command(name = "aliased-agent")
    static class SameSpellingAliasCmd implements Runnable {
        @Option(names = {"-v", "--v"})
        boolean verbose;

        @Override
        public void run() {
        }
    }

    @Test
    void bareAgentBooleanAliasesForOneFieldAreNotAmbiguous() {
        SameSpellingAliasCmd attachedControl = new SameSpellingAliasCmd();
        RunResult attached = FemtoCli.runAgentCaptured(attachedControl, "v=true");
        assertEquals(0, attached.exitCode(), attached.err());
        assertEquals(true, attachedControl.verbose);

        SameSpellingAliasCmd command = new SameSpellingAliasCmd();
        RunResult bare = FemtoCli.runAgentCaptured(command, "v");
        assertEquals(0, bare.exitCode(), bare.err());
        assertEquals(true, command.verbose);
    }

    @Command(name = "optional-parent", subcommands = OptionalParentChild.class)
    @CommandLine.Command(name = "optional-parent", subcommands = OptionalParentChild.class)
    static class OptionalParentParamRoot implements Runnable {
        @Parameters(index = "0", arity = "0..1", defaultValue = "fallback")
        @CommandLine.Parameters(index = "0", arity = "0..1", defaultValue = "fallback")
        String profile;

        @Override
        public void run() {
        }
    }

    @Command(name = "read")
    @CommandLine.Command(name = "read")
    static class OptionalParentChild implements Runnable {
        @Override
        public void run() {
        }
    }

    @Test
    void selectedChildDoesNotSkipOptionalParentPositionalDefault() {
        OptionalParentParamRoot picoCommand = new OptionalParentParamRoot();
        int picoExit = new CommandLine(picoCommand).execute("read");
        assertEquals(0, picoExit, "picocli shared-semantics control");
        assertEquals("fallback", picoCommand.profile, "picocli applies the omitted parent's default");

        OptionalParentParamRoot command = new OptionalParentParamRoot();
        RunResult result = FemtoCli.runCaptured(command, "read");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("fallback", command.profile);
    }
}

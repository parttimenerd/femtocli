package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Executable checks of instructions emitted by the shipped examples. */
class ExampleClaimsTest {

    @Command(name = "agent-cli", subcommands = AgentStop.class)
    static class AgentHintRoot implements Runnable {
        @Override public void run() {
            System.out.println("Try: start,interval=1ms or stop,output=file.jfr,verbose");
        }
    }

    @Command(name = "stop")
    static class AgentStop implements Callable<Integer> {
        @Parameters
        String mode;
        @Option(names = "--output", required = true)
        String output;
        @Option(names = {"-v", "--verbose"})
        boolean verbose;
        @Override public Integer call() {
            System.out.println("stop: mode=" + mode + ", output=" + output + ", verbose=" + verbose);
            return 0;
        }
    }


    @Command(name = "convert")
    static class ConvertedBooleanHelpCmd implements Runnable {
        @Option(names = "--turn", converterMethod = "parseOnOff")
        boolean turn;
        static boolean parseOnOff(String value) { return value.equalsIgnoreCase("on"); }
        @Override public void run() {}
    }

    @Test
    void converterMethodBooleanHelpShowsItsRequiredValue() {
        RunResult bare = FemtoCli.runCaptured(new ConvertedBooleanHelpCmd(), "--turn");
        assertEquals(2, bare.exitCode(), bare.out());
        RunResult help = FemtoCli.runCaptured(new ConvertedBooleanHelpCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("--turn=<turn>"), help.out());
    }

    @Command(name = "registered-boolean")
    static class RegisteredBooleanHelpCmd implements Runnable {
        @Option(names = "--active")
        Boolean active;
        @Override public void run() {}
    }

    @Test
    void registeredConverterBooleanHelpShowsItsRequiredValue() {
        RunResult help = FemtoCli.builder()
                .registerType(Boolean.class, value -> value.equalsIgnoreCase("on"))
                .runCaptured(new RegisteredBooleanHelpCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("--active=<active>"), help.out());
    }

    @Command(name = "mytool", customSynopsis = "mytool [OPTIONS] <file>")
    static class CustomSynopsisWithoutFileCmd implements Runnable {
        @Option(names = "--flag")
        boolean flag;
        @Override public void run() {}
    }

}

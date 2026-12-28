package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class BuiltInOptionNameClashTest {

    @Command(name = "clash")
    static class ShortHelpClash implements Runnable {
        @Option(names = {"-h", "--host"}) String host;
        @Override public void run() {}
    }

    @Command(name = "clash")
    static class LongVersionClash implements Runnable {
        @Option(names = "--version") String version;
        @Override public void run() {}
    }

    @Command(name = "clash")
    static class NoBuiltIns implements Runnable {
        @Option(names = {"-h", "--host"}) String host;
        @Override public void run() { System.out.println("host=" + host); }
    }

    @Command(name = "root", subcommands = ShortHelpClash.class)
    static class Parent implements Runnable {
        @Override public void run() {}
    }

    @Test
    void shortHelpNameIsRejectedWithAClearMessage() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new ShortHelpClash(), "-h", "x"));
        assertTrue(e.getMessage().contains("'-h'") && e.getMessage().contains("built-in help")
                && e.getMessage().contains("mixinStandardHelpOptions"), e.getMessage());
    }

    @Test
    void versionNameIsRejectedInSubcommands() {
        assertThrows(IllegalArgumentException.class, () -> FemtoCli.runCaptured(new LongVersionClash()));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class, () -> FemtoCli.runCaptured(new Parent()));
        assertTrue(e.getMessage().contains("'-h'") && e.getMessage().contains(ShortHelpClash.class.getName()), e.getMessage());
        // detected up front, also when the user only asks for the root's help or runs another path
        assertThrows(IllegalArgumentException.class, () -> FemtoCli.runCaptured(new Parent(), "--help"));
        assertThrows(IllegalArgumentException.class, () -> FemtoCli.builder().runCaptured(new Parent(), "clash", "x"));
    }

    @Test
    void clashInASubcommandIsAllowedWhenTheBuiltInsAreDisabledByConfiguration() {
        RunResult result = FemtoCli.builder().commandConfig(c -> c.mixinStandardHelpOptions = false)
                .runCaptured(new Parent(), "clash", "-h", "example.com");
        assertEquals(0, result.exitCode(), result.err());
    }

    @Test
    void removedSubcommandsAreNotChecked() {
        RunResult result = FemtoCli.builder().removeCommands(ShortHelpClash.class).runCaptured(new Parent());
        assertEquals(0, result.exitCode(), result.err());
    }

    @Test
    void clashIsAllowedWhenTheBuiltInsAreDisabled() {
        RunResult result = FemtoCli.builder().commandConfig(c -> c.mixinStandardHelpOptions = false)
                .runCaptured(new NoBuiltIns(), "-h", "example.com");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("host=example.com" + System.lineSeparator(), result.out());
    }

    @Test
    void clashIsAllowedWhenTheBuiltInsAreDisabledByConfiguration() {
        RunResult result = FemtoCli.builder().commandConfig(c -> c.mixinStandardHelpOptions = false)
                .runCaptured(new ShortHelpClash(), "-h", "example.com");
        assertEquals(0, result.exitCode(), result.err());
    }

    @Test
    void agentAliasesStillYieldToUserOptionsNamedHAndV() {
        // the bare agent aliases never shadow an application option (no declaration error either)
        RunResult result = FemtoCli.builder().commandConfig(c -> c.mixinStandardHelpOptions = false)
                .runAgentCaptured(new ShortHelpClash(), "h=example.com");
        assertEquals(0, result.exitCode(), result.err());
    }
}

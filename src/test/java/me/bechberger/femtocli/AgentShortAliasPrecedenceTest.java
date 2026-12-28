package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/** The agent aliases {@code h} and {@code V} must not shadow user-declared options of that name. */
class AgentShortAliasPrecedenceTest {
    @Command(name = "own")
    static class OwnShortNames implements Runnable {
        @Option(names = "--h") boolean host;
        @Option(names = "--V") boolean verbose;
        @Override public void run() {}
    }

    @Command(name = "plain")
    static class Plain implements Runnable {
        @Option(names = "--flag") boolean flag;
        @Override public void run() {}
    }

    @Test
    void userDeclaredShortOptionsWinOverBuiltInAliases() {
        OwnShortNames cmd = new OwnShortNames();
        RunResult result = FemtoCli.runAgentCaptured(cmd, "h,V");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(cmd.host, "out=" + result.out() + " err=" + result.err());
        assertTrue(cmd.verbose);
        assertEquals("", result.out());
    }

    @Test
    void builtInAliasesStillWorkWithoutUserOption() {
        RunResult help = FemtoCli.runAgentCaptured(new Plain(), "h");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("Usage:"), help.out());
    }
}

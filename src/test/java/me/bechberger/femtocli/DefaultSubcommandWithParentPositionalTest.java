package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;

import java.util.concurrent.Callable;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Pins the routing rule: a parent that declares both its own positional and a default subcommand hands
 * the positionals it consumed to the default child ({@code payload} behaves like {@code status payload}).
 */
class DefaultSubcommandWithParentPositionalTest {
    @Command(name = "status", mixinStandardHelpOptions = false)
    static class Status implements Callable<Integer> {
        static Status latest;
        @Parameters(index = "0") String target;
        @Override public Integer call() { latest = this; return 42; }
    }

    @Command(name = "root", subcommands = Status.class, defaultSubcommand = Status.class, mixinStandardHelpOptions = false)
    static class Root implements Callable<Integer> {
        @Parameters(index = "0", arity = "0..1") String rootArg;
        @Override public Integer call() { return 11; }
    }

    @Test
    void implicitPositionalRoutesToDefaultChildLikeExplicitName() {
        Status.latest = null;
        Root root = new Root();
        RunResult result = FemtoCli.runCaptured(root, "payload");
        assertEquals(42, result.exitCode(), result.err());
        assertEquals("payload", Status.latest.target);
        assertNull(root.rootArg, "the parent positional must not capture the value");
    }

    @Test
    void explicitNameStillRoutesTheSame() {
        Status.latest = null;
        RunResult result = FemtoCli.runCaptured(new Root(), "status", "payload");
        assertEquals(42, result.exitCode(), result.err());
        assertEquals("payload", Status.latest.target);
    }

    @Test
    void noArgumentsStillRunTheParent() {
        assertEquals(11, FemtoCli.runCaptured(new Root()).exitCode());
    }
}

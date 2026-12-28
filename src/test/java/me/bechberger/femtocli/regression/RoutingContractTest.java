package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Explicit positional ranges and inherited method-command discovery. */
class RoutingContractTest {
    @Command(name = "collapsed-list")
    static class CollapsedListCmd implements Runnable {
        @Parameters(index = "0..0") List<String> values;
        @Override public void run() {}
    }

    @Test
    void explicitCollapsedListRangeAcceptsOnlyItsDeclaredSlot() {
        CollapsedListCmd valid = new CollapsedListCmd();
        assertEquals(0, FemtoCli.runCaptured(valid, "a").exitCode());
        assertEquals(List.of("a"), valid.values);

        CollapsedListCmd invalid = new CollapsedListCmd();
        RunResult result = FemtoCli.runCaptured(invalid, "a", "b");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("Too many parameters"), result.err());
    }

    @Command(name = "collapsed-array")
    static class CollapsedArrayCmd implements Runnable {
        @Parameters(index = "0..0") String[] values;
        @Override public void run() {}
    }

    @Test
    void explicitCollapsedArrayRangeAcceptsOnlyItsDeclaredSlot() {
        CollapsedArrayCmd valid = new CollapsedArrayCmd();
        assertEquals(0, FemtoCli.runCaptured(valid, "a").exitCode());
        assertArrayEquals(new String[]{"a"}, valid.values);

        CollapsedArrayCmd invalid = new CollapsedArrayCmd();
        RunResult result = FemtoCli.runCaptured(invalid, "a", "b");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("Too many parameters"), result.err());
    }

    interface StatusOperations {
        @Command(name = "status", description = "Status operation")
        default int status() { return 23; }
    }

    @Command(name = "interface-root")
    static class InterfaceRoot implements StatusOperations, Runnable {
        @Override public void run() {}
    }

    @Test
    void inheritedInterfaceDefaultCommandMethodIsRoutable() {
        RunResult result = FemtoCli.runCaptured(new InterfaceRoot(), "status");
        assertEquals(23, result.exitCode(), result.out() + result.err());
    }

    @Test
    void inheritedInterfaceDefaultCommandMethodAppearsInHelp() {
        RunResult result = FemtoCli.runCaptured(new InterfaceRoot(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Commands:"), result.out());
        assertTrue(result.out().contains("status"), result.out());
        assertTrue(result.out().contains("Status operation"), result.out());
    }
}

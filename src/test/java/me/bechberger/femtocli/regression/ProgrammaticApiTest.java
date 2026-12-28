package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Programmatic rendering and execution-context API contracts. */
class ProgrammaticApiTest {
    @Command(name = "versioned", version = "3.2.1")
    static class VersionedClassRoot implements Runnable {
        @Override public void run() {}
    }

    @Test
    void directVersionSupportsTheSameClassRootAsExecution() {
        RunResult executed = FemtoCli.runCaptured(VersionedClassRoot.class, "--version");
        assertEquals("3.2.1" + System.lineSeparator(), executed.out(), executed.err());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        FemtoCli.version(VersionedClassRoot.class, new PrintStream(bytes));
        assertEquals(executed.out(), bytes.toString());
    }

    @Test
    void directUsageSupportsTheSameClassRootAsExecution() {
        RunResult executed = FemtoCli.runCaptured(VersionedClassRoot.class, "--help");
        assertEquals(0, executed.exitCode(), executed.err());

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        FemtoCli.usage(VersionedClassRoot.class, new PrintStream(bytes));
        assertTrue(bytes.toString().startsWith("Usage: versioned "), bytes.toString());
    }

    @Command(name = "root", subcommands = ContextChild.class)
    static class ContextRoot implements Runnable {
        @Option(names = "--root-only") String rootOnly;
        @Override public void run() {}
    }

    @Command(name = "child")
    static class ContextChild implements Runnable {
        Spec spec;
        @Override public void run() {
            FemtoCli.usage(spec.getParent(), spec.out());
        }
    }

    @Test
    void explicitUsageTargetDoesNotInheritAnUnrelatedActiveCommandPath() {
        RunResult result = FemtoCli.runCaptured(new ContextRoot(), "child");
        assertEquals(0, result.exitCode(), result.err());
        assertFalse(result.out().startsWith("Usage: root child"), result.out());
        assertTrue(result.out().startsWith("Usage: root [-hV] [--root-only=<rootOnly>] [COMMAND]"), result.out());
        assertTrue(result.out().contains("--root-only"), result.out());
    }
}

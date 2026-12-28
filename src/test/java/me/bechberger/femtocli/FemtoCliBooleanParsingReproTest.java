package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Minimal reproduction for FemtoCli boolean option parsing.
 *
 * <p>This is designed to be copy/pasted into the FemtoCli project as a regression test.
 */
class FemtoCliBooleanParsingReproTest {

    @Command(name = "repro", description = "repro")
    static class Cmd implements Runnable {

        @Option(names = "--boxed")
        Boolean boxed;

        @Option(names = "--prim")
        boolean prim;

        @Override
        public void run() {
            // no-op
        }
    }

    @Test
    void parsesBoxedBooleanWithExplicitValue() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();

        var cmd = new Cmd();
        int exit = FemtoCli.run(cmd, new PrintStream(out), new PrintStream(err),
                "--boxed=false");

        assertEquals(0, exit, "FemtoCli should accept an explicit boolean value for boxed Boolean");
        assertEquals(Boolean.FALSE, cmd.boxed);
        assertEquals("", err.toString());
    }

    @Test
    void parsesPrimitiveBooleanAsFlag() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();

        var cmd = new Cmd();
        int exit = FemtoCli.run(cmd, new PrintStream(out), new PrintStream(err),
                "--prim");

        assertEquals(0, exit, "FemtoCli should accept primitive boolean flags without a value");
        assertTrue(cmd.prim);
        assertEquals("", err.toString());
    }

    @Test
    void parsesPrimitiveBooleanWithExplicitValue() {
        var out = new ByteArrayOutputStream();
        var err = new ByteArrayOutputStream();

        var cmd = new Cmd();
        int exit = FemtoCli.run(cmd, new PrintStream(out), new PrintStream(err),
                "--prim=false");

        assertEquals(0, exit, "FemtoCli should accept an explicit boolean value for primitive boolean too");
        assertFalse(cmd.prim);
        assertEquals("", err.toString());
    }
}
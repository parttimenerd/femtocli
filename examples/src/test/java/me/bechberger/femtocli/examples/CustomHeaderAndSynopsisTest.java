package me.bechberger.femtocli.examples;

import me.bechberger.femtocli.FemtoCli;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

public class CustomHeaderAndSynopsisTest {

    @Test
    public void testHelp() {
        var res = FemtoCli.runCaptured(new CustomHeaderAndSynopsis(), "--help");
        assertEquals(0, res.exitCode());
        assertEquals("""
                My Tool
                Copyright 2026
                Usage: mytool [OPTIONS] <file>
                Process files
                      <file>       File to process
                      --flag
                  -h, --help       Show this help message and exit.
                  -V, --version    Print version information and exit.
                
                Examples:
                  mytool --flag input.txt
                """, res.out());
    }
}
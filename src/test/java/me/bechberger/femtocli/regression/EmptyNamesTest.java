package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class EmptyNamesTest {
    @Command(name = "empty-names")
    static class EmptyNamesCmd implements Runnable {
        @Option(names = {})
        String value;
        @Override public void run() {}
    }

    @Test
    void emptyOptionNamesProduceControlledConfigurationError() {
        RunResult result = FemtoCli.runCaptured(new EmptyNamesCmd(), "--help");
        assertTrue(result.err().contains("@Option") && result.err().contains("names"),
                () -> "expected an actionable @Option(names={}) diagnostic, exit=" + result.exitCode()
                        + " stdout=" + result.out() + " stderr=" + result.err());
    }
}

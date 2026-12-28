package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.*;

class SpecInjectionTest {

    @Command(name = "spec-test", mixinStandardHelpOptions = true)
    static class SpecCmd implements Runnable {
        Spec spec;

        @Option(names = "--x")
        int x;

        @Override
        public void run() {
            assertNotNull(spec);
            assertSame(this, spec.command());
            assertNotNull(spec.out());
            assertNotNull(spec.err());

            // exercise usage helpers
            spec.usage();
            spec.usage(new PrintStream(System.out));

            System.out.println("x=" + x);
        }
    }

    @Test
    void specIsInjectedAndUsable() {
        var cmd = new SpecCmd();
        RunResult res = FemtoCli.builder().runCaptured(cmd, "--x", "5");
        assertEquals(0, res.exitCode(), res.err());

        // Usage printed + command output
        assertTrue(res.out().contains("Usage: spec-test"), res.out());
        assertTrue(res.out().contains("x=5"), res.out());
    }

    @Command(name = "spec-bad", mixinStandardHelpOptions = true)
    static class BadSpecCmd implements Runnable {
        // Not a Spec type -> should not be injected and should not cause an error.
        String notASpec;

        @Override
        public void run() {
        }
    }

    @Test
    void nonSpecFieldDoesNotCauseUsageError() {
        var cmd = new BadSpecCmd();
        RunResult res = FemtoCli.builder().runCaptured(cmd);
        assertEquals(0, res.exitCode(), res.err());
    }

    @Test
    void specUsageRespectsBuilderCommandConfig() {
        @Command(name = "spec-config", description = "Spec config", mixinStandardHelpOptions = true)
        class SpecConfigCmd implements Runnable {
            Spec spec;

            @Override
            public void run() {
                // Print usage to the configured output so we can assert formatting.
                spec.usage();
            }
        }

        var cmd = new SpecConfigCmd();

        var cfg = new CommandConfig();
        cfg.emptyLineAfterUsage = true;

        RunResult res = FemtoCli.builder()
                .commandConfig(cfg)
                .runCaptured(cmd);

        assertEquals(0, res.exitCode(), res.err());

        // When emptyLineAfterUsage=true, HelpRenderer prints a blank line after the synopsis.
        // The synopsis line includes option placeholders (currently "[-hV]" for standard help options).
        assertTrue(res.out().contains("Usage: spec-config"), res.out());
        assertTrue(res.out().contains("Usage: spec-config [-hV]\n\n"), res.out());
    }

    @Test
    void specInjectionIsSafeUnderSynchronizedConcurrentRuns() {
        @Command(name = "spec-sync", description = "Spec sync", mixinStandardHelpOptions = true)
        class SpecSyncCmd implements Runnable {
            Spec spec;

            @Override
            public void run() {
                synchronized (SpecInjectionTest.class) {
                    assertNotNull(spec);
                    spec.usage();
                }
            }
        }

        // Overlapping runs from several threads must each get their own Spec and their own captured streams.
        int runs = 8;
        java.util.concurrent.ExecutorService executor = java.util.concurrent.Executors.newFixedThreadPool(runs);
        try {
            java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
            java.util.List<java.util.concurrent.Future<RunResult>> futures = new java.util.ArrayList<>();
            for (int i = 0; i < runs; i++) {
                futures.add(executor.submit(() -> {
                    assertTrue(start.await(10, java.util.concurrent.TimeUnit.SECONDS));
                    return FemtoCli.builder().runCaptured(new SpecSyncCmd());
                }));
            }
            start.countDown();
            for (var future : futures) {
                RunResult r = future.get(30, java.util.concurrent.TimeUnit.SECONDS);
                assertEquals(0, r.exitCode(), r.err());
                assertTrue(r.out().contains("Usage: spec-sync"), r.out());
                assertEquals(1, r.out().split("Usage: spec-sync", -1).length - 1, "no output of another run: " + r.out());
            }
        } catch (Exception e) {
            throw new AssertionError(e);
        } finally {
            executor.shutdownNow();
        }
    }
}
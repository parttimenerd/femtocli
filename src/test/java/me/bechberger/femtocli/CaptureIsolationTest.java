package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Output capture is per run and thread-confined; no global lock is held while a command runs. */
class CaptureIsolationTest {
    @Command(name = "echo", mixinStandardHelpOptions = false)
    static class EchoCmd implements Runnable {
        @Option(names = "--id") String id;
        @Override public void run() {
            for (int i = 0; i < 20; i++) {
                System.out.println("OUT-" + id);
                System.err.println("ERR-" + id);
                Thread.yield();
            }
        }
    }

    @Command(name = "boom", mixinStandardHelpOptions = false)
    static class BoomCmd implements Runnable {
        @Override public void run() {
            System.out.println("before boom");
            throw new AssertionError("boom");
        }
    }

    @Command(name = "nested", mixinStandardHelpOptions = false)
    static class NestedCmd implements Runnable {
        RunResult inner;
        @Override public void run() {
            System.out.println("outer-1");
            inner = FemtoCli.runCaptured(new EchoCmd(), "--id=inner");
            System.out.println("outer-2");
        }
    }

    @Test
    void eightConcurrentCapturedRunsDoNotMixOutput() throws Exception {
        ExecutorService executor = Executors.newFixedThreadPool(8);
        try {
            CountDownLatch start = new CountDownLatch(1);
            List<Future<RunResult>> futures = new ArrayList<>();
            for (int i = 0; i < 8; i++) {
                String id = "T" + i;
                futures.add(executor.submit(() -> {
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    return FemtoCli.runCaptured(new EchoCmd(), "--id=" + id);
                }));
            }
            start.countDown();
            for (int i = 0; i < 8; i++) {
                RunResult r = futures.get(i).get(30, TimeUnit.SECONDS);
                assertEquals(0, r.exitCode(), r.err());
                assertEquals("OUT-T" + i + System.lineSeparator(), r.out().substring(0, r.out().indexOf(System.lineSeparator()) + System.lineSeparator().length()));
                assertEquals(20, r.out().split("OUT-T" + i, -1).length - 1, r.out());
                assertFalse(r.out().contains("ERR-"), r.out());
                assertEquals(20, r.err().split("ERR-T" + i, -1).length - 1, r.err());
                for (int other = 0; other < 8; other++) {
                    if (other != i) {
                        assertFalse(r.out().contains("T" + other) || r.err().contains("T" + other), "mixed output: " + r.out());
                    }
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void nestedCapturedRunsKeepTheirOwnOutput() {
        NestedCmd cmd = new NestedCmd();
        RunResult outer = FemtoCli.runCaptured(cmd);
        assertEquals(0, outer.exitCode(), outer.err());
        String nl = System.lineSeparator();
        assertEquals("outer-1" + nl + "outer-2" + nl, outer.out());
        assertTrue(cmd.inner.out().contains("OUT-inner"));
        assertFalse(cmd.inner.out().contains("outer"));
    }

    @Test
    void exceptionInsideCapturedRunRestoresStreamsAndLeaksNothing() {
        PrintStream out = System.out;
        PrintStream err = System.err;
        assertThrows(AssertionError.class, () -> FemtoCli.runCaptured(new BoomCmd()));
        assertSame(out, System.out);
        assertSame(err, System.err);
        // the thread is no longer capturing: a following run starts from a clean slate
        RunResult next = FemtoCli.runCaptured(new EchoCmd(), "--id=after");
        assertFalse(next.out().contains("boom"));
        assertSame(out, System.out);
        assertSame(err, System.err);
    }

    @Test
    void systemStreamsAreRestoredAfterConcurrentRuns() throws Exception {
        PrintStream out = System.out;
        PrintStream err = System.err;
        Thread[] threads = new Thread[4];
        for (int i = 0; i < threads.length; i++) {
            String id = "R" + i;
            threads[i] = new Thread(() -> FemtoCli.runCaptured(new EchoCmd(), "--id=" + id));
            threads[i].start();
        }
        for (Thread t : threads) t.join(30_000);
        assertSame(out, System.out);
        assertSame(err, System.err);
    }
}

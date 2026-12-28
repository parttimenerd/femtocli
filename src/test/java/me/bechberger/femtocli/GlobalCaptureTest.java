package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/** Opt-in {@link CaptureMode#GLOBAL} next to the default thread-confined capture. */
class GlobalCaptureTest {
    private static final String NL = System.lineSeparator();

    @Command(name = "spawn", mixinStandardHelpOptions = false)
    static class SpawningCmd implements Runnable {
        @Override public void run() {
            System.out.println("main-thread");
            Thread t = new Thread(() -> System.out.println("child-thread"));
            t.start();
            try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
        }
    }

    @Command(name = "echo", mixinStandardHelpOptions = false)
    static class EchoCmd implements Runnable {
        @Option(names = "--id") String id;
        @Override public void run() {
            for (int i = 0; i < 10; i++) { System.out.println("OUT-" + id); Thread.yield(); }
        }
    }

    @Command(name = "boom", mixinStandardHelpOptions = false)
    static class BoomCmd implements Runnable {
        @Override public void run() { System.out.println("x"); throw new AssertionError("boom"); }
    }

    static FemtoCli.Builder global() { return FemtoCli.builder().captureMode(CaptureMode.GLOBAL); }

    @Test
    void globalCapturesThreadsStartedByTheCommandButThreadModeDoesNot() {
        PrintStream realOut = System.out;
        java.io.ByteArrayOutputStream leaked = new java.io.ByteArrayOutputStream();
        // THREAD: the child's write goes to the original stream, not into the result
        System.setOut(new PrintStream(leaked, true));
        try {
            RunResult thread = FemtoCli.builder().runCaptured(new SpawningCmd());
            assertEquals("main-thread" + NL, thread.out());
            assertEquals("child-thread" + NL, leaked.toString());
        } finally {
            System.setOut(realOut);
        }
        RunResult all = global().runCaptured(new SpawningCmd());
        assertTrue(all.out().contains("main-thread") && all.out().contains("child-thread"), all.out());
    }

    @Test
    void eightConcurrentThreadCapturesStillDoNotMix() throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(8);
        try {
            List<Future<RunResult>> fs = new ArrayList<>();
            CountDownLatch go = new CountDownLatch(1);
            for (int i = 0; i < 8; i++) {
                String id = "T" + i;
                fs.add(ex.submit(() -> { go.await(); return FemtoCli.runCaptured(new EchoCmd(), "--id=" + id); }));
            }
            go.countDown();
            for (int i = 0; i < 8; i++) {
                String out = fs.get(i).get(30, TimeUnit.SECONDS).out();
                assertEquals(10, out.split("OUT-T" + i, -1).length - 1, out);
                assertEquals(10, out.split("OUT-", -1).length - 1, out);
            }
        } finally { ex.shutdownNow(); }
    }

    @Test
    void overlappingGlobalCapturesAreSerialized() throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(4);
        try {
            List<Future<RunResult>> fs = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                String id = "G" + i;
                fs.add(ex.submit(() -> global().runCaptured(new EchoCmd(), "--id=" + id)));
            }
            for (int i = 0; i < 4; i++) {
                String out = fs.get(i).get(30, TimeUnit.SECONDS).out();
                assertEquals(10, out.split("OUT-G" + i, -1).length - 1, out);
                assertEquals(10, out.split("OUT-", -1).length - 1, "serialized, no mixing: " + out);
            }
        } finally { ex.shutdownNow(); }
    }

    @Command(name = "global-outer", mixinStandardHelpOptions = false)
    static class GlobalWithThreadInside implements Runnable {
        RunResult inner;
        @Override public void run() {
            System.out.println("outer-before");
            Thread t = new Thread(() -> inner = FemtoCli.runCaptured(new EchoCmd(), "--id=in"));
            t.start();
            try { t.join(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            System.out.println("outer-after");
        }
    }

    @Test
    void threadCaptureInsideGlobalWinsForItsOwnThread() {
        GlobalWithThreadInside cmd = new GlobalWithThreadInside();
        RunResult outer = global().runCaptured(cmd);
        assertEquals("outer-before" + NL + "outer-after" + NL, outer.out());
        assertEquals(10, cmd.inner.out().split("OUT-in", -1).length - 1);
    }

    @Test
    void nestedGlobalOnTheSameThreadRestoresTheOuterCapture() {
        @Command(name = "n", mixinStandardHelpOptions = false)
        class Nested implements Runnable {
            RunResult inner;
            @Override public void run() {
                System.out.println("o1");
                inner = global().runCaptured(new EchoCmd(), "--id=i");
                System.out.println("o2");
            }
        }
        Nested n = new Nested();
        RunResult outer = global().runCaptured(n);
        assertEquals("o1" + NL + "o2" + NL, outer.out());
        assertTrue(n.inner.out().contains("OUT-i"));
    }

    @Test
    void streamsAreRestoredAfterExceptionAndAfterTheLastRun() {
        PrintStream out = System.out, err = System.err;
        assertThrows(AssertionError.class, () -> global().runCaptured(new BoomCmd()));
        assertSame(out, System.out);
        assertSame(err, System.err);
        // lock released: a following GLOBAL run works immediately
        assertTrue(global().runCaptured(new EchoCmd(), "--id=a").out().startsWith("OUT-a" + NL));
        assertSame(out, System.out);
        assertSame(err, System.err);
    }

    @Command(name = "delegating", mixinStandardHelpOptions = false)
    static class Delegating implements Runnable {
        final CaptureMode inner;
        volatile Throwable failure;
        volatile RunResult innerResult;
        Delegating(CaptureMode inner) { this.inner = inner; }
        @Override public void run() {
            ExecutorService ex = Executors.newSingleThreadExecutor();
            try {
                innerResult = ex.submit(() -> FemtoCli.builder().captureMode(inner)
                        .runCaptured(new EchoCmd(), "--id=d")).get(30, TimeUnit.SECONDS);
            } catch (Exception e) {
                failure = e.getCause() != null ? e.getCause() : e;
            } finally { ex.shutdownNow(); }
        }
    }

    @Test
    void delegatedExecutionDoesNotHangInThreadMode() {
        Delegating cmd = new Delegating(CaptureMode.THREAD);
        RunResult r = FemtoCli.runCaptured(cmd);
        assertEquals(0, r.exitCode(), r.err());
        assertNull(cmd.failure);
        assertTrue(cmd.innerResult.out().contains("OUT-d"));
    }

    @Test
    void delegatedGlobalExecutionFailsFastInsteadOfDeadlocking() {
        String previous = System.getProperty("femtocli.globalCaptureTimeoutMillis");
        System.setProperty("femtocli.globalCaptureTimeoutMillis", "300");
        try {
            Delegating cmd = new Delegating(CaptureMode.GLOBAL);
            RunResult r = global().runCaptured(cmd);
            assertEquals(0, r.exitCode(), r.err());
            assertInstanceOf(IllegalStateException.class, cmd.failure);
            assertTrue(cmd.failure.getMessage().contains("GLOBAL output capture held by thread"), cmd.failure.getMessage());
        } finally {
            if (previous == null) System.clearProperty("femtocli.globalCaptureTimeoutMillis");
            else System.setProperty("femtocli.globalCaptureTimeoutMillis", previous);
        }
    }
}

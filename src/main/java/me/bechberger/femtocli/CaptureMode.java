package me.bechberger.femtocli;

/**
 * How {@code runCaptured} captures text written to {@link System#out} / {@link System#err}
 * (see {@link FemtoCli.Builder#captureMode(CaptureMode)}).
 *
 * <p>Output written through the streams of the command's {@code Spec} is always part of the result;
 * the mode only decides which writes to the JVM-wide {@code System} streams are captured.
 */
public enum CaptureMode {
    /**
     * Default. Per run and confined to the calling thread: only {@code System.out}/{@code System.err} writes made
     * by the thread that called {@code runCaptured} are captured. Lock-free, so concurrent captured runs on
     * different threads never mix output and a captured command may wait for another thread's captured run.
     * Writes from threads the command starts itself go to the original streams.
     */
    THREAD,
    /**
     * Opt-in. Captures everything any thread writes to {@code System.out}/{@code System.err} while the run is
     * active, including threads the command starts. Overlapping GLOBAL runs from different threads are serialized
     * by a fair lock held while the command runs; a run that cannot get the lock within
     * 10000 ms (system property
     * {@code femtocli.globalCaptureTimeoutMillis}) fails with an {@link IllegalStateException} naming the holder,
     * so a command that waits for another thread's GLOBAL run cannot deadlock. A THREAD capture running while a
     * GLOBAL capture is active wins for its own thread; the GLOBAL capture gets all other writes.
     */
    GLOBAL
}

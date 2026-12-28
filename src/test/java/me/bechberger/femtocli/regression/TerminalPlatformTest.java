package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.Callable;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TerminalPlatformTest {

    private static final String UNICODE = "中文 مرحبا 😀";

    @Command(name = "unicode", description = "Description: 中文 مرحبا 😀")
    static class UnicodeCmd implements Runnable {
        @Option(names = "--count", description = "Value: 中文 مرحبا 😀")
        int count;

        @Override public void run() {}
    }

    @Command(name = "crlf-description")
    static class CrLfDescriptionCmd implements Runnable {
        @Option(names = "--output", defaultValue = "C:\\first\r\nsecond",
                description = "First line\r\nSecond line; default: ${DEFAULT-VALUE}")
        String output;
        @Override public void run() {}
    }

    @Command(name = "wrap-command")
    static class WrappedSynopsisCmd implements Runnable {
        @Option(names = "--first-long-option") String first;
        @Option(names = "--second-long-option") String second;
        @Option(names = "--third-long-option") String third;
        @Option(names = "--fourth-long-option") String fourth;
        @Override public void run() {}
    }

    static class WriterCmd implements Runnable {
        Spec spec;

        @Override public void run() {
            spec.out().println("print=" + UNICODE);
            spec.outWriter().println("writer=" + UNICODE);
            spec.errWriter().println("error=" + UNICODE);
        }
    }

    /** Process fixture for JVM startup properties that cannot be changed reliably in-process. */
    public static void main(String[] args) throws Exception {
        if (args[0].equals("writer-output")) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int exit = FemtoCli.run(new WriterCmd(),
                    new PrintStream(out, true, StandardCharsets.UTF_8),
                    new PrintStream(err, true, StandardCharsets.UTF_8));
            emitFixtureResult(exit, out.toByteArray(), err.toByteArray());
            return;
        }
        RunResult result = switch (args[0]) {
            case "unicode-help" -> FemtoCli.runCaptured(new UnicodeCmd(), "--help");
            case "crlf-description-help" -> FemtoCli.runCaptured(new CrLfDescriptionCmd(), "--help");
            case "unicode-error" -> FemtoCli.runCaptured(new UnicodeCmd(), "--count=雪");
            case "wrapped-help" -> FemtoCli.runCaptured(new WrappedSynopsisCmd(), "--help");
            default -> throw new IllegalArgumentException("Unknown fixture mode: " + args[0]);
        };
        emitFixtureResult(result.exitCode(), result.out().getBytes(StandardCharsets.UTF_8),
                result.err().getBytes(StandardCharsets.UTF_8));
    }

    private static void emitFixtureResult(int exit, byte[] out, byte[] err) {
        System.out.println(Base64.getEncoder().encodeToString(out));
        System.out.println(Base64.getEncoder().encodeToString(err));
        System.out.println(exit);
    }

    private record FixtureResult(int exitCode, String out, String err) {}

    private static FixtureResult runFixture(String mode, String... jvmProperties) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = locationOf(FemtoCli.class) + File.pathSeparator
                + locationOf(TerminalPlatformTest.class);
        List<String> command = new ArrayList<>();
        command.add(java);
        command.addAll(List.of(jvmProperties));
        command.add("-cp");
        command.add(classPath);
        command.add(TerminalPlatformTest.class.getName());
        command.add(mode);
        Process process = new ProcessBuilder(command).start();
        byte[] stdout;
        byte[] stderr;
        try {
            stdout = process.getInputStream().readAllBytes();
            stderr = process.getErrorStream().readAllBytes();
            assertTrue(process.waitFor(15, TimeUnit.SECONDS), "fixture process did not finish");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        String processErr = new String(stderr, StandardCharsets.UTF_8);
        assertEquals(0, process.exitValue(), processErr);
        String[] lines = new String(stdout, StandardCharsets.UTF_8).split("\\R");
        assertEquals(3, lines.length, () -> "unexpected fixture output: " + new String(stdout, StandardCharsets.UTF_8));
        return new FixtureResult(Integer.parseInt(lines[2]),
                new String(Base64.getDecoder().decode(lines[0]), StandardCharsets.UTF_8),
                new String(Base64.getDecoder().decode(lines[1]), StandardCharsets.UTF_8));
    }

    private static Path locationOf(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    @Test
    void capturedUnicodeHelpDoesNotDependOnDefaultCharset() throws Exception {
        FixtureResult result = runFixture("unicode-help",
                "-Dfile.encoding=ISO-8859-1", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Description: " + UNICODE), result.out());
        assertTrue(result.out().contains("Value: " + UNICODE), result.out());
    }

    @Test
    void capturedUnicodeErrorDoesNotDependOnDefaultCharset() throws Exception {
        FixtureResult result = runFixture("unicode-error",
                "-Dfile.encoding=ISO-8859-1", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");

        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("雪"), result.err());
        assertTrue(result.err().contains("Value: " + UNICODE), result.err());
    }

    @Test
    void specWritersUseTheConfiguredPrintStreamEncoding() throws Exception {
        FixtureResult result = runFixture("writer-output",
                "-Dfile.encoding=ISO-8859-1", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("print=" + UNICODE), result.out());
        assertTrue(result.out().contains("writer=" + UNICODE), result.out());
        assertEquals("error=" + UNICODE + System.lineSeparator(), result.err());
    }

    @Test
    void wrappedHelpUsesThePlatformLineSeparatorEverywhere() throws Exception {
        FixtureResult result = runFixture("wrapped-help", "-Dline.separator=\r\n",
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");

        assertEquals(0, result.exitCode(), result.err());
        String withoutCrLf = result.out().replace("\r\n", "");
        assertFalse(withoutCrLf.contains("\n"), () -> "bare LF in CRLF help: " + printable(result.out()));
        assertFalse(withoutCrLf.contains("\r"), () -> "bare CR in CRLF help: " + printable(result.out()));
    }

    @Test
    void crLfDescriptionsAndDefaultsDoNotProduceDoubleCarriageReturns() throws Exception {
        FixtureResult result = runFixture("crlf-description-help", "-Dline.separator=\r\n",
                "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");

        assertEquals(0, result.exitCode(), result.err());
        String withoutCrLf = result.out().replace("\r\n", "");
        assertFalse(withoutCrLf.contains("\r"), () -> "doubled/bare CR in CRLF help: " + printable(result.out()));
        assertFalse(withoutCrLf.contains("\n"), () -> "bare LF in CRLF help: " + printable(result.out()));
    }

    private static String printable(String value) {
        return value.replace("\r", "\\r").replace("\n", "\\n\n");
    }

    @Command(name = "locale-help")
    static class LocaleHelpCmd implements Runnable {
        @Option(names = "--INDEX", description = "uppercase I") String upper;
        @Option(names = "--input", description = "lowercase i") String input;
        @Option(names = "--other", description = "other") String other;
        @Override public void run() {}
    }


    static class InterruptedCmd implements Callable<Integer> {
        @Override public Integer call() throws Exception {
            Thread.currentThread().interrupt();
            Thread.sleep(60_000);
            return 0;
        }
    }

    @Test
    void interruptedCommandLeavesTheCallingThreadInterrupted() {
        try {
            RunResult result = FemtoCli.runCaptured(new InterruptedCmd());

            assertEquals(1, result.exitCode(), result.out());
            assertTrue(result.err().contains("sleep interrupted"), result.err());
            assertTrue(Thread.currentThread().isInterrupted(),
                    "the framework must not swallow the caller's interrupt status");
        } finally {
            Thread.interrupted();
        }
    }

    @Command(name = "windows-paths")
    static class WindowsPathsCmd implements Runnable {
        @Option(names = "--input") String input;
        @Option(names = "--output") String output;
        @Override public void run() {}
    }

    @Test
    void directArgvPreservesWindowsDrivePathsAndBackslashes() {
        WindowsPathsCmd command = new WindowsPathsCmd();
        RunResult result = FemtoCli.runCaptured(command,
                "--input", "C:\\work\\input.jfr", "--output=D:\\results\\out file.jfr");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("C:\\work\\input.jfr", command.input);
        assertEquals("D:\\results\\out file.jfr", command.output);
    }

    @Command(name = "multiline-default")
    static class MultilineDefaultCmd implements Runnable {
        @Option(names = "--output", defaultValue = "C:\\tmp\nsecond\tcolumn",
                description = "Line one\nLine two\t${DEFAULT-VALUE}")
        String output;
        @Override public void run() {}
    }

    @Test
    void multilineDescriptionsDefaultsAndTabsRemainIntact() {
        RunResult result = FemtoCli.runCaptured(new MultilineDefaultCmd(), "--help");

        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Line one"), result.out());
        assertTrue(result.out().contains("Line two\tC:\\tmp"), result.out());
        assertTrue(result.out().contains("second\tcolumn"), result.out());
    }

    static class NestedCaptureCmd implements Runnable {
        private RunResult nested;

        @Override public void run() {
            System.out.println("outer-before");
            nested = FemtoCli.runCaptured(new PlainHelpCmd(), "--help");
            System.out.println("outer-after");
        }
    }

    @Test
    void nestedCapturedRunsRestoreTheOuterCapturedStreams() {
        PrintStream originalOut = System.out;
        PrintStream originalErr = System.err;
        NestedCaptureCmd outer = new NestedCaptureCmd();
        try {
            RunResult result = FemtoCli.runCaptured(outer);

            assertEquals(0, result.exitCode(), result.err());
            assertEquals("outer-before" + System.lineSeparator() + "outer-after" + System.lineSeparator(),
                    result.out());
            assertEquals(0, outer.nested.exitCode(), outer.nested.err());
            assertTrue(outer.nested.out().contains("Usage: plain-help"), outer.nested.out());
            assertTrue(System.out == originalOut && System.err == originalErr,
                    "global streams must be restored after nested capture");
        } finally {
            System.setOut(originalOut);
            System.setErr(originalErr);
        }
    }

    @Command(name = "plain-help")
    static class PlainHelpCmd implements Runnable {
        @Option(names = "--message", description = "plain text") String message;
        @Override public void run() {}
    }

    @Test
    void generatedHelpContainsNoAnsiOrTerminalDetectionArtifacts() throws Exception {
        FixtureResult result = runFixture("wrapped-help", "-Dstdout.encoding=UTF-8", "-Dstderr.encoding=UTF-8");
        assertEquals(0, result.exitCode(), result.err());
        assertFalse(result.out().contains("\u001B"), result.out());

        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.run(new PlainHelpCmd(), new PrintStream(out), new PrintStream(err), "--help");
        assertEquals(0, exit);
        assertTrue(out.toString(StandardCharsets.UTF_8).contains("plain text"));
        assertEquals("", err.toString(StandardCharsets.UTF_8));
    }
}

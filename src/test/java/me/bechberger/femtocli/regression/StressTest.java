package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.Verifier;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Round-15 stress, soak, and resource-use probes. */
class StressTest {

    private static final PrintStream DISCARD = new PrintStream(OutputStream.nullOutputStream());

    @Command(name = "loop", subcommands = SelfDefaultRoot.class,
            defaultSubcommand = SelfDefaultRoot.class, mixinStandardHelpOptions = false)
    public static class SelfDefaultRoot implements Runnable {
        static int constructions;

        public SelfDefaultRoot() {
            if (++constructions > 100) {
                throw new IllegalStateException("cycle probe limit");
            }
        }

        @Override public void run() {}
    }

    /** Small-output subprocess fixture; modes are added as the stress matrix is exercised. */
    public static void main(String[] args) throws Exception {
        switch (args[0]) {
            case "self-default-cycle" -> {
                try {
                    SelfDefaultRoot.constructions = 0;
                    int exit = FemtoCli.run(new SelfDefaultRoot(), DISCARD, DISCARD, "payload");
                    System.out.println("RETURN " + exit + " AFTER " + SelfDefaultRoot.constructions);
                } catch (Throwable failure) {
                    System.out.println("THROW " + failure.getClass().getName());
                }
            }
            default -> SoakFixture.main(args);
        }
    }

    private record FixtureResult(int processExit, String out, String err) {}

    private static FixtureResult runFixture(String mode, String... jvmArgs) throws Exception {
        String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
        String classPath = locationOf(FemtoCli.class) + File.pathSeparator
                + locationOf(StressTest.class);
        List<String> command = new ArrayList<>();
        command.add(java);
        command.addAll(List.of(jvmArgs));
        command.add("-cp");
        command.add(classPath);
        command.add(StressTest.class.getName());
        command.add(mode);
        Process process = new ProcessBuilder(command).start();
        try {
            assertTrue(process.waitFor(180, TimeUnit.SECONDS), "fixture process did not finish");
        } finally {
            if (process.isAlive()) process.destroyForcibly();
        }
        byte[] stdout = process.getInputStream().readNBytes(65_536);
        byte[] stderr = process.getErrorStream().readNBytes(65_536);
        return new FixtureResult(process.exitValue(), new String(stdout, StandardCharsets.UTF_8),
                new String(stderr, StandardCharsets.UTF_8));
    }

    private static Path locationOf(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }

    @Test
    void selfReferentialDefaultSubcommandIsRejectedWithoutResourceExhaustion() throws Exception {
        FixtureResult result = runFixture("self-default-cycle", "-Xmx128m");

        assertEquals(0, result.processExit(), result.err());
        assertEquals("THROW java.lang.IllegalArgumentException", result.out().trim(), result.err());
    }

    @Command(name = "recover")
    static class RecoverAfterFailureCmd implements Runnable {
        @Option(names = "--first") String first;
        @Option(names = "--number") int number;
        @Parameters(index = "0..*", arity = "0..*") List<String> rest;
        @Override public void run() {}
    }

    @Test
    void commandRemainsUsableAfterConversionFailure() {
        RecoverAfterFailureCmd command = new RecoverAfterFailureCmd();
        RunResult failed = FemtoCli.runCaptured(command, "--first=before", "--number=bad", "one", "two");
        assertEquals(2, failed.exitCode(), failed.out());

        RunResult recovered = FemtoCli.runCaptured(command, "--number=7", "three");
        assertEquals(0, recovered.exitCode(), recovered.err());
        assertEquals(7, command.number);
        assertEquals(List.of("three"), command.rest);
    }

    @Command(name = "many-options", mixinStandardHelpOptions = false)
    static class ManyOptionsCmd implements Runnable {
        @Option(names = "--item") List<String> items;
        @Override public void run() {}
    }

    @Test
    void acceptsTenThousandOptionOccurrences() {
        String[] args = new String[10_000];
        Arrays.setAll(args, i -> "--item=v" + i);
        ManyOptionsCmd command = new ManyOptionsCmd();

        RunResult result = FemtoCli.runCaptured(command, args);

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(10_000, command.items.size());
        assertEquals("v9999", command.items.get(9_999));
    }

    private static void assertFixture(String mode) throws Exception {
        FixtureResult result = runFixture(mode, "-Xmx128m");
        assertEquals(0, result.processExit(), () -> mode + ": " + result.out() + result.err());
        assertTrue(result.out().contains("OK"), () -> mode + ": " + result.out() + result.err());
    }






    private static void compileDeepHierarchy(Path work) throws Exception {
        Path sourceDir = Files.createDirectories(work.resolve("src/deep"));
        Path classes = Files.createDirectories(work.resolve("classes"));
        StringBuilder source = new StringBuilder("package deep;\n");
        source.append("import me.bechberger.femtocli.Spec;\n");
        source.append("import me.bechberger.femtocli.annotations.Command;\n");
        for (int i = 0; i < 500; i++) {
            int current = i;
            source.append("@Command(name=\"c").append(current).append('"');
            if (current < 499) source.append(", subcommands=C").append(current + 1).append(".class");
            source.append(")\n");
            source.append(current == 0 ? "public " : "").append("class C").append(current)
                    .append(" implements Runnable {\n  public Spec spec;\n");
            if (current == 499) {
                source.append("  public void run() {\n")
                        .append("    if (spec.commandPath().size() != 500 || spec.getParent(C0.class) == null)\n")
                        .append("      throw new RuntimeException(\"bad deep parent/path\");\n  }\n");
            } else {
                source.append("  public void run() { throw new AssertionError(\"intermediate command invoked\"); }\n");
            }
            source.append("}\n");
        }
        Path sourceFile = sourceDir.resolve("C0.java");
        Files.writeString(sourceFile, source.toString(), StandardCharsets.UTF_8);
        String classPath = locationOf(FemtoCli.class).toString();
        Object compiler = Class.forName("javax.tools.ToolProvider")
                .getMethod("getSystemJavaCompiler").invoke(null);
        String[] arguments = {"-d", classes.toString(), "-classpath", classPath, sourceFile.toString()};
        int result = (int) Class.forName("javax.tools.JavaCompiler").getMethod("run", java.io.InputStream.class,
                        java.io.OutputStream.class, java.io.OutputStream.class, String[].class)
                .invoke(compiler, null, null, null, (Object) arguments);
        assertEquals(0, result, "the generated 500-command hierarchy must compile");
    }

    private static void deleteTree(Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (var paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(path);
        }
    }

    @Command(name = "captured-inner", mixinStandardHelpOptions = false)
    static class CapturedInnerCmd implements Callable<Integer> {
        @Override public Integer call() { return 0; }
    }

    static class CapturingOuterCmd implements Callable<Integer> {
        private final ExecutorService executor;
        private final CountDownLatch innerEntered;
        private Future<RunResult> delegated;

        CapturingOuterCmd(ExecutorService executor, CountDownLatch innerEntered) {
            this.executor = executor;
            this.innerEntered = innerEntered;
        }

        @Override public Integer call() throws Exception {
            delegated = executor.submit(() -> {
                innerEntered.countDown();
                return FemtoCli.runCaptured(new CapturedInnerCmd());
            });
            assertTrue(innerEntered.await(2, TimeUnit.SECONDS));
            try {
                return delegated.get(2, TimeUnit.SECONDS).exitCode();
            } catch (TimeoutException deadlockAvoidanceTimeout) {
                return 99;
            }
        }
    }

    @Test
    void capturedCommandCanWaitForIndependentCaptureOnAnotherThread() throws Exception {
        ExecutorService executor = Executors.newSingleThreadExecutor();
        CountDownLatch innerEntered = new CountDownLatch(1);
        CapturingOuterCmd command = new CapturingOuterCmd(executor, innerEntered);
        try {
            RunResult result = FemtoCli.runCaptured(command);
            RunResult delegated = command.delegated.get(2, TimeUnit.SECONDS);
            assertEquals(0, delegated.exitCode(), delegated.err());
            assertEquals(0, result.exitCode(),
                    "the outer capture timed out waiting for the independent inner capture");
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Command(name = "error-verifier", mixinStandardHelpOptions = false)
    static class ErrorVerifierCmd implements Runnable {
        @Option(names = "--value", verifierMethod = "check") String value;
        void check(String ignored) { throw new AssertionError("verifier invariant"); }
        @Override public void run() {}
    }

    @Test
    void verifierMethodAssertionErrorIsNotMisreportedAsBadUserInput() {
        AssertionError error = assertThrows(AssertionError.class,
                () -> FemtoCli.runCaptured(new ErrorVerifierCmd(), "--value=x"));
        assertEquals("verifier invariant", error.getMessage());
    }

    static class RecoverExecutionCmd implements Callable<Integer> {
        private int attempts;

        @Override public Integer call() throws Exception {
            if (attempts++ == 0) throw new Exception("first invocation fails");
            return 0;
        }
    }

    @Test
    void commandRemainsUsableAfterExecutionFailure() {
        RecoverExecutionCmd command = new RecoverExecutionCmd();
        RunResult failed = FemtoCli.runCaptured(command);
        RunResult recovered = FemtoCli.runCaptured(command);

        assertEquals(1, failed.exitCode(), failed.out());
        assertTrue(failed.err().contains("first invocation fails"), failed.err());
        assertEquals(0, recovered.exitCode(), recovered.err());
        assertEquals(2, command.attempts);
    }

    public static class AssertionThrowingVerifier implements Verifier<String> {
        @Override public void verify(String value) { throw new AssertionError("class verifier invariant"); }
    }

    @Command(name = "class-error-verifier", mixinStandardHelpOptions = false)
    static class ClassErrorVerifierCmd implements Runnable {
        @Option(names = "--value", verifier = AssertionThrowingVerifier.class) String value;
        @Override public void run() {}
    }

    @Test
    void verifierClassAssertionErrorPropagatesAsControl() {
        AssertionError error = assertThrows(AssertionError.class,
                () -> FemtoCli.runCaptured(new ClassErrorVerifierCmd(), "--value=x"));
        assertEquals("class verifier invariant", error.getMessage());
    }

    public static class SharedSpecBase {
        public static Spec spec;
    }

    @Command(name = "plugin", mixinStandardHelpOptions = false)
    public static class PluginCommand extends SharedSpecBase implements Runnable {
        @Override public void run() {}
    }

    private static final class PluginLoader extends ClassLoader {
        private final byte[] bytes;
        private final String targetName;

        PluginLoader(byte[] bytes, String targetName, ClassLoader parent) {
            super(parent);
            this.bytes = bytes;
            this.targetName = targetName;
        }

        @Override protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!targetName.equals(name)) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) loaded = defineClass(name, bytes, 0, bytes.length);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }

    private static WeakReference<ClassLoader> runChildLoadedPlugin() throws Exception {
        String targetName = PluginCommand.class.getName();
        byte[] bytes;
        try (InputStream in = StressTest.class.getClassLoader()
                .getResourceAsStream(targetName.replace('.', '/') + ".class")) {
            bytes = in.readAllBytes();
        }
        PluginLoader loader = new PluginLoader(bytes, targetName, StressTest.class.getClassLoader());
        Class<?> type = loader.loadClass(targetName);
        Object command = type.getDeclaredConstructor().newInstance();
        RunResult result = FemtoCli.runCaptured(command);
        if (result.exitCode() != 0) throw new IllegalStateException(result.err());
        return new WeakReference<>(loader);
    }

    @Test
    void staticSpecInjectionDoesNotPinAChildClassLoader() throws Exception {
        SharedSpecBase.spec = null;
        try {
            WeakReference<ClassLoader> loader = runChildLoadedPlugin();
            for (int i = 0; i < 8 && loader.get() != null; i++) {
                System.gc();
                Thread.yield();
            }
            assertNull(loader.get(),
                    "the parent base's static Spec retains the child command and pins its loader");
            assertNull(SharedSpecBase.spec,
                    "a global static Spec must not retain the child command and its context");
        } finally {
            SharedSpecBase.spec = null;
        }
    }
}

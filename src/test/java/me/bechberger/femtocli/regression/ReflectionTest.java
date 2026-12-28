package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Additional ordinary reflection cases exposed while reviewing runtime loading. */
class ReflectionTest {
    abstract static class GenericConverterBase<T> {
        abstract T convert(String raw);
    }

    @Command(name = "covariant-converter")
    static class CovariantConverterCmd extends GenericConverterBase<Integer> implements Runnable {
        @Option(names = "--number", converterMethod = "convert")
        int number;

        @Override
        Integer convert(String raw) {
            return Integer.valueOf(raw);
        }

        @Override public void run() {}
    }

    @Test
    void covariantGenericConverterOverrideDoesNotBecomeAmbiguous() {
        CovariantConverterCmd cmd = new CovariantConverterCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--number=42");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(42, cmd.number);
    }

    abstract static class GenericVerifierBase<T> {
        abstract void check(T value);
    }

    @Command(name = "covariant-verifier")
    static class CovariantVerifierCmd extends GenericVerifierBase<Integer> implements Runnable {
        @Option(names = "--number", verifierMethod = "check")
        int number;

        @Override
        void check(Integer value) {
            if (value < 0) throw new IllegalArgumentException("negative");
        }

        @Override public void run() {}
    }

    @Test
    void covariantGenericVerifierOverrideDoesNotBecomeAmbiguous() {
        CovariantVerifierCmd cmd = new CovariantVerifierCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--number=7");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(7, cmd.number);
    }

    @Command(name = "wildcard-list")
    static class UpperBoundedListCmd implements Runnable {
        @Option(names = "--numbers", split = ",")
        List<? extends Integer> numbers;

        @Override public void run() {}
    }

    @Test
    void upperBoundedWildcardListUsesItsElementConversionType() {
        UpperBoundedListCmd cmd = new UpperBoundedListCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--numbers=1,2");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(Integer.class, cmd.numbers.get(0).getClass());
        assertEquals(List.of(1, 2), cmd.numbers);
    }

    @Test
    void qualifiedHelperIsResolvedWithChildLoadedCommandsClassLoader() throws Exception {
        Path work = Path.of("target", "round6-child-loader").toAbsolutePath();
        deleteTree(work);
        Path src = Files.createDirectories(work.resolve("src"));
        Path classes = Files.createDirectories(work.resolve("classes"));
        try {
            Files.writeString(src.resolve("Root.java"), """
                    package plugin;
                    import me.bechberger.femtocli.annotations.Command;
                    import me.bechberger.femtocli.annotations.Option;
                    @Command(name = "plugin")
                    public class Root implements Runnable {
                        @Option(names = "--value", converterMethod = "Helpers#parse")
                        public int value;
                        public void run() {}
                    }
                    """);
            Files.writeString(src.resolve("Helpers.java"), """
                    package plugin;
                    public final class Helpers {
                        public static int parse(String raw) { return Integer.parseInt(raw) + 1; }
                    }
                    """);
            String javac = Path.of(System.getProperty("java.home"), "bin", "javac").toString();
            Process compiler = new ProcessBuilder(javac, "--release", "17", "-cp",
                    Path.of("target", "classes").toAbsolutePath().toString(), "-d", classes.toString(),
                    src.resolve("Root.java").toString(), src.resolve("Helpers.java").toString())
                    .redirectErrorStream(true).start();
            String compileOutput;
            try (InputStream input = compiler.getInputStream()) {
                compileOutput = new String(input.readNBytes(16384), StandardCharsets.UTF_8);
            }
            assertEquals(0, compiler.waitFor(), compileOutput);

            ClassLoader parent = FemtoCli.class.getClassLoader();
            try (URLClassLoader child = new URLClassLoader(new java.net.URL[]{classes.toUri().toURL()}, parent)) {
                Class<?> rootType = Class.forName("plugin.Root", true, child);
                Object root = rootType.getDeclaredConstructor().newInstance();
                RunResult result = FemtoCli.runCaptured(root, "--value=41");

                assertEquals(0, result.exitCode(), result.err());
                assertEquals(42, rootType.getField("value").get(root));
            }
        } finally {
            deleteTree(work);
        }
    }

    private static void deleteTree(Path root) throws Exception {
        if (!Files.exists(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}

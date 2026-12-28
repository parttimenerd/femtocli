package me.bechberger.femtocli.regression;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Real application launchers for JPMS and jar-with-dependencies behavior. */
class ModulePathTest {
    private static final String MODULE = "me.bechberger.util.femtocli";
    private static final Path LIBRARY_CLASSES = Path.of("target", "classes").toAbsolutePath();
    private static Path work;
    private static Path libraryModule;

    private static final String APP_SOURCE = """
            package demo;

            import me.bechberger.femtocli.FemtoCli;
            import me.bechberger.femtocli.annotations.Command;
            import me.bechberger.femtocli.annotations.Option;
            import java.util.List;
            import java.util.concurrent.Callable;

            @Command(name = "demo", version = "1.2.3", subcommands = App.Child.class)
            public class App implements Runnable {
                @Option(names = "--mode", description = "Mode ${COMPLETION-CANDIDATES}")
                private Mode mode;
                @Option(names = "--numbers", split = ",")
                private List<Integer> numbers;
                @Option(names = "--text", defaultValue = "default")
                private String text;

                public void run() {
                    System.out.println("root:" + mode + ":" + numbers + ":" + text);
                }

                @Command(name = "child", description = "Child command")
                public static class Child implements Callable<Integer> {
                    @Option(names = "--count", required = true)
                    private int count;
                    public Integer call() {
                        System.out.println("child:" + count);
                        return 7;
                    }
                }

                public enum Mode { FAST, SAFE }

                public static void main(String[] args) {
                    System.exit(FemtoCli.run(new App(), args));
                }
            }
            """;

    @BeforeAll
    static void createWorkDirectory() throws Exception {
        work = Path.of("target", "round6-module-consumer").toAbsolutePath();
        deleteTree(work);
        Files.createDirectories(work);
        assertTrue(Files.isRegularFile(LIBRARY_CLASSES.resolve("module-info.class")),
                "run test-compile first so the library module descriptor exists");
        libraryModule = work.resolve("femtocli-module.jar");
        Result jarred = run(List.of(Path.of(System.getProperty("java.home"), "bin", "jar").toString(),
                "--create", "--file", libraryModule.toString(), "-C", LIBRARY_CLASSES.toString(), "."));
        assertEquals(0, jarred.exit, "library packaging failed: " + jarred.output);
    }

    @AfterAll
    static void cleanUp() throws IOException {
        deleteTree(work);
    }

    @Test
    void namedModuleWithOpensSupportsPrivateFieldsChildrenHelpAndConversions() throws Exception {
        Fixture fixture = namedFixture("opened", APP_SOURCE, true);

        Result root = fixture.launch("--mode=FAST", "--numbers=1,2");
        assertEquals(0, root.exit, root.output);
        assertTrue(root.output.contains("root:FAST:[1, 2]:default"), root.output);

        Result child = fixture.launch("child", "--count=3");
        assertEquals(7, child.exit, child.output);
        assertTrue(child.output.contains("child:3"), child.output);

        Result help = fixture.launch("--help");
        assertEquals(0, help.exit, help.output);
        assertTrue(help.output.contains("Mode FAST, SAFE"), help.output);
        assertTrue(help.output.contains("Commands:"), help.output);
        assertTrue(help.output.contains("child"), help.output);

        Result version = fixture.launch("--version");
        assertEquals(0, version.exit, version.output);
        assertTrue(version.output.contains("1.2.3"), version.output);
    }

    @Test
    void exportedPublicFieldsWorkInNamedModuleWithoutOpens() throws Exception {
        Fixture fixture = namedFixture("closed-public", APP_SOURCE.replace(" private ", " public "), false);

        Result root = fixture.launch("--mode=SAFE", "--numbers=4,5", "--text=changed");
        assertEquals(0, root.exit, root.output);
        assertTrue(root.output.contains("root:SAFE:[4, 5]:changed"), root.output);

        Result child = fixture.launch("child", "--count=9");
        assertEquals(7, child.exit, child.output);
        assertTrue(child.output.contains("child:9"), child.output);
    }

    @Test
    void unopenedPrivateFieldsShowExpectedJpmsAccessBoundary() throws Exception {
        Fixture fixture = namedFixture("closed-private", APP_SOURCE, false);

        Result result = fixture.launch("--mode=FAST");
        assertNotEquals(0, result.exit, result.output);
        assertTrue(result.output.contains("java.lang.reflect.InaccessibleObjectException")
                || result.output.contains("Unable to make field")
                || result.output.contains("opens demo"), result.output);
    }

    @Test
    void unnamedModuleCommandCanUseLibraryFromModulePath() throws Exception {
        Path source = Files.createDirectories(work.resolve("unnamed-src"));
        Path classes = work.resolve("unnamed-classes");
        Files.createDirectories(classes);
        Path app = source.resolve("App.java");
        Files.writeString(app, APP_SOURCE);
        compile(List.of(javac(), "--release", "17", "-p", libraryModule.toString(),
                "--add-modules", MODULE, "-d", classes.toString(), app.toString()));

        Fixture fixture = new Fixture(List.of(java(), "-p", libraryModule.toString(),
                "--add-modules", MODULE, "-cp", classes.toString(), "demo.App"));
        Result result = fixture.launch("--mode=FAST", "--numbers=6,7");
        assertEquals(0, result.exit, result.output);
        assertTrue(result.output.contains("root:FAST:[6, 7]:default"), result.output);

        Result child = fixture.launch("child", "--count=11");
        assertEquals(7, child.exit, child.output);
        assertTrue(child.output.contains("child:11"), child.output);
    }

    @Test
    void jarWithDependenciesSupportsOptionsSubcommandsHelpAndLists() throws Exception {
        Path source = Files.createDirectories(work.resolve("shaded-src"));
        Path classes = work.resolve("shaded-classes");
        Files.createDirectories(classes);
        Path app = source.resolve("App.java");
        Files.writeString(app, APP_SOURCE);
        compile(List.of(javac(), "--release", "17", "-cp", LIBRARY_CLASSES.toString(),
                "-d", classes.toString(), app.toString()));

        Path jar = work.resolve("demo-with-dependencies.jar");
        try (JarOutputStream output = new JarOutputStream(Files.newOutputStream(jar))) {
            output.putNextEntry(new JarEntry("META-INF/MANIFEST.MF"));
            output.write("Manifest-Version: 1.0\nMain-Class: demo.App\n\n".getBytes(StandardCharsets.UTF_8));
            output.closeEntry();
            addClasses(output, LIBRARY_CLASSES);
            addClasses(output, classes);
        }

        Fixture fixture = new Fixture(List.of(java(), "-jar", jar.toString()));
        Result root = fixture.launch("--mode=SAFE", "--numbers=8,9");
        assertEquals(0, root.exit, root.output);
        assertTrue(root.output.contains("root:SAFE:[8, 9]:default"), root.output);

        Result child = fixture.launch("child", "--count=12");
        assertEquals(7, child.exit, child.output);
        assertTrue(child.output.contains("child:12"), child.output);

        Result help = fixture.launch("--help");
        assertEquals(0, help.exit, help.output);
        assertTrue(help.output.contains("Mode FAST, SAFE"), help.output);
    }

    private static Fixture namedFixture(String name, String sourceText, boolean opens) throws Exception {
        Path source = Files.createDirectories(work.resolve(name + "-src"));
        Path classes = work.resolve(name + "-classes");
        Files.createDirectories(classes);
        String descriptor = "module app { requires " + MODULE + "; exports demo;"
                + (opens ? " opens demo to " + MODULE + ";" : "") + " }\n";
        Path moduleInfo = Files.writeString(source.resolve("module-info.java"), descriptor);
        Path app = Files.writeString(source.resolve("App.java"), sourceText);
        compile(List.of(javac(), "--release", "17", "-p", libraryModule.toString(),
                "-d", classes.toString(), moduleInfo.toString(), app.toString()));
        return new Fixture(List.of(java(), "-p", libraryModule + java.io.File.pathSeparator + classes,
                "-m", "app/demo.App"));
    }

    private static void addClasses(JarOutputStream output, Path root) throws IOException {
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path file : paths.filter(Files::isRegularFile).sorted().toList()) {
                String relative = root.relativize(file).toString().replace(file.getFileSystem().getSeparator(), "/");
                if (relative.equals("module-info.class")) continue;
                output.putNextEntry(new JarEntry(relative));
                output.write(Files.readAllBytes(file));
                output.closeEntry();
            }
        }
    }

    private static void compile(List<String> command) throws Exception {
        Result result = run(command);
        assertEquals(0, result.exit, "consumer compilation failed: " + result.output);
    }

    private static Result run(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (InputStream input = process.getInputStream()) {
            input.transferTo(bytes);
        }
        int exit = process.waitFor();
        if (bytes.size() > 131072) {
            return new Result(exit, new String(bytes.toByteArray(), bytes.size() - 131072, 131072,
                    StandardCharsets.UTF_8));
        }
        return new Result(exit, bytes.toString(StandardCharsets.UTF_8));
    }

    private static String java() {
        return Path.of(System.getProperty("java.home"), "bin", "java").toString();
    }

    private static String javac() {
        return Path.of(System.getProperty("java.home"), "bin", "javac").toString();
    }

    private static void deleteTree(Path root) throws IOException {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }

    private record Result(int exit, String output) {}

    private record Fixture(List<String> prefix) {
        Result launch(String... args) throws Exception {
            List<String> command = new ArrayList<>(prefix);
            command.addAll(List.of(args));
            return run(command);
        }
    }
}

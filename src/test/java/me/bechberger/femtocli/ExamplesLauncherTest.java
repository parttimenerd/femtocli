package me.bechberger.femtocli;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Compiles the examples against the current sources and runs them in child processes through the launcher
 * ({@code ExamplesMain}, the main class of the examples jar): the commands and exit codes the documentation shows
 * must work as written.
 */
class ExamplesLauncherTest {

    private static Path work;

    @BeforeAll
    static void compileExamples() throws Exception {
        work = Files.createTempDirectory("femtocli-examples");
        List<String> args = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "javac").toString(),
                "--release", "17", "-cp", classesOf(FemtoCli.class), "-d", work.toString()));
        try (Stream<Path> files = Files.list(Path.of("examples/src/main/java/me/bechberger/femtocli/examples"))) {
            files.filter(p -> p.toString().endsWith(".java")).forEach(p -> args.add(p.toString()));
        }
        Process compiler = new ProcessBuilder(args).redirectErrorStream(true).start();
        String messages = new String(compiler.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(compiler.waitFor(120, TimeUnit.SECONDS), "javac did not finish");
        assertEquals(0, compiler.exitValue(), "examples must compile:\n" + messages);
    }

    @AfterAll
    static void cleanUp() throws IOException {
        if (work == null) return;
        try (Stream<Path> paths = Files.walk(work)) {
            paths.sorted(Comparator.reverseOrder()).forEach(p -> p.toFile().delete());
        }
    }

    private static String classesOf(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    private record Proc(int exit, String out) {}

    private static Proc run(String... args) throws Exception {
        List<String> cmd = new ArrayList<>(List.of(Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp", work + java.io.File.pathSeparator + classesOf(FemtoCli.class),
                "me.bechberger.femtocli.examples.ExamplesMain"));
        cmd.addAll(List.of(args));
        Process p = new ProcessBuilder(cmd).redirectErrorStream(true).start();
        String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        assertTrue(p.waitFor(30, TimeUnit.SECONDS), "example did not finish");
        return new Proc(p.exitValue(), out);
    }

    @Test
    void launcherListsExamplesWithoutArguments() throws Exception {
        Proc result = run();
        assertEquals(0, result.exit, result.out);
        assertTrue(result.out.contains("AgentCli") && result.out.contains("QuickStart"), result.out);
    }

    @Test
    void launcherRejectsUnknownExample() throws Exception {
        Proc result = run("NoSuchExample");
        assertEquals(2, result.exit, result.out);
        assertTrue(result.out.contains("Unknown example: NoSuchExample"), result.out);
    }

    @Test
    void launcherRunsTheNamedExampleWithItsArguments() throws Exception {
        Proc result = run("QuickStart", "greet", "--name=World", "--count=1");
        assertEquals(0, result.exit, result.out);
        assertTrue(result.out.contains("World"), result.out);
    }

    @Test
    void documentedConflictingOptionsExitWithTwo() throws Exception {
        Proc result = run("MutuallyExclusiveOptions", "-f", "test.txt", "-e", "-d");
        assertEquals(2, result.exit, result.out);
        assertTrue(result.out.startsWith("Error: Options --encrypt and --decrypt cannot be used together"), result.out);
    }

    @Test
    void agentCliSuggestedInvocationsAreValid() throws Exception {
        Proc hint = run("AgentCli");
        assertEquals(0, hint.exit, hint.out);
        String line = hint.out.lines().filter(l -> l.startsWith("Try: ")).findFirst().orElseThrow();
        for (String suggestion : line.substring("Try: ".length()).split(" or ")) {
            Proc replay = run("AgentCli", suggestion.trim());
            assertEquals(0, replay.exit, suggestion + ": " + replay.out);
        }
    }

    @Test
    void customSynopsisAdvertisesTheFileArgumentTheCommandAccepts() throws Exception {
        Proc help = run("CustomHeaderAndSynopsis", "--help");
        assertEquals(0, help.exit, help.out);
        assertTrue(help.out.contains("Usage: mytool [OPTIONS] <file>"), help.out);
        assertTrue(help.out.contains("mytool --flag input.txt"), help.out);
        assertEquals(0, run("CustomHeaderAndSynopsis", "input.txt").exit);
    }

    @Test
    void parentAccessExampleUsesAShortHostAliasThatDoesNotClashWithHelp() throws Exception {
        Proc result = run("DeepParentAccess", "db", "-H", "db.example.com");
        assertEquals(0, result.exit, result.out);
        assertTrue(result.out.contains("Connecting to db.example.com"), result.out);
    }
}

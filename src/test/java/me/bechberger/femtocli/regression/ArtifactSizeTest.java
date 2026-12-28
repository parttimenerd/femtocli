package me.bechberger.femtocli.regression;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the README's explicit regular Maven-debug and -g:none minimal artifact budgets. */
class ArtifactSizeTest {
    /** Budgets in KiB; keep in sync with the "< NNKB" claims in README.md. Measured: 57,604 and ~80,400 bytes. */
    static final int MINIMAL_BUDGET_KB = 64;
    static final int REGULAR_BUDGET_KB = 84;

    private static Path work;
    private static Path regularJar;
    private static Path minimalJar;

    @BeforeAll
    static void compileAndPackageWithoutRunningAnotherMavenBuild() throws Exception {
        work = Path.of("target", "round6-artifact-size").toAbsolutePath();
        deleteTree(work);
        Files.createDirectories(work);
        regularJar = buildJar(false);
        minimalJar = buildJar(true);
    }

    @AfterAll
    static void cleanUp() throws Exception {
        deleteTree(work);
    }

    @Test
    void regularLibraryJarFitsAdvertisedKilobytes() throws Exception {
        assertTrue(Files.size(regularJar) < REGULAR_BUDGET_KB * 1024,
                "regular Maven-equivalent JAR is " + Files.size(regularJar) + " bytes, over the " + REGULAR_BUDGET_KB
                        + " KB budget: either trim the library or update the regular-JAR claim in README.md"
                        + " ('Maven dependency' section), CHANGELOG.md and REGULAR_BUDGET_KB: " + regularJar);
    }

    @Test
    void minimalLibraryJarFitsAdvertisedKilobytes() throws Exception {
        assertTrue(Files.size(minimalJar) < MINIMAL_BUDGET_KB * 1024,
                "-g:none classes-only JAR is " + Files.size(minimalJar) + " bytes, over the " + MINIMAL_BUDGET_KB
                        + " KB budget: either trim the library or update the minimal-JAR claim in README.md"
                        + " (intro and 'minimal version' dependency section), CHANGELOG.md and MINIMAL_BUDGET_KB: " + minimalJar);
    }

    private static Path buildJar(boolean minimal) throws Exception {
        String kind = minimal ? "minimal" : "regular";
        Path classes = Files.createDirectories(work.resolve(kind + "-classes"));
        List<String> command = new ArrayList<>(List.of(
                Path.of(System.getProperty("java.home"), "bin", "javac").toString(),
                "--release", "17", minimal ? "-g:none" : "-g"));
        command.add("-d");
        command.add(classes.toString());
        try (Stream<Path> paths = Files.walk(Path.of("src", "main", "java").toAbsolutePath())) {
            paths.filter(path -> path.toString().endsWith(".java")).sorted()
                    .forEach(path -> command.add(path.toString()));
        }
        run(command);

        Path jar = work.resolve("femtocli-" + kind + ".jar");
        run(List.of(jarTool(), "--create", "--file", jar.toString(), "-C", classes.toString(), "."));
        if (!minimal) addStandardMavenMetadata(jar);
        return jar;
    }

    private static void addStandardMavenMetadata(Path jar) throws Exception {
        Path metadataRoot = work.resolve("regular-metadata");
        Path directory = Files.createDirectories(metadataRoot.resolve(
                "META-INF/maven/me.bechberger.util/femtocli"));
        Files.copy(Path.of("pom.xml").toAbsolutePath(), directory.resolve("pom.xml"));
        Files.writeString(directory.resolve("pom.properties"),
                "artifactId=femtocli\ngroupId=me.bechberger.util\nversion=0.4.4\n");
        run(List.of(jarTool(), "--update", "--file", jar.toString(),
                "-C", metadataRoot.toString(), "META-INF/maven"));
    }

    private static String jarTool() {
        return Path.of(System.getProperty("java.home"), "bin", "jar").toString();
    }

    private static void run(List<String> command) throws Exception {
        Process process = new ProcessBuilder(command).redirectErrorStream(true).start();
        String output;
        try (InputStream input = process.getInputStream()) {
            output = new String(input.readNBytes(16384), StandardCharsets.UTF_8);
        }
        assertEquals(0, process.waitFor(), output);
    }

    private static void deleteTree(Path root) throws Exception {
        if (root == null || !Files.exists(root)) return;
        try (Stream<Path> paths = Files.walk(root)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) Files.deleteIfExists(path);
        }
    }
}

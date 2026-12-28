package me.bechberger.femtocli.regression;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Checks the standalone examples build instructions. */
class ExamplesBuildDocumentationTest {

    @Test
    void examplesReadmeIncludesRequiredCurrentWorkspaceInstallationStep() throws Exception {
        String instructions = Files.readString(Path.of("examples", "README.md"));
        String rootPom = Files.readString(Path.of("pom.xml"));
        String examplesPom = Files.readString(Path.of("examples", "pom.xml"));
        String releaseRenderer = Files.readString(Path.of("release.py"));

        assertFalse(rootPom.contains("<module>examples</module>"),
                "This reproducer applies while examples is a standalone Maven project");
        assertTrue(examplesPom.contains("<artifactId>femtocli</artifactId>"));
        assertTrue(examplesPom.contains("<version>${project.version}</version>"));
        assertTrue(releaseRenderer.contains("['mvn', '-q', 'install', '-DskipTests']"),
                "The release renderer itself must still establish the same prerequisite");
        assertTrue(instructions.contains("mvn -q install"),
                "examples/README.md must install the current parent sources before building the standalone "
                        + "examples project; otherwise a clean build has no dependency, or Maven can silently "
                        + "use a previously installed/released artifact instead of this checkout");
    }

    @Test
    void examplesAssemblyMainClassExists() throws Exception {
        String pom = Files.readString(Path.of("examples", "pom.xml"));
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("<Main-Class>([^<]+)</Main-Class>")
                .matcher(pom);
        assertTrue(matcher.find(), "The assembly must declare its intended entry point explicitly");
        String mainClass = matcher.group(1);
        String sourceName = mainClass.replace('.', File.separatorChar) + ".java";
        Path exampleSource = Path.of("examples", "src", "main", "java", sourceName);
        Path librarySource = Path.of("src", "main", "java", sourceName);
        assertTrue(Files.exists(exampleSource) || Files.exists(librarySource),
                "The examples fat JAR declares " + mainClass + " but neither runtime source tree contains it; "
                        + "java -jar cannot start it");
    }
}

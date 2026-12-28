package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Executable checks of README examples and changelog claims. */
public class DocumentationClaimsTest {

    @Command(name = "help-labels")
    static class HelpLabelsCmd implements Runnable {
        @Option(names = "--output", paramLabel = "FILE", defaultValue = "out.txt",
                description = "Write result to FILE (default: ${DEFAULT-VALUE})")
        java.nio.file.Path output;

        @Parameters(index = "0", paramLabel = "INPUT", description = "Input file")
        java.nio.file.Path input;

        @Parameters(index = "1", arity = "0..1", paramLabel = "LEVEL", defaultValue = "info",
                description = "Log level (default: ${DEFAULT-VALUE})")
        String level;

        @Override public void run() {}
    }

    @Test
    void helpLabelsReadmeOutputMatchesActualHelp() {
        String documented = """
                Usage: help-labels [-hV] [--output=FILE] INPUT [LEVEL]
                      INPUT        Input file
                      [LEVEL]      Log level (default: info)
                  -h, --help       Show this help message and exit.
                      --output=FILE
                                   Write result to FILE (default: out.txt)
                  -V, --version    Print version information and exit.
                """;
        RunResult result = FemtoCli.runCaptured(new HelpLabelsCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(documented.replace("\r\n", "\n"), result.out().replace("\r\n", "\n"));
    }

    @Command(name = "fileutil", description = "File utility with mutually exclusive options")
    public static class DocumentedMutuallyExclusiveMain implements Runnable {
        @Option(names = {"-e", "--encrypt"}, prevents = {"--decrypt", "-d", "--view", "-v"},
                description = "Encrypt the file (conflicts with --decrypt and --view)")
        boolean encrypt;

        @Option(names = {"-d", "--decrypt"}, prevents = {"--encrypt", "-e", "--view", "-v"},
                description = "Decrypt the file (conflicts with --encrypt and --view)")
        boolean decrypt;

        @Option(names = {"-v", "--view"}, prevents = {"--encrypt", "-e", "--decrypt", "-d"},
                description = "View the file (conflicts with --encrypt and --decrypt)")
        boolean view;

        @Option(names = {"-q", "--quiet"}, prevents = {"-v", "--verbose"}, description = "Suppress output")
        boolean quiet;

        @Option(names = "--verbose", prevents = {"-q", "--quiet"},
                description = "Show verbose output (conflicts with --quiet)")
        boolean verbose;

        @Option(names = {"-f", "--file"}, required = true, description = "Path to the file to process")
        String file;

        @Override public void run() {}

        /** This is the main-method shape shown in the README example. */
        public static void main(String[] args) {
            FemtoCli.run(new DocumentedMutuallyExclusiveMain(), args);
        }
    }

    @Test
    void conflictingOptionsReadmeShowsActualErrorOutput() {
        RunResult result = FemtoCli.runCaptured(new DocumentedMutuallyExclusiveMain(),
                "-f", "test.txt", "-e", "-d");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().startsWith("Error: Options --encrypt and --decrypt cannot be used together" + System.lineSeparator()), result.err());
        assertTrue(result.err().contains("Usage: fileutil"), result.err());
    }


    @Test
    void documentedSuggestionConfigurationSnippetCompiles() throws Exception {
        Path outputDirectory = Path.of("target", "round7-suggestion-snippet");
        Files.createDirectories(outputDirectory);
        Path sourceFile = outputDirectory.resolve("SuggestionSnippet.java");
        Files.writeString(sourceFile, """
                import me.bechberger.femtocli.FemtoCli;
                class DidYouMean {}
                class SuggestionSnippet {
                    void compile(String[] args) {
                        FemtoCli.builder()
                            .commandConfig(c -> c.similarOptionsSuggestionTemplate = "Did you mean: ${SUGGESTION}?")
                            .run(new DidYouMean(), args);
                    }
                }
                """);
        String javac = Path.of(System.getProperty("java.home"), "bin", "javac").toString();
        Process compiler = new ProcessBuilder(javac,
                "-cp", locationOf(FemtoCli.class).toString(),
                "-d", outputDirectory.toString(), sourceFile.toString())
                .redirectErrorStream(true).start();
        try {
            String messages = new String(compiler.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(compiler.waitFor(15, TimeUnit.SECONDS), "javac did not finish");
            assertEquals(0, compiler.exitValue(), "The README's suggestion configuration must compile:\n" + messages);
        } finally {
            if (compiler.isAlive()) compiler.destroyForcibly();
            if (Files.exists(outputDirectory)) {
                try (var paths = Files.walk(outputDirectory)) {
                    paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                        try { Files.deleteIfExists(path); } catch (Exception ignored) {}
                    });
                }
            }
        }
    }

    @Test
    void documentedSuggestionTemplateFormatProducesSuggestion() {
        RunResult result = assertDoesNotThrow(() -> FemtoCli.builder()
                .commandConfig(c -> c.similarOptionsSuggestionTemplate = "Did you mean: ${SUGGESTION}?")
                .runCaptured(new DocumentedMutuallyExclusiveMain(), "--encryp"));
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("Did you mean: --encrypt?"), result.err());
    }

    @Command(name = "convert")
    static class ConverterMethodCmd implements Runnable {
        @Option(names = "--turn", converterMethod = "parseOnOff")
        boolean turn;

        static boolean parseOnOff(String value) {
            if (value.equalsIgnoreCase("on")) return true;
            if (value.equalsIgnoreCase("off")) return false;
            throw new IllegalArgumentException("Expected 'on' or 'off'");
        }

        @Override public void run() {}
    }

    @Test
    void converterMethodFailurePreservesDocumentedMessage() {
        RunResult result = FemtoCli.runCaptured(new ConverterMethodCmd(), "--turn=maybe");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("Expected 'on' or 'off'"), result.err());
    }

    @Command(name = "files")
    static class PositionalConverterMethodCmd implements Runnable {
        @Parameters(index = "0", converterMethod = "parseFile")
        String file;

        static String parseFile(String value) {
            throw new IllegalArgumentException("File does not exist: " + value);
        }

        @Override public void run() {}
    }

    @Test
    void positionalConverterFailureKeepsChangelogExampleMessage() {
        RunResult result = FemtoCli.runCaptured(new PositionalConverterMethodCmd(), "foo.jfr");
        assertEquals(2, result.exitCode(), result.out());
        assertTrue(result.err().contains("File does not exist: foo.jfr"), result.err());
    }

    @Command(name = "cli", subcommands = DatabaseCmd.class)
    static class ParentAccessCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "db", description = "Database operations")
    static class DatabaseCmd implements Runnable {
        @Option(names = {"-h", "--host"}, defaultValue = "localhost", description = "Database host")
        String host;

        @Override public void run() {
            System.out.println("Database: Connecting to " + host + ":5432");
        }
    }


    private static Path locationOf(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI());
    }
}

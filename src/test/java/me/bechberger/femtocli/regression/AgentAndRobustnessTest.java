package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.TypeConverter;
import me.bechberger.femtocli.Verifier;
import me.bechberger.femtocli.VerifierException;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.jar.JarEntry;
import java.util.jar.JarOutputStream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Round 3: agent-argument and robustness probes not covered by the existing suite. */
class AgentAndRobustnessBugHuntTest {

    @Command(name = "agent-values")
    static class AgentValuesCmd implements Runnable {
        @Option(names = "--text")
        String text;

        @Option(names = "--flag")
        boolean flag;

        @Parameters(index = "0..*", arity = "0..*")
        List<String> positionals;

        @Override public void run() {}
    }

    @Test
    void agentNormalizationDoesNotRewriteSeparateOptionValue() {
        AgentValuesCmd cmd = new AgentValuesCmd();

        RunResult result = FemtoCli.runAgentCaptured(cmd, "--text,flag");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("flag", cmd.text);
        assertFalse(cmd.flag);
    }

    @Test
    void agentNormalizationDoesNotTurnHelpOptionValueIntoHelpFlag() {
        AgentValuesCmd cmd = new AgentValuesCmd();

        RunResult result = FemtoCli.runAgentCaptured(cmd, "--text,help");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("help", cmd.text);
        assertTrue(result.out().isEmpty(), result.out());
    }

    @Test
    void agentEndOfOptionsPreservesFollowingLiteralTokens() {
        AgentValuesCmd cmd = new AgentValuesCmd();

        RunResult result = FemtoCli.runAgentCaptured(cmd, "--,flag,help,text=x");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("flag", "help", "text=x"), cmd.positionals);
        assertFalse(cmd.flag);
    }

    @Command(name = "duplicates")
    static class DuplicateAgentOptionCmd implements Runnable {
        @Option(names = "--value")
        String value;

        @Override public void run() {}
    }

    @Test
    void agentDuplicateScalarOptionUsesLastValue() {
        DuplicateAgentOptionCmd cmd = new DuplicateAgentOptionCmd();

        RunResult result = FemtoCli.runAgentCaptured(cmd, "value=first,value=second");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("second", cmd.value);
    }

    @Test
    void agentEscapedCommaEqualsBackslashAndUnicodeRoundTrip() {
        String original = "雪😀,=\\tail";
        DuplicateAgentOptionCmd cmd = new DuplicateAgentOptionCmd();

        RunResult result = FemtoCli.runAgentCaptured(cmd,
                "'value=雪😀\\,\\=\\\\tail'");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(original, cmd.value);
    }

    @Test
    void agentAcceptsOneMegabyteStringValue() {
        String value = "x".repeat(1_000_000);
        DuplicateAgentOptionCmd cmd = new DuplicateAgentOptionCmd();

        RunResult result = FemtoCli.runAgentCaptured(cmd, "value=" + value);

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(1_000_000, cmd.value.length());
        assertEquals(value, cmd.value);
    }

    @Command(name = "many")
    static class ManyPositionalsCmd implements Runnable {
        @Parameters(index = "0..*", arity = "0..*")
        List<String> values;

        @Override public void run() {}
    }

    @Test
    void acceptsOneHundredThousandArgumentArray() {
        String[] args = new String[100_000];
        Arrays.setAll(args, i -> "v" + i);
        ManyPositionalsCmd cmd = new ManyPositionalsCmd();

        RunResult result = FemtoCli.runCaptured(cmd, args);

        assertEquals(0, result.exitCode(), result.err());
        assertEquals(100_000, cmd.values.size());
        assertEquals("v0", cmd.values.get(0));
        assertEquals("v99999", cmd.values.get(99_999));
    }

    private static final class PrivateUppercaseConverter implements TypeConverter<String> {
        private PrivateUppercaseConverter() {}

        @Override public String convert(String raw) {
            return raw.toUpperCase(java.util.Locale.ROOT);
        }
    }

    @Command(name = "private-converter")
    static class PrivateConverterCmd implements Runnable {
        @Option(names = "--value", converter = PrivateUppercaseConverter.class)
        String value;

        @Override public void run() {}
    }

    @Test
    void privateNoArgConverterClassCanBeInstantiated() {
        PrivateConverterCmd cmd = new PrivateConverterCmd();

        RunResult result = FemtoCli.runCaptured(cmd, "--value=hello");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("HELLO", cmd.value);
    }

    private static final class PrivateAcceptingVerifier implements Verifier<String> {
        private PrivateAcceptingVerifier() {}

        @Override public void verify(String value) throws VerifierException {
            if (!"accepted".equals(value)) throw new VerifierException("wrong test input");
        }
    }

    @Command(name = "private-verifier")
    static class PrivateVerifierCmd implements Runnable {
        @Option(names = "--value", verifier = PrivateAcceptingVerifier.class)
        String value;

        @Override public void run() {}
    }

    @Test
    void privateNoArgVerifierClassCanBeInstantiated() {
        PrivateVerifierCmd cmd = new PrivateVerifierCmd();

        RunResult result = FemtoCli.runCaptured(cmd, "--value=accepted");

        assertEquals(0, result.exitCode(), result.err());
        assertEquals("accepted", cmd.value);
    }

    @Command(name = "constructors", subcommands = ThrowingConstructorChild.class)
    static class ConstructorRootCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "explode")
    static class ThrowingConstructorChild implements Runnable {
        ThrowingConstructorChild() {
            throw new IllegalStateException("constructor boom");
        }

        @Override public void run() {}
    }

    @Test
    void selectedSubcommandConstructorFailureReportsActualCause() {
        RunResult result = FemtoCli.runCaptured(new ConstructorRootCmd(), "explode");

        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("constructor boom"), result.err());
        assertFalse(result.err().trim().equals("Error: null"), result.err());
    }

    static final AtomicInteger UNSELECTED_CHILD_CONSTRUCTIONS = new AtomicInteger();

    @Command(name = "hint-root", subcommands = HintChild.class)
    static class HintRootCmd implements Runnable {
        @Option(names = "--known")
        String known;

        @Override public void run() {}
    }

    @Command(name = "hint-child")
    public static class HintChild implements Runnable {
        public HintChild() {
            UNSELECTED_CHILD_CONSTRUCTIONS.incrementAndGet();
        }

        @Override public void run() {}
    }

    private static RunResult runMixedStyleAgent(Object root, String... argv) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder()
                .alertOnMixedStyleInAgent(true)
                .runAgent(root, new PrintStream(out), new PrintStream(err), argv);
        return new RunResult(out.toString(), err.toString(), exit);
    }

    @Test
    void mixedStyleErrorHintDoesNotConstructUnselectedSubcommands() {
        UNSELECTED_CHILD_CONSTRUCTIONS.set(0);

        RunResult result = runMixedStyleAgent(new HintRootCmd(), "--not-an-option");

        assertEquals(2, result.exitCode(), result.err());
        assertEquals(0, UNSELECTED_CHILD_CONSTRUCTIONS.get(),
                "an error-message hint must not execute application constructors");
    }

    @Command(name = "private-hint-root", subcommands = PrivateHintChild.class)
    static class PrivateHintRootCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "start")
    static class PrivateHintChild implements Runnable {
        @Option(names = "--secret")
        String secret;

        PrivateHintChild() {}

        @Override public void run() {}
    }

    @Test
    void mixedStyleHintIncludesOptionsOfNormallyInstantiablePrivateChild() {
        RunResult result = runMixedStyleAgent(new PrivateHintRootCmd(), "start --secret=value");

        assertEquals(2, result.exitCode(), result.err());
        assertTrue(result.err().contains("start,--secret=value"), result.err());
    }

    static class NoNoArgRoot implements Runnable {
        NoNoArgRoot(String required) {}

        @Override public void run() {}
    }

    @Test
    void classRootWithoutNoArgConstructorHasControlledDiagnostic() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(NoNoArgRoot.class));

        assertTrue(failure.getMessage().contains("Cannot instantiate root"), failure.getMessage());
        assertNotNull(failure.getCause());
    }

    static abstract class AbstractRoot implements Runnable {}

    @Test
    void abstractClassRootHasControlledDiagnostic() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(AbstractRoot.class));

        assertTrue(failure.getMessage().contains("Cannot instantiate root"), failure.getMessage());
        assertNotNull(failure.getCause());
    }

    @Command(name = "non-static-root", subcommands = NonStaticRoot.NonStaticChild.class)
    static class NonStaticRoot implements Runnable {
        @Command(name = "inner")
        class NonStaticChild implements Runnable {
            @Override public void run() {}
        }

        @Override public void run() {}
    }

    @Test
    void nonStaticInnerSubcommandReturnsErrorInsteadOfEscaping() {
        RunResult result = FemtoCli.runCaptured(new NonStaticRoot(), "inner");

        assertNotNull(result);
        assertEquals(1, result.exitCode());
        assertFalse(result.err().isBlank());
    }

    @Command(name = "private-root")
    private static final class PrivateRootCmd implements Runnable {
        private PrivateRootCmd() {}

        @Override public void run() {}
    }

    @Test
    void privateNoArgRootConstructorIsSupported() {
        RunResult result = FemtoCli.runCaptured(PrivateRootCmd.class);
        assertEquals(0, result.exitCode(), result.err());
    }

    @Test
    void cliModuleResolvesInJavaBaseOnlyRuntime() throws Exception {
        Path moduleClasses = Path.of("target", "classes").toAbsolutePath();
        Path probeJar = Files.createTempFile(Path.of("target"), "round3-module-", ".jar");
        try {
            try (JarOutputStream jar = new JarOutputStream(Files.newOutputStream(probeJar))) {
                jar.putNextEntry(new JarEntry("me/bechberger/femtocli/FemtoCli.class"));
                jar.write(Files.readAllBytes(moduleClasses.resolve("me/bechberger/femtocli/FemtoCli.class")));
                jar.closeEntry();
                jar.putNextEntry(new JarEntry("me/bechberger/femtocli/annotations/Command.class"));
                jar.write(Files.readAllBytes(moduleClasses.resolve("me/bechberger/femtocli/annotations/Command.class")));
                jar.closeEntry();
                jar.putNextEntry(new JarEntry("module-info.class"));
                jar.write(Files.readAllBytes(moduleClasses.resolve("module-info.class")));
                jar.closeEntry();
            }
            String java = Path.of(System.getProperty("java.home"), "bin", "java").toString();
            Process process = new ProcessBuilder(java, "--limit-modules", "java.base,me.bechberger.util.femtocli",
                    "--module-path", probeJar.toString(),
                    "--describe-module", "me.bechberger.util.femtocli")
                    .redirectErrorStream(true)
                    .start();
            String diagnostic;
            try (InputStream input = process.getInputStream()) {
                diagnostic = new String(input.readNBytes(4096), StandardCharsets.UTF_8);
            }
            int exit = process.waitFor();

            assertEquals(0, exit, "the base-only CLI module should resolve: " + diagnostic);
        } finally {
            Files.deleteIfExists(probeJar);
        }
    }

    @Test
    void malformedAgentInputIsNullAndEncodingSafe() {
        assertThrows(IllegalArgumentException.class, () -> FemtoCli.toArgv(null));
        assertThrows(IllegalArgumentException.class, () -> FemtoCli.toArgv("bad\\q"));
        String utf8 = "päd😀";
        assertArrayEquals(new String[]{utf8}, FemtoCli.toArgv(utf8));
        assertEquals(utf8, new String(utf8.getBytes(StandardCharsets.UTF_8), StandardCharsets.UTF_8));
    }
}

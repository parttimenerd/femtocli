package me.bechberger.femtocli.regression;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Deterministic source-level reproducers for defects in the tests themselves. */
class SuiteDefectReproducerTest {

    private static String methodBody(String className, String methodName) throws IOException {
        String source = Files.readString(Path.of("src/test/java/me/bechberger/femtocli", className + ".java"));
        int signature = source.indexOf("void " + methodName + "(");
        assertTrue(signature >= 0, () -> "missing test method " + className + "#" + methodName);
        int nextTest = source.indexOf("@Test", signature);
        int nextParameterized = source.indexOf("@ParameterizedTest", signature);
        int end = source.length();
        if (nextTest >= 0) end = nextTest;
        if (nextParameterized >= 0) end = Math.min(end, nextParameterized);
        return source.substring(signature, end);
    }

    @Test
    void emptyNamesTestRequiresFailureAndAMeaningfulDiagnostic() throws IOException {
        String body = methodBody("NewBugReproTest", "emptyOptionNamesArrayThrowsMeaningful");
        assertFalse(body.contains("If it doesn't throw, that's also fine"),
                "The regression test explicitly accepts silent success");
        assertTrue(body.contains("assertThrows") || body.contains("assertThatThrownBy")
                        || (body.contains("assertEquals(1, result.exitCode()") && body.contains("result.err()")),
                "The regression test must require a meaningful configuration failure (exception or exit 1 with a diagnostic)");
    }

    @Test
    void exactArityTestUsesOneOccurrenceRatherThanRepeatedSingleValues() throws IOException {
        String body = methodBody("RangeParsingValidationTest", "validRangeSingleValue");
        assertFalse(body.contains("--opt=a\", \"--opt=b"),
                "Five occurrences do not exercise five values within one arity=5 occurrence");
        assertTrue(body.contains("split") || body.contains("split ="),
                "The positive fixture should put five values in one occurrence using a literal delimiter");
    }

    @Test
    void floatOverflowTestActuallyDeclaresAFloat() throws IOException {
        String body = methodBody("FemtoCliTest", "floatOverflowReturns2");
        assertTrue(body.matches("(?s).*\\bfloat\\s+val\\b.*"),
                "The test named floatOverflowReturns2 currently declares an int and repeats int-overflow coverage");
    }

    @Test
    void synchronizedSpecTestActuallyRunsConcurrently() throws IOException {
        String body = methodBody("SpecInjectionTest", "specInjectionIsSafeUnderSynchronizedConcurrentRuns");
        assertTrue(body.contains("new Thread") || body.contains("Executor")
                        || body.contains("CompletableFuture") || body.contains("CountDownLatch"),
                "Two sequential calls cannot establish the concurrency claim in this test's name");
    }

    @Test
    void subcommandVersionTestChecksTheDisplayedVersion() throws IOException {
        String body = methodBody("FemtoCliTest", "versionInSubcommandShowsRootVersion");
        assertTrue(body.contains("res.out()") && body.contains("1.2.3"),
                "The test only checks exit zero, so arbitrary/no version output would pass");
    }

    @Test
    void durationInvalidFormatTestChecksEachExceptionMessage() throws IOException {
        String body = methodBody("FemtoCliUtilTest", "testParseDurationInvalidFormat");
        assertTrue(body.contains("getMessage"),
                "The distinct expected texts are assertThrows failure labels, not exception-message assertions");
    }

    @Test
    void booleanReproTestsInspectParsedFields() throws IOException {
        for (String method : new String[]{"parsesBoxedBooleanWithExplicitValue",
                "parsesPrimitiveBooleanAsFlag", "parsesPrimitiveBooleanWithExplicitValue"}) {
            String body = methodBody("FemtoCliBooleanParsingReproTest", method);
            assertTrue(body.contains("cmd.") || body.contains("command."),
                    () -> method + " only checks exit zero and never observes the parsed boolean");
        }
    }

    @Test
    void shortVersionAfterEndOfOptionsChecksPositionalBinding() throws IOException {
        String body = methodBody("NewBugReproTest", "shortVersionAfterEndOfOptionsMarkerShouldBePositional");
        assertTrue(body.contains("cmd.args") && body.contains("unknown"),
                "Both positional handling and an accidental version action return zero; check data and output");
    }

    @Test
    void agentArgvTestsInspectParsedFields() throws IOException {
        for (String method : new String[]{"runAgent_argv_basicOptionsParsed", "runAgent_argv_splitFilterDispatch_patternWorks"}) {
            String body = methodBody("AgentArgsTest", method);
            assertTrue(body.contains("stringVal") || body.contains("intVal") || body.contains("boolVal"),
                    () -> method + " discards the parsed command and checks only exit zero");
        }
    }

    @Test
    void convertedBooleanMissingValueTestRequiresTheSpecificUsageError() throws IOException {
        String body = methodBody("BooleanOptionConverterTest", "missingValueFails");
        assertTrue(body.contains("assertEquals(2") || body.contains("isEqualTo(2)"),
                "Any nonzero execution/configuration failure currently satisfies this test");
        assertTrue(body.contains("Missing value for option: --turn"),
                "The test should check the exact missing-operand diagnostic");
    }

    @Test
    void captureThreadSafetyTestUsesBoundedWaits() throws IOException {
        String body = methodBody("CodeReviewBugReproTest", "captureExecuteThreadSafety");
        assertTrue(body.contains("assertTimeout") || body.contains("TimeUnit"),
                "Unbounded latch waits convert a regression into a hung test JVM rather than a useful failure");
    }
}

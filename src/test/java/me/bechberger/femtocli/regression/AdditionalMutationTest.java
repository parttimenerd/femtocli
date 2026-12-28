package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Small boundary controls from a second review of likely one-token mutants. */
class AdditionalMutationTest {
    @Command(name = "space-split")
    static class SpaceSplitCmd implements Runnable {
        @Option(names = "--items", split = " ") String[] items;
        @Override public void run() {}
    }

    @Test
    void documentedSpaceDelimiterIsNotTreatedAsEmpty() {
        SpaceSplitCmd cmd = new SpaceSplitCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--items=a b c");
        assertEquals(0, result.exitCode(), result.err());
        assertArrayEquals(new String[]{"a", "b", "c"}, cmd.items);
    }

    @Command(name = "explicit-trailing")
    static class ExplicitTrailingCmd implements Runnable {
        @Option(names = "--items", split = ",") List<String> items;
        @Override public void run() {}
    }

    @Test
    void explicitSplitValuePreservesTrailingEmptyElement() {
        ExplicitTrailingCmd cmd = new ExplicitTrailingCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--items=a,");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("a", ""), cmd.items);
    }

    @Command(name = "array-trailing-default")
    static class ArrayTrailingDefaultCmd implements Runnable {
        @Option(names = "--items", split = ",", defaultValue = "a,") String[] items;
        @Override public void run() {}
    }

    @Test
    void arrayDefaultSplitPreservesTrailingEmptyElement() {
        ArrayTrailingDefaultCmd cmd = new ArrayTrailingDefaultCmd();
        RunResult result = FemtoCli.runCaptured(cmd);
        assertEquals(0, result.exitCode(), result.err());
        assertArrayEquals(new String[]{"a", ""}, cmd.items);
    }

    @Command(name = "agent-equals")
    static class AgentEqualsCmd implements Runnable {
        @Option(names = "--text") String text;
        @Override public void run() {}
    }

    @Test
    void bareAgentOptionUsesFirstEqualsAsNameValueSeparator() {
        AgentEqualsCmd cmd = new AgentEqualsCmd();
        RunResult result = FemtoCli.runAgentCaptured(cmd, "text=a=b");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("a=b", cmd.text);
    }

    @Command(name = "primitive-converter")
    static class PrimitiveConverterCmd implements Runnable {
        @Option(names = "--active") boolean active;
        @Override public void run() {}
    }

    @Test
    void primitiveOnlyRegisteredBooleanConverterStillRequiresAnOperand() {
        PrimitiveConverterCmd cmd = new PrimitiveConverterCmd();
        RunResult result = FemtoCli.builder().registerType(boolean.class, "on"::equals)
                .runCaptured(cmd, "--active");
        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("Missing value for option: --active"), result.err());
    }

    @Command(name = "array-parent", subcommands = ArrayParentChild.class)
    static class ArrayParentCmd implements Runnable {
        @Option(names = "--tag") String[] tags;
        @Parameters(index = "0..*") List<String> files;
        @Override public void run() {}
    }

    @Command(name = "child")
    static class ArrayParentChild implements Runnable {
        @Override public void run() {}
    }

    @Test
    void arrayValuesOnBothSidesOfParentPositionalMergeInOrder() {
        ArrayParentCmd cmd = new ArrayParentCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--tag", "a", "file1", "--tag", "b");
        assertEquals(0, result.exitCode(), result.err());
        assertArrayEquals(new String[]{"a", "b"}, cmd.tags);
        assertEquals(List.of("file1"), cmd.files);
    }

    @Command(name = "required-prevents")
    static class RequiredPreventsCmd implements Runnable {
        @Option(names = "--file", required = true, prevents = "--quiet") String file;
        @Option(names = "--quiet") boolean quiet;
        @Override public void run() {}
    }

    @Test
    void preventsMetadataDoesNotDisableRequiredValidation() {
        RunResult result = FemtoCli.runCaptured(new RequiredPreventsCmd());
        assertEquals(2, result.exitCode());
        assertTrue(result.err().contains("Missing required option: --file"), result.err());
    }

    @Command(name = "unbounded-overlap")
    static class UnboundedOverlapCmd implements Runnable {
        @Parameters(index = "0..*") List<String> values;
        @Parameters(index = "1") String second;
        @Override public void run() {}
    }

    @Test
    void explicitlyUnboundedRangeOverlapsFollowingParameter() {
        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new UnboundedOverlapCmd(), "a", "b"));
        assertTrue(error.getMessage().contains("Overlapping @Parameters index"), error.getMessage());
    }

    @Command(name = "blank-range")
    static class BlankRangeCmd implements Runnable {
        @Parameters(arity = " ") String value;
        @Override public void run() {}
    }

    @Test
    void whitespaceOnlyArityIsNotSilentlyIgnored() {
        assertThrows(IllegalArgumentException.class, () -> FemtoCli.runCaptured(new BlankRangeCmd(), "x"));
    }

    @Command(name = "wrap-at-eighty-one")
    static class SynopsisEightyOneCmd implements Runnable {
        @Option(names = "--a") String a;
        @Option(names = "--b") String b;
        @Option(names = "--c") String c;
        @Option(names = "--d") String d;
        @Option(names = "--e") String e;
        @Override public void run() {}
    }

    @Test
    void synopsisLiteralAlsoWrapsAfterEightyColumns() {
        RunResult result = FemtoCli.runCaptured(new SynopsisEightyOneCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        String first = result.out().lines().findFirst().orElseThrow();
        assertTrue(first.startsWith("Usage: wrap-at-eighty-one"), result.out());
        assertTrue(first.length() <= 80, () -> "unwrapped 81-column synopsis: " + first);
        assertTrue(result.out().contains("--e=<e>"), result.out());
    }

    @Command(name = "c")
    static class LongSynopsisCmd implements Runnable {
        @Option(names = "--long-a") String a;
        @Option(names = "--long-b") String b;
        @Option(names = "--long-c") String c;
        @Option(names = "--long-d") String d;
        @Option(names = "--long-e") String e;
        @Option(names = "--long-f") String f;
        @Option(names = "--long-g") String g;
        @Option(names = "--long-h") String h;
        @Option(names = "--long-i") String i;
        @Option(names = "--long-j") String j;
        @Override public void run() {}
    }

    @Test
    void multiLineSynopsisRetainsSpacesBetweenEveryOptionToken() {
        RunResult result = FemtoCli.runCaptured(new LongSynopsisCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertFalse(result.out().contains("][--"), result.out());
        assertTrue(result.out().contains("--long-j=<j>"), result.out());
    }

    @Command(name = "no-default-placeholder")
    static class NoDefaultPlaceholderCmd implements Runnable {
        @Option(names = "--x", description = "Default: ${DEFAULT-VALUE}") String x;
        @Override public void run() {}
    }

    @Test
    void absentDefaultPlaceholderStillRendersNone() {
        RunResult result = FemtoCli.runCaptured(new NoDefaultPlaceholderCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(result.out().contains("Default: none"), result.out());
    }
}

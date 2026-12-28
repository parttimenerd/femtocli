package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.CommandConfig;
import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.Spec;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.IgnoreOptions;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Additional assertions added after the round-13 hand-mutation run. */
class MutationRegressionTest {

    @Command(name = "separate-true")
    static class SeparateTrueCmd implements Runnable {
        @Option(names = "--flag")
        boolean flag;
        @Parameters(index = "0..*")
        List<String> positionals;
        @Override public void run() {}
    }

    @Test
    void separateTrueTokenAfterBooleanFlagIsConsumed() {
        SeparateTrueCmd cmd = new SeparateTrueCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--flag", "true", "payload");
        assertEquals(0, result.exitCode(), result.err());
        assertTrue(cmd.flag);
        assertEquals(List.of("payload"), cmd.positionals);
    }

    @Command(name = "trailing-default")
    static class TrailingDefaultCmd implements Runnable {
        @Option(names = "--items", split = ",", defaultValue = "a,")
        List<String> items;
        @Override public void run() {}
    }

    @Test
    void defaultListSplitPreservesTrailingEmptySegment() {
        TrailingDefaultCmd cmd = new TrailingDefaultCmd();
        RunResult result = FemtoCli.runCaptured(cmd);
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(List.of("a", ""), cmd.items);
    }

    @Command(name = "wrap-boundary")
    static class WrapBoundaryCmd implements Runnable {
        @Option(names = "--x", description =
                "123456789 123456789 123456789 123456789 123456789 123456789 x")
        String x;
        @Override public void run() {}
    }

    @Test
    void helpWrapUsesDocumentedEightyColumnBoundary() {
        RunResult result = FemtoCli.runCaptured(new WrapBoundaryCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        String optionLine = result.out().lines()
                .filter(line -> !line.startsWith("Usage:") && line.contains("--x=<x>"))
                .findFirst().orElseThrow();
        assertEquals(80, optionLine.length(), () -> "unexpected wrapping:\n" + result.out());
        assertTrue(optionLine.endsWith(" x"), () -> "the final description column was wrapped early:\n" + result.out());
    }

    @Test
    void commandConfigCopyPreservesEverySetting() {
        CommandConfig original = new CommandConfig();
        original.emptyLineAfterUsage = true;
        original.emptyLineAfterDescription = true;
        original.mixinStandardHelpOptions = false;
        original.showDefaultValuesInHelp = false;
        original.defaultValueHelpTemplate = " custom ${DEFAULT-VALUE}";
        original.defaultValueOnNewLine = true;
        original.version = "round13";
        original.suggestSimilarOptions = false;
        original.similarOptionsSuggestionTemplate = "near ${SUGGESTION}";
        original.helpExitCode = 73;
        original.usageErrorsToStdout = true;
        original.showUsageOnError = false;
        original.alertOnMixedStyleInAgent = true;

        CommandConfig copy = original.copy();
        assertTrue(copy.emptyLineAfterUsage);
        assertTrue(copy.emptyLineAfterDescription);
        assertFalse(copy.mixinStandardHelpOptions);
        assertFalse(copy.showDefaultValuesInHelp);
        assertEquals(" custom ${DEFAULT-VALUE}", copy.defaultValueHelpTemplate);
        assertTrue(copy.defaultValueOnNewLine);
        assertEquals("round13", copy.version);
        assertFalse(copy.suggestSimilarOptions);
        assertEquals("near ${SUGGESTION}", copy.similarOptionsSuggestionTemplate);
        assertEquals(73, copy.helpExitCode);
        assertTrue(copy.usageErrorsToStdout);
        assertFalse(copy.showUsageOnError);
        assertTrue(copy.alertOnMixedStyleInAgent);
    }

    @Command(name = "required-default")
    static class RequiredDefaultCmd implements Runnable {
        @Option(names = "--token", required = true, defaultValue = "configured")
        String token;
        @Override public void run() {}
    }

    @Test
    void requiredOptionDefaultSatisfiesRequiredness() {
        RequiredDefaultCmd cmd = new RequiredDefaultCmd();
        RunResult result = FemtoCli.runCaptured(cmd);
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("configured", cmd.token);
    }

    @IgnoreOptions(include = "--value", exclude = "--value")
    static class IncludeWinsCmd implements Runnable {
        @Option(names = "--value")
        String value;
        @Override public void run() {}
    }

    @Test
    void includeWinsWhenAnOptionIsBothIncludedAndExcluded() {
        IncludeWinsCmd cmd = new IncludeWinsCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--value=kept");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("kept", cmd.value);
    }

    @Command(name = "required-flag")
    static class RequiredFlagCmd implements Runnable {
        @Option(names = "--force", required = true)
        boolean force;
        @Override public void run() {}
    }

    @Test
    void requiredBooleanSynopsisIsNotBracketed() {
        RunResult result = FemtoCli.runCaptured(new RequiredFlagCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("Usage: required-flag [-hV] --force", result.out().lines().findFirst().orElseThrow());
    }

    @Command(name = "default-new-line")
    static class DefaultNewLineCmd implements Runnable {
        @Option(names = "--x", description = "Work", defaultValue = "out", defaultValueOnNewLine = true)
        String x;
        @Override public void run() {}
    }

    @Test
    void shortOptionDefaultOnNewLineIsActuallyOnAContinuationLine() {
        RunResult result = FemtoCli.runCaptured(new DefaultNewLineCmd(), "--help");
        assertEquals(0, result.exitCode(), result.err());
        List<String> lines = result.out().lines().toList();
        int option = lines.indexOf(lines.stream()
                .filter(line -> !line.startsWith("Usage:") && line.contains("--x=<x>"))
                .findFirst().orElseThrow());
        assertEquals("      --x=<x>      Work", lines.get(option));
        assertEquals("                   (default out)", lines.get(option + 1));
    }

    @Command(name = "unlisted-child")
    static class UnlistedChildCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "bad-default-membership", subcommands = RequiredFlagCmd.class,
            defaultSubcommand = UnlistedChildCmd.class)
    static class BadDefaultMembershipCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void defaultSubcommandOutsideNonEmptySubcommandListIsRejected() {
        IllegalArgumentException error = org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> FemtoCli.runCaptured(new BadDefaultMembershipCmd(), "payload"));
        assertTrue(error.getMessage().contains("must be listed in subcommands"), error.getMessage());
    }

    @Command(name = "parent-root", subcommands = DirectParentMid.class)
    static class DirectParentRoot implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "parent-mid", subcommands = DirectParentLeaf.class)
    static class DirectParentMid implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "parent-leaf")
    static class DirectParentLeaf implements Runnable {
        Spec spec;
        @Override public void run() {
            spec.out().println(spec.getParent().getClass().getSimpleName()
                    + "|" + (spec.getParent() == spec.getParent(DirectParentMid.class)));
        }
    }

    @Test
    void getParentReturnsImmediateParentInsteadOfRoot() {
        DirectParentRoot root = new DirectParentRoot();
        RunResult result = FemtoCli.runCaptured(root, "parent-mid", "parent-leaf");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals("DirectParentMid|true", result.out().trim());
    }
}

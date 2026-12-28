package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.CommandConfig;
import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.TypeConverter;
import me.bechberger.femtocli.Verifier;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.math.BigDecimal;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.fail;

/** Round 17: independent models, metamorphic checks, and help/agent round trips. */
class FreeFormTest {

    private static CommandConfig quietConfig() {
        CommandConfig config = new CommandConfig();
        config.mixinStandardHelpOptions = false;
        config.showUsageOnError = false;
        return config;
    }

    private static RunResult run(Object command, String... args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().commandConfig(quietConfig())
                .run(command, new PrintStream(out), new PrintStream(err), args);
        return new RunResult(out.toString(), err.toString(), exit);
    }

    private static RunResult runAgent(Object command, String args) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().commandConfig(quietConfig())
                .runAgent(command, new PrintStream(out), new PrintStream(err), FemtoCli.toArgv(args));
        return new RunResult(out.toString(), err.toString(), exit);
    }

    @Command(name = "grammar", mixinStandardHelpOptions = false)
    static class GrammarCmd implements Runnable {
        @Option(names = "--alpha") String alpha;
        @Option(names = "--flag") boolean flag;
        @Parameters(index = "0..*") List<String> rest;
        @Override public void run() {}
    }

    private record GrammarOutcome(int exit, String alpha, boolean flag, List<String> rest) {}

    /** Exhausts 4,680 short direct-argv lines against an independent parser model. */
    @Test
    void smallDirectGrammarMatchesReferenceModel() {
        String[] alphabet = {"a", "b", "--alpha=x", "--alpha=", "--flag", "--flag=false", "--", "--unknown"};
        List<String> failures = new ArrayList<>();
        int cases = 0;
        for (int length = 0; length <= 4; length++) {
            int combinations = (int) Math.pow(alphabet.length, length);
            for (int encoded = 0; encoded < combinations; encoded++) {
                int n = encoded;
                String[] args = new String[length];
                for (int i = length - 1; i >= 0; i--) {
                    args[i] = alphabet[n % alphabet.length];
                    n /= alphabet.length;
                }
                GrammarOutcome expected = reference(args);
                GrammarCmd cmd = new GrammarCmd();
                RunResult result = run(cmd, args);
                GrammarOutcome actual = new GrammarOutcome(result.exitCode(), cmd.alpha, cmd.flag, cmd.rest);
                boolean mismatch = expected.exit() != actual.exit()
                        || (expected.exit() == 0 && !expected.equals(actual));
                if (mismatch && failures.size() < 5) {
                    failures.add(Arrays.toString(args) + " expected=" + expected + " actual=" + actual);
                }
                cases++;
            }
        }
        assertEquals(4681, cases);
        assertTrue(failures.isEmpty(), () -> String.join("\n", failures));
    }

    private static GrammarOutcome reference(String[] args) {
        String alpha = null;
        boolean flag = false;
        List<String> rest = new ArrayList<>();
        boolean options = true;
        for (String token : args) {
            if (options && "--".equals(token)) {
                options = false;
            } else if (options && token.startsWith("--alpha=")) {
                alpha = token.substring("--alpha=".length());
            } else if (options && "--flag".equals(token)) {
                flag = true;
            } else if (options && "--flag=false".equals(token)) {
                flag = false;
            } else if (options && token.startsWith("-")) {
                return new GrammarOutcome(2, alpha, flag, rest);
            } else {
                rest.add(token);
            }
        }
        return new GrammarOutcome(0, alpha, flag, rest);
    }

    @Command(name = "permutation", mixinStandardHelpOptions = false)
    static class PermutationCmd implements Runnable {
        @Option(names = "--alpha") String alpha;
        @Option(names = "--count") int count;
        @Option(names = "--flag") boolean flag = true;
        @Parameters(index = "0..*") List<String> rest;
        @Override public void run() {}
    }

    @Test
    void permutingIndependentOptionsDoesNotChangeResult() {
        String[][] occurrences = {{"--alpha=A"}, {"--count=3"}, {"--flag=false"}};
        int[][] orders = {{0, 1, 2}, {0, 2, 1}, {1, 0, 2}, {1, 2, 0}, {2, 0, 1}, {2, 1, 0}};
        for (int[] order : orders) {
            PermutationCmd cmd = new PermutationCmd();
            List<String> args = new ArrayList<>();
            for (int index : order) args.add(occurrences[index][0]);
            args.add("p");
            args.add("q");
            RunResult result = run(cmd, args.toArray(String[]::new));
            assertEquals(0, result.exitCode(), result.err());
            assertEquals("A", cmd.alpha);
            assertEquals(3, cmd.count);
            assertEquals(false, cmd.flag);
            assertEquals(List.of("p", "q"), cmd.rest);
        }
    }

    @Test
    void addingEndOfOptionsBeforeOrdinaryPositionalsDoesNotChangeThem() {
        String[][] argv = {
                {"--alpha=A", "--flag=false", "p", "q"},
                {"--alpha=A", "--flag=false", "--", "p", "q"},
                {"--alpha=A", "--flag=false", "p", "--", "q"}
        };
        for (String[] args : argv) {
            PermutationCmd cmd = new PermutationCmd();
            RunResult result = run(cmd, args);
            assertEquals(0, result.exitCode(), result.err());
            assertEquals("A", cmd.alpha);
            assertEquals(false, cmd.flag);
            assertEquals(List.of("p", "q"), cmd.rest, Arrays.toString(args));
        }
    }

    @Test
    void bareAndDashedAgentSpellingsHaveIdenticalValidGrammarResults() {
        String[][] pairs = {
                {"alpha=x", "--alpha=x"},
                {"alpha=", "--alpha="},
                {"flag", "--flag"},
                {"flag=false", "--flag=false"},
                {"alpha=x,flag,p,q", "--alpha=x,--flag,p,q"},
                {"p,alpha=x,q,flag=false", "p,--alpha=x,q,--flag=false"}
        };
        for (String[] pair : pairs) {
            GrammarCmd bare = new GrammarCmd();
            GrammarCmd dashed = new GrammarCmd();
            RunResult bareResult = runAgent(bare, pair[0]);
            RunResult dashedResult = runAgent(dashed, pair[1]);
            assertEquals(dashedResult.exitCode(), bareResult.exitCode(), pair[0]);
            assertEquals(dashed.alpha, bare.alpha, pair[0]);
            assertEquals(dashed.flag, bare.flag, pair[0]);
            assertEquals(dashed.rest, bare.rest, pair[0]);
        }
    }

    @Command(name = "aliases", mixinStandardHelpOptions = false)
    static class AliasCmd implements Runnable {
        @Option(names = {"-a", "--alpha"}) String value;
        @Parameters(index = "0", arity = "0..1") String rest;
        @Override public void run() {}
    }

    @Test
    void everyDeclaredAliasBindsTheSameFieldWithoutPositionalDrift() {
        String[][] directForms = {{"-a=x"}, {"--alpha=x"}, {"-a", "x"}, {"--alpha", "x"}};
        for (String[] form : directForms) {
            for (boolean positionalFirst : new boolean[]{false, true}) {
                AliasCmd cmd = new AliasCmd();
                List<String> args = new ArrayList<>();
                if (positionalFirst) args.add("p");
                args.addAll(Arrays.asList(form));
                if (!positionalFirst) args.add("p");
                RunResult result = run(cmd, args.toArray(String[]::new));
                assertEquals(0, result.exitCode(), args + ": " + result.err());
                assertEquals("x", cmd.value, args.toString());
                assertEquals("p", cmd.rest, args.toString());
            }
        }
        for (String agentArgs : new String[]{"a=x,p", "alpha=x,p", "p,a=x", "p,alpha=x"}) {
            AliasCmd cmd = new AliasCmd();
            RunResult result = runAgent(cmd, agentArgs);
            assertEquals(0, result.exitCode(), agentArgs + ": " + result.err());
            assertEquals("x", cmd.value, agentArgs);
            assertEquals("p", cmd.rest, agentArgs);
        }
    }

    private static String encodeAgentToken(String token) {
        StringBuilder encoded = new StringBuilder();
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '\\' || c == ',' || c == '=') encoded.append('\\');
            encoded.append(c);
        }
        return encoded.toString();
    }

    @Test
    void escapingDirectArgvIntoAgentFormPreservesOrdinaryInvocations() {
        List<String[]> invocations = List.of(
                new String[]{"--alpha=a,b", "p\\q", "x y"},
                new String[]{"--flag=false", "plain"},
                new String[]{"p", "--alpha=x=y", "q"},
                new String[]{"--alpha", "x y", "p\\q"},
                new String[]{"--alpha=", "--flag", "a,b"});
        for (String[] directArgs : invocations) {
            GrammarCmd direct = new GrammarCmd();
            GrammarCmd agent = new GrammarCmd();
            RunResult expected = run(direct, directArgs);
            String agentArgs = Arrays.stream(directArgs).map(FreeFormTest::encodeAgentToken)
                    .reduce((a, b) -> a + "," + b).orElse("");
            RunResult actual = runAgent(agent, agentArgs);
            assertEquals(expected.exitCode(), actual.exitCode(), agentArgs);
            assertEquals(direct.alpha, agent.alpha, agentArgs);
            assertEquals(direct.flag, agent.flag, agentArgs);
            assertEquals(direct.rest, agent.rest, agentArgs);
        }
    }

    /** Round-trips encoded ordinary data through the public agent tokenizer. */
    @Test
    void agentTokenizerRoundTripsSmallEncodedValues() {
        List<String> values = List.of("a", " a ", "a b", "a,b", "a=b", "a\\b", "=", "\\", ",",
                " leading", "trailing ", "two  spaces", "line\nbreak", "界🌍", "a,b=c\\d");
        for (String value : values) {
            StringBuilder encoded = new StringBuilder("'");
            for (int i = 0; i < value.length(); i++) {
                char c = value.charAt(i);
                if (c == '\\' || c == ',' || c == '=') encoded.append('\\');
                encoded.append(c);
            }
            encoded.append("'");
            String[] decoded = FemtoCli.toArgv(encoded.toString());
            assertEquals(1, decoded.length, encoded.toString());
            assertEquals(value, decoded[0], encoded.toString());
        }
    }

    @Command(name = "replay", mixinStandardHelpOptions = false)
    static class HelpReplayCmd implements Runnable {
        @Option(names = "--required", required = true, paramLabel = "R") String required;
        @Option(names = "--optional", paramLabel = "O") String optional;
        @Option(names = "--verbose") boolean verbose;
        @Parameters(index = "0", paramLabel = "I") String input;
        @Parameters(index = "1", arity = "0..1", paramLabel = "E") String extra;
        @Override public void run() {}
    }

    private static String[] examplesFromUsage(String usage, String commandName, boolean agent) {
        String firstLine = usage.lines().filter(line -> line.startsWith("Usage: ")).findFirst().orElseThrow();
        String synopsis = firstLine.substring("Usage: ".length() + commandName.length() + 1);
        String[] rawTokens = (agent ? synopsis.replace(",", " ") : synopsis).trim().split(" +");
        List<String> args = new ArrayList<>();
        int value = 0;
        for (String raw : rawTokens) {
            String token = raw.replace("[", "").replace("]", "");
            if (token.isEmpty() || token.equals("-hV") || token.equals("hV") || token.equals("COMMAND")) continue;
            if (token.contains("=<")) token = token.replaceFirst("=<[^>]*>", "=value" + value++);
            else if (token.startsWith("<")) token = "positional" + value++;
            args.add(token);
        }
        return args.toArray(String[]::new);
    }

    @Test
    void ordinaryHelpSynopsisCanBeReplayedAsAValidExample() {
        // Standard help is disabled in the generic helper, so render through the public default configuration.
        RunResult help = FemtoCli.runCaptured(new HelpReplayCmd(), "--help");
        assertEquals(0, help.exitCode(), help.err());
        String[] args = examplesFromUsage(help.out(), "replay", false);
        HelpReplayCmd parsed = new HelpReplayCmd();
        RunResult result = run(parsed, args);
        assertEquals(0, result.exitCode(), () -> Arrays.toString(args) + "\n" + result.err());
        assertNotNull(parsed.required);
        assertNotNull(parsed.optional);
        assertTrue(parsed.verbose);
        assertNotNull(parsed.input);
        assertNotNull(parsed.extra);
    }

    @Test
    void agentHelpSynopsisCanBeReplayedAsAValidExample() {
        RunResult help = FemtoCli.runAgentCaptured(new HelpReplayCmd(), "help");
        assertEquals(0, help.exitCode(), help.err());
        String[] args = examplesFromUsage(help.out(), "replay", true);
        // Agent mode uses the advertised bare aliases.
        String agentArgs = String.join(",", args);
        HelpReplayCmd parsed = new HelpReplayCmd();
        RunResult result = runAgent(parsed, agentArgs);
        assertEquals(0, result.exitCode(), () -> agentArgs + "\n" + result.err());
        assertNotNull(parsed.required);
        assertNotNull(parsed.optional);
        assertTrue(parsed.verbose);
        assertNotNull(parsed.input);
        assertNotNull(parsed.extra);
    }

    @Command(name = "extension-failure", mixinStandardHelpOptions = false)
    static class ConverterFailureCmd implements Runnable {
        @Option(names = "--text") String text;
        @Override public void run() {}
    }

    @Test
    void registeredConverterIllegalStateBecomesControlledConversionError() {
        ConverterFailureCmd cmd = new ConverterFailureCmd();
        RunResult result;
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int exit = FemtoCli.builder().commandConfig(quietConfig())
                    .registerType(String.class, new TypeConverter<String>() {
                        @Override public String convert(String value) {
                            throw new IllegalStateException("registered converter exploded");
                        }
                    })
                    .run(cmd, new PrintStream(out), new PrintStream(err), "--text=x");
            result = new RunResult(out.toString(), err.toString(), exit);
        } catch (Throwable failure) {
            fail("Converter failure escaped normal execution handling", failure);
            return;
        }
        // execution failure rule: exit 1, one "Error: <class>: <message>" line, no stack trace (exit 2 is for usage errors)
        assertEquals(1, result.exitCode());
        assertEquals("Error: java.lang.IllegalStateException: registered converter exploded" + System.lineSeparator(),
                result.err());
    }

    public static class BrokenVerifier implements Verifier<String> {
        @Override public void verify(String value) {
            throw new IllegalStateException("class verifier exploded");
        }
    }

    @Command(name = "verifier-failure", mixinStandardHelpOptions = false)
    static class VerifierFailureCmd implements Runnable {
        @Option(names = "--text", verifier = BrokenVerifier.class) String text;
        @Override public void run() {}
    }

    @Test
    void verifierClassIllegalStateBecomesControlledValidationError() {
        RunResult result;
        try {
            result = run(new VerifierFailureCmd(), "--text=x");
        } catch (Throwable failure) {
            fail("Verifier failure escaped normal execution handling", failure);
            return;
        }
        assertEquals(1, result.exitCode());
        assertEquals("Error: java.lang.IllegalStateException: class verifier exploded" + System.lineSeparator(),
                result.err());
    }

    @Command(name = "checked-failure", mixinStandardHelpOptions = false)
    static class CheckedFailureCmd implements java.util.concurrent.Callable<Integer> {
        @Override public Integer call() throws Exception { throw new java.io.IOException("disk gone"); }
    }

    @Test
    void checkedAndUncheckedCommandFailuresShareOneRule() {
        RunResult checked = run(new CheckedFailureCmd());
        assertEquals(1, checked.exitCode());
        assertEquals("Error: java.io.IOException: disk gone" + System.lineSeparator(), checked.err());
    }

    @Test
    void stackTraceOnlyWithTheDebugProperty() {
        String previous = System.getProperty("femtocli.stacktrace");
        try {
            System.setProperty("femtocli.stacktrace", "true");
            RunResult traced = run(new VerifierFailureCmd(), "--text=x");
            assertEquals(1, traced.exitCode());
            assertTrue(traced.err().contains("\tat "), traced.err());
        } finally {
            if (previous == null) System.clearProperty("femtocli.stacktrace");
            else System.setProperty("femtocli.stacktrace", previous);
        }
    }

    @Test
    void registeredConverterIllegalArgumentRemainsAUsageErrorControl() {
        ConverterFailureCmd cmd = new ConverterFailureCmd();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        int exit = FemtoCli.builder().commandConfig(quietConfig())
                .registerType(String.class, value -> { throw new IllegalArgumentException("bad registered text"); })
                .run(cmd, new PrintStream(out), new PrintStream(err), "--text=x");
        assertEquals(2, exit);
        assertTrue(err.toString().contains("bad registered text"), err.toString());
    }

    @CommandLine.Command(name = "pico-extension")
    static class PicoConverterFailureCmd implements Runnable {
        @CommandLine.Option(names = "--text") String text;
        @Override public void run() {}
    }

    @Test
    void picocliContainsUnexpectedConverterFailureAsExecutionErrorControl() {
        PicoConverterFailureCmd cmd = new PicoConverterFailureCmd();
        CommandLine cli = new CommandLine(cmd);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ByteArrayOutputStream err = new ByteArrayOutputStream();
        cli.setOut(new PrintWriter(out, true));
        cli.setErr(new PrintWriter(err, true));
        cli.registerConverter(String.class, value -> { throw new IllegalStateException("pico converter exploded"); });
        int exit = cli.execute("--text=x");
        assertEquals(2, exit, err.toString());
        assertTrue(err.toString().contains("pico converter exploded"), err.toString());
    }

    @Command(name = "durations", mixinStandardHelpOptions = false)
    static class DurationCmd implements Runnable {
        @Option(names = "--duration") Duration duration;
        @Override public void run() {}
    }

    @Test
    void ordinaryDurationCorpusMatchesExactDecimalModel() {
        record Case(String input, String number, long nanosPerUnit) {}
        List<Case> cases = List.of(
                new Case("1.5s", "1.5", 1_000_000_000L),
                new Case(".001ms", ".001", 1_000_000L),
                new Case("+2.5us", "+2.5", 1_000L),
                new Case("-0.25m", "-0.25", 60_000_000_000L),
                new Case("0.000001ms", "0.000001", 1_000_000L),
                new Case("2H", "2", 3_600_000_000_000L),
                new Case("10 s", "10", 1_000_000_000L),
                new Case("1.s", "1.", 1_000_000_000L),
                new Case(".5d", ".5", 86_400_000_000_000L));
        for (Case testCase : cases) {
            DurationCmd cmd = new DurationCmd();
            RunResult result = run(cmd, "--duration=" + testCase.input());
            long expectedNanos = new BigDecimal(testCase.number())
                    .multiply(BigDecimal.valueOf(testCase.nanosPerUnit())).longValueExact();
            assertEquals(0, result.exitCode(), testCase.input() + ": " + result.err());
            assertEquals(Duration.ofNanos(expectedNanos), cmd.duration, testCase.input());
        }
    }

    @Test
    void fractionalDurationRetainsExactDecimalNanoseconds() {
        DurationCmd cmd = new DurationCmd();
        RunResult result = run(cmd, "--duration=2500.01h");
        assertEquals(0, result.exitCode(), result.err());
        assertEquals(Duration.ofNanos(9_000_036_000_000_000L), cmd.duration);
    }

    @Command(name = "void-converter", mixinStandardHelpOptions = false)
    static class VoidConverterCmd implements Runnable {
        @Option(names = "--text", converterMethod = "convert") String text = "keep";
        void convert(String raw) {}
        @Override public void run() {}
    }

    @Test
    void voidConverterMethodIsRejectedInsteadOfErasingTheField() {
        VoidConverterCmd cmd = new VoidConverterCmd();
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(cmd, "--text=x"));
        assertTrue(error.getMessage().contains("Converter result type mismatch"), error.getMessage());
        assertEquals("keep", cmd.text);
    }

    @Command(name = "null-method-converter", mixinStandardHelpOptions = false)
    static class NullMethodConverterCmd implements Runnable {
        @Option(names = "--number", converterMethod = "convert") int number = 7;
        Integer convert(String raw) { return null; }
        @Override public void run() {}
    }

    @Test
    void nullMethodConverterResultForPrimitiveIsAControlledTypeMismatch() {
        NullMethodConverterCmd cmd = new NullMethodConverterCmd();
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(cmd, "--number=1"));
        assertTrue(error.getMessage().contains("Converter result type mismatch"), error.getMessage());
        assertEquals(7, cmd.number);
    }

    @Command(name = "null-registered-converter", mixinStandardHelpOptions = false)
    static class NullRegisteredConverterCmd implements Runnable {
        @Option(names = "--number") int number = 7;
        @Override public void run() {}
    }

    @Test
    void nullRegisteredConverterResultForPrimitiveIsAControlledTypeMismatch() {
        NullRegisteredConverterCmd cmd = new NullRegisteredConverterCmd();
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.builder().registerType(int.class, raw -> null)
                        .runCaptured(cmd, "--number=1"));
        assertTrue(error.getMessage().contains("Converter result type mismatch"), error.getMessage());
        assertEquals(7, cmd.number);
    }

    @Command(name = "status")
    static class DefaultStatusCmd implements java.util.concurrent.Callable<Integer> {
        static DefaultStatusCmd latest;
        @Parameters(index = "0") String target;
        DefaultStatusCmd() { latest = this; }
        @Override public Integer call() { return 42; }
    }

    @Command(name = "default-parent", subcommands = DefaultStatusCmd.class,
            defaultSubcommand = DefaultStatusCmd.class, mixinStandardHelpOptions = false)
    static class OptionalParentCmd implements java.util.concurrent.Callable<Integer> {
        @Parameters(index = "0", arity = "0..1") String rootArg;
        @Override public Integer call() { return 11; }
    }

    @Test
    void implicitDefaultRoutingMatchesExplicitRoutingAfterOptionalParentPositional() {
        OptionalParentCmd explicitRoot = new OptionalParentCmd();
        DefaultStatusCmd.latest = null;
        RunResult explicit = run(explicitRoot, "status", "payload");
        assertEquals(42, explicit.exitCode(), explicit.err());
        assertEquals("payload", DefaultStatusCmd.latest.target);
        assertEquals(null, explicitRoot.rootArg);

        OptionalParentCmd implicitRoot = new OptionalParentCmd();
        DefaultStatusCmd.latest = null;
        RunResult implicit = run(implicitRoot, "payload");
        assertEquals(42, implicit.exitCode(), implicit.err());
        assertNotNull(DefaultStatusCmd.latest);
        assertEquals("payload", DefaultStatusCmd.latest.target);
        assertEquals(null, implicitRoot.rootArg);
    }

    @Command(name = "unused-child")
    static class UnusedChildCmd implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "parent-list", subcommands = UnusedChildCmd.class, mixinStandardHelpOptions = false)
    static class ParentListCmd implements Runnable {
        @Option(names = "--tag") List<String> tags;
        @Option(names = "--verbose") boolean verbose;
        @Parameters(index = "0") String input;
        @Override public void run() {}
    }

    @Test
    void movingIndependentOptionAcrossParentPositionalDoesNotDuplicateListControl() {
        ParentListCmd before = new ParentListCmd();
        ParentListCmd after = new ParentListCmd();
        RunResult beforeResult = run(before, "--tag=a", "--verbose", "input");
        RunResult afterResult = run(after, "--tag=a", "input", "--verbose");
        assertEquals(beforeResult.exitCode(), afterResult.exitCode());
        assertEquals(0, afterResult.exitCode(), afterResult.err());
        assertEquals(before.tags, after.tags);
        assertEquals(List.of("a"), after.tags);
        assertEquals(before.verbose, after.verbose);
        assertEquals(before.input, after.input);
    }

    @Command(name = "builtin-false", version = "9.9")
    @CommandLine.Command(name = "builtin-false", version = "9.9")
    static class BuiltinFalseCmd implements java.util.concurrent.Callable<Integer> {
        int calls;
        @Override public Integer call() { calls++; return 37; }
    }

    @Test
    void explicitFalseBuiltInHelpMatchesPicocliRejectionControl() {
        BuiltinFalseCmd cmd = new BuiltinFalseCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--help=false");
        assertEquals(2, result.exitCode());
        assertEquals(0, cmd.calls);
        assertEquals("", result.out());
        assertTrue(result.err().contains("Unknown option: --help"), result.err());
    }

    @Test
    void explicitFalseBuiltInVersionMatchesPicocliRejectionControl() {
        BuiltinFalseCmd cmd = new BuiltinFalseCmd();
        RunResult result = FemtoCli.runCaptured(cmd, "--version=false");
        assertEquals(2, result.exitCode());
        assertEquals(0, cmd.calls);
        assertEquals("", result.out());
        assertTrue(result.err().contains("Unknown option: --version"), result.err());
    }

    @Test
    void picocliExplicitFalseBuiltInsAreAlsoRejectedControl() {
        for (String arg : new String[]{"--help=false", "--version=false"}) {
            BuiltinFalseCmd cmd = new BuiltinFalseCmd();
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            CommandLine cli = new CommandLine(cmd);
            cli.setOut(new PrintWriter(out, true));
            cli.setErr(new PrintWriter(err, true));
            assertEquals(2, cli.execute(arg), err.toString());
            assertEquals(0, cmd.calls);
            assertEquals("", out.toString());
            assertTrue(err.toString().contains("Unknown option"), err.toString());
        }
    }

    @Command(name = "agent-collisions")
    static class AgentNameCollisionCmd implements Runnable {
        @Option(names = "-x") boolean shortX;
        @Option(names = "--x") boolean longX;
        @Override public void run() {}
    }

    @Test
    void agentHelpRetainsDisambiguatingDashesForDistinctCollidingOptions() {
        RunResult help = FemtoCli.runAgentCaptured(new AgentNameCollisionCmd(), "help");
        assertEquals(0, help.exitCode(), help.err());
        assertTrue(help.out().contains("-x") && help.out().contains("--x"), help.out());
    }
}

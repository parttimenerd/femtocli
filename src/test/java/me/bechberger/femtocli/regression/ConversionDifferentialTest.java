package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Focused conversion checks independent of option/subcommand routing differences. */
class ConversionDifferentialTest {

    @Command(name = "numbers", mixinStandardHelpOptions = false)
    @CommandLine.Command(name = "numbers", mixinStandardHelpOptions = false)
    static class NumbersCmd implements Runnable {
        @Option(names = "--int") @CommandLine.Option(names = "--int") int integer;
        @Option(names = "--long") @CommandLine.Option(names = "--long") long longValue;
        @Option(names = "--double") @CommandLine.Option(names = "--double") double doubleValue;
        @Option(names = "--float") @CommandLine.Option(names = "--float") float floatValue;
        @Option(names = "--short") @CommandLine.Option(names = "--short") short shortValue;
        @Option(names = "--byte") @CommandLine.Option(names = "--byte") byte byteValue;
        @Option(names = "--char") @CommandLine.Option(names = "--char") char charValue;
        @Override public void run() {}
    }

    @Test
    void realisticScalarConversionCorpusAgrees() throws Exception {
        record Case(String option, String field, String[] values) {}
        List<Case> cases = List.of(
                new Case("--int", "integer", new String[]{"0", "-0", "+1", "01", "-42", " 1", "1 ", "1_0", "0x10", "", "1.0"}),
                new Case("--long", "longValue", new String[]{"0", "-0", "+8", "0008", "-8000", " 8", "8 ", "8_0", "0x10", "", "1e2"}),
                new Case("--double", "doubleValue", new String[]{"0", "-0.0", "+1.5", ".5", "1.", "1e2", "-2.5E-3", "NaN", "Infinity", "-Infinity", "0x1.0p2", "1f", "1d", " 1.5", "", "abc"}),
                new Case("--float", "floatValue", new String[]{"0", "-0.0", "+1.5", ".5", "1.", "1e2", "-2.5E-3", "NaN", "Infinity", "0x1.0p2", "1f", "1d", " 1.5", "", "abc"}),
                new Case("--short", "shortValue", new String[]{"0", "+12", "-12", "32767", "-32768", "32768", "1_0", "", "1.0"}),
                new Case("--byte", "byteValue", new String[]{"0", "+12", "-12", "127", "-128", "128", "1_0", "", "1.0"}),
                new Case("--char", "charValue", new String[]{"x", "-", " ", "", "ab", "界", "🌍"})
        );
        List<String> mismatches = new ArrayList<>();
        int runs = 0;
        for (Case testCase : cases) {
            for (String value : testCase.values()) {
                for (boolean attached : new boolean[]{true, false}) {
                    NumbersCmd femtoCommand = new NumbersCmd();
                    NumbersCmd picoCommand = new NumbersCmd();
                    String[] args = attached
                            ? new String[]{testCase.option() + "=" + value}
                            : new String[]{testCase.option(), value};
                    String femto = outcomeFemto(femtoCommand, args, testCase.field());
                    String pico = outcomePico(picoCommand, args, testCase.field());
                    runs++;
                    if (!femto.equals(pico) && mismatches.size() < 12) {
                        mismatches.add(testCase.option() + " value=[" + value + "] attached=" + attached
                                + " femto=" + femto + " pico=" + pico);
                    }
                }
            }
        }
        assertEquals(156, runs);
        assertTrue(mismatches.isEmpty(), () -> String.join("\n", mismatches));
    }

    private static String outcomeFemto(NumbersCmd command, String[] args, String fieldName) {
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            int exit = FemtoCli.run(command, new PrintStream(out), new PrintStream(err), args);
            return exit + ":" + field(command, fieldName);
        } catch (Throwable t) {
            return "THREW:" + t.getClass().getSimpleName();
        }
    }

    private static String outcomePico(NumbersCmd command, String[] args, String fieldName) {
        try {
            CommandLine cli = new CommandLine(command);
            cli.setOut(new PrintWriter(new ByteArrayOutputStream()));
            cli.setErr(new PrintWriter(new ByteArrayOutputStream()));
            int exit = cli.execute(args);
            return exit + ":" + field(command, fieldName);
        } catch (Throwable t) {
            return "THREW:" + t.getClass().getSimpleName();
        }
    }

    private static String field(NumbersCmd command, String name) throws ReflectiveOperationException {
        Field field = NumbersCmd.class.getDeclaredField(name);
        field.setAccessible(true);
        return String.valueOf(field.get(command)).replace('\u0000', '?');
    }
}

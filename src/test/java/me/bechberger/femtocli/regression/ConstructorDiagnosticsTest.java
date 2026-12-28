package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.TypeConverter;
import me.bechberger.femtocli.Verifier;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Mixin;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Constructor-failure diagnostics for documented reflective extension points. */
class ConstructorDiagnosticsTest {
    static class ThrowingMixin {
        ThrowingMixin() { throw new IllegalStateException("mixin constructor boom"); }
    }

    @Command(name = "mixin-constructor")
    static class MixinConstructorCmd implements Runnable {
        @Mixin ThrowingMixin mixin;
        @Override public void run() {}
    }

    @Test
    void mixinConstructorFailureReportsActualCause() {
        RunResult result = FemtoCli.runCaptured(new MixinConstructorCmd());
        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("mixin constructor boom"), result.err());
    }

    public static class ThrowingConverter implements TypeConverter<String> {
        public ThrowingConverter() { throw new IllegalStateException("converter constructor boom"); }
        @Override public String convert(String value) { return value; }
    }

    @Command(name = "option-converter-constructor")
    static class OptionConverterConstructorCmd implements Runnable {
        @Option(names = "--text", converter = ThrowingConverter.class) String text;
        @Override public void run() {}
    }

    @Test
    void optionConverterConstructorFailureReportsActualCause() {
        RunResult result = FemtoCli.runCaptured(new OptionConverterConstructorCmd(), "--text=x");
        assertTrue(result.err().contains("converter constructor boom"), result.err());
    }

    @Command(name = "parameter-converter-constructor")
    static class ParameterConverterConstructorCmd implements Runnable {
        @Parameters(index = "0", converter = ThrowingConverter.class) String text;
        @Override public void run() {}
    }

    @Test
    void parameterConverterConstructorFailureReportsActualCause() {
        RunResult result = FemtoCli.runCaptured(new ParameterConverterConstructorCmd(), "x");
        assertTrue(result.err().contains("converter constructor boom"), result.err());
    }

    public static class ThrowingVerifier implements Verifier<String> {
        public ThrowingVerifier() { throw new IllegalStateException("verifier constructor boom"); }
        @Override public void verify(String value) {}
    }

    @Command(name = "verifier-constructor")
    static class VerifierConstructorCmd implements Runnable {
        @Option(names = "--text", verifier = ThrowingVerifier.class) String text;
        @Override public void run() {}
    }

    @Test
    void verifierConstructorFailureReportsActualCauseControl() {
        RunResult result = FemtoCli.runCaptured(new VerifierConstructorCmd(), "--text=x");
        assertTrue(result.err().contains("verifier constructor boom"), result.err());
    }
}

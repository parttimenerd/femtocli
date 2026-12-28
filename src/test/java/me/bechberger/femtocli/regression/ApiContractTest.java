package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.RunResult;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Round-14 reproducers for annotation and programmatic-API contracts. */
class ApiContractTest {

    @Command(name = "agent-description", description = "DOCUMENTED DESCRIPTION")
    static class AgentDescriptionCmd implements Runnable {
        @Override public void run() {}
    }

    @Test
    void agentHelpIncludesDocumentedCommandDescription() {
        RunResult normal = FemtoCli.runCaptured(new AgentDescriptionCmd(), "--help");
        assertTrue(normal.out().contains("DOCUMENTED DESCRIPTION"), normal.out());

        RunResult agent = FemtoCli.runAgentCaptured(new AgentDescriptionCmd(), "help");
        assertEquals(0, agent.exitCode(), agent.err());
        assertTrue(agent.out().contains("DOCUMENTED DESCRIPTION"), agent.out());
    }

    @Command(name = "disabled-help", mixinStandardHelpOptions = false, subcommands = DisabledHelpChild.class)
    static class DisabledBareHelpRoot implements Runnable {
        @Override public void run() {}
    }

    @Command(name = "child", mixinStandardHelpOptions = false)
    static class DisabledHelpChild implements Runnable {
        @Override public void run() {}
    }

    private static FemtoCli.Builder disabledHelpBuilder() {
        return FemtoCli.builder().commandConfig(config -> config.mixinStandardHelpOptions = false);
    }

    @Test
    void disabledStandardHelpAlsoDisablesBareHelpAlias() {
        RunResult dashed = disabledHelpBuilder().runCaptured(new DisabledBareHelpRoot(), "--help");
        assertEquals(2, dashed.exitCode(), dashed.out());
        assertFalse(dashed.out().contains("Usage:"), dashed.out());

        RunResult bare = disabledHelpBuilder().runCaptured(new DisabledBareHelpRoot(), "help");
        assertEquals(2, bare.exitCode(), bare.out());
        assertFalse(bare.out().contains("Usage:"), bare.out());
    }

    @Command(name = "option-verifier-signature")
    static class OptionVerifierSignatureCmd implements Runnable {
        @Option(names = "--port", verifierMethod = "validPort") int port;
        boolean validPort(int value) { return value > 0; }
        @Override public void run() {}
    }

    @Test
    void optionVerifierMethodRejectsNonVoidSignature() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(new OptionVerifierSignatureCmd(), "--port=80"));
        assertTrue(error.getMessage().contains("void"), error.getMessage());
    }

    @Command(name = "parameter-verifier-signature")
    static class ParameterVerifierSignatureCmd implements Runnable {
        @Parameters(index = "0", verifierMethod = "validName") String name;
        boolean validName(String value) { return !value.isBlank(); }
        @Override public void run() {}
    }

    @Test
    void parameterVerifierMethodRejectsNonVoidSignature() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
                () -> FemtoCli.runCaptured(new ParameterVerifierSignatureCmd(), "valid"));
        assertTrue(error.getMessage().contains("void"), error.getMessage());
    }

    @Command(name = "throwing-root")
    static class ThrowingRoot implements Runnable {
        ThrowingRoot() { throw new IllegalStateException("root constructor boom"); }
        @Override public void run() {}
    }

    @Test
    void classRootConstructorFailureUsesExecutionErrorAndActualCause() {
        RunResult result = FemtoCli.runCaptured(ThrowingRoot.class);
        assertEquals(1, result.exitCode());
        assertTrue(result.err().contains("root constructor boom"), result.err());
        assertTrue(result.out().isEmpty(), result.out());
    }
}

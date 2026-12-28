package me.bechberger.femtocli.examples;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.List;

/**
 * Entry point of the examples jar: {@code java -jar femtocli-examples.jar <Example> [args...]} runs the
 * {@code main} method of the named example; without arguments (or with an unknown name) the available
 * examples are listed.
 */
public final class ExamplesMain {

    private ExamplesMain() {}

    static final List<String> EXAMPLES = List.of(
            "AgentCli", "ArraysAndLists", "BooleanExplicitValues", "CustomHeaderAndSynopsis",
            "CustomTypeConverters", "CustomTypeVerifiers", "DeepParentAccess", "DefaultSubcommand", "DidYouMean",
            "EndOfOptionsMarker", "EnumsAndCompletionCandidates", "EnumWithDescription", "GlobalConfiguration",
            "HelpLabelsAndDefaults", "HiddenCommandsAndOptions", "IgnoreOptionsExample", "MixinsAndSubcommands",
            "MultiValueOptions", "MutuallyExclusiveOptions", "ParseOnly", "PositionalParameters", "QuickStart",
            "RemoveCommandsDynamic", "SpecInjection", "SubcommandMethod");

    public static void main(String[] args) throws Exception {
        if (args.length == 0 || !EXAMPLES.contains(args[0])) {
            if (args.length > 0) System.err.println("Unknown example: " + args[0]);
            System.err.println("Usage: java -jar femtocli-examples.jar <Example> [args...]");
            System.err.println("Available examples:");
            for (String name : EXAMPLES) System.err.println("  " + name);
            System.exit(args.length == 0 ? 0 : 2);
            return;
        }
        Method main = Class.forName(ExamplesMain.class.getPackageName() + "." + args[0])
                .getMethod("main", String[].class);
        try {
            main.invoke(null, (Object) Arrays.copyOfRange(args, 1, args.length));
        } catch (InvocationTargetException e) {
            if (e.getCause() instanceof Exception ex) throw ex;
            throw e;
        }
    }
}

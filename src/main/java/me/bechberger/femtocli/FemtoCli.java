package me.bechberger.femtocli;

import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.GenericArrayType;
import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.lang.reflect.TypeVariable;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/**
 * Minimal reflection-based CLI runner with Java 21 features.
 */
public final class FemtoCli {

    static final String NO_DEFAULT_VALUE = "__NO_DEFAULT_VALUE__";

    /** Builder for configuring FemtoCli with custom type handlers. */
    public static class Builder {
        private final Map<Class<?>, TypeConverter<?>> converters = new HashMap<>();
        private final Set<Class<?>> removedCommands = new HashSet<>();
        private CommandConfig commandConfig = new CommandConfig();
        private CaptureMode captureMode = CaptureMode.THREAD;

        /**
         * Choose how {@code runCaptured} captures {@code System.out}/{@code System.err}: {@link CaptureMode#THREAD}
         * (default, calling thread only, lock-free) or {@link CaptureMode#GLOBAL} (every thread, serialized).
         */
        public Builder captureMode(CaptureMode mode) {
            this.captureMode = Objects.requireNonNull(mode);
            return this;
        }

        /** Like {@link #runCaptured} for a comma-separated agent argument string. */
        public RunResult runAgentCaptured(Object root, String agentArgs) {
            return FemtoCli.captureExecute(root, AgentArgs.toArgv(agentArgs), converters, commandConfig, true,
                    removedCommands, captureMode);
        }

        public <T> Builder registerType(Class<T> type, TypeConverter<T> converter) {
            converters.put(Objects.requireNonNull(type), Objects.requireNonNull(converter));
            return this;
        }

        /** Set global default command/help settings (takes a defensive copy). */
        public Builder commandConfig(CommandConfig commandConfig) {
            this.commandConfig = Objects.requireNonNull(commandConfig).copy();
            return this;
        }

        public Builder commandConfig(Consumer<CommandConfig> configurer) {
            Objects.requireNonNull(configurer).accept(this.commandConfig);
            this.commandConfig = this.commandConfig.copy();
            return this;
        }

        /**
         * Remove the given command classes so that they are ignored everywhere,
         * including as transitive subcommands, and never show up in help.
         *
         * <pre>{@code
         * FemtoCli.builder()
         *         .removeCommands(Experimental.class, Internal.class)
         *         .run(root, args);
         * }</pre>
         */
        public Builder removeCommands(Class<?>... classes) {
            for (Class<?> cls : classes) removedCommands.add(cls);
            return this;
        }

        public int run(Object root, String... args) {
            return run(root, System.out, System.err, args);
        }

        public int run(Object root, PrintStream out, PrintStream err, String... args) {
            return FemtoCli.execute(root, out, err, args, converters, commandConfig, false, removedCommands);
        }

        public RunResult runCaptured(Object root, String... args) {
            return FemtoCli.captureExecute(root, args, converters, commandConfig, false, removedCommands, captureMode);
        }

        /**
         * Parse arguments into command objects without invoking Runnable/Callable methods.
         *
         * <p>The return type is {@link Object} rather than a generic {@code <T>} because parsing can
         * select a subcommand and therefore return a different command object than the supplied root.
         * For example, parsing into a root command may route to a subcommand class and return that
         * subcommand instance after its fields have been populated.
         */
        public Object parse(Object root, String... args) {
            return FemtoCli.parseExecute(root, System.out, System.err, args, converters, commandConfig, false, removedCommands);
        }

        /** Parse agent args into command objects without invoking Runnable/Callable methods. */
        public Object parseAgent(Object root, String agentArgs) {
            String[] argv = AgentArgs.toArgv(agentArgs);
            return FemtoCli.parseExecute(root, System.out, System.err, argv, converters, commandConfig, true, removedCommands);
        }

        /** Enable mixed-style detection: appends a comma-form hint on unknown-option errors. */
        public Builder alertOnMixedStyleInAgent(boolean alert) {
            commandConfig.alertOnMixedStyleInAgent = alert;
            return this;
        }

        /** Run agent args from a single comma-separated string, using {@link System#out} and {@link System#err}. */
        public int runAgent(Object root, String agentArgs) {
            return runAgent(root, System.out, System.err, AgentArgs.toArgv(agentArgs));
        }

        /** Run agent args from an already-parsed argv array (e.g. after filtering meta-flags). */
        public int runAgent(Object root, PrintStream out, PrintStream err, String[] argv) {
            return FemtoCli.execute(root, out, err, argv, converters, commandConfig, true, removedCommands);
        }
    }

    public static Builder builder() { return new Builder(); }
    private FemtoCli() {}

    /**
     * Run the CLI with the given root command object and arguments,
     * and use the passed output and error streams for FemtoCli output.
     */
    public static int run(Object root, PrintStream out, PrintStream err, String... args) {
        return execute(root, out, err, args, Map.of(), new CommandConfig(), false, Set.of());
    }

    public static RunResult runCaptured(Object root, String... args) {
        return builder().runCaptured(root, args);
    }

    /**
     * Parse arguments into command objects without invoking Runnable/Callable methods.
     *
     * <p>The return type is {@link Object} rather than a generic {@code <T>} because parsing can
     * select a subcommand and return that parsed subcommand instance instead of the supplied root
     * object. A signature such as {@code <T> T parse(T root, ...)} would therefore be unsound.
     *
     * @return the parsed command object, either the root command or the selected subcommand
     */
    public static Object parse(Object root, String... args) {
        return parseExecute(root, System.out, System.err, args, Map.of(), new CommandConfig(), false, Set.of());
    }

    public static int run(Object root, String... args) {
        return run(root, System.out, System.err, args);
    }

    /**
     * Run the CLI with agent args (a single comma-separated string), using {@link System#out} and {@link System#err}.
     */
    public static int runAgent(Object root, String agentArgs) {
        return runAgent(root, System.out, System.err, agentArgs);
    }

    /**
     * Run the CLI with the given root command object and a single "agent args" string.
     * <p>
     * Agent args are a comma-separated list of tokens that will be translated into the normal {@code String[]} argv.
     * Escapes: {@code \\} (backslash), {@code \,} (comma), {@code \=} (equals). Whitespace around tokens is trimmed.
     * Empty tokens (from ",," or a trailing comma) are rejected; use {@code --opt=} to pass an empty value.
     * <p>
     * Agent mode also supports single-quoted tokens and bare {@code help}/{@code version} and bare option names
     * (like {@code req=x}) when unambiguous.
     *
     * <p><strong>Known limitation:</strong> Bare tokens {@code "help"} and {@code "version"}
     * are always interpreted as the built-in {@code --help} / {@code --version} flags.
     * A subcommand literally named {@code "help"} or {@code "version"} cannot be reached
     * in agent mode. Avoid these names for subcommands when using agent args.
     */
    public static int runAgent(Object root, PrintStream out, PrintStream err, String agentArgs) {
        String[] argv = AgentArgs.toArgv(agentArgs);
        return execute(root, out, err, argv, Map.of(), new CommandConfig(), true, Set.of());
    }

    /** Run the CLI in agent mode with an already-parsed argv array (e.g. after filtering meta-flags). */
    public static int runAgent(Object root, PrintStream out, PrintStream err, String[] argv) {
        return execute(root, out, err, argv, Map.of(), new CommandConfig(), true, Set.of());
    }

    /**
     * Parse an agent-args string into a {@code String[]} argv.
     * Useful when you need to pre-process tokens (e.g. filter meta-flags) before dispatch.
     */
    public static String[] toArgv(String agentArgs) {
        return AgentArgs.toArgv(agentArgs);
    }

    public static RunResult runAgentCaptured(Object root, String agentArgs) {
        String[] argv = AgentArgs.toArgv(agentArgs);
        return captureExecute(root, argv, Map.of(), new CommandConfig(), true, Set.of(), CaptureMode.THREAD);
    }

    /** Parse agent args into command objects without invoking Runnable/Callable methods. */
    public static Object parseAgent(Object root, String agentArgs) {
        String[] argv = AgentArgs.toArgv(agentArgs);
        return parseExecute(root, System.out, System.err, argv, Map.of(), new CommandConfig(), true, Set.of());
    }

    /**
     * Per-run, thread-confined capture of {@link System#out}/{@link System#err}.
     *
     * <p>While at least one captured run is active, {@code System.out} and {@code System.err} are replaced
     * (once, reference counted) by routers that write to the capture of the <em>calling thread</em>, and to the
     * original stream for every thread that is not inside a captured run. No lock is held while a command runs,
     * so a captured command may wait for another thread's captured run, and concurrent captured runs never mix
     * their output. The routers are removed again when the last captured run ends.
     */
    private static final class Capture {
        final PrintStream out;
        final PrintStream err;
        Capture(PrintStream out, PrintStream err) { this.out = out; this.err = err; }
    }

    private static final ThreadLocal<Capture> CURRENT_CAPTURE = new ThreadLocal<>();
    /** The active {@link CaptureMode#GLOBAL} capture (receives writes of threads without their own capture). */
    private static volatile Capture GLOBAL_CAPTURE;
    private static final java.util.concurrent.locks.ReentrantLock GLOBAL_CAPTURE_LOCK =
            new java.util.concurrent.locks.ReentrantLock(true);
    static final long GLOBAL_CAPTURE_TIMEOUT_DEFAULT_MS = 10_000;
    private static final Object CAPTURE_INSTALL_LOCK = new Object();
    private static int activeCaptures;
    private static PrintStream originalOut;
    private static PrintStream originalErr;
    private static PrintStream routerOut;
    private static PrintStream routerErr;

    private static PrintStream newRouter(boolean error, PrintStream fallback) {
        return new PrintStream(new java.io.OutputStream() {
            private PrintStream target() {
                Capture capture = CURRENT_CAPTURE.get();
                if (capture == null) capture = GLOBAL_CAPTURE;
                return capture != null ? (error ? capture.err : capture.out) : fallback;
            }
            @Override public void write(int b) { target().write(b); }
            @Override public void write(byte[] b, int off, int len) { target().write(b, off, len); }
            @Override public void flush() { target().flush(); }
        }, true, StandardCharsets.UTF_8);
    }

    private static void installCaptureRouters() {
        synchronized (CAPTURE_INSTALL_LOCK) {
            if (activeCaptures++ == 0) {
                originalOut = System.out;
                originalErr = System.err;
                routerOut = newRouter(false, originalOut);
                routerErr = newRouter(true, originalErr);
                System.setOut(routerOut);
                System.setErr(routerErr);
            }
        }
    }

    private static void uninstallCaptureRouters() {
        synchronized (CAPTURE_INSTALL_LOCK) {
            if (--activeCaptures == 0) {
                // only undo what we did: someone may have replaced the streams in the meantime
                if (System.out == routerOut) System.setOut(originalOut);
                if (System.err == routerErr) System.setErr(originalErr);
                originalOut = originalErr = routerOut = routerErr = null;
            }
        }
    }

    /**
     * Runs the CLI, capturing {@link System#out} and {@link System#err} of the calling thread into a {@link RunResult}.
     *
     * <p><strong>Thread safety:</strong> the capture is per run and confined to the calling thread (see
     * {@link Capture}); concurrent captured runs on different threads are independent, captured runs may nest,
     * and no global lock is held while the command executes. Output that a command writes to {@code System.out}
     * from a thread it started itself is not captured (use the {@code Spec} streams).
     */
    private static RunResult captureExecute(Object root, String[] args,
                                            Map<Class<?>, TypeConverter<?>> converters,
                                            CommandConfig commandConfig,
                                            boolean agentMode,
                                            Set<Class<?>> removedCommands,
                                            CaptureMode mode) {
        boolean global = mode == CaptureMode.GLOBAL;
        if (global) acquireGlobalCapture();
        try {
            return captureExecuteLocked(root, args, converters, commandConfig, agentMode, removedCommands, global);
        } finally {
            if (global) GLOBAL_CAPTURE_LOCK.unlock();
        }
    }

    private static void acquireGlobalCapture() {
        long timeout = Long.getLong("femtocli.globalCaptureTimeoutMillis", GLOBAL_CAPTURE_TIMEOUT_DEFAULT_MS);
        try {
            if (!GLOBAL_CAPTURE_LOCK.tryLock(timeout, java.util.concurrent.TimeUnit.MILLISECONDS)) {
                Thread holder = GLOBAL_HOLDER;
                throw new IllegalStateException("Timed out after " + timeout + " ms waiting for the GLOBAL output capture"
                        + " held by thread '" + (holder != null ? holder.getName() : "unknown") + "'."
                        + " A command running in a GLOBAL capture must not wait for another GLOBAL captured run;"
                        + " use CaptureMode.THREAD (the default) for delegated execution");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while waiting for the GLOBAL output capture", e);
        }
    }

    private static volatile Thread GLOBAL_HOLDER;

    private static RunResult captureExecuteLocked(Object root, String[] args,
                                            Map<Class<?>, TypeConverter<?>> converters,
                                            CommandConfig commandConfig,
                                            boolean agentMode,
                                            Set<Class<?>> removedCommands,
                                            boolean global) {
        ByteArrayOutputStream outStream = new ByteArrayOutputStream();
        ByteArrayOutputStream errStream = new ByteArrayOutputStream();
        PrintStream out = new PrintStream(outStream, true, StandardCharsets.UTF_8);
        PrintStream err = new PrintStream(errStream, true, StandardCharsets.UTF_8);
        Capture previous = CURRENT_CAPTURE.get();
        Capture previousGlobal = GLOBAL_CAPTURE;
        Thread previousHolder = GLOBAL_HOLDER;
        Capture capture = new Capture(out, err);
        installCaptureRouters();
        // the calling thread always writes to its own capture (also in GLOBAL mode); GLOBAL adds all other threads
        CURRENT_CAPTURE.set(capture);
        if (global) {
            GLOBAL_CAPTURE = capture;
            GLOBAL_HOLDER = Thread.currentThread();
        }
        try {
            int exitCode = execute(root, out, err, args, converters, commandConfig, agentMode, removedCommands);
            return new RunResult(outStream.toString(StandardCharsets.UTF_8),
                    errStream.toString(StandardCharsets.UTF_8), exitCode);
        } finally {
            if (previous == null) CURRENT_CAPTURE.remove(); else CURRENT_CAPTURE.set(previous);
            if (global) {
                GLOBAL_CAPTURE = previousGlobal;
                GLOBAL_HOLDER = previousHolder;
            }
            uninstallCaptureRouters();
        }
    }

    private static final String PARSE_MODE_HELP_MSG =
            "--help/--version are not supported in parse mode; use run/runCaptured instead";

    private static void rejectHelpVersion(Deque<String> tokens, boolean agentMode,
                                          Object cmd, CommandConfig commandConfig) {
        Command ann = cmd.getClass().getAnnotation(Command.class);
        if (commandConfig.effectiveMixinStandardHelpOptions(ann)
                && isHelpOrVersionToken(tokens, agentMode)) {
            throw new IllegalArgumentException(PARSE_MODE_HELP_MSG);
        }
    }

    private static void validateDefaultSubcommandListed(Class<?> defaultSub, Command ann, Class<?> cmdClass) {
        if (defaultSub.getAnnotation(Command.class) == null) {
            throw new IllegalArgumentException(
                    "defaultSubcommand " + defaultSub.getName() + " must carry @Command");
        }
        for (Class<?> s : ann.subcommands()) {
            if (s == defaultSub) return;
        }
        throw new IllegalArgumentException(
                "defaultSubcommand " + defaultSub.getSimpleName()
                + " must be listed in subcommands() of @Command on " + cmdClass.getSimpleName());
    }

    private static Object instantiateRoot(Object root) {
        if (root instanceof String) {
            throw new IllegalArgumentException("Root command cannot be a String (got " + root + ").");
        }
        if (root instanceof Class<?> clazz) {
            try {
                var ctor = clazz.getDeclaredConstructor();
                ctor.setAccessible(true);
                return ctor.newInstance();
            } catch (Exception e) {
                throw new IllegalArgumentException("Cannot instantiate root: " + clazz.getName(), e);
            }
        }
        return root;
    }

    private static int execute(Object root, PrintStream out, PrintStream err, String[] args,
                               Map<Class<?>, TypeConverter<?>> converters,
                               CommandConfig commandConfig,
                               boolean agentMode,
                               Set<Class<?>> removedCommands) {
        Object command;
        try {
            command = instantiateRoot(root);
        } catch (IllegalArgumentException e) {
            if (root instanceof Class<?>
                    && e.getCause() instanceof java.lang.reflect.InvocationTargetException ite) {
                Throwable failure = ite.getCause() != null ? ite.getCause() : ite;
                if (failure instanceof Error error) throw error;
                reportExecutionFailure(err, failure);
                return 1;
            }
            throw e;
        }
        return (int) executeInternal(command, out, err, args, converters,
                commandConfig, agentMode, removedCommands, false);
    }

    private static Object parseExecute(Object root, PrintStream out, PrintStream err, String[] args,
                                       Map<Class<?>, TypeConverter<?>> converters,
                                       CommandConfig commandConfig,
                                       boolean agentMode,
                                       Set<Class<?>> removedCommands) {
        return executeInternal(instantiateRoot(root), out, err, args, converters,
                commandConfig, agentMode, removedCommands, true);
    }

    /**
     * Shared routing and parsing implementation.
     * Returns {@link Integer} exit code in execute mode ({@code parseOnly=false}),
     * or the parsed command {@link Object} in parse mode ({@code parseOnly=true}).
     */
    private static Object executeInternal(Object root, PrintStream out, PrintStream err, String[] args,
                                          Map<Class<?>, TypeConverter<?>> converters,
                                          CommandConfig commandConfig,
                                          boolean agentMode,
                                          Set<Class<?>> removedCommands,
                                          boolean parseOnly) {
        UsageContext previous = USAGE_CONTEXT.get();
        Set<Class<?>> previousRemoved = REMOVED_COMMANDS.get();
        Map<Class<?>, TypeConverter<?>> previousConverters = REGISTERED_CONVERTERS.get();
        try {
            REMOVED_COMMANDS.set(removedCommands);
            REGISTERED_CONVERTERS.set(converters);
            var tokens = new ArrayDeque<String>(args.length);
            for (String a : args) tokens.add(a);
            Object cmd = root;
            List<Object> commandChain = new ArrayList<>();
            List<String> commandPath = new ArrayList<>();
            commandPath.add(commandName(root));
            Set<Field> preParsedFields = Set.of();
            Set<Field> preDefaultedFields = Set.of();
            Set<Class<?>> defaultRouteClasses = new HashSet<>();
            List<CommandModel> deferredParentModels = new ArrayList<>();

            rejectBuiltInNameClashes(root.getClass(), commandConfig, new HashSet<>());

            // Process commands and their options in sequence
            while (true) {
                validateUniqueSubcommandNames(cmd.getClass());
                // Check for help/version at current level
                if (parseOnly) {
                    rejectHelpVersion(tokens, agentMode, cmd, commandConfig);
                } else {
                    int hvResult = checkHelpVersion(tokens, agentMode, cmd, root, out, commandPath, commandConfig);
                    if (hvResult >= 0) return hvResult;
                }

                // If the current command has no subcommands, it's the final command
                if (!hasSubcommands(cmd)) {
                    // Validate that no defaultSubcommand is set on a command with no reachable subcommands
                    Command ann = commandAnnotation(cmd);
                    if (ann != null && ann.defaultSubcommand() != void.class) {
                        validateDefaultSubcommandListed(ann.defaultSubcommand(), ann, cmd.getClass());
                    }
                    break;
                }

                // This command has subcommands: parse its options, then look for subcommand
                CommandModel model = CommandModel.of(cmd);
                injectSpec(model, out, err, commandPath, commandConfig, commandChain, agentMode);
                if (agentMode) {
                    normalizeBareOptionTokens(cmd, tokens, model, converters);
                }
                setUsageCtx(cmd, commandPath, commandConfig, agentMode);
                parseOptions(model, cmd, tokens, converters,
                        (USAGE_CONTEXT.get() != null ? USAGE_CONTEXT.get().commandConfig : commandConfig), true, Set.of(), Set.of());

                // Consume leading positional parameter values for this command so that
                // the subcommand lookup below sees the actual subcommand name.
                List<String> parentPositionals = consumeLeadingPositionalTokens(cmd, tokens, model, agentMode);

                // A parent positional need not end subcommand routing: parse following parent options,
                // then reconsider the next positional as a possible child name.
                if (!tokens.isEmpty() && !model.endOfOptionsSeen) {
                    String optionToken = tokens.peekFirst();
                    int equals = optionToken.indexOf('=');
                    String optionName = equals >= 0 ? optionToken.substring(0, equals) : optionToken;
                    if (model.optionsByName.containsKey(optionName)) {
                        parseOptions(model, cmd, tokens, converters, commandConfig, true,
                                model.userProvidedFields != null ? model.userProvidedFields : Set.of(),
                                model.defaultedFields != null ? model.defaultedFields : Set.of());
                    }
                }

                // After parsing options, check if there's a subcommand
                // Positionals already consumed for the parent still belong to a declared default
                // subcommand (routing must not depend on which token happens to be last).
                Command emptyAnn = commandAnnotation(cmd);
                boolean defaultRoutesPositionals = !parentPositionals.isEmpty() && emptyAnn != null
                        && emptyAnn.defaultSubcommand() != void.class
                        && !isCommandRemoved(emptyAnn.defaultSubcommand());
                if (tokens.isEmpty() && !defaultRoutesPositionals) {
                    validateRequiredOptions(cmd, model.options, model.seenFields, model.userProvidedFields);
                    bindPositionals(cmd, parentPositionals, model.parameters, converters);
                    if (parseOnly) return cmd;
                    setUsageCtx(cmd, commandPath, commandConfig, agentMode);
                    return invoke(cmd);
                }

                // Check for help/version again after parsing options
                // (but not if end-of-options marker was seen — tokens after "--" are positional)
                if (!model.endOfOptionsSeen) {
                    if (parseOnly) {
                        rejectHelpVersion(tokens, agentMode, cmd, commandConfig);
                    } else {
                        Command ann = commandAnnotation(cmd);
                        if (commandConfig.effectiveMixinStandardHelpOptions(ann)
                                && isHelpOrVersionToken(tokens, agentMode)) {
                            maybeBindPositionals(cmd, parentPositionals, model, converters);
                        }
                        int hvResult = checkHelpVersion(tokens, agentMode, cmd, root, out, commandPath, commandConfig);
                        if (hvResult >= 0) return hvResult;
                    }
                }

                String next = peekNormalized(tokens, agentMode);

                // After "--" end-of-options marker, do not route to subcommands;
                // all remaining tokens are positional arguments.
                if (!model.endOfOptionsSeen) {
                    // Check for subcommand class
                    Class<?> sub = findSubcommand(cmd, next);
                    if (sub != null) {
                        deferredParentModels.add(model);
                        tokens.removeFirst();
                        defaultRouteClasses.clear();
                        maybeBindPositionals(cmd, parentPositionals, model, converters);
                        commandChain.add(cmd);
                        var subCtor = sub.getDeclaredConstructor();
                        subCtor.setAccessible(true);
                        cmd = subCtor.newInstance();
                        commandPath.add(commandName(cmd));
                        continue;
                    }

                    // Check for @Command method
                    Method method = findSubcommandMethod(cmd.getClass(), next);
                    if (method != null) {
                        deferredParentModels.add(model);
                        tokens.removeFirst();
                        maybeBindPositionals(cmd, parentPositionals, model, converters);
                        Command mc = method.getAnnotation(Command.class);
                        if (mc != null && !mc.name().isBlank()) {
                            commandPath.add(mc.name());
                        }
                        method.setAccessible(true);
                        var wrapper = new SubcommandMethodWrapper(cmd, method);
                        injectSpec(CommandModel.of(cmd), out, err, commandPath,
                                commandConfig, commandChain, agentMode);
                        defaultRouteClasses.clear();
                        if (parseOnly) {
                            setUsageCtx(wrapper, commandPath, commandConfig, agentMode);
                            parseInto(wrapper, out, err, tokens, converters, Set.of(), agentMode, commandChain);
                            for (CommandModel parentModel : deferredParentModels) {
                                validateRequiredOptions(parentModel.cmd, parentModel.options,
                                        parentModel.seenFields, parentModel.userProvidedFields);
                            }
                            return cmd;
                        }
                        commandChain.add(cmd);
                        cmd = wrapper;
                        continue;
                    }
                }

                // Bare "help" is an alias only while generated standard help is enabled.
                boolean standardHelpEnabled = commandConfig.effectiveMixinStandardHelpOptions(
                        cmd.getClass().getAnnotation(Command.class));
                if (!model.endOfOptionsSeen && standardHelpEnabled && "help".equals(next)) {
                    if (parseOnly) {
                        throw new IllegalArgumentException(PARSE_MODE_HELP_MSG);
                    }
                    maybeBindPositionals(cmd, parentPositionals, model, converters);
                    setUsageCtx(cmd, commandPath, commandConfig, agentMode);
                    usage(cmd, out);
                    return commandConfig.helpExitCode;
                }

                // No subcommand found – check for a default subcommand
                Command cmdAnn = commandAnnotation(cmd);
                Class<?> defaultSub = cmdAnn != null ? cmdAnn.defaultSubcommand() : void.class;
                if (defaultSub != void.class && !isCommandRemoved(defaultSub)) {
                    deferredParentModels.add(model);
                    validateDefaultSubcommandListed(defaultSub, cmdAnn, cmd.getClass());
                    defaultRouteClasses.add(cmd.getClass());
                    if (!defaultRouteClasses.add(defaultSub)) {
                        throw new IllegalArgumentException("Cyclic defaultSubcommand routing: "
                                + cmd.getClass().getName() + " -> " + defaultSub.getName());
                    }
                    // Put positionals back – they become positionals for the default subcommand
                    for (int i = parentPositionals.size() - 1; i >= 0; i--) tokens.addFirst(parentPositionals.get(i));
                    if (model.endOfOptionsSeen) tokens.addFirst("--");
                    commandChain.add(cmd);
                    var defCtor = defaultSub.getDeclaredConstructor();
                    defCtor.setAccessible(true);
                    cmd = defCtor.newInstance();
                    commandPath.add(commandName(cmd));
                    continue;
                }
                // Required options are validated by the full final parse (not the pre-positional prefix).
                // Put positionals back for parseInto
                for (int i = parentPositionals.size() - 1; i >= 0; i--) tokens.addFirst(parentPositionals.get(i));
                preParsedFields = model.userProvidedFields != null ? model.userProvidedFields : Set.of();
                preDefaultedFields = model.defaultedFields;
                // Propagate end-of-options marker so final parsing respects it
                if (model.endOfOptionsSeen) {
                    tokens.addFirst("--");
                }
                break;
            }

            // Final command: full parsing (options + positionals + required validation)
            for (CommandModel parentModel : deferredParentModels) {
                validateRequiredOptions(parentModel.cmd, parentModel.options,
                        parentModel.seenFields, parentModel.userProvidedFields);
            }
            setUsageCtx(cmd, commandPath, commandConfig, agentMode);
            parseInto(cmd, out, err, tokens, converters, preParsedFields,
                    preDefaultedFields, agentMode, commandChain);
            if (parseOnly) return cmd;
            return invoke(cmd);

        } catch (UsageEx e) {
            if (parseOnly) {
                if (e.help || e.version) {
                    throw new IllegalArgumentException(PARSE_MODE_HELP_MSG, e);
                }
                throw new IllegalArgumentException(e.getMessage(), e);
            }
            Object target = e.cmd != null ? e.cmd : root;
            if (e.help) {
                usage(target, out);
                return commandConfig.helpExitCode;
            }
            if (e.version) {
                version(root, out);
                return 0;
            }
            PrintStream errorStream = commandConfig.usageErrorsToStdout ? out : err;
            errorStream.println("Error: " + e.getMessage());
            if (agentMode && commandConfig.alertOnMixedStyleInAgent) {
                String hint = buildMixedStyleHint(e.cmd != null ? e.cmd : root, args, commandConfig);
                if (hint != null) {
                    errorStream.println(
                            "You may have used CLI-style options — try the agent form: " + hint);
                }
            }
            if (commandConfig.showUsageOnError) {
                errorStream.println();
                usage(target, errorStream);
            }
            return 2;
        } catch (FieldIsFinalException | IllegalStateException | IllegalArgumentException e) {
            throw e;
        } catch (Exception e) {
            // One rule for every execution failure (command, converter, verifier, constructor): exit 1,
            // one line "Error: <exception class>: <message>" on stderr, stack trace only with -Dfemtocli.stacktrace=true.
            Throwable failure = e instanceof ExecutionFailure ef ? ef.getCause()
                    : e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : e;
            if (failure instanceof InterruptedException) Thread.currentThread().interrupt();
            if (parseOnly) {
                throw new IllegalArgumentException(String.valueOf(failure), e);
            }
            reportExecutionFailure(err, failure);
            return 1;
        } finally {
            if (previous == null) USAGE_CONTEXT.remove(); else USAGE_CONTEXT.set(previous);
            if (previousRemoved == null) REMOVED_COMMANDS.remove(); else REMOVED_COMMANDS.set(previousRemoved);
            if (previousConverters == null) REGISTERED_CONVERTERS.remove(); else REGISTERED_CONVERTERS.set(previousConverters);
        }
    }

    /** System property that adds the stack trace of an execution failure to stderr (default: off). */
    static final String STACKTRACE_PROPERTY = "femtocli.stacktrace";

    /** An exception thrown by a command or extension (converter, verifier) while executing: exit code 1. */
    static final class ExecutionFailure extends RuntimeException {
        ExecutionFailure(Throwable cause) {
            super(String.valueOf(cause), cause);
        }
    }

    private static void reportExecutionFailure(PrintStream err, Throwable failure) {
        err.println("Error: " + failure);
        if (Boolean.getBoolean(STACKTRACE_PROPERTY)) failure.printStackTrace(err);
    }

    private static void normalizeBareOptionTokens(Object cmdForErrors, Deque<String> tokens, CommandModel model,
                                                  Map<Class<?>, TypeConverter<?>> converters) throws UsageEx {
        if (tokens.isEmpty() || model == null) return;
        List<String> normalized = new ArrayList<>(tokens.size());
        boolean seenSubcommand = false;
        boolean expectOptionValue = false;
        boolean endOfOptions = false;
        for (String t : tokens) {
            if (seenSubcommand || endOfOptions) {
                // After a subcommand token or "--", stop normalizing — remaining tokens are literal / belong to the subcommand
                normalized.add(t);
            } else if ("--".equals(t)) {
                endOfOptions = true;
                normalized.add(t);
            } else if (expectOptionValue) {
                normalized.add(t);
                expectOptionValue = false;
            } else {
                normalized.add(normalizeBareOptionToken(cmdForErrors, t, model));
                OptionMeta option = t.contains("=") ? null : model.optionsByName.get(t);
                expectOptionValue = option != null && takesSeparateValue(option, converters);
                // Check if this token is a subcommand name (un-normalized)
                if (!t.startsWith("-") && !t.contains("=")
                        && (findSubcommand(cmdForErrors, t) != null
                            || findSubcommandMethod(cmdForErrors.getClass(), t) != null)) {
                    seenSubcommand = true;
                }
            }
        }
        tokens.clear();
        tokens.addAll(normalized);
    }

    private static boolean takesSeparateValue(OptionMeta option, Map<Class<?>, TypeConverter<?>> converters) {
        Option opt = option.opt;
        // every declared zero-minimum arity may occur without a value (matches parseOption)
        if (!opt.arity().isEmpty() && parseRange(opt.arity())[0] == 0) return false;
        Class<?> type = option.field.getType();
        return !isBooleanType(type) || !opt.converterMethod().isBlank()
                || opt.converter() != TypeConverter.NullTypeConverter.class || converters.containsKey(type);
    }

    private static String normalizeBareOptionToken(Object cmdForErrors, String token, CommandModel model) throws UsageEx {
        if (token.isEmpty() || token.startsWith("-")) {
            return token;
        }
        // help/version as bare tokens (including the short spellings shown in agent help and explicit true)
        // The short aliases "h" and "V" never shadow an option the application declared with that name.
        boolean userOwnsShortName = ("h".equals(token) || "V".equals(token)) && !getCandidates(model, token, false).isEmpty();
        if ("help".equals(token) || ("h".equals(token) && !userOwnsShortName) || "help=true".equals(token)) return "--help";
        if ("version".equals(token) || ("V".equals(token) && !userOwnsShortName) || "version=true".equals(token)) return "--version";

        // Support bare boolean flags without '=' in agent mode, if unambiguous and boolean.
        // Example: "flag" is normalized to "--flag" if --flag is a known boolean option.
        if (!token.contains("=")) {
            // Keep subcommand tokens intact; command routing should win over option shorthand.
            if (findSubcommand(cmdForErrors, token) != null
                    || findSubcommandMethod(cmdForErrors.getClass(), token) != null) {
                return token;
            }
            List<String> candidates = getCandidates(model, token, true);
            if (candidates.size() == 1) {
                return candidates.get(0);
            }
            if (candidates.size() > 1) {
                Set<Field> fields = new HashSet<>();
                for (String candidate : candidates) fields.add(model.optionsByName.get(candidate).field);
                if (fields.size() == 1) {
                    for (String candidate : candidates) {
                        if (candidate.startsWith("--")) return candidate;
                    }
                    return candidates.get(0);
                }
                throw new UsageEx(cmdForErrors,
                        "Ambiguous bare option '" + token + "' (use full name): " + String.join(", ", candidates));
            }
            return token;
        }

        // Only treat tokens containing '=' as potential bare options to avoid interfering with positionals/subcommands.
        int eq = token.indexOf('=');
        String bareName = token.substring(0, eq);
        if (bareName.isBlank()) {
            return token;
        }

        List<String> candidates = getCandidates(model, bareName, false);

        if (candidates.isEmpty()) {
            return token;
        }
        // If multiple candidates exist but they all map to the same field, pick the long form if present.
        if (candidates.size() > 1) {
            // Check whether there are multiple distinct target fields
            Set<Field> fields = new HashSet<>();
            for (String c : candidates) {
                fields.add(model.optionsByName.get(c).field);
            }
            if (fields.size() == 1) {
                for (String c : candidates) {
                    if (c.startsWith("--")) {
                        return c + token.substring(eq);
                    }
                }
                return candidates.get(0) + token.substring(eq);
            }

            throw new UsageEx(cmdForErrors,
                    "Ambiguous bare option '" + bareName + "' (use full name): " + String.join(", ", candidates));
        }
        return candidates.get(0) + token.substring(eq);
    }

    private static List<String> getCandidates(CommandModel model, String bareName, boolean requireBoolean) {
        List<String> candidates = new ArrayList<>();
        for (var e : model.optionsByName.entrySet()) {
            String optName = e.getKey();
            if (!optName.startsWith("-")) {
                continue;
            }

            OptionMeta meta = e.getValue();
            if (requireBoolean && !FemtoCli.isBooleanType(meta.field.getType())) {
                continue;
            }

            String stripped = optName.startsWith("--") ? optName.substring(2) : optName.substring(1);
            if (stripped.equals(bareName)) {
                candidates.add(optName);
            }
        }
        return candidates;
    }

    private static Command commandAnnotation(Object cmd) {
        if (cmd instanceof SubcommandMethodWrapper wrapper) return wrapper.methodCommand();
        return cmd.getClass().getAnnotation(Command.class);
    }

    private static String commandName(Object cmd) {
        Command c = commandAnnotation(cmd);
        return c != null && !c.name().isBlank()
                ? c.name()
                : cmd.getClass().getSimpleName().toLowerCase(Locale.ROOT);
    }

    static boolean isBooleanType(Class<?> c) {
        return c == boolean.class || c == Boolean.class;
    }



    /**
     * Peeks at the next token, normalizing bare {@code "help"} and {@code "version"}
     * to {@code "--help"} / {@code "--version"} in agent mode.
     *
     * <p><strong>Known limitation:</strong> In agent mode, this normalization happens
     * <em>before</em> subcommand lookup, so a subcommand literally named {@code "help"}
     * or {@code "version"} can never be reached in agent mode — the bare token is
     * always interpreted as the built-in help/version flag. Use {@code "--help"} /
     * {@code "--version"} explicitly if you need the flag, or avoid naming subcommands
     * {@code "help"} or {@code "version"} when agent mode is used.
     */
    private static String peekNormalized(Deque<String> tokens, boolean agentMode) {
        if (tokens.isEmpty()) return null;
        String next = tokens.peekFirst();
        if (agentMode) {
            if ("help".equals(next) || "help=true".equals(next)) return "--help";
            if ("version".equals(next) || "version=true".equals(next)) return "--version";
        }
        return next;
    }

    private static int checkHelpVersion(Deque<String> tokens, boolean agentMode,
                                            Object cmd, Object root, PrintStream out,
                                            List<String> commandPath, CommandConfig commandConfig) {
        Command ann = commandAnnotation(cmd);
        if (!commandConfig.effectiveMixinStandardHelpOptions(ann)) return -1;
        String next = peekNormalized(tokens, agentMode);
        if (next == null) return -1;
        if ("--help".equals(next) || "-h".equals(next) || "--help=true".equals(next)) {
            setUsageCtx(cmd, commandPath, commandConfig, agentMode);
            usage(cmd, out);
            return commandConfig.helpExitCode;
        }
        if ("--version".equals(next) || "-V".equals(next) || "--version=true".equals(next)) {
            setUsageCtx(cmd, commandPath, commandConfig, agentMode);
            version(root, out);
            return 0;
        }
        return -1;
    }

    private static boolean isHelpOrVersionToken(Deque<String> tokens, boolean agentMode) {
        String next = peekNormalized(tokens, agentMode);
        return "--help".equals(next) || "-h".equals(next) || "--help=true".equals(next)
                || "--version".equals(next) || "-V".equals(next) || "--version=true".equals(next);
    }



    /**
     * Use {@link Spec#usage()} instead
     */
    public static void usage(Object cmd, PrintStream out) {
        cmd = instantiateRoot(cmd);
        UsageContext ctx = USAGE_CONTEXT.get();
        if (ctx != null) {
            // Only the active command owns the accumulated path. Explicitly rendering an ancestor
            // or another target must not combine its model with the active child's path.
            List<String> path = ctx.command == cmd ? ctx.commandPath : List.of(commandName(cmd));
            usage(cmd, path, ctx.commandConfig, out, ctx.agentMode);
            return;
        }
        usage(cmd, List.of(commandName(cmd)), new CommandConfig(), out, false);
    }

    static void usage(Object cmd, List<String> commandPath, CommandConfig commandConfig, PrintStream out, boolean agentMode) {
        HelpRenderer.render(cmd, String.join(agentMode ? "," : " ", commandPath), commandConfig, out, agentMode);
    }

    public static void version(Object root, PrintStream out) {
        root = instantiateRoot(root);
        Command c = root.getClass().getAnnotation(Command.class);
        UsageContext ctx = USAGE_CONTEXT.get();
        String version = ctx != null ? ctx.commandConfig.effectiveVersion(c) : (c != null ? c.version() : "");
        out.println(!version.isBlank() ? version : "unknown");
    }

    /**
     * Configuration error when a declared option reuses a name of the built-in help/version options while those
     * are enabled (the built-in would silently win).
     */
    private static void rejectBuiltInNameClashes(Class<?> type, CommandConfig config, Set<Class<?>> visited) {
        if (!visited.add(type) || isCommandRemoved(type)) return;
        Command ann = type.getAnnotation(Command.class);
        if (config.effectiveMixinStandardHelpOptions(ann)) {
            Set<String> names;
            try {
                names = CommandModel.visibleOptionNamesOf(type, true);
            } catch (CommandModel.InvalidDeclarationException e) {
                names = Set.of(); // reported when the command is parsed
            }
            for (String name : names) {
                boolean help = name.equals("-h") || name.equals("--help");
                if (help || name.equals("-V") || name.equals("--version")) {
                    throw new IllegalArgumentException("Option name '" + name + "' declared in " + type.getName()
                            + " clashes with the built-in " + (help ? "help" : "version")
                            + " option; rename the option or disable the built-in options"
                            + " (mixinStandardHelpOptions = false)");
                }
            }
        }
        if (ann != null) {
            for (Class<?> sub : ann.subcommands()) rejectBuiltInNameClashes(sub, config, visited);
        }
    }

    private static void parseInto(Object cmd, PrintStream out, PrintStream err,
                                  Deque<String> tokens,
                                  Map<Class<?>, TypeConverter<?>> converters,
                                  Set<Field> preParsedFields) throws Exception {
        parseInto(cmd, out, err, tokens, converters, preParsedFields, false, List.of());
    }

    private static void parseInto(Object cmd, PrintStream out, PrintStream err,
                                  Deque<String> tokens,
                                  Map<Class<?>, TypeConverter<?>> converters,
                                  Set<Field> preParsedFields,
                                  boolean agentMode,
                                  List<Object> commandChain) throws Exception {
        parseInto(cmd, out, err, tokens, converters, preParsedFields, Set.of(), agentMode, commandChain);
    }

    private static void parseInto(Object cmd, PrintStream out, PrintStream err,
                                  Deque<String> tokens,
                                  Map<Class<?>, TypeConverter<?>> converters,
                                  Set<Field> preParsedFields,
                                  Set<Field> preDefaultedFields,
                                  boolean agentMode,
                                  List<Object> commandChain) throws Exception {
        var model = CommandModel.of(cmd);
        UsageContext ctx = USAGE_CONTEXT.get();
        if (ctx != null) {
            injectSpec(model, out, err, ctx.commandPath, ctx.commandConfig, commandChain, ctx.agentMode);
        } else {
            injectSpec(model, out, err, List.of(commandName(model.cmd)), new CommandConfig(), commandChain, false);
        }
        CommandConfig config = ctx != null ? ctx.commandConfig : new CommandConfig();

        if (agentMode) {
            normalizeBareOptionTokens(cmd, tokens, model, converters);
        }

        List<String> positionals = parseOptions(model, cmd, tokens, converters, config, false,
                preParsedFields, preDefaultedFields);

        // Bind positionals based on index/arity
        bindPositionals(cmd, positionals, model.parameters, converters);

        // Validate required options
        validateRequiredOptions(cmd, model.options, model.seenFields, model.userProvidedFields);
    }

    /**
     * token and leaves it in the queue.
     */
    private static List<String> parseOptions(CommandModel model, Object cmd, Deque<String> tokens,
                                             Map<Class<?>, TypeConverter<?>> converters,
                                             CommandConfig config, boolean stopAtNonOption,
                                             Set<Field> preParsedFields,
                                             Set<Field> preDefaultedFields) throws Exception {
        Set<Field> seenFields = new HashSet<>(preParsedFields);
        Set<Field> seenFieldsWithoutValue = new HashSet<>();
        Map<Field, List<String>> multiValueFields = new HashMap<>();
        List<String> positionals = new ArrayList<>();
        boolean acceptOptions = true;

        while (!tokens.isEmpty()) {
            String token = stopAtNonOption ? tokens.peekFirst() : tokens.removeFirst();

            // Only treat --help/-h/--version/-V as special flags when options are still accepted
            // (i.e. before the "--" end-of-options marker) AND standard help options are enabled.
            // When mixinStandardHelpOptions is disabled, these tokens should be parsed as normal options.
            boolean standardHelpEnabled = config.effectiveMixinStandardHelpOptions(
                    cmd instanceof SubcommandMethodWrapper w ? w.methodCommand()
                            : cmd.getClass().getAnnotation(Command.class));
            if (acceptOptions && standardHelpEnabled && ("--help".equals(token) || "-h".equals(token) || "--help=true".equals(token))) {
                applyMultiValueFields(model, multiValueFields, converters, preParsedFields);
                if (!positionals.isEmpty() && !model.parameters.isEmpty()) {
                    bindPositionals(cmd, positionals, model.parameters, converters);
                }
                if (stopAtNonOption) tokens.removeFirst();
                throw UsageEx.help(cmd);
            }
            if (acceptOptions && standardHelpEnabled && ("--version".equals(token) || "-V".equals(token) || "--version=true".equals(token))) {
                applyMultiValueFields(model, multiValueFields, converters, preParsedFields);
                if (!positionals.isEmpty() && !model.parameters.isEmpty()) {
                    bindPositionals(cmd, positionals, model.parameters, converters);
                }
                if (stopAtNonOption) tokens.removeFirst();
                throw UsageEx.version();
            }

            if (acceptOptions && "--".equals(token)) {
                if (stopAtNonOption) tokens.removeFirst();
                acceptOptions = false;
                model.endOfOptionsSeen = true;
                continue;
            }

            if (acceptOptions && token.startsWith("-")) {
                if (stopAtNonOption) tokens.removeFirst();
                parseOption(model, cmd, token, tokens, seenFields, seenFieldsWithoutValue, multiValueFields, converters, config);
            } else if (stopAtNonOption) {
                break;
            } else {
                positionals.add(token);
            }
        }

        // Apply multi-value fields
        applyMultiValueFields(model, multiValueFields, converters, preParsedFields);

        // Save the explicitly user-provided fields before defaults are applied
        model.userProvidedFields = new HashSet<>(seenFields);

        // Apply default values for unseen options
        applyDefaultValues(model, seenFields, seenFieldsWithoutValue, converters, preDefaultedFields);

        // Already-applied defaults satisfy requiredness without becoming user-provided fields.
        seenFields.addAll(preDefaultedFields);
        model.seenFields = seenFields;

        return positionals;
    }

    private static Object invokeConverterMethod(String spec, Object cmd, String raw, Class<?> targetType, Object methodTarget) throws Exception {
        Class<?> commandClass = cmd != null ? cmd.getClass() : null;
        Class<?> primaryClass = methodTarget != null && methodTarget != cmd ? methodTarget.getClass() : commandClass;
        Class<?> fallbackClass = primaryClass != commandClass ? commandClass : null;
        Method m = resolveMethod(spec, primaryClass, fallbackClass);
        if (m.getParameterCount() != 1 || m.getParameterTypes()[0] != String.class) {
            throw new IllegalStateException("Converter method must take a single String argument: " + spec);
        }
        // Determine the correct receiver: use methodTarget if the method was found on its class
        Object receiver = cmd;
        if (methodTarget != null && methodTarget != cmd
                && m.getDeclaringClass().isAssignableFrom(methodTarget.getClass())
                && (cmd == null || !m.getDeclaringClass().isAssignableFrom(cmd.getClass()))) {
            receiver = methodTarget;
        }
        Object result = invokeResolvedMethod(m, receiver, "Converter", spec, raw);
        if (result == null) {
            // a void method or a null result for a primitive target can never be assigned
            if (m.getReturnType() == void.class || targetType.isPrimitive()) {
                throw new IllegalStateException("Converter result type mismatch: " + spec);
            }
            return null;
        }
        if (targetType.isInstance(result)
            || (targetType == int.class && result.getClass() == Integer.class)
            || (targetType == long.class && result.getClass() == Long.class)
            || (targetType == double.class && result.getClass() == Double.class)
            || (targetType == float.class && result.getClass() == Float.class)
            || (targetType == boolean.class && result.getClass() == Boolean.class)
            || (targetType == short.class && result.getClass() == Short.class)
            || (targetType == byte.class && result.getClass() == Byte.class)
            || (targetType == char.class && result.getClass() == Character.class)) return result;
        throw new IllegalStateException("Converter result type mismatch: " + spec);
    }

    private static Object invokeResolvedMethod(Method m, Object instance, String kind, String spec, Object arg) throws Exception {
        boolean isStatic = java.lang.reflect.Modifier.isStatic(m.getModifiers());
        Object receiver = isStatic ? null : instance;
        if (!isStatic && instance == null) {
            throw new IllegalStateException(kind + " method requires a command instance: " + spec);
        }
        m.setAccessible(true);
        try {
            return m.invoke(receiver, arg);
        } catch (java.lang.reflect.InvocationTargetException e) {
            Throwable cause = e.getCause();
            if (cause instanceof Error error) throw error;
            if (cause instanceof IllegalArgumentException || cause instanceof VerifierException) throw (RuntimeException) cause;
            if (cause != null) throw new ExecutionFailure(cause);
            throw e;
        }
    }

    /** Calls extension code: invalid input is signalled by IllegalArgumentException/VerifierException, anything else is an execution failure. */
    private static <T> T callExtension(java.util.concurrent.Callable<T> call) {
        try {
            return call.call();
        } catch (IllegalArgumentException | VerifierException | ExecutionFailure e) {
            throw e;
        } catch (Exception e) {
            throw new ExecutionFailure(e);
        }
    }

    private static void runVerifiers(Object cmdForErrors, Object value, Option opt, Parameters param, Object methodTarget) throws UsageEx {
        try {
            if (opt != null) {
                runVerifier(cmdForErrors, value, opt.verifier(), opt.verifierMethod(), methodTarget);
            }
            if (param != null) {
                runVerifier(cmdForErrors, value, param.verifier(), param.verifierMethod(), methodTarget);
            }
        } catch (java.lang.reflect.InvocationTargetException ite) {
            Throwable cause = ite.getCause();
            if (cause instanceof VerifierException ve) {
                throw new UsageEx(cmdForErrors, ve.getMessage());
            }
            throw new UsageEx(cmdForErrors, cause != null ? cause.getMessage() : ite.getMessage());
        } catch (IllegalStateException | ExecutionFailure e) {
            throw e;
        } catch (Exception e) {
            throw new UsageEx(cmdForErrors, e.getMessage());
        }
    }

    private static void runVerifier(Object cmdForErrors, Object value,
                                    @SuppressWarnings("rawtypes") Class<? extends Verifier> verifierClass,
                                    String verifierMethod, Object methodTarget) throws Exception {
        if (verifierClass != null && verifierClass != Verifier.NullVerifier.class) {
            //noinspection unchecked
            var verifier = newConverterOrVerifier(verifierClass);
            callExtension(() -> { verifier.verify(value); return null; });
        }
        if (!verifierMethod.isBlank()) {
            Class<?> commandClass = cmdForErrors != null ? cmdForErrors.getClass() : null;
            Class<?> primaryClass = methodTarget != null && methodTarget != cmdForErrors
                    ? methodTarget.getClass() : commandClass;
            Class<?> fallbackClass = primaryClass != commandClass ? commandClass : null;
            Method m = resolveMethod(verifierMethod, primaryClass, fallbackClass, value != null ? value.getClass() : null);
            if (m.getParameterCount() != 1) {
                throw new IllegalStateException("Verifier method must take a single argument: " + verifierMethod);
            }
            if (m.getReturnType() != void.class) {
                throw new IllegalStateException("Verifier method must return void: " + verifierMethod);
            }
            // Determine correct receiver for mixin methods
            Object receiver = cmdForErrors;
            if (methodTarget != null && methodTarget != cmdForErrors
                    && m.getDeclaringClass().isAssignableFrom(methodTarget.getClass())
                    && (cmdForErrors == null || !m.getDeclaringClass().isAssignableFrom(cmdForErrors.getClass()))) {
                receiver = methodTarget;
            }
            invokeResolvedMethod(m, receiver, "Verifier", verifierMethod, value);
        }
    }

    private static void parseOption(CommandModel model, Object cmd, String token, Deque<String> tokens,
                                    Set<Field> seenFields,
                                    Set<Field> seenFieldsWithoutValue,
                                    Map<Field, List<String>> multiValueFields,
                                    Map<Class<?>, TypeConverter<?>> converters,
                                    CommandConfig config) throws Exception {
        int eqIndex = token.indexOf('=');
        String name = eqIndex >= 0 ? token.substring(0, eqIndex) : token;
        String value = eqIndex >= 0 ? token.substring(eqIndex + 1) : null;

        OptionMeta optMeta = model.optionsByName.get(name);
        if (optMeta == null) {
            String errorMsg = "Unknown option: " + name;
            if (config.suggestSimilarOptions) {
                // Exclude hidden options from suggestions to avoid leaking their names
                Set<String> visibleOptions = new HashSet<>();
                for (var entry : model.optionsByName.entrySet()) {
                    if (!entry.getValue().opt.hidden()) {
                        visibleOptions.add(entry.getKey());
                    }
                }
                Command ann = cmd instanceof SubcommandMethodWrapper w ? w.methodCommand()
                        : cmd.getClass().getAnnotation(Command.class);
                if (config.effectiveMixinStandardHelpOptions(ann)) {
                    visibleOptions.addAll(Set.of("-h", "--help", "-V", "--version"));
                }
                String suggestion = findSimilarOption(name, visibleOptions);
                if (suggestion != null) {
                    String template = "\n" + config.similarOptionsSuggestionTemplate;
                    // Validate that template contains the required placeholder
                    if (!template.contains("${SUGGESTION}")) {
                        throw new IllegalArgumentException(
                            "Suggestion template must contain ${SUGGESTION}: " + config.similarOptionsSuggestionTemplate);
                    }
                    errorMsg += template.replace("${SUGGESTION}", suggestion);
                }
            }
            throw new UsageEx(cmd, errorMsg);
        }
        seenFields.add(optMeta.field);

        Option opt = optMeta.opt;

        Class<?> type = optMeta.field.getType();
        boolean isBoolean = isBooleanType(type);

        // If no explicit value is provided (no "=...")
        if (value == null) {
            // Check whether boolean should be flag vs requiring explicit value (when converter is present)
            boolean hasPerOptionConverter = opt != null && (!opt.converterMethod().isBlank() || opt.converter() != TypeConverter.NullTypeConverter.class);
            boolean hasRegisteredConverter = converters != null && converters.containsKey(type);
            boolean treatBooleanAsFlag = isBoolean && !hasPerOptionConverter && !hasRegisteredConverter;

            // Boolean flags also accept an explicit boolean value as the next token,
            // e.g. "--flag false" or "--flag yes".
            if (treatBooleanAsFlag) {
                if (!tokens.isEmpty()) {
                    String candidate = tokens.peekFirst();
                    try {
                        value = String.valueOf(parseBoolean(candidate));
                        tokens.removeFirst();
                    } catch (IllegalArgumentException ignored) {
                        // Not an explicit boolean value, so keep normal flag semantics.
                    }
                }
                if (value != null) {
                    convertVerifyAndSet(cmd, optMeta.target, optMeta.field, value, opt, null, converters);
                    seenFieldsWithoutValue.remove(optMeta.field);
                    return;
                }
                convertVerifyAndSet(cmd, optMeta.target, optMeta.field, "true", opt, null, converters);
                return;
            }

            // Optional-value occurrence; containers create an empty occurrence so they become [].
            if (value == null && opt != null && !opt.arity().isEmpty()) {
                int[] arity = parseRange(opt.arity());
                if (arity[0] == 0) {
                    if (type.isArray() || List.class.isAssignableFrom(type)) {
                        multiValueFields.computeIfAbsent(optMeta.field, k -> new ArrayList<>());
                    }
                    seenFieldsWithoutValue.add(optMeta.field);
                    return;
                }
            }

            // Otherwise a value is required
            if (value == null) {
                if (tokens.isEmpty()) {
                    throw new UsageEx(cmd, "Missing value for option: " + name);
                }
                String candidate = tokens.peekFirst();
                int candidateEq = candidate.indexOf('=');
                String candidateName = candidateEq >= 0 ? candidate.substring(0, candidateEq) : candidate;
                Command ann = cmd instanceof SubcommandMethodWrapper w ? w.methodCommand()
                        : cmd.getClass().getAnnotation(Command.class);
                boolean standardHelpEnabled = config.effectiveMixinStandardHelpOptions(ann);
                boolean builtInFlag = standardHelpEnabled && ("--help".equals(candidateName)
                        || "-h".equals(candidateName) || "--version".equals(candidateName) || "-V".equals(candidateName));
                if ("--".equals(candidate) || model.optionsByName.containsKey(candidateName) || builtInFlag) {
                    throw new UsageEx(cmd, "Missing value for option: " + name);
                }
                value = tokens.removeFirst();
            }
        }

        if (type.isArray() || List.class.isAssignableFrom(type)) {
            // Validate each occurrence independently; repeated occurrences do not share a maximum.
            List<String> occurrenceValues = new ArrayList<>();
            String delimiter = opt != null ? opt.split() : "";
            if (!delimiter.isEmpty()) {
                // Use Pattern.quote() to treat delimiter as literal string, not regex pattern
                occurrenceValues.addAll(List.of(value.split(java.util.regex.Pattern.quote(delimiter), -1)));
            } else {
                occurrenceValues.add(value);
            }
            if (opt != null && !opt.arity().isEmpty()) {
                int[] arity = parseRange(opt.arity());
                int maximum = arity[1] < 0 ? Integer.MAX_VALUE : arity[1];
                if (occurrenceValues.size() < arity[0] || occurrenceValues.size() > maximum) {
                    throw new UsageEx(cmd, "Option " + name + " requires " + opt.arity()
                            + " value(s) per occurrence, got " + occurrenceValues.size());
                }
            }
            multiValueFields.computeIfAbsent(optMeta.field, k -> new ArrayList<>()).addAll(occurrenceValues);
            seenFieldsWithoutValue.remove(optMeta.field);
        } else {
            convertVerifyAndSet(cmd, optMeta.target, optMeta.field, value, opt, null, converters);
            seenFieldsWithoutValue.remove(optMeta.field);
        }
    }

    private static void applyMultiValueFields(CommandModel model, Map<Field, List<String>> multiValueFields,
                                              Map<Class<?>, TypeConverter<?>> converters,
                                              Set<Field> preParsedFields) throws Exception {
        for (var entry : multiValueFields.entrySet()) {
            Field field = entry.getKey();
            List<String> values = entry.getValue();

            OptionMeta optMeta = model.optionByField.get(field);
            Option opt = optMeta != null ? optMeta.opt : field.getAnnotation(Option.class);
            Object target = optMeta != null ? optMeta.target : model.cmd;

            Class<?> type = field.getType();

            if (type.isArray()) {
                Class<?> componentType = resolveArrayComponentType(field, target.getClass());
                Object converted = convertToArray(values, componentType, field.getName(), opt, null, converters, model.cmd, target);
                if (preParsedFields.contains(field)) {
                    Object existing = field.get(target);
                    if (existing != null) {
                        int existingLength = Array.getLength(existing);
                        int appendedLength = Array.getLength(converted);
                        Object merged = Array.newInstance(componentType, existingLength + appendedLength);
                        System.arraycopy(existing, 0, merged, 0, existingLength);
                        System.arraycopy(converted, 0, merged, existingLength, appendedLength);
                        converted = merged;
                    }
                }
                field.set(target, converted);
            } else {
                List<Object> converted = convertToList(values, resolveListElementType(field, target.getClass()), field.getName(), opt, null, converters, model.cmd, target);
                if (preParsedFields.contains(field)) {
                    Object existing = field.get(target);
                    if (existing != null) {
                        @SuppressWarnings("unchecked")
                        List<Object> merged = new ArrayList<>((List<Object>) existing);
                        merged.addAll(converted);
                        converted = merged;
                    }
                }
                field.set(target, listForField(field, converted));
            }
        }
    }

    private static Object convertToArray(List<String> values, Class<?> componentType, String fieldName,
                                         Option opt, Parameters param,
                                         Map<Class<?>, TypeConverter<?>> converters, Object cmd, Object methodTarget) throws Exception {
        Object array = Array.newInstance(componentType, values.size());
        for (int i = 0; i < values.size(); i++) {
            Object converted = convert(values.get(i), componentType, fieldName, opt, param, converters, cmd, methodTarget);
            runVerifiers(cmd, converted, opt, param, methodTarget);
            Array.set(array, i, converted);
        }
        return array;
    }

    private static List<Object> convertToList(List<String> values, Class<?> elementType, String fieldName,
                                              Option opt, Parameters param,
                                              Map<Class<?>, TypeConverter<?>> converters, Object cmd, Object methodTarget) throws Exception {
        List<Object> list = new ArrayList<>();
        for (String v : values) {
            Object converted = convert(v, elementType, fieldName, opt, param, converters, cmd, methodTarget);
            runVerifiers(cmd, converted, opt, param, methodTarget);
            list.add(converted);
        }
        return list;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> listForField(Field field, List<Object> values) throws ReflectiveOperationException {
        if (field.getType().isInstance(values)) return values;
        var constructor = field.getType().getDeclaredConstructor();
        constructor.setAccessible(true);
        List<Object> result = (List<Object>) constructor.newInstance();
        result.addAll(values);
        return result;
    }

    /** Resolves the type variables of {@code declaring} as bound by the concrete class hierarchy of {@code concreteType}. */
    private static Map<TypeVariable<?>, Type> resolveTypeVariables(Class<?> concreteType, Class<?> declaring) {
        Map<TypeVariable<?>, Type> bindings = new HashMap<>();
        Class<?> current = concreteType;
        while (current != null && current != declaring) {
            Type genericParent = current.getGenericSuperclass();
            if (genericParent instanceof ParameterizedType parentType
                    && parentType.getRawType() instanceof Class<?> parentClass) {
                TypeVariable<?>[] variables = parentClass.getTypeParameters();
                Type[] values = parentType.getActualTypeArguments();
                for (int i = 0; i < variables.length; i++) {
                    Type value = values[i];
                    while (value instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
                        value = bindings.get(variable);
                    }
                    bindings.put(variables[i], value);
                }
                current = parentClass;
            } else {
                current = current.getSuperclass();
            }
        }
        return bindings;
    }

    private static Class<?> resolveArrayComponentType(Field field, Class<?> concreteType) {
        Type component = field.getGenericType() instanceof GenericArrayType genericArray
                ? genericArray.getGenericComponentType() : field.getType().getComponentType();
        Map<TypeVariable<?>, Type> bindings = resolveTypeVariables(concreteType, field.getDeclaringClass());
        while (component instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
            component = bindings.get(variable);
        }
        return component instanceof Class<?> componentClass ? componentClass : field.getType().getComponentType();
    }

    private static Class<?> resolveListElementType(Field field, Class<?> concreteType) {
        if (field.getGenericType() instanceof ParameterizedType parameterizedType) {
            Type[] typeArguments = parameterizedType.getActualTypeArguments();
            if (typeArguments.length == 1) {
                Type elementType = typeArguments[0];
                Map<TypeVariable<?>, Type> bindings = resolveTypeVariables(concreteType, field.getDeclaringClass());
                while (elementType instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
                    elementType = bindings.get(variable);
                }
                if (elementType instanceof java.lang.reflect.WildcardType wildcard
                        && wildcard.getLowerBounds().length == 0
                        && wildcard.getUpperBounds().length == 1) {
                    elementType = wildcard.getUpperBounds()[0];
                    while (elementType instanceof TypeVariable<?> variable && bindings.containsKey(variable)) {
                        elementType = bindings.get(variable);
                    }
                }
                if (elementType instanceof Class<?> elementClass) return elementClass;
            }
        }
        return String.class;
    }

    private static void applyDefaultValues(CommandModel model,
                                           Set<Field> seenFields,
                                           Set<Field> seenFieldsWithoutValue,
                                           Map<Class<?>, TypeConverter<?>> converters,
                                           Set<Field> preDefaultedFields) throws Exception {
        model.defaultedFields = new HashSet<>(preDefaultedFields);
        for (OptionMeta optMeta : model.options) {
            Field field = optMeta.field;
            Option opt = optMeta.opt;

            boolean shouldApply = !preDefaultedFields.contains(field)
                    && !opt.defaultValue().equals(NO_DEFAULT_VALUE)
                    && (!seenFields.contains(field) || seenFieldsWithoutValue.contains(field));

            if (shouldApply) {
                Class<?> type = field.getType();
                String defaultValue = opt.defaultValue();
                Object converted;
                if (type.isArray()) {
                    String splitDelim = opt != null ? opt.split() : "";
                    // Use Pattern.quote() to treat delimiter as literal string, not regex pattern  
                    List<String> splitValues = splitDelim.isEmpty() ? List.of(defaultValue) : List.of(defaultValue.split(java.util.regex.Pattern.quote(splitDelim), -1));
                    converted = convertToArray(splitValues, resolveArrayComponentType(field, optMeta.target.getClass()), field.getName(), opt, null, converters, model.cmd, optMeta.target);
                } else if (List.class.isAssignableFrom(type)) {
                    String splitDelim2 = opt != null ? opt.split() : "";
                    // Use Pattern.quote() to treat delimiter as literal string, not regex pattern
                    List<String> splitValues2 = splitDelim2.isEmpty() ? List.of(defaultValue) : List.of(defaultValue.split(java.util.regex.Pattern.quote(splitDelim2), -1));
                    converted = listForField(field, convertToList(splitValues2, resolveListElementType(field, optMeta.target.getClass()), field.getName(), opt, null, converters, model.cmd, optMeta.target));
                } else {
                    converted = convert(defaultValue, type, field.getName(), opt, null, converters, model.cmd, optMeta.target);
                }
                // convertToArray/convertToList already run verifiers for array/list types.
                // For scalar types, run verifiers explicitly to be consistent.
                if (!type.isArray() && !List.class.isAssignableFrom(type)) {
                    runVerifiers(model.cmd, converted, opt, null, optMeta.target);
                }
                optMeta.field.set(optMeta.target, converted);
                seenFields.add(field);
                model.defaultedFields.add(field);
            }
        }
    }

    private static void validateRequiredOptions(Object cmd, List<OptionMeta> options,
                                                Set<Field> seenFields,
                                                Set<Field> userProvidedFields) throws UsageEx {
        Map<String, OptionMeta> nameToMeta = new HashMap<>();
        for (OptionMeta optMeta : options) {
            Option opt = optMeta.opt;
            if (opt.required() && !seenFields.contains(optMeta.field)) {
                throw new UsageEx(cmd, "Missing required option: " + preferredOptionName(opt));
            }
            if (opt != null) {
                for (String name : opt.names()) nameToMeta.put(name, optMeta);
            }
        }
        // Validate that all prevents references point to known options
        for (OptionMeta optMeta : options) {
            if (optMeta.opt == null) continue;
            String[] preventsNames = optMeta.opt.prevents();
            if (preventsNames == null || preventsNames.length == 0) continue;
            for (String preventedName : preventsNames) {
                if (!nameToMeta.containsKey(preventedName)) {
                    throw new IllegalArgumentException(
                        "Option " + preferredOptionName(optMeta.opt) + " declares prevents={\"" + preventedName + "\"} but no such option exists");
                }
            }
        }
        // Check prevents constraints: only consider user-provided options, skip self-references
        for (OptionMeta optMeta : options) {
            if (!userProvidedFields.contains(optMeta.field) || optMeta.opt == null) continue;
            String[] preventsNames = optMeta.opt.prevents();
            if (preventsNames == null) continue;
            for (String preventedName : preventsNames) {
                OptionMeta preventedMeta = nameToMeta.get(preventedName);
                if (preventedMeta != null && preventedMeta.field != optMeta.field
                        && userProvidedFields.contains(preventedMeta.field)) {
                    throw new UsageEx(cmd,
                            "Options " + preferredOptionName(optMeta.opt) + " and " +
                            preferredOptionName(preventedMeta.opt) +
                            " cannot be used together");
                }
            }
        }
    }

    private static String preferredOptionName(Option opt) {
        if (opt == null || opt.names().length == 0) return "<option>";
        for (String n : opt.names()) if (n.startsWith("--")) return n;
        return opt.names()[0];
    }

    static int[] parseRange(String range) {
        if (range == null || range.isEmpty()) return new int[]{-2, -2}; // marker for "not specified"
        int dotDot = range.indexOf("..");
        if (dotDot >= 0) {
            String before = range.substring(0, dotDot);
            String after = range.substring(dotDot + 2);
            if (before.isEmpty()) {
                throw new IllegalArgumentException("Invalid range format: '" + range + "' (expected e.g. '0..1', '0..*')");
            }
            // Validate that start is not negative (arity ranges don't support negative values)
            try {
                int start = Integer.parseInt(before);
                if (start < 0) {
                    throw new IllegalArgumentException("Invalid range format: '" + range + "' (start cannot be negative)");
                }
                int end = "*".equals(after) || after.isEmpty() ? -1 : Integer.parseInt(after);
                if (end >= 0 && end < start) {
                    throw new IllegalArgumentException("Invalid range format: '" + range + "' (end must be >= start)");
                }
                return new int[]{start, end};
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid range format: '" + range + "' (expected integers)", e);
            }
        }
        int idx = Integer.parseInt(range);
        if (idx < 0) {
            throw new IllegalArgumentException("Invalid range value: '" + range + "' (must be >= 0)");
        }
        return new int[]{idx, idx};
    }

    static final class ParamInfo {
        final Field field;
        final Object target;
        final Parameters param;
        final int[] indexRange;
        final int[] arityRange;
        final boolean explicitIndexRange;

        ParamInfo(Field field, Object target, Parameters param, int[] indexRange, int[] arityRange) {
            this.field = field;
            this.target = target;
            this.param = param;
            this.indexRange = indexRange;
            this.arityRange = arityRange;
            this.explicitIndexRange = param.index().contains("..");
        }
    }

    static final class OptionMeta {
        final Field field;
        final Object target;
        final Option opt;

        OptionMeta(Field field, Object target, Option opt) {
            this.field = field;
            this.target = target;
            this.opt = opt;
        }
    }

    private static void bindPositionals(Object cmd, List<String> positionals, List<ParamInfo> paramInfos,
                                        Map<Class<?>, TypeConverter<?>> converters) throws Exception {
        if (paramInfos.isEmpty()) {
            if (!positionals.isEmpty()) {
                throw new UsageEx(cmd, "Unexpected parameter: " + positionals.get(0));
            }
            return;
        }

        // Track which positional slots have been consumed
        boolean[] consumed = new boolean[positionals.size()];

        for (ParamInfo paramInfo : paramInfos) {
            Field field = paramInfo.field;
            Parameters param = paramInfo.param;
            boolean isVarargs = isVarargsParam(paramInfo);

            int[] arityRange = paramInfo.arityRange;
            int[] arity;
            if (arityRange[0] == -2) {
                arity = isVarargs ? new int[]{0, Integer.MAX_VALUE} : new int[]{1, 1};
            } else {
                arity = new int[]{arityRange[0], arityRange[1] == -1 ? Integer.MAX_VALUE : arityRange[1]};
            }

            // Use the declared index as the starting position in the positionals list.
            // For unspecified indices (marker -2), fall back to the first unconsumed slot.
            int startIdx = paramInfo.indexRange[0];
            if (startIdx < 0) {
                startIdx = 0;
                while (startIdx < consumed.length && consumed[startIdx]) startIdx++;
            }

            if (isVarargs) {
                // Determine end bound from the index range annotation.
                // For varargs fields, a single index like "0" means "start from 0, consume all"
                // (only an explicit range like "0..2" limits the end).
                int endBound;
                boolean implicitSingleIndex = !paramInfo.explicitIndexRange
                        && paramInfo.indexRange[0] == paramInfo.indexRange[1];
                if (paramInfo.indexRange[1] < 0 || implicitSingleIndex) {
                    endBound = positionals.size(); // unbounded → consume to end
                } else {
                    endBound = Math.min(paramInfo.indexRange[1] + 1, positionals.size());
                }
                int actualStart = Math.min(startIdx, positionals.size());
                int actualEnd = Math.max(actualStart, endBound);
                int rangeSize = actualEnd - actualStart;
                int toConsume = Math.min(rangeSize, arity[1]);
                List<String> values = actualStart < positionals.size()
                        ? positionals.subList(actualStart, Math.min(actualStart + toConsume, positionals.size()))
                        : List.of();

                if (values.size() < arity[0]) {
                    throw new UsageEx(cmd, "Missing required parameter: " + positionalLabel(paramInfo));
                }
                if (values.isEmpty() && !param.defaultValue().equals(NO_DEFAULT_VALUE)) {
                    values = List.of(param.defaultValue());
                }

                Object target = paramInfo.target;
                if (field.getType().isArray()) {
                    field.set(target, convertToArray(values, resolveArrayComponentType(field, target.getClass()), field.getName(), null, paramInfo.param, converters, cmd, target));
                } else if (List.class.isAssignableFrom(field.getType())) {
                    field.set(target, listForField(field, convertToList(values, resolveListElementType(field, target.getClass()), field.getName(), null, paramInfo.param, converters, cmd, target)));
                } else if (!values.isEmpty()) {
                    convertVerifyAndSet(cmd, target, field, values.get(0), null, paramInfo.param, converters);
                }
                for (int i = actualStart; i < actualStart + values.size() && i < consumed.length; i++) consumed[i] = true;
            } else {
                // Validate: scalar fields can only accept a single value (arity max must be 1)
                if (arity[1] > 1) {
                    throw new IllegalArgumentException(
                            "Scalar field " + field.getName() + " cannot have arity > 1 (got " + arity[0] + ".." + arity[1] + ")");
                }

                boolean isOptional = arity[0] == 0 || "0..1".equals(param.arity());

                if (startIdx < positionals.size()) {
                    convertVerifyAndSet(cmd, paramInfo.target, field, positionals.get(startIdx), null, param, converters);
                    consumed[startIdx] = true;
                } else if (!isOptional && param.defaultValue().equals(NO_DEFAULT_VALUE)) {
                    throw new UsageEx(cmd, "Missing required parameter: " + positionalLabel(paramInfo));
                } else if (!param.defaultValue().equals(NO_DEFAULT_VALUE)) {
                    convertVerifyAndSet(cmd, paramInfo.target, field, param.defaultValue(), null, param, converters);
                }
            }
        }

        // Check for unconsumed positionals
        for (int i = 0; i < consumed.length; i++) {
            if (!consumed[i]) {
                throw new UsageEx(cmd, "Too many parameters");
            }
        }
    }

    private static String positionalLabel(ParamInfo paramInfo) {
        return paramInfo.param.paramLabel().isEmpty()
                ? "<" + paramInfo.field.getName() + ">"
                : paramInfo.param.paramLabel();
    }

    /* Builtins */
    private static final Map<Class<?>, TypeConverter<?>> BUILTIN_CONVERTERS;
    static {
        Map<Class<?>, TypeConverter<?>> m = new HashMap<>();
        m.put(String.class, (TypeConverter<String>) s -> s);
        TypeConverter<Integer> intConv = Integer::parseInt;
        m.put(int.class, intConv); m.put(Integer.class, intConv);
        TypeConverter<Long> longConv = Long::parseLong;
        m.put(long.class, longConv); m.put(Long.class, longConv);
        TypeConverter<Double> doubleConv = Double::parseDouble;
        m.put(double.class, doubleConv); m.put(Double.class, doubleConv);
        TypeConverter<Float> floatConv = Float::parseFloat;
        m.put(float.class, floatConv); m.put(Float.class, floatConv);
        TypeConverter<Short> shortConv = Short::parseShort;
        m.put(short.class, shortConv); m.put(Short.class, shortConv);
        TypeConverter<Byte> byteConv = Byte::parseByte;
        m.put(byte.class, byteConv); m.put(Byte.class, byteConv);
        TypeConverter<Character> charConv = s -> { if (s.length() != 1) throw new IllegalArgumentException("Expected a single character, got '" + s + "'"); return s.charAt(0); };
        m.put(char.class, charConv); m.put(Character.class, charConv);
        TypeConverter<Boolean> boolConv = FemtoCli::parseBoolean;
        m.put(boolean.class, boolConv); m.put(Boolean.class, boolConv);
        m.put(Path.class, (TypeConverter<Path>) Path::of);
        m.put(Duration.class, (TypeConverter<Duration>) FemtoCli::parseDuration);
        BUILTIN_CONVERTERS = m;
    }

    static Boolean parseBoolean(String raw) {
        if (raw == null) throw new IllegalArgumentException("Boolean value cannot be null");
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.equals("true") || s.equals("yes") || s.equals("on") || s.equals("1")) return Boolean.TRUE;
        if (s.equals("false") || s.equals("no") || s.equals("off") || s.equals("0")) return Boolean.FALSE;
        throw new IllegalArgumentException("Invalid boolean value: '" + raw + "' (expected true/false, yes/no, on/off, or 1/0)");
    }

    static Duration parseDuration(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("Duration cannot be null or empty");
        }
        String s = raw.trim();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == 'e' || c == 'E') {
                int end = i + 1;
                if (end < s.length() && (s.charAt(end) == '+' || s.charAt(end) == '-')) end++;
                int digits = end;
                while (end < s.length() && Character.isDigit(s.charAt(end))) end++;
                if (end > digits) {
                    i = end;
                    continue;
                }
            }
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || c == 'µ') break;
            i++;
        }

        String num = s.substring(0, i).trim();
        String unit = s.substring(i).trim().toLowerCase(java.util.Locale.ROOT);

        if (num.isEmpty()) {
            throw new IllegalArgumentException("Empty number in duration: " + raw);
        }
        if (unit.isEmpty()) {
            throw new IllegalArgumentException("Missing unit in duration: " + raw);
        }

        long nanosPerUnit;
        if ("ns".equals(unit)) nanosPerUnit = 1L;
        else if ("us".equals(unit) || "µs".equals(unit)) nanosPerUnit = 1_000L;
        else if ("ms".equals(unit)) nanosPerUnit = 1_000_000L;
        else if ("s".equals(unit)) nanosPerUnit = 1_000_000_000L;
        else if ("m".equals(unit)) nanosPerUnit = 60_000_000_000L;
        else if ("h".equals(unit)) nanosPerUnit = 3_600_000_000_000L;
        else if ("d".equals(unit)) nanosPerUnit = 86_400_000_000_000L;
        else throw new IllegalArgumentException("Invalid duration unit: " + unit);

        try {
            // Use exact long arithmetic for integer values to avoid double precision loss
            if (num.indexOf('.') < 0 && num.indexOf('e') < 0 && num.indexOf('E') < 0) {
                long intValue = Long.parseLong(num);
                long nanos = Math.multiplyExact(intValue, nanosPerUnit);
                return Duration.ofNanos(nanos);
            }
            // Exact decimal arithmetic: 2500.01h must be exactly 9_000_036 s, not off by a double rounding error
            java.math.BigDecimal nanos = new java.math.BigDecimal(num)
                    .multiply(java.math.BigDecimal.valueOf(nanosPerUnit))
                    .setScale(0, java.math.RoundingMode.HALF_UP);
            return Duration.ofNanos(nanos.longValueExact());
        } catch (ArithmeticException e) {
            throw new IllegalArgumentException("Duration value too large (overflow): " + raw, e);
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("Invalid duration number: " + num, e);
        }
    }

    /**
     * Invokes the command and returns the exit code.
     *
     * <p>Due to type erasure, the runtime cannot verify at compile time that a
     * {@link Callable} actually returns {@link Integer}. At runtime, a non-null,
     * non-{@code Integer} return value will cause an {@link IllegalStateException}.
     * Always use {@code Callable<Integer>}.
     */
    private static int invoke(Object cmd) throws Exception {
        if (cmd instanceof Callable<?> callable) {
            Object result;
            try {
                result = callable.call();
            } catch (ExecutionFailure e) {
                throw e;
            } catch (Exception e) {
                // the wrapper reports its own configuration errors (and maps application failures itself)
                if (cmd instanceof SubcommandMethodWrapper
                        && (e instanceof IllegalStateException || e instanceof IllegalArgumentException)) throw e;
                throw new ExecutionFailure(e);
            }
            if (result instanceof Integer i) return i;
            if (result == null) return 0;
            throw new IllegalStateException(
                "Command " + cmd.getClass().getName() + ".call() must return Integer, got " + result.getClass().getName());
        }
        if (cmd instanceof Runnable runnable) {
            try {
                runnable.run();
            } catch (Exception e) {
                throw new ExecutionFailure(e);
            }
            return 0;
        }
        throw new IllegalStateException("Command must implement Runnable or Callable<Integer>");
    }

    public static boolean hasSubcommands(Class<?> cmdClass) {
        return hasSubcommands(cmdClass, cmdClass.getAnnotation(Command.class));
    }

    static boolean hasSubcommands(Object cmd) {
        return hasSubcommands(cmd.getClass(), commandAnnotation(cmd));
    }

    private static boolean hasSubcommands(Class<?> cmdClass, Command ann) {
        if (ann != null) {
            for (Class<?> sub : ann.subcommands()) {
                if (!isCommandRemoved(sub)) return true;
            }
        }
        // Also check for @Command methods
        for (Method m : collectSubcommandMethods(cmdClass)) {
            if (m.getAnnotation(Command.class) != null) return true;
        }
        return false;
    }

    /**
     * Consume leading non-option tokens that are not subcommand names,
     * up to the number of fixed (non-varargs) positional parameters defined on the command.
     */
    private static List<String> consumeLeadingPositionalTokens(Object cmd, Deque<String> tokens,
                                                               CommandModel model, boolean agentMode) {
        List<String> consumed = new ArrayList<>();
        int fixedCount = 0;
        for (ParamInfo p : model.parameters) {
            if (!isVarargsParam(p)) {
                fixedCount++;
            }
        }
        for (int i = 0; i < fixedCount && !tokens.isEmpty(); i++) {
            String tok = tokens.peekFirst();
            if (tok.startsWith("-")) break;
            String normalized = agentMode && tok.length() > 1 && tok.startsWith("'") && tok.endsWith("'")
                    ? tok.substring(1, tok.length() - 1) : tok;
            if (findSubcommand(cmd, normalized) != null) break;
            if (findSubcommandMethod(cmd.getClass(), normalized) != null) break;
            if ("help".equals(normalized) || "version".equals(normalized)) break;
            tokens.removeFirst();
            consumed.add(tok);
        }
        return consumed;
    }

    private static void validateUniqueSubcommandNames(Class<?> cmdClass) {
        Set<String> names = new HashSet<>();
        Command ann = cmdClass.getAnnotation(Command.class);
        if (ann != null) {
            for (Class<?> sub : ann.subcommands()) {
                if (isCommandRemoved(sub)) continue;
                Command subAnn = sub.getAnnotation(Command.class);
                if (subAnn != null && !names.add(subAnn.name())) {
                    throw new IllegalArgumentException("Duplicate subcommand name '" + subAnn.name()
                            + "' on " + cmdClass.getName());
                }
            }
        }
        for (Method method : collectSubcommandMethods(cmdClass)) {
            Command subAnn = method.getAnnotation(Command.class);
            if (subAnn != null && !names.add(subAnn.name())) {
                throw new IllegalArgumentException("Duplicate subcommand name '" + subAnn.name()
                        + "' on " + cmdClass.getName());
            }
        }
    }

    private static Class<?> findSubcommand(Object cmd, String name) {
        Command ann = commandAnnotation(cmd);
        if (ann == null) return null;
        for (Class<?> sub : ann.subcommands()) {
            if (isCommandRemoved(sub)) continue;
            Command s = sub.getAnnotation(Command.class);
            if (s != null && s.name().equals(name)) return sub;
        }
        return null;
    }

    private static Method findSubcommandMethod(Class<?> cmdClass, String name) {
        for (Method m : collectSubcommandMethods(cmdClass)) {
            Command ann = m.getAnnotation(Command.class);
            if (ann != null && ann.name().equals(name)) return m;
        }
        return null;
    }

    static List<Method> collectSubcommandMethods(Class<?> cmdClass) {
        List<Method> methods = new ArrayList<>();
        Set<String> seenSignatures = new HashSet<>();

        for (Class<?> c = cmdClass; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Method m : c.getDeclaredMethods()) {
                String signature = methodSignature(m);
                if (!seenSignatures.add(signature)) {
                    continue;
                }

                if (c != cmdClass && java.lang.reflect.Modifier.isPrivate(m.getModifiers())) {
                    continue;
                }

                if (m.getAnnotation(Command.class) != null) {
                    methods.add(m);
                }
            }
        }
        for (Method m : cmdClass.getMethods()) {
            if (!m.isDefault() || m.isBridge() || m.isSynthetic()) continue;
            if (!seenSignatures.add(methodSignature(m))) continue;
            if (m.getAnnotation(Command.class) != null) methods.add(m);
        }

        return methods;
    }

    private static String methodSignature(Method m) {
        StringBuilder sb = new StringBuilder(m.getName()).append('(');
        Class<?>[] types = m.getParameterTypes();
        for (int i = 0; i < types.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(types[i].getName());
        }
        return sb.append(')').toString();
    }

    static List<Field> allFields(Class<?> type) {
        List<Field> fields = new ArrayList<>();
        for (Class<?> c = type; c != null && c != Object.class; c = c.getSuperclass()) {
            for (Field f : c.getDeclaredFields()) fields.add(f);
        }
        return fields;
    }

    private static final class UsageContext {
        final Object command;
        final List<String> commandPath;
        final CommandConfig commandConfig;
        final boolean agentMode;

        UsageContext(Object command, List<String> commandPath, CommandConfig commandConfig, boolean agentMode) {
            this.command = command;
            this.commandPath = commandPath;
            this.commandConfig = commandConfig;
            this.agentMode = agentMode;
        }
    }

    private static final ThreadLocal<UsageContext> USAGE_CONTEXT = new ThreadLocal<>();

    static final ThreadLocal<Set<Class<?>>> REMOVED_COMMANDS = new ThreadLocal<>();
    private static final ThreadLocal<Map<Class<?>, TypeConverter<?>>> REGISTERED_CONVERTERS = new ThreadLocal<>();

    static boolean optionTakesValue(OptionMeta option) {
        Class<?> type = option.field.getType();
        if (!isBooleanType(type)) return true;
        if (!option.opt.converterMethod().isBlank()
                || option.opt.converter() != TypeConverter.NullTypeConverter.class) return true;
        Map<Class<?>, TypeConverter<?>> converters = REGISTERED_CONVERTERS.get();
        return converters != null && converters.containsKey(type);
    }

    /** Returns the current set of removed command classes (never null). */
    static boolean isCommandRemoved(Class<?> commandClass) {
        Set<Class<?>> removed = REMOVED_COMMANDS.get();
        return removed != null && removed.contains(commandClass);
    }

    private static void setUsageCtx(Object cmd, List<String> commandPath, CommandConfig commandConfig, boolean agentMode) {
        USAGE_CONTEXT.set(new UsageContext(cmd, List.copyOf(commandPath), commandConfig, agentMode));
    }


    private static <T> T newConverterOrVerifier(Class<T> type) throws ReflectiveOperationException {
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        return constructor.newInstance();
    }

    private static Object convert(String value,
                                  Class<?> type,
                                  String fieldName,
                                  Option opt,
                                  Parameters param,
                                  Map<Class<?>, TypeConverter<?>> converters,
                                  Object cmdForErrors,
                                  Object methodTarget) throws UsageEx {
        try {
            // 0) Per-option converter method
            if (opt != null && !opt.converterMethod().isBlank()) {
                return invokeConverterMethod(opt.converterMethod(), cmdForErrors, value, type, methodTarget);
            }

            // 0b) Per-parameter converter method
            if (param != null && !param.converterMethod().isBlank()) {
                return invokeConverterMethod(param.converterMethod(), cmdForErrors, value, type, methodTarget);
            }

            // 1) Per-option converter class
            if (opt != null && opt.converter() != TypeConverter.NullTypeConverter.class) {
                TypeConverter<?> perOpt = newConverterOrVerifier(opt.converter());
                return callExtension(() -> perOpt.convert(value));
            }

            // 1b) Per-parameter converter class
            if (param != null && param.converter() != TypeConverter.NullTypeConverter.class) {
                TypeConverter<?> perParam = newConverterOrVerifier(param.converter());
                return callExtension(() -> perParam.convert(value));
            }

            // 2) Custom or built-in converter
            TypeConverter<?> tc = converters.get(type);
            if (tc == null) tc = BUILTIN_CONVERTERS.get(type);
            if (tc != null) { TypeConverter<?> custom = tc; return callExtension(() -> custom.convert(value)); }

            // Enums (case-insensitive)
            if (type.isEnum()) {
                @SuppressWarnings({"rawtypes", "unchecked"})
                Class<? extends Enum> e = (Class<? extends Enum>) type;
                Enum<?> caseInsensitiveMatch = null;
                for (Enum<?> c : e.getEnumConstants()) {
                    if (c.name().equals(value)) return c;
                    if (caseInsensitiveMatch == null && c.name().equalsIgnoreCase(value)) {
                        caseInsensitiveMatch = c;
                    }
                }
                if (caseInsensitiveMatch != null) return caseInsensitiveMatch;
                throw new IllegalArgumentException("'" + value + "' is not a valid value");
            }

            throw new UsageEx(cmdForErrors, "Unsupported field type: " + type.getName());
        } catch (UsageEx | IllegalStateException | ExecutionFailure e) {
            throw e;
        } catch (Exception e) {
            String displayName = preferredOptionName(opt);
            if (opt == null && param != null) {
                displayName = param.paramLabel().isEmpty() ? "<" + fieldName + ">" : param.paramLabel();
            } else if (opt == null) {
                displayName = "<" + fieldName + ">";
            }
            Throwable failure = e instanceof java.lang.reflect.InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : e;
            if (failure instanceof Error error) throw error;
            String reason = failure.getMessage() != null ? failure.getMessage() : failure.toString();
            throw new UsageEx(cmdForErrors, "Invalid value for " + displayName + ": " + reason);
        }
    }


    static String enumCandidates(Class<?> type, me.bechberger.femtocli.annotations.Option opt, String joiner) {
        if (type == null || !type.isEnum()) return "";
        Object[] constants = type.getEnumConstants();
        if (constants == null || constants.length == 0) return "";

        boolean showDescriptions = opt != null && opt.showEnumDescriptions();
        Method descMethod = null;

        if (showDescriptions) {
            try {
                try {
                    descMethod = type.getDeclaredMethod("getDescription");
                } catch (NoSuchMethodException ignored) {
                    descMethod = type.getMethod("getDescription");
                }
                descMethod.setAccessible(true);
                if (!String.class.isAssignableFrom(descMethod.getReturnType())) {
                    throw new IllegalStateException("Enum " + type.getName() +
                        " getDescription() must return String");
                }
            } catch (NoSuchMethodException e) {
                throw new IllegalStateException("Enum " + type.getName() +
                    " missing getDescription() method with showEnumDescriptions=true", e);
            }
        }

        StringBuilder sj = new StringBuilder();
        for (Object c : constants) {
            if (sj.length() > 0) sj.append(joiner);
            if (showDescriptions) {
                try {
                    String desc = (String) descMethod.invoke(c);
                    sj.append((desc != null && !desc.isBlank()) ? c + " (" + desc + ")" : String.valueOf(c));
                } catch (Exception e) {
                    throw new RuntimeException("Failed to invoke getDescription() on " + c, e);
                }
            } else {
                sj.append(((Enum<?>) c).name());
            }
        }
        return sj.toString();
    }


    /**
     * Injects a fresh {@link Spec} instance into every non-static {@code Spec}-typed field on the
     * command object and its {@code @Mixin} instances.
     */
    private static void injectSpec(CommandModel model,
                                   PrintStream out, PrintStream err,
                                   List<String> commandPath, CommandConfig commandConfig,
                                   List<Object> commandChain, boolean agentMode) throws Exception {
        Spec spec = new Spec(model.cmd, out, err, commandPath, commandConfig, commandChain, agentMode);
        for (Field f : allFields(model.cmd.getClass())) {
            if (Spec.class.isAssignableFrom(f.getType())
                    && !java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                f.setAccessible(true);
                f.set(model.cmd, spec);
            }
        }
        // Also inject Spec into @Mixin instances
        for (Field mf : allFields(model.cmd.getClass())) {
            if (mf.getAnnotation(me.bechberger.femtocli.annotations.Mixin.class) != null) {
                mf.setAccessible(true);
                Object mixin = mf.get(model.cmd);
                if (mixin != null) {
                    for (Field sf : allFields(mixin.getClass())) {
                        if (Spec.class.isAssignableFrom(sf.getType())
                                && !java.lang.reflect.Modifier.isStatic(sf.getModifiers())) {
                            sf.setAccessible(true);
                            sf.set(mixin, spec);
                        }
                    }
                }
            }
        }
    }

    private static Method resolveMethod(String spec, Class<?> defaultClass, Class<?> fallbackClass) throws ClassNotFoundException, NoSuchMethodException {
        return resolveMethod(spec, defaultClass, fallbackClass, null);
    }

    private static Method resolveMethod(String spec, Class<?> defaultClass, Class<?> fallbackClass,
                                        Class<?> argumentType) throws ClassNotFoundException, NoSuchMethodException {
        int hash = spec.indexOf('#');
        String classPart = hash >= 0 ? spec.substring(0, hash) : null;
        String methodPart = hash >= 0 ? spec.substring(hash + 1) : spec;

        Class<?> owner;
        if (classPart == null || classPart.isBlank()) {
            owner = Objects.requireNonNull(defaultClass, "No default class available for method: " + spec);
        } else {
            try {
                owner = resolveClass(classPart, defaultClass);
            } catch (ClassNotFoundException e) {
                if (fallbackClass == null) throw e;
                owner = resolveClass(classPart, fallbackClass);
            }
        }

        // Collect declared methods through superclasses so non-public inherited helpers remain visible.
        Set<Method> candidates = new LinkedHashSet<>();
        Set<String> coveredSignatures = new HashSet<>();
        for (Class<?> c = owner; c != null && c != Object.class; c = c.getSuperclass()) {
            // A method overridden by a more derived class is not a separate candidate.
            Set<String> classSignatures = new HashSet<>();
            for (Method m : c.getDeclaredMethods()) {
                if (!m.getName().equals(methodPart) || m.isBridge() || m.isSynthetic()) continue;
                String signature = methodSignature(m);
                classSignatures.add(signature);
                if (!coveredSignatures.contains(signature)) candidates.add(m);
            }
            coveredSignatures.addAll(classSignatures);
        }
        for (Method m : owner.getMethods()) {
            if (m.getName().equals(methodPart) && !m.isBridge() && !m.isSynthetic() && coveredSignatures.add(methodSignature(m))) candidates.add(m);
        }

        if (candidates.isEmpty()) {
            // If method not found on the primary class, try the fallback class (e.g., mixin class)
            if (fallbackClass != null && fallbackClass != owner) {
                return resolveMethod(spec, fallbackClass, null, argumentType);
            }
            throw new NoSuchMethodException("Cannot find method " + methodPart + " on " + owner.getName());
        }
        if (candidates.size() == 1) {
            return candidates.iterator().next();
        }

        // Multiple overloads found — first prefer methods compatible with the converted value.
        if (argumentType != null) {
            List<Method> compatible = new ArrayList<>();
            for (Method m : candidates) {
                if (m.getParameterCount() == 1
                        && boxed(m.getParameterTypes()[0]).isAssignableFrom(argumentType)) {
                    compatible.add(m);
                }
            }
            if (compatible.size() == 1) return compatible.get(0);
            List<Method> mostSpecific = new ArrayList<>(compatible);
            for (Method candidate : compatible) {
                Class<?> candidateType = boxed(candidate.getParameterTypes()[0]);
                for (Method other : compatible) {
                    Class<?> otherType = boxed(other.getParameterTypes()[0]);
                    if (candidateType != otherType && candidateType.isAssignableFrom(otherType)) {
                        mostSpecific.remove(candidate);
                        break;
                    }
                }
            }
            if (mostSpecific.size() == 1) return mostSpecific.get(0);
        }

        // Converter methods must accept (String); verifier methods must accept exactly one arg.
        // Prefer the (String) overload since it satisfies both use-cases.
        List<Method> singleString = new ArrayList<>();
        List<Method> singleArg = new ArrayList<>();
        for (Method m : candidates) {
            if (m.getParameterCount() == 1) {
                if (m.getParameterTypes()[0] == String.class) {
                    singleString.add(m);
                } else {
                    singleArg.add(m);
                }
            }
        }
        if (singleString.size() == 1) return singleString.get(0);
        if (singleString.isEmpty() && singleArg.size() == 1) return singleArg.get(0);

        // Still ambiguous — report clearly
        StringBuilder sb = new StringBuilder("Ambiguous method reference '")
                .append(spec).append("' on ").append(owner.getName())
                .append(": found ").append(candidates.size()).append(" overloads (");
        boolean first = true;
        for (Method m : candidates) {
            if (!first) sb.append(", ");
            sb.append(m.getReturnType().getSimpleName()).append(" ").append(m.getName()).append("(");
            Class<?>[] params = m.getParameterTypes();
            for (int i = 0; i < params.length; i++) {
                if (i > 0) sb.append(", ");
                sb.append(params[i].getSimpleName());
            }
            sb.append(")");
            first = false;
        }
        sb.append("). Ensure exactly one overload with a single parameter exists.");
        throw new IllegalStateException(sb.toString());
    }

    private static Class<?> boxed(Class<?> type) {
        if (!type.isPrimitive()) return type;
        if (type == int.class) return Integer.class;
        if (type == long.class) return Long.class;
        if (type == double.class) return Double.class;
        if (type == float.class) return Float.class;
        if (type == boolean.class) return Boolean.class;
        if (type == short.class) return Short.class;
        if (type == byte.class) return Byte.class;
        if (type == char.class) return Character.class;
        return type;
    }

    private static Class<?> resolveClass(String classPart, Class<?> defaultClass) throws ClassNotFoundException {
        if (defaultClass != null) {
            ClassLoader loader = defaultClass.getClassLoader();
            for (Class<?> c = defaultClass; c != null; c = c.getEnclosingClass()) {
                try { return Class.forName(c.getName() + "$" + classPart, true, loader); }
                catch (ClassNotFoundException ignored) {}
            }
            Package p = defaultClass.getPackage();
            if (p != null && !p.getName().isBlank()) {
                try { return Class.forName(p.getName() + "." + classPart, true, loader); }
                catch (ClassNotFoundException ignored) {}
            }
            return Class.forName(classPart, true, loader);
        }
        return Class.forName(classPart);
    }

    /** Returns true if the parameter field accepts multiple / varargs values. */
    static boolean isVarargsParam(ParamInfo p) {
        return List.class.isAssignableFrom(p.field.getType())
                || p.field.getType().isArray();
    }

    /** Binds supplied positionals, or applies defaults without enforcing parent requiredness. */
    private static void maybeBindPositionals(Object cmd, List<String> positionals,
                                              CommandModel model,
                                              Map<Class<?>, TypeConverter<?>> converters) throws Exception {
        if (!positionals.isEmpty()) {
            bindPositionals(cmd, positionals, model.parameters, converters);
            return;
        }
        // Required parent positionals intentionally do not block child selection, but omitted
        // optional defaults (including containers) must still be visible to the selected child.
        for (ParamInfo paramInfo : model.parameters) {
            if (paramInfo.param.defaultValue().equals(NO_DEFAULT_VALUE)) continue;
            boolean container = isVarargsParam(paramInfo);
            int minimum = paramInfo.arityRange[0] == -2 ? (container ? 0 : 1) : paramInfo.arityRange[0];
            if (minimum != 0) continue;
            Field field = paramInfo.field;
            Object target = paramInfo.target;
            String defaultValue = paramInfo.param.defaultValue();
            if (field.getType().isArray()) {
                field.set(target, convertToArray(List.of(defaultValue), resolveArrayComponentType(field, target.getClass()),
                        field.getName(), null, paramInfo.param, converters, cmd, target));
            } else if (List.class.isAssignableFrom(field.getType())) {
                List<Object> converted = convertToList(List.of(defaultValue), resolveListElementType(field, target.getClass()),
                        field.getName(), null, paramInfo.param, converters, cmd, target);
                converted = listForField(field, converted);
                field.set(target, converted);
            } else {
                convertVerifyAndSet(cmd, target, field, defaultValue, null, paramInfo.param, converters);
            }
        }
    }



    /** Converts a raw string, runs verifiers, and assigns the result to a field. */
    private static void convertVerifyAndSet(Object cmdForErrors, Object target, Field field,
                                             String value, Option opt, Parameters param,
                                             Map<Class<?>, TypeConverter<?>> converters) throws Exception {
        Object converted = convert(value, field.getType(), field.getName(), opt, param, converters, cmdForErrors, target);
        if (converted == null && field.getType().isPrimitive()) {
            throw new IllegalStateException("Converter result type mismatch: null cannot be assigned to "
                    + field.getType().getName() + " field " + field.getName());
        }
        runVerifiers(cmdForErrors, converted, opt, param, target);
        field.set(target, converted);
    }

    /**
     * If any argv token, when split on spaces, yields sub-tokens that are all recognized option
     * or subcommand names in {@code cmd}, returns the suggested comma-separated form; otherwise null.
     */
    private static String buildMixedStyleHint(Object cmd, String[] argv, CommandConfig commandConfig) {
        if (cmd == null || argv == null || argv.length == 0) return null;
        Set<String> known = new HashSet<>();
        try {
            CommandModel model = CommandModel.of(cmd);
            for (var entry : model.optionsByName.entrySet()) {
                if (!entry.getValue().opt.hidden()) known.add(entry.getKey());
            }
        } catch (Exception ignored) {
            return null;
        }
        Command ann = commandAnnotation(cmd);
        if (commandConfig.effectiveMixinStandardHelpOptions(ann)) {
            known.addAll(Set.of("-h", "--help", "-V", "--version"));
        }
        if (ann != null) {
            for (Class<?> sub : ann.subcommands()) {
                if (isCommandRemoved(sub)) continue;
                Command subAnn = sub.getAnnotation(Command.class);
                if (subAnn != null) {
                    known.add(subAnn.name());
                    // Collect the same metadata without executing application constructors.
                    try {
                        known.addAll(CommandModel.visibleOptionNamesOf(sub));
                    } catch (CommandModel.InvalidDeclarationException ignored) {
                        // hints are best effort; the invalid declaration is reported when that command runs
                    }
                }
            }
        }
        for (Method method : collectSubcommandMethods(cmd.getClass())) {
            Command methodCommand = method.getAnnotation(Command.class);
            if (methodCommand != null) known.add(methodCommand.name());
        }
        if (known.isEmpty()) return null;
        List<String> suggestion = new ArrayList<>();
        boolean anyExpanded = false;
        for (String token : argv) {
            String[] parts = token.split(" ");
            if (parts.length > 1) {
                boolean allKnown = Arrays.stream(parts)
                        .map(p -> p.contains("=") ? p.substring(0, p.indexOf('=')) : p)
                        .allMatch(known::contains);
                if (allKnown) {
                    anyExpanded = true;
                    for (String part : parts) suggestion.add(escapeAgentHintPart(part));
                    continue;
                }
            }
            suggestion.add(token);
        }
        return anyExpanded ? String.join(",", suggestion) : null;
    }

    private static String escapeAgentHintPart(String part) {
        int equals = part.indexOf('=');
        String prefix = equals >= 0 ? part.substring(0, equals + 1) : "";
        String value = equals >= 0 ? part.substring(equals + 1) : part;
        return prefix + value.replace("\\", "\\\\").replace(",", "\\,").replace("=", "\\=");
    }

    private static String findSimilarOption(String invalid, Set<String> validOptions) {
        if (validOptions.isEmpty()) return null;
        String best = null;
        int bestDist = Integer.MAX_VALUE;
        for (String valid : validOptions) {
            // Inline Levenshtein distance
            int len1 = invalid.length(), len2 = valid.length();
            int[] prev = new int[len2 + 1], curr = new int[len2 + 1];
            for (int j = 0; j <= len2; j++) prev[j] = j;
            for (int i = 1; i <= len1; i++) {
                curr[0] = i;
                for (int j = 1; j <= len2; j++) {
                    curr[j] = invalid.charAt(i - 1) == valid.charAt(j - 1) ? prev[j - 1] :
                        1 + Math.min(prev[j], Math.min(curr[j - 1], prev[j - 1]));
                }
                int[] tmp = prev; prev = curr; curr = tmp;
            }
            if (prev[len2] < bestDist) { bestDist = prev[len2]; best = valid; }
        }
        return bestDist <= Math.max(2, invalid.length() / 2) ? best : null;
    }
}
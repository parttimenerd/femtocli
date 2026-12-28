package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.CommandConfig;
import me.bechberger.femtocli.FemtoCli;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import picocli.CommandLine;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.PrintWriter;
import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Deterministic, generated-spec differential corpus for round 4. */
class DifferentialFuzzTest {
    private static final int CASE_COUNT = 20_000;
    private static final long SPEC_SEED = 0x4f3a92b1L;
    private static final long ARGS_SEED = 0x19c37d45L;
    private static final Path WORK = Path.of("target", "round4-generated");
    private static final Path REPORT = Path.of("target", "round4-differential-report.txt");
    private static URLClassLoader generatedLoader;

    enum Kind { STRING, INT, LONG, DOUBLE, CHAR, BOOL, ENUM, STRING_LIST, INT_LIST, STRING_ARRAY }

    record Opt(int index, Kind kind, String shortName, String longName, String arity,
               boolean required, String defaultValue, String split) {
        String field() { return "f" + index; }
    }

    enum PosKind { NONE, REQUIRED, OPTIONAL_DEFAULT, REST, REQUIRED_REST, TWO_SCALARS }

    record CmdSpec(String className, String childClassName, List<Opt> options,
                   PosKind positional, boolean hasChild, CmdSpec child) {}

    record RunOutcome(String category, String snapshot, String detail) {}

    @AfterAll
    static void cleanUp() throws Exception {
        if (generatedLoader != null) generatedLoader.close();
        deleteTree(WORK);
        if (!Boolean.getBoolean("femtocli.regression.report")) Files.deleteIfExists(REPORT);
    }

    @Test
    void generatedTwentyThousandCaseDifferentialCorpus() throws Exception {
        List<CmdSpec> specs = generateSpecs();
        assertEquals(32, specs.size());
        assertTrue(specs.stream().allMatch(s -> s.options.size() >= 1 && s.options.size() <= 8));
        compileSpecs(specs);

        Random random = new Random(ARGS_SEED);
        Map<String, Integer> counts = new LinkedHashMap<>();
        Map<String, List<String>> examples = new LinkedHashMap<>();
        int compared = 0;
        int agreements = 0;
        int uncaughtFemto = 0;
        for (int caseId = 0; caseId < CASE_COUNT; caseId++) {
            CmdSpec spec = specs.get(random.nextInt(specs.size()));
            String[] args = randomArgs(spec, new Random(random.nextLong()));
            Class<?> rootClass = generatedLoader.loadClass(spec.className());
            RunOutcome femto = runFemto(rootClass, args);
            RunOutcome pico = runPico(rootClass, args);
            compared++;
            String difference = difference(femto, pico);
            if (difference == null) agreements++;
            if (femto.category().startsWith("THREW_")) uncaughtFemto++;
            if (difference != null) {
                String key = difference + ("VALUES".equals(difference) ? " " + spec.className() : "")
                        + " | F=" + firstLine(femto.detail()) + " | P=" + firstLine(pico.detail());
                counts.merge(key, 1, Integer::sum);
                List<String> samples = examples.computeIfAbsent(key, k -> new ArrayList<>());
                if (samples.size() < 3) {
                    samples.add("spec=" + spec.className() + " case=" + caseId
                            + " args=" + Arrays.toString(args)
                            + " femto=" + femto + " pico=" + pico);
                }
            }
        }
        assertEquals(CASE_COUNT, compared);
        assertEquals(0, uncaughtFemto, "no generated invocation may escape femtocli's normal result handling");
        assertTrue(agreements > CASE_COUNT / 2, "the shared-semantics corpus must contain substantial agreement");
        StringBuilder report = new StringBuilder();
        report.append("cases=").append(compared).append(" agreements=").append(agreements)
                .append(" differenceClasses=").append(counts.size()).append('\n');
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed())
                .forEach(e -> report.append(e.getValue()).append(' ').append(e.getKey()).append('\n'));
        report.append("\nEXAMPLES\n");
        examples.forEach((kind, values) -> {
            report.append('\n').append(kind).append('\n');
            values.forEach(v -> report.append(v).append('\n'));
        });
        report.append("\nSPECS\n");
        for (CmdSpec spec : specs) report.append(javaSource(spec)).append('\n');
        if (Boolean.getBoolean("femtocli.regression.report")) {
            Files.writeString(REPORT, report.toString(), StandardCharsets.UTF_8);
        }
    }

    private static String firstLine(String detail) {
        if (detail == null || detail.isBlank()) return "<none>";
        return detail.lines().findFirst().orElse("<none>").replace('\u0000', '?');
    }

    private static String difference(RunOutcome femto, RunOutcome pico) {
        if (!femto.category().equals(pico.category())) {
            return "STATUS femto=" + femto.category() + " pico=" + pico.category();
        }
        if ("ACCEPT".equals(femto.category()) && !femto.snapshot().equals(pico.snapshot())) {
            return "VALUES";
        }
        return null;
    }

    private static RunOutcome runFemto(Class<?> rootClass, String[] args) {
        Object root = null;
        try {
            root = rootClass.getDeclaredConstructor().newInstance();
            resetLatest(rootClass);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            CommandConfig config = new CommandConfig();
            config.mixinStandardHelpOptions = false;
            config.showUsageOnError = false;
            int exit = FemtoCli.builder().commandConfig(config)
                    .run(root, new PrintStream(out), new PrintStream(err), args);
            String category = exit == 0 ? "ACCEPT" : exit == 2 ? "USAGE" : "EXIT_" + exit;
            return new RunOutcome(category, snapshot(rootClass, root), abbreviate(err.toString()));
        } catch (Throwable t) {
            return new RunOutcome("THREW_" + t.getClass().getSimpleName(), snapshot(rootClass, root), abbreviate(t.toString()));
        }
    }

    private static RunOutcome runPico(Class<?> rootClass, String[] args) {
        Object root = null;
        try {
            root = rootClass.getDeclaredConstructor().newInstance();
            resetLatest(rootClass);
            CommandLine cli = new CommandLine(root);
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteArrayOutputStream err = new ByteArrayOutputStream();
            cli.setOut(new PrintWriter(out, true));
            cli.setErr(new PrintWriter(err, true));
            int exit = cli.execute(args);
            String category = exit == 0 ? "ACCEPT" : exit == 2 ? "USAGE" : "EXIT_" + exit;
            return new RunOutcome(category, snapshot(rootClass, root), abbreviate(err.toString()));
        } catch (Throwable t) {
            return new RunOutcome("THREW_" + t.getClass().getSimpleName(), snapshot(rootClass, root), abbreviate(t.toString()));
        }
    }

    private static String abbreviate(String value) {
        return value.length() <= 240 ? value : value.substring(0, 240);
    }

    private static void resetLatest(Class<?> rootClass) throws Exception {
        Field child = rootClass.getField("latestChild");
        Class<?> childClass = child.getType();
        child.set(null, null);
    }

    private static Object latestChild(Class<?> rootClass) throws Exception {
        return rootClass.getField("latestChild").get(null);
    }

    private static String snapshot(Class<?> rootClass, Object root) {
        if (root == null) return "<no-root>";
        try {
            StringBuilder value = new StringBuilder("root{");
            appendFields(value, rootClass, root);
            Object child = latestChild(rootClass);
            value.append("} child=");
            if (child == null) {
                value.append("<none>");
            } else {
                value.append('{');
                appendFields(value, child.getClass(), child);
                value.append('}');
            }
            return value.toString();
        } catch (Throwable t) {
            return "<snapshot-" + t.getClass().getSimpleName() + ">";
        }
    }

    private static void appendFields(StringBuilder out, Class<?> type, Object bean) throws Exception {
        for (Field field : type.getDeclaredFields()) {
            if (!field.getName().startsWith("f") || Modifier.isStatic(field.getModifiers())) continue;
            field.setAccessible(true);
            out.append(field.getName()).append('=').append(render(field.get(bean))).append(';');
        }
    }

    private static String render(Object value) {
        if (value == null) return "null";
        if (value.getClass().isArray()) {
            List<String> items = new ArrayList<>();
            for (int i = 0; i < Array.getLength(value); i++) items.add(render(Array.get(value, i)));
            return items.toString();
        }
        if (value instanceof Iterable<?> iterable) {
            List<String> items = new ArrayList<>();
            iterable.forEach(v -> items.add(render(v)));
            return items.toString();
        }
        return (value.getClass().getSimpleName() + ":" + value).replace('\u0000', '?');
    }

    private static List<CmdSpec> generateSpecs() {
        Random random = new Random(SPEC_SEED);
        List<CmdSpec> specs = new ArrayList<>();
        for (int id = 0; id < 32; id++) {
            String root = "bughunt.generated.Fuzz" + id;
            String child = root + "Child";
            boolean hasChild = random.nextBoolean();
            CmdSpec childSpec = new CmdSpec(child, null, randomOptions(random, 1 + random.nextInt(4)),
                    PosKind.values()[random.nextInt(PosKind.values().length)], false, null);
            specs.add(new CmdSpec(root, child, randomOptions(random, 1 + random.nextInt(8)),
                    PosKind.values()[random.nextInt(PosKind.values().length)], hasChild, childSpec));
        }
        return specs;
    }

    private static List<Opt> randomOptions(Random random, int count) {
        List<Opt> options = new ArrayList<>();
        Kind[] kinds = Kind.values();
        for (int i = 0; i < count; i++) {
            Kind kind = kinds[random.nextInt(kinds.length)];
            String arity = "";
            if (kind != Kind.BOOL) {
                int choice = random.nextInt(10);
                if (choice == 0) arity = "0..1";
                else if (choice == 1) arity = "1";
                else if (choice == 2 && isContainer(kind)) arity = "0..*";
                else if (choice == 3 && isContainer(kind)) arity = "1..2";
                else if (choice == 4 && isContainer(kind)) arity = "2";
            }
            String split = isContainer(kind) && random.nextInt(4) != 0 ? "," : "";
            String defaultValue = random.nextInt(3) == 0 ? defaultFor(kind, split) : null;
            boolean required = random.nextInt(5) == 0;
            String shortName = random.nextInt(5) != 0 ? "-" + (char) ('a' + i) : null;
            options.add(new Opt(i, kind, shortName, "--opt" + i, arity, required, defaultValue, split));
        }
        return options;
    }

    private static boolean isContainer(Kind kind) {
        return kind == Kind.STRING_LIST || kind == Kind.INT_LIST || kind == Kind.STRING_ARRAY;
    }

    private static String defaultFor(Kind kind, String split) {
        return switch (kind) {
            case STRING -> "default";
            case INT -> "7";
            case LONG -> "8";
            case DOUBLE -> "1.25";
            case CHAR -> "z";
            case BOOL -> "false";
            case ENUM -> "BETA";
            case STRING_LIST, STRING_ARRAY -> split.isEmpty() ? "default" : "d0,d1";
            case INT_LIST -> split.isEmpty() ? "9" : "8,9";
        };
    }

    private static void compileSpecs(List<CmdSpec> specs) throws Exception {
        deleteTree(WORK);
        Path sourceDir = WORK.resolve("src/bughunt/generated");
        Path classes = WORK.resolve("classes");
        assertNotNull(Files.createDirectories(sourceDir));
        Files.createDirectories(classes);
        List<String> sourceFiles = new ArrayList<>();
        for (CmdSpec spec : specs) {
            String simpleName = spec.className().substring(spec.className().lastIndexOf('.') + 1);
            Path source = sourceDir.resolve(simpleName + ".java");
            Files.writeString(source, javaSource(spec), StandardCharsets.UTF_8);
            sourceFiles.add(source.toString());
        }
        Object compiler = Class.forName("javax.tools.ToolProvider")
                .getMethod("getSystemJavaCompiler").invoke(null);
        assertNotNull(compiler, "the differential generator requires a JDK");
        String classPath = String.join(java.io.File.pathSeparator,
                codeSource(FemtoCli.class), codeSource(CommandLine.class), codeSource(DifferentialFuzzTest.class));
        List<String> arguments = new ArrayList<>(List.of("-d", classes.toString(), "-classpath", classPath));
        arguments.addAll(sourceFiles);
        int result = (int) Class.forName("javax.tools.JavaCompiler").getMethod("run", java.io.InputStream.class,
                        java.io.OutputStream.class, java.io.OutputStream.class, String[].class)
                .invoke(compiler, null, null, null, (Object) arguments.toArray(String[]::new));
        assertEquals(0, result, "generated paired command classes must compile");
        generatedLoader = new URLClassLoader(new java.net.URL[]{classes.toUri().toURL()},
                DifferentialFuzzTest.class.getClassLoader());
    }

    private static String codeSource(Class<?> type) throws Exception {
        return Path.of(type.getProtectionDomain().getCodeSource().getLocation().toURI()).toString();
    }

    private static String javaSource(CmdSpec spec) {
        StringBuilder src = new StringBuilder("package bughunt.generated;\n\n");
        String rootName = simpleName(spec.className());
        String childName = simpleName(spec.childClassName());
        src.append(commandAnnotations(rootName, spec.hasChild() ? childName + ".class" : null)).append('\n');
        src.append("public class ").append(rootName).append(" implements Runnable {\n");
        src.append("  public static ").append(childName).append(" latestChild;\n");
        src.append("  public enum Mode { ALPHA, BETA }\n");
        for (Opt opt : spec.options()) src.append(fieldSource(opt, rootName + ".Mode"));
        appendPositionalSource(src, spec.positional(), rootName + ".Mode");
        src.append("  public void run() {}\n}\n\n");
        src.append(commandAnnotations("child", null)).append('\n');
        src.append("class ").append(childName).append(" implements Runnable {\n");
        src.append("  public ").append(childName).append("() { ").append(rootName).append(".latestChild = this; }\n");
        for (Opt opt : spec.child().options()) src.append(fieldSource(opt, rootName + ".Mode"));
        appendPositionalSource(src, spec.child().positional(), rootName + ".Mode");
        src.append("  public void run() {}\n}\n");
        return src.toString();
    }

    private static String commandAnnotations(String name, String childClass) {
        String subcommands = childClass == null ? "" : ", subcommands={" + childClass + "}";
        return "@me.bechberger.femtocli.annotations.Command(name=\"" + name + "\", mixinStandardHelpOptions=false" + subcommands + ")\n"
                + "@picocli.CommandLine.Command(name=\"" + name + "\", mixinStandardHelpOptions=false" + subcommands + ")";
    }

    private static String fieldSource(Opt opt, String enumType) {
        StringBuilder names = new StringBuilder("{");
        if (opt.shortName() != null) names.append('"').append(opt.shortName()).append("\",");
        names.append('"').append(opt.longName()).append("\"}");
        StringBuilder attrs = new StringBuilder("names=" + names);
        if (!opt.arity().isEmpty()) attrs.append(", arity=\"").append(opt.arity()).append('"');
        if (opt.required()) attrs.append(", required=true");
        if (opt.defaultValue() != null) attrs.append(", defaultValue=\"").append(opt.defaultValue()).append('"');
        if (!opt.split().isEmpty()) attrs.append(", split=\",\"");
        return "  @me.bechberger.femtocli.annotations.Option(" + attrs + ")\n"
                + "  @picocli.CommandLine.Option(" + attrs + ")\n"
                + "  public " + javaType(opt.kind(), enumType) + " " + opt.field() + ";\n";
    }

    private static void appendPositionalSource(StringBuilder src, PosKind positional, String enumType) {
        switch (positional) {
            case NONE -> {}
            case REQUIRED -> positionalField(src, "p0", "String", "0", "", null);
            case OPTIONAL_DEFAULT -> positionalField(src, "p0", "String", "0", "0..1", "fallback");
            case REST -> positionalField(src, "rest", "java.util.List<String>", "0..*", "0..*", null);
            case REQUIRED_REST -> {
                positionalField(src, "p0", "String", "0", "", null);
                positionalField(src, "rest", "java.util.List<String>", "1..*", "0..*", null);
            }
            case TWO_SCALARS -> {
                positionalField(src, "p0", "String", "0", "", null);
                positionalField(src, "p1", "int", "1", "", null);
            }
        }
    }

    private static void positionalField(StringBuilder src, String name, String type,
                                        String index, String arity, String defaultValue) {
        String attrs = "index=\"" + index + "\"" + (arity.isEmpty() ? "" : ", arity=\"" + arity + "\"")
                + (defaultValue == null ? "" : ", defaultValue=\"" + defaultValue + "\"");
        src.append("  @me.bechberger.femtocli.annotations.Parameters(").append(attrs).append(")\n")
                .append("  @picocli.CommandLine.Parameters(").append(attrs).append(")\n")
                .append("  public ").append(type).append(' ').append(name).append(";\n");
    }

    private static String javaType(Kind kind, String enumType) {
        return switch (kind) {
            case STRING -> "String";
            case INT -> "int";
            case LONG -> "long";
            case DOUBLE -> "double";
            case CHAR -> "char";
            case BOOL -> "boolean";
            case ENUM -> enumType;
            case STRING_LIST -> "java.util.List<String>";
            case INT_LIST -> "java.util.List<Integer>";
            case STRING_ARRAY -> "String[]";
        };
    }

    private static String simpleName(String name) {
        return name.substring(name.lastIndexOf('.') + 1);
    }

    private static String[] randomArgs(CmdSpec spec, Random random) {
        List<String> args = new ArrayList<>();
        int actions = random.nextInt(13);
        boolean childSelected = spec.hasChild() && random.nextInt(100) < 45;
        int childAt = childSelected ? random.nextInt(actions + 1) : -1;
        for (int i = 0; i <= actions; i++) {
            if (i == childAt) args.add("child");
            if (i == actions) break;
            int action = random.nextInt(100);
            if (action < 67) {
                CmdSpec active = childSelected && i > childAt ? spec.child() : spec;
                addOptionOccurrence(args, active.options().get(random.nextInt(active.options().size())), random);
            } else if (action < 82) {
                args.add(List.of("x", "0", "1", "-1", "", "a=b", "child", "ALPHA").get(random.nextInt(8)));
            } else if (action < 94) {
                args.add(List.of("--nope", "-Z", "-", "--", "=", "--opt0x").get(random.nextInt(6)));
            } else {
                CmdSpec active = childSelected && i > childAt ? spec.child() : spec;
                addClusterOrAttached(args, active, random);
            }
        }
        return args.toArray(String[]::new);
    }

    private static void addOptionOccurrence(List<String> args, Opt opt, Random random) {
        String name = opt.shortName() != null && random.nextBoolean() ? opt.shortName() : opt.longName();
        if (opt.kind() == Kind.BOOL) {
            int form = random.nextInt(6);
            if (form < 3) args.add(name);
            else if (form < 5) args.add(name + "=" + (random.nextBoolean() ? "true" : "false"));
            else {
                args.add(name);
                args.add(random.nextBoolean() ? "true" : "false");
            }
            return;
        }
        String value = valueFor(opt.kind(), random);
        if (random.nextBoolean() || "0..1".equals(opt.arity())) {
            args.add(name + "=" + value);
        } else {
            args.add(name);
            args.add(value);
        }
        if (random.nextInt(8) == 0) addOptionOccurrence(args, opt, random);
    }

    private static void addClusterOrAttached(List<String> args, CmdSpec spec, Random random) {
        List<Opt> bools = spec.options().stream().filter(o -> o.kind() == Kind.BOOL && o.shortName() != null).toList();
        if (bools.size() >= 2) {
            args.add("-" + bools.get(0).shortName().charAt(1) + bools.get(1).shortName().charAt(1));
            return;
        }
        List<Opt> valued = spec.options().stream().filter(o -> o.kind() != Kind.BOOL && o.shortName() != null).toList();
        if (!valued.isEmpty()) {
            Opt opt = valued.get(random.nextInt(valued.size()));
            args.add(opt.shortName() + valueFor(opt.kind(), random));
        } else {
            args.add("--nope");
        }
    }

    private static String valueFor(Kind kind, Random random) {
        return switch (kind) {
            case STRING -> choice(random, "x", "", "-1", "-", "--", "a=b", "true", "child");
            case INT, INT_LIST -> choice(random, "0", "1", "-1", "-7", "x", "", "1,2");
            case LONG -> choice(random, "0", "8", "-2", "x", "");
            case DOUBLE -> choice(random, "0", "1.5", "-2.5", "1e2", "NaN", "x", "");
            case CHAR -> choice(random, "x", "z", "", "ab", "-");
            case ENUM -> choice(random, "ALPHA", "BETA", "beta", "GAMMA", "");
            case STRING_LIST, STRING_ARRAY -> choice(random, "x", "", "a,b", "-1", "a=b", ",");
            case BOOL -> random.nextBoolean() ? "true" : "false";
        };
    }

    private static String choice(Random random, String... values) {
        return values[random.nextInt(values.length)];
    }

    private static void deleteTree(Path path) throws Exception {
        if (!Files.exists(path)) return;
        try (var paths = Files.walk(path)) {
            for (Path item : paths.sorted(Comparator.reverseOrder()).toList()) Files.delete(item);
        }
    }
}

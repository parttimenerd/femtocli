package me.bechberger.femtocli.regression;

import me.bechberger.femtocli.CommandConfig;
import me.bechberger.femtocli.FemtoCli;
import me.bechberger.femtocli.annotations.Command;
import me.bechberger.femtocli.annotations.Option;
import me.bechberger.femtocli.annotations.Parameters;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PrintStream;
import java.lang.ref.WeakReference;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** Public entry point for small-output child-JVM stress probes. Not a JUnit test class. */
public final class SoakFixture {
    private static final PrintStream DISCARD = new PrintStream(OutputStream.nullOutputStream());
    private static final String LOADED_NAME = SoakFixture.class.getName() + "$LoadedCommand";

    private SoakFixture() {}

    @Command(name = "soak", mixinStandardHelpOptions = false)
    public static class SoakCommand implements Runnable {
        @Option(names = "--text") String text;
        @Option(names = "--number") int number;
        @Option(names = "--flag") boolean flag;
        @Parameters(index = "0..*", arity = "0..*") List<String> rest;
        @Override public void run() {}
    }

    @Command(name = "loaded", mixinStandardHelpOptions = false)
    public static class LoadedCommand implements Runnable {
        @Option(names = "--value") String value;
        @Override public void run() {}
    }

    @Command(name = "large", mixinStandardHelpOptions = false)
    public static class LargeCommand implements Runnable {
        @Option(names = "--item") List<String> items;
        @Parameters(index = "0..*", arity = "0..*") List<String> rest;
        @Override public void run() {}
    }

    private static FemtoCli.Builder safeBuilder() {
        CommandConfig config = new CommandConfig();
        config.mixinStandardHelpOptions = false;
        config.showUsageOnError = false;
        return FemtoCli.builder().commandConfig(config);
    }

    public static void main(String[] args) throws Exception {
        long start = System.nanoTime();
        String result = switch (args[0]) {
            case "soak" -> soakOneMillion();
            case "loaders" -> loadersOneHundredThousand();
            case "large" -> largeArguments();
            case "deep" -> deepFiveHundred();
            case "parallel" -> parallelEightThreads();
            default -> throw new IllegalArgumentException("Unknown fixture mode: " + args[0]);
        };
        System.out.println(result + " millis=" + ((System.nanoTime() - start) / 1_000_000));
    }

    private static String soakOneMillion() {
        FemtoCli.Builder builder = safeBuilder();
        Random random = new Random(0x15_50_4bL);
        for (int i = 0; i < 20_000; i++) parseRandom(builder, random, i);
        System.gc();
        long before = usedHeap();
        for (int i = 20_000; i < 1_000_000; i++) parseRandom(builder, random, i);
        System.gc();
        long after = usedHeap();
        long delta = after - before;
        if (delta > 24_000_000L) throw new IllegalStateException("Retained heap grew by " + delta);
        return "SOAK OK heapDelta=" + delta;
    }

    private static void parseRandom(FemtoCli.Builder builder, Random random, int iteration) {
        int count = random.nextInt(8);
        String[] argv = new String[count];
        for (int i = 0; i < count; i++) {
            argv[i] = switch (random.nextInt(18)) {
                case 0 -> "--text";
                case 1 -> "--text=value" + iteration;
                case 2 -> "--number";
                case 3 -> "--number=" + (iteration % 101);
                case 4 -> "--number=bad";
                case 5 -> "--flag";
                case 6 -> random.nextBoolean() ? "true" : "false";
                case 7 -> "--";
                case 8 -> "--unknown";
                case 9 -> " positional with spaces ";
                case 10 -> "-1";
                case 11 -> "";
                case 12 -> "value" + iteration;
                case 13 -> "--flag=false";
                case 14 -> "--text=";
                case 15 -> "雪" + iteration;
                case 16 -> "-";
                default -> "plain";
            };
        }
        int exit = builder.run(new SoakCommand(), DISCARD, DISCARD, argv);
        if (exit != 0 && exit != 2) throw new IllegalStateException("Unexpected exit " + exit);
    }

    private static final class ByteLoader extends ClassLoader {
        private final byte[] bytes;

        ByteLoader(byte[] bytes, ClassLoader parent) {
            super(parent);
            this.bytes = bytes;
        }

        @Override
        protected Class<?> loadClass(String name, boolean resolve) throws ClassNotFoundException {
            if (!LOADED_NAME.equals(name)) return super.loadClass(name, resolve);
            synchronized (getClassLoadingLock(name)) {
                Class<?> loaded = findLoadedClass(name);
                if (loaded == null) loaded = defineClass(name, bytes, 0, bytes.length);
                if (resolve) resolveClass(loaded);
                return loaded;
            }
        }
    }

    private static WeakReference<ClassLoader> oneLoaderRound(byte[] bytes, int iteration) throws Exception {
        ByteLoader loader = new ByteLoader(bytes, SoakFixture.class.getClassLoader());
        Class<?> type = loader.loadClass(LOADED_NAME);
        var constructor = type.getDeclaredConstructor();
        constructor.setAccessible(true);
        Object command = constructor.newInstance();
        int exit = safeBuilder().run(command, DISCARD, DISCARD, "--value=v" + iteration);
        if (exit != 0) throw new IllegalStateException("Loaded CLI failed with " + exit);
        return new WeakReference<>(loader);
    }

    private static String loadersOneHundredThousand() throws Exception {
        byte[] bytes;
        try (InputStream in = SoakFixture.class.getClassLoader()
                .getResourceAsStream(LOADED_NAME.replace('.', '/') + ".class")) {
            if (in == null) throw new IOException("Missing LoadedCommand class bytes");
            bytes = in.readAllBytes();
        }
        List<WeakReference<ClassLoader>> loaders = new ArrayList<>(100_000);
        for (int i = 0; i < 100_000; i++) loaders.add(oneLoaderRound(bytes, i));
        for (int i = 0; i < 8; i++) {
            System.gc();
            Thread.yield();
        }
        int alive = 0;
        for (WeakReference<ClassLoader> reference : loaders) if (reference.get() != null) alive++;
        if (alive != 0) throw new IllegalStateException("Retained class loaders: " + alive);
        return "LOADERS OK alive=" + alive;
    }

    private static String largeArguments() {
        String[] positional = new String[100_000];
        Arrays.setAll(positional, i -> "p" + i);
        LargeCommand positionalCommand = new LargeCommand();
        int positionalExit = safeBuilder().run(positionalCommand, DISCARD, DISCARD, positional);
        if (positionalExit != 0 || positionalCommand.rest.size() != 100_000
                || !"p99999".equals(positionalCommand.rest.get(99_999))) {
            throw new IllegalStateException("100000 positional arguments were not preserved");
        }

        String[] options = new String[10_000];
        Arrays.setAll(options, i -> "--item=o" + i);
        LargeCommand optionCommand = new LargeCommand();
        int optionExit = safeBuilder().run(optionCommand, DISCARD, DISCARD, options);
        if (optionExit != 0 || optionCommand.items.size() != 10_000
                || !"o9999".equals(optionCommand.items.get(9_999))) {
            throw new IllegalStateException("10000 option occurrences were not preserved");
        }
        return "LARGE OK";
    }

    private static String deepFiveHundred() throws Exception {
        Path classes = Path.of("target", "round15-deep", "classes").toAbsolutePath();
        try (URLClassLoader loader = new URLClassLoader(new java.net.URL[]{classes.toUri().toURL()},
                SoakFixture.class.getClassLoader())) {
            Class<?> rootType = loader.loadClass("deep.C0");
            var constructor = rootType.getDeclaredConstructor();
            constructor.setAccessible(true);
            Object root = constructor.newInstance();
            String[] argv = new String[499];
            Arrays.setAll(argv, i -> "c" + (i + 1));
            int exit = safeBuilder().run(root, DISCARD, DISCARD, argv);
            if (exit != 0) throw new IllegalStateException("500-level command returned " + exit);

            Object agentRoot = constructor.newInstance();
            int agentExit = safeBuilder().runAgent(agentRoot, DISCARD, DISCARD, argv);
            if (agentExit != 0) throw new IllegalStateException("500-level agent command returned " + agentExit);

            Object helpRoot = constructor.newInstance();
            String[] helpArgv = Arrays.copyOf(argv, argv.length + 1);
            helpArgv[helpArgv.length - 1] = "--help";
            int helpExit = FemtoCli.run(helpRoot, DISCARD, DISCARD, helpArgv);
            if (helpExit != 0) throw new IllegalStateException("500-level help returned " + helpExit);
        }
        return "DEEP OK ordinary=0 agent=0 help=0";
    }

    private static String parallelEightThreads() throws Exception {
        FemtoCli.Builder builder = safeBuilder();
        ExecutorService executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<Void>> futures = new ArrayList<>();
            for (int thread = 0; thread < 8; thread++) {
                int id = thread;
                futures.add(executor.submit(() -> {
                    start.await();
                    for (int i = 0; i < 5_000; i++) {
                        SoakCommand command = new SoakCommand();
                        int exit = builder.run(command, DISCARD, DISCARD,
                                "--text=t" + id + "-" + i, "--number=" + i, "--flag",
                                "p" + id + "-" + i);
                        if (exit != 0 || command.number != i || command.rest.size() != 1
                                || !command.text.equals("t" + id + "-" + i)) {
                            throw new IllegalStateException("Concurrent parse mismatch in thread " + id);
                        }
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<Void> future : futures) future.get(90, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
            if (!executor.awaitTermination(5, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Executor did not terminate");
            }
        }
        return "PARALLEL OK";
    }

    private static long usedHeap() {
        Runtime runtime = Runtime.getRuntime();
        return runtime.totalMemory() - runtime.freeMemory();
    }
}

# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
### Changed
### Deprecated
### Removed
### Fixed
### Security

## [0.5.0] - 2026-12-28

### Added
- `CaptureMode` (`THREAD`, the default, and `GLOBAL`) and `FemtoCli.Builder.captureMode(CaptureMode)` for `runCaptured`: `GLOBAL` also captures `System.out`/`System.err` writes of threads the command starts itself. Overlapping `GLOBAL` runs are serialized by a fair lock (waiting at most `-Dfemtocli.globalCaptureTimeoutMillis`, default 10 s, then an `IllegalStateException` naming the holder); a `THREAD` capture inside a `GLOBAL` one wins for its own thread
- `FemtoCli.Builder.runAgentCaptured(Object, String)`
- `-Dfemtocli.stacktrace=true` appends the stack trace of an execution failure to stderr
- `examples/`: an `ExamplesMain` launcher (`java -jar femtocli-examples.jar <Example> [args...]`, no arguments lists the examples)

### Changed
Behaviour changes you may notice when upgrading, each with a migration hint:
- **Exit codes and errors**: every exception thrown by a command, `@Command` method, root constructor, converter or verifier is an execution failure: one line `Error: <exception class>: <message>` on stderr (no stack trace) and exit code 1. Exit code 2 stays reserved for usage errors, which are now only `IllegalArgumentException` (including `NumberFormatException`) and `VerifierException` from a converter or verifier. Before, an `IllegalStateException` from a converter or verifier escaped from `run`, and any other exception from a verifier meant exit code 2. `Error`s still propagate. *Migration*: throw `IllegalArgumentException`/`VerifierException` for invalid input; expect exit code 1 and the class name in the message for failures
- **Output capture** (`runCaptured`/`runAgentCaptured`): capture is per run and confined to the calling thread, no global lock is held while the command runs; concurrent captured runs are independent, nesting works, and a captured command can wait for a captured run on another thread (previously a deadlock). `System.out`/`System.err` are routed per thread only while a captured run is active and restored when the last one ends. *Migration*: output a command writes to `System.out`/`System.err` from threads it starts itself is no longer captured; write to the `Spec` streams, or use `CaptureMode.GLOBAL`
- **Default subcommand with a parent positional**: positionals consumed by the parent are handed to the default subcommand. With `root` declaring `@Parameters(index = "0", arity = "0..1") String rootArg` and `defaultSubcommand = Status.class`: `root payload` used to run the root command (`rootArg = "payload"`), while `root status payload` ran `status`; now both run `status` with its positional set to `payload`, and `rootArg` stays `null`. A bare `root` still runs the root command. *Migration*: give the parent no positional, or use an option on the parent
- **Built-in option names are reserved**: an option named `-h`, `--help`, `-V` or `--version` while the standard help/version options are enabled is a configuration error (`IllegalArgumentException` naming the option and the class), reported when a run starts for the root and all its declared subcommands (not only the one being run), instead of silently losing to the built-in. *Migration*: rename the option (for example `-H`) or disable the built-ins (`commandConfig(c -> c.mixinStandardHelpOptions = false)`). The bare agent aliases `h` and `V` never shadow an application option of that name
- **Arity is enforced per occurrence**: `arity="2"` or `"1..2"` rejects an occurrence with too few or too many values (usage error, exit code 2); previously accepted silently. Repeated occurrences do not share a maximum. *Migration*: put several values into one occurrence with `split`. An occurrence of a container option with a zero minimum (`0..*`) may now be valueless and yields an empty array/list
- **Invalid declarations are rejected** with a configuration error instead of being accepted silently: duplicate option names on two fields of one class, a default subcommand without `@Command`, `@Option(names = {})`, a verifier method that does not return `void`, a converter method returning `void` (or `null` for a primitive field), a child class and a `@Command` method with the same name, and a `defaultSubcommand` loop (formerly an endless loop)
- **`Spec` fields are refreshed on every run** (command and `@Mixin` instances); `static` `Spec` fields are no longer injected. *Migration*: use an instance field
- **Subcommand routing**: `@Command` methods go through the normal command loop, so required options of every parent are validated once the child path is known, and `Spec`, usage path and help use the method command
- **Help output**: descriptions of subcommands (`Commands:`) and of the command itself are word-wrapped at 80 columns like option descriptions (a single word longer than the line is not broken); agent-mode help keeps the leading dashes of names that would otherwise collide (`-x` and `--x`) and shows command descriptions; plain enum completion candidates use the parseable `name()` instead of `toString()`
- **Packaging**: documented jar sizes are now minimal (`-g:none`) `< 64KB` (was `< 50KB`) and regular `< 84KB` (was `< 65KB`); the module descriptor no longer requires `java.desktop`, so the library resolves in a base-only runtime image
- `examples/`: the `DeepParentAccess` example uses `-H` for the host; `MutuallyExclusiveOptions` exits with the returned exit code; `CustomHeaderAndSynopsis` declares the `<file>` parameter its synopsis advertises; `AgentCli` suggests a valid `stop` invocation; the examples jar has a working main class

### Deprecated

### Removed

### Fixed
- `Spec.outWriter()` and `Spec.errWriter()` encode with the underlying stream's charset on every JDK; on JDK 17 they used the default charset and turned non-Latin text into `?`.
- **Parsing and validation**: bare boolean flags (`--flag`, `--flag=true`) go through the declared converter and verifier; an explicit array/list value after a valueless occurrence is no longer replaced by the default, and array/list defaults are applied exactly once; required options after a parent positional are no longer reported missing; `--help`/`--version` no longer fail because of required options of a parent, while malformed container or positional values are still rejected first; a value-taking option no longer swallows the next option or `--`; an exact enum match wins over an earlier case-insensitive one; scientific notation and fractions in durations convert exactly (`2500.01h` is `PT2500H36S`); positional range overlap checking treats a single-index container as unbounded and keeps `N..N` bounded
- **Defaults**: optional varargs positional defaults and parent container defaults are applied; defaults of a concrete `List` field (`LinkedList`, ...) are built with the declared type
- **Subcommand routing**: options after a parent positional no longer end subcommand selection; `--` is preserved when routing to a default subcommand; a disabled built-in help/version exposes no help/version path; unannotated default subcommands and inherited interface-default command methods are handled
- **Type conversion**: generic fields resolve their real element/component types through superclasses (type variables, wildcards, generic arrays), preventing heap pollution and `ClassCastException`s; converter and verifier methods are found in superclasses and via qualified class names, overloads are chosen by the converted value type, bridge/synthetic methods are ignored, unqualified helpers in a mixin are looked up in the mixin first, private converter/verifier classes can be instantiated
- **Error reporting**: converter exceptions keep their original message, constructor failures of converters/verifiers/roots and reflection failures report their cause, unknown-option hints and "did you mean" suggestions include the generated `help`/`version` names, the interrupt status is restored after an `InterruptedException` in a command
- **Help output**: help of converter-backed boolean options shows the required value, placeholders of enum containers and exactly-one/required variadic positionals are rendered from the effective bounds (`[<x>...]` vs `<x>`), and wrapped help uses the platform line separator consistently
- **Agent arguments**: values of separate-value options and everything after `--` are no longer normalized; `help`, `version`, `h`, `V`, `help=true`, `version=true` are recognized; aliases targeting the same field are no longer reported ambiguous; mixed-style hints recognize method commands and are built without running application constructors
- **Lifecycle**: capture streams are always UTF-8; a parse-only run honours an application-owned `--version` option when the built-ins are disabled
- **Documentation**: the README examples show the real output (expanded defaults, long option names) and the examples build instructions install the current sources first

### Security

## [0.4.4] - 2026-07-30

### Added
### Changed
### Deprecated
### Removed
### Fixed
### Security

## [0.4.3] - 2026-07-30

### Added
- `Builder.runAgent(Object, String)` convenience overload for passing a raw agent-args string through the builder (e.g. to combine with `alertOnMixedStyleInAgent`)

### Fixed
- `FemtoCli.runAgent(Object, PrintStream, PrintStream, String[])` and `FemtoCli.toArgv(String)` were accidentally dropped in 0.4.2; restored (used by callers that pre-process tokens before dispatch)
- Incorrect javadoc on `AgentArgs` claiming space-before-dash detection throws — that behaviour was never implemented
- CI: examples module failed to compile against 0.4.2 due to missing `Builder.runAgent(Object, String)` overload

## [0.4.2] - 2026-07-30

### Added
- `CommandConfig.alertOnMixedStyleInAgent` flag (and matching `Builder.alertOnMixedStyleInAgent(boolean)` method): when enabled, unknown-option errors in agent mode append a hint such as `You may have used CLI-style options — try the agent form: start,--config=lossless` when every space-split sub-token of a bad argument matches a real option or subcommand name
- `FemtoCli.runAgent(Object, PrintStream, PrintStream, String[])` static overload and the matching `Builder.runAgent` overload for callers that pre-parse the argv themselves
- `FemtoCli.toArgv(String)` public wrapper around `AgentArgs.toArgv()` for reuse outside femtocli

### Removed
- `AgentArgs.checkForMixedStyle` heuristic (space-before-dash detection) — replaced by the more accurate semantic check described above

## [0.4.1] - 2026-07-21

### Added
- Command-level `@IgnoreOptions` now also filters options contributed by the command's `@Mixin` fields, so a command can hide an option it inherits from a shared mixin without modifying the mixin
- FemtoCli.parse and FemtoCli.parseAgent to parse arguments into command objects without invoking Runnable/Callable methods

## [0.4.0] - 2026-04-14

### Added
- Builtin type converters for `short`, `byte`, and `char` fields
- `${COMPLETION-CANDIDATES}` and `${DEFAULT-VALUE}` placeholder expansion in `@Parameters` descriptions

### Changed
- Increased minimal JAR size limit from 45KB to 50KB to accommodate bug fixes

### Fixed
- Missing builtin converters for `short`/`Short`, `byte`/`Byte`, and `char`/`Character` field types
- Method-based `@Command` subcommand help ignoring `header`, `description`, `footer`, and `customSynopsis`
- `SubcommandMethodWrapper` silently returning exit code 0 for non-Integer method returns (now throws like class-based commands)
- `parseDuration` precision loss for large integer duration values (now uses exact long arithmetic)
- Empty `customSynopsis` string producing a bare "Usage: " line with no command info
- Stale Javadoc on `invoke()` claiming non-Integer returns are silently treated as 0

## [0.3.10] - 2026-04-10

### Fixed
- Tiny regression from last patch update related to option tips

## [0.3.9] - 2026-04-10

### Fixed
- Collection-typed options ignore the type information and always result in getting passed as String #3
- split fails when used in combination with defaultValue #2
- and many more

## [0.3.8] - 2026-03-26

### Fixed
- Same reflection issue as before

## [0.3.7] - 2026-03-26

### Fixed
- Issue with reflection and setAccessible on non-annotated fields

## [0.3.6] - 2026-03-23

### Added
- Add mutually exclusive options using {@link Option#prevents()}

## [0.3.5] - 2026-03-18

### Added
- FemtoCli.builder().removeCommands(Class<?>...) to remove commands dynamically at runtime

## [0.3.4] - 2026-03-16

### Fixed
- `customSynopsis` now renders with `Usage: ` prefix, consistent with auto-generated synopsis
- Commands with both positional parameters and subcommands now correctly forward remaining args to subcommands (e.g., `app <PID> start --verbose` no longer reports `--verbose` as unknown on the parent command)

## [0.3.3] - 2026-03-16

### Added
- Bare `help` token is now recognized in subcommand position (e.g., `app help` is equivalent to `app --help`)

### Changed
- Synopsis line now renders positional parameters before `[COMMAND]` (e.g., `Usage: app PID [COMMAND]` instead of `Usage: app [COMMAND] PID`)
- Converter exceptions now preserve the original error message instead of discarding it (e.g., `Invalid value for <file>: File does not exist: foo.jfr` instead of `Invalid value for <file>: foo.jfr`)

### Fixed
- `@Parameters(converter = ...)` and `@Parameters(converterMethod = ...)` are now applied when binding positional arguments (previously they were silently ignored)

### Security

## [0.3.2] - 2026-03-06

### Added
- Support for default commands

## [0.3.1] - 2026-03-06

### Added
- Support for accessing parent command options in subcommands

## [0.3.0] - 2026-02-16

### Added
- Suggest similar options when an unknown option is provided (e.g., `tip: a similar argument exists: '--input-file'`)
- `CommandConfig.suggestSimilarOptions` option to enable/disable similar option suggestions (enabled by default)
- Custom joiner syntax for `${COMPLETION-CANDIDATES:$JOINER}` placeholder

## [0.2.2] - 2026-02-15

### Changed
- Release as JDK 17 JAR

## [0.2.1] - 2026-02-13

### Changed
- `run` and `runCaptured` methods now accepts varargs of `String` instead of `String[]` for better usability

## [0.2.0] - 2026-02-11

### Changed
- Rename to femtocli, as there is already a CLI library named FemtoCli for PHP

## [0.1.13] - 2026-02-11

## [0.1.12] - 2026-02-11

### Added
- New unit tests: `BooleanOptionConverterTest` and `MixinConstructorAccessibilityTest` to cover converter-backed boolean parsing and mixin constructor accessibility.

### Fixed
- Boolean options that declare a per-option converter (via `converter` or `converterMethod`) or that have a registered converter are now treated as value-taking options. This ensures values like `--turn=on` or `--turn on` are passed to the converter instead of being parsed as a flag.
- Mixin initialization now makes the mixin constructor accessible before instantiation, avoiding `IllegalAccessException` for package-private/non-public mixin constructors used in tests and user code.
- Fix discovery of converter and verifier methods

### Changed
### Deprecated
### Removed
### Security

## [0.1.11] - 2026-02-11

### Added
- Agent argument support

## [0.1.10] - 2026-02-10

### Added
- Add `@IgnoreOptions` to ignore options from parent commands or mixin in subcommands

### Fixed
- Boolean options now accept explicit values as separate tokens (e.g. `--flag false`), in addition to `--flag` and `--flag=false`

## [0.1.9] - 2026-01-31

### Added
- Added basic `FemtoCli#run` method

### Fixed
- Subcommand handling in help
- Handling of private constructors and fields

## [0.1.8] - 2026-01-30

### Added
- `Command#hidden` to hide commands from help outpu in parent commands
- `Option#hidden` to hide options from help output in commands
- `Command#footer` to add custom footers to help output in commands

## [0.1.7] - 2026-01-28

### Added
- Support Java 17

## [0.1.6] - 2026-01-27

## [0.1.5] - 2026-01-27

### Added
- More flexible converters
- Verifier for options

## [0.1.4] - 2026-01-27

### Added
- Spec mechanism to access usage and print streams at runtime in commands

## [0.1.3] - 2026-01-27

### Fixed
- Hopefully fixed default value handling

## [0.1.2] - 2026-01-27

### Added
- Support for `Duration` parameters

## [0.1.1] - 2026-01-27


## [0.1.0] - 2026-01-27

### Added
- Initial implementation
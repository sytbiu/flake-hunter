package io.github.sytbiu.flakehunter;

import java.io.FileDescriptor;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import io.github.sytbiu.flakehunter.core.Diagnoser;
import io.github.sytbiu.flakehunter.core.Diagnosis;
import io.github.sytbiu.flakehunter.core.Report;
import io.github.sytbiu.flakehunter.core.Scanner;
import io.github.sytbiu.flakehunter.core.Session;
import io.github.sytbiu.flakehunter.core.TargetResolver;
import io.github.sytbiu.flakehunter.core.TestId;
import io.github.sytbiu.flakehunter.core.Trial;
import io.github.sytbiu.flakehunter.mcp.FlakeHunterServer;
import io.modelcontextprotocol.json.McpJsonDefaults;

/** Command line entry point. */
public final class Main {

	public static final String VERSION = "0.1.0";

	static final String USAGE = """
			flake-hunter %s: find out why a JUnit test is flaky.

			Usage:
			  flake-hunter diagnose <test> [options]   why does this test pass and fail?
			  flake-hunter scan [options]              which tests depend on the order they run in?
			  flake-hunter run <test>... [options]     run tests in exactly this order, each in a fresh JVM
			  flake-hunter list [options]              list the test methods it finds
			  flake-hunter mcp                         MCP server on stdio, for AI agents

			A test is written as com.example.FooTest#bar, FooTest#bar, FooTest.bar or FooTest#bar(int).

			Project options:
			  --project <dir>          build root with pom.xml or build.gradle (default: current directory)
			  --module <path>          module directory inside a multi-module build, e.g. services/api
			  --build <tool>           auto (default), maven, gradle, or none
			  --classpath <cp>         with --build none: the test runtime classpath
			  --test-classes <dir>     with --build none: compiled test classes (repeatable)
			  --jvm-arg <arg>          extra argument for every test JVM, e.g. --jvm-arg -Xmx1g (repeatable)
			  --java <path>            java executable for the test JVMs (default: the one running flake-hunter)
			  --include <regex>        test class names to include (default: *Test, *Tests, Test*, *TestCase, *IT)

			Diagnose and scan options:
			  --runs <n>               runs of the test alone (default 5)
			  --orders <n>             shuffled suite orders to try (default 4)
			  --seed <n>               seed for the shuffles (default 42)
			  --no-env                 don't try other time zones and locales
			  --no-cleaners            don't look for a test that undoes the pollution
			  --no-state               don't compare global state
			  --budget <minutes>       stop after this long (default 30)
			  --max-runs <n>           stop after this many test JVMs (default 400)
			  --max-run-time <s>       longest one test JVM may run (default 900)
			  --json <file>            also write the result as JSON
			  --keep-work              keep the work directory (requests, results, JVM output)

			Exit codes: 0 done; 1 scan found order-dependent tests; 2 usage or setup error.
			""";

	private Main() {
	}

	public static void main(String[] args) {
		System.setOut(new PrintStream(new FileOutputStream(FileDescriptor.out), true, StandardCharsets.UTF_8));
		System.exit(run(args));
	}

	static int run(String[] args) {
		if (args.length == 0 || args[0].equals("--help") || args[0].equals("-h") || args[0].equals("help")) {
			System.out.print(USAGE.formatted(VERSION));
			return args.length == 0 ? 2 : 0;
		}
		if (args[0].equals("--version")) {
			System.out.println("flake-hunter " + VERSION);
			return 0;
		}
		if (args[0].equals("mcp")) {
			FlakeHunterServer.start();
			return 0;
		}
		Options options;
		try {
			options = Options.parse(args);
		}
		catch (IllegalArgumentException e) {
			System.err.println(e.getMessage());
			System.err.println("Run flake-hunter --help for usage.");
			return 2;
		}
		Diagnoser.Progress progress = message -> System.err.println("[flake-hunter] " + message);
		try (Session session = Session.open(options.config(), progress)) {
			if (options.keepWork) {
				System.err.println("[flake-hunter] Work directory: " + session.workDir());
			}
			return switch (options.command) {
				case "list" -> list(session);
				case "run" -> runTests(session, options);
				case "scan" -> scan(session, options, progress);
				case "diagnose" -> diagnose(session, options, progress);
				default -> throw new IllegalArgumentException("Unknown command: " + options.command);
			};
		}
		catch (IllegalArgumentException e) {
			System.err.println(e.getMessage());
			return 2;
		}
		catch (IOException e) {
			System.err.println("Error: " + e.getMessage());
			return 2;
		}
	}

	private static int list(Session session) {
		for (TestId test : session.tests()) {
			System.out.println(test.fullName());
		}
		System.err.println("[flake-hunter] " + session.tests().size() + " test methods");
		return 0;
	}

	private static int runTests(Session session, Options options) throws IOException {
		if (options.positional.isEmpty()) {
			throw new IllegalArgumentException("Name the tests to run, in order.");
		}
		List<TestId> order = new ArrayList<>();
		for (String name : options.positional) {
			order.add(TargetResolver.resolve(name, session.tests()));
		}
		Trial trial = session.runner().run(order);
		System.out.print(Report.markdown(trial));
		writeJson(options, Report.map(trial));
		return 0;
	}

	private static int scan(Session session, Options options, Diagnoser.Progress progress) throws IOException {
		Scanner.Result result = Scanner.scan(session.runner(), session.tests(), options.orders, options.seed, progress);
		System.out.print(Report.markdown(result));
		writeJson(options, Report.map(result));
		return result.suspects().isEmpty() ? 0 : 1;
	}

	private static int diagnose(Session session, Options options, Diagnoser.Progress progress) throws IOException {
		if (options.positional.size() != 1) {
			throw new IllegalArgumentException("Name exactly one test to diagnose.");
		}
		TestId target = TargetResolver.resolve(options.positional.get(0), session.tests());
		Diagnoser.Options diagnoserOptions = new Diagnoser.Options(options.runs, options.orders, options.seed, options.env,
				options.cleaners, options.state, 2, 400);
		Diagnosis diagnosis = new Diagnoser(session.runner(), diagnoserOptions, progress, options::runCommand)
			.diagnose(target, session.tests());
		System.out.print(Report.markdown(diagnosis));
		writeJson(options, Report.map(diagnosis));
		return 0;
	}

	private static void writeJson(Options options, Map<String, Object> data) throws IOException {
		if (options.json == null) {
			return;
		}
		Files.writeString(options.json, McpJsonDefaults.getMapper().writeValueAsString(data), StandardCharsets.UTF_8);
		System.err.println("[flake-hunter] JSON written to " + options.json);
	}

	/** Parsed command line. */
	static final class Options {

		String command;

		final List<String> positional = new ArrayList<>();

		/** Project options as typed, repeated in "reproduce" commands. */
		final List<String> projectArgs = new ArrayList<>();

		Path project = Path.of(".");

		String module;

		String build = "auto";

		String classpath;

		final List<Path> testClasses = new ArrayList<>();

		final List<String> jvmArgs = new ArrayList<>();

		Path java;

		String include;

		int runs = 5;

		int orders = 4;

		long seed = 42;

		boolean env = true;

		boolean cleaners = true;

		boolean state = true;

		int budgetMinutes = 30;

		int maxRuns = 400;

		int maxRunTime = 900;

		Path json;

		boolean keepWork;

		static Options parse(String[] args) {
			Options o = new Options();
			o.command = args[0];
			if (!List.of("diagnose", "scan", "run", "list").contains(o.command)) {
				throw new IllegalArgumentException("Unknown command: " + o.command);
			}
			for (int i = 1; i < args.length; i++) {
				String arg = args[i];
				if (!arg.startsWith("--")) {
					o.positional.add(arg);
					continue;
				}
				switch (arg) {
					case "--no-env" -> o.env = false;
					case "--no-cleaners" -> o.cleaners = false;
					case "--no-state" -> o.state = false;
					case "--keep-work" -> o.keepWork = true;
					default -> {
						if (i + 1 >= args.length) {
							throw new IllegalArgumentException("Missing value for " + arg);
						}
						String value = args[++i];
						o.set(arg, value);
					}
				}
			}
			return o;
		}

		private void set(String name, String value) {
			switch (name) {
				case "--project" -> {
					project = Path.of(value);
					projectArgs.addAll(List.of(name, value));
				}
				case "--module" -> {
					module = value;
					projectArgs.addAll(List.of(name, value));
				}
				case "--build" -> {
					build = value;
					projectArgs.addAll(List.of(name, value));
				}
				case "--classpath" -> {
					classpath = value;
					projectArgs.addAll(List.of(name, value));
				}
				case "--test-classes" -> {
					testClasses.add(Path.of(value));
					projectArgs.addAll(List.of(name, value));
				}
				case "--jvm-arg" -> {
					jvmArgs.add(value);
					projectArgs.addAll(List.of(name, value));
				}
				case "--java" -> {
					java = Path.of(value);
					projectArgs.addAll(List.of(name, value));
				}
				case "--include" -> {
					include = value;
					projectArgs.addAll(List.of(name, value));
				}
				case "--runs" -> runs = positive(name, value);
				case "--orders" -> orders = nonNegative(name, value);
				case "--seed" -> seed = Long.parseLong(value);
				case "--budget" -> budgetMinutes = positive(name, value);
				case "--max-runs" -> maxRuns = positive(name, value);
				case "--max-run-time" -> maxRunTime = positive(name, value);
				case "--json" -> json = Path.of(value);
				default -> throw new IllegalArgumentException("Unknown option: " + name);
			}
		}

		private static int positive(String name, String value) {
			int n = nonNegative(name, value);
			if (n == 0) {
				throw new IllegalArgumentException(name + " must be at least 1");
			}
			return n;
		}

		private static int nonNegative(String name, String value) {
			try {
				int n = Integer.parseInt(value);
				if (n < 0) {
					throw new NumberFormatException();
				}
				return n;
			}
			catch (NumberFormatException e) {
				throw new IllegalArgumentException(name + " needs a whole number, not " + value);
			}
		}

		Session.Config config() {
			return new Session.Config(project, module, build, classpath, testClasses, jvmArgs, java, include,
					Duration.ofSeconds(maxRunTime), Duration.ofMinutes(budgetMinutes), maxRuns, keepWork);
		}

		/** A command that runs exactly these tests in this order with the same project options. */
		String runCommand(List<TestId> tests) {
			StringBuilder out = new StringBuilder("flake-hunter run");
			for (String arg : projectArgs) {
				out.append(' ').append(shellQuote(arg));
			}
			for (TestId test : tests) {
				out.append(' ').append(shellQuote(test.fullName()));
			}
			return out.toString();
		}

		static String shellQuote(String text) {
			if (text.matches("[A-Za-z0-9_./:=@,+-]+")) {
				return text;
			}
			return "'" + text.replace("'", "'\\''") + "'";
		}

	}

}

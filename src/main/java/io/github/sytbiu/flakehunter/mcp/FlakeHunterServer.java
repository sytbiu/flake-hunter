package io.github.sytbiu.flakehunter.mcp;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.sytbiu.flakehunter.Main;
import io.github.sytbiu.flakehunter.core.Diagnoser;
import io.github.sytbiu.flakehunter.core.Diagnosis;
import io.github.sytbiu.flakehunter.core.Report;
import io.github.sytbiu.flakehunter.core.Scanner;
import io.github.sytbiu.flakehunter.core.Session;
import io.github.sytbiu.flakehunter.core.TargetResolver;
import io.github.sytbiu.flakehunter.core.TestId;
import io.github.sytbiu.flakehunter.core.Trial;
import io.modelcontextprotocol.json.McpJsonDefaults;
import io.modelcontextprotocol.server.McpServer;
import io.modelcontextprotocol.server.McpServerFeatures.SyncToolSpecification;
import io.modelcontextprotocol.server.McpSyncServer;
import io.modelcontextprotocol.server.transport.StdioServerTransportProvider;
import io.modelcontextprotocol.spec.McpSchema;
import io.modelcontextprotocol.spec.McpSchema.CallToolResult;
import io.modelcontextprotocol.spec.McpSchema.ServerCapabilities;
import io.modelcontextprotocol.spec.McpSchema.Tool;
import io.modelcontextprotocol.spec.McpSchema.ToolAnnotations;
import io.modelcontextprotocol.spec.McpServerTransportProvider;

/** MCP server: lets an agent diagnose flaky JUnit tests instead of re-running them and guessing. */
public final class FlakeHunterServer {

	public static final String NAME = "flake-hunter";

	static final String INSTRUCTIONS = """
			Diagnoses flaky JUnit 5 tests in Java projects (Maven or Gradle) by running them in fresh JVMs \
			under controlled orders, time zones and locales. Use diagnose_flaky_test when a test passes \
			sometimes and fails sometimes, or passes locally but fails on CI: it reports which other test \
			pollutes it, what shared state differs (static fields, system properties, default time zone \
			or locale, threads, files), a test that undoes the pollution, and commands to reproduce. Use \
			scan_test_order to find order-dependent tests in a whole suite. These tools build the project \
			and run its tests, which can take minutes.""";

	/** What a tool call returns: Markdown for reading and the same data as a map. */
	record Output(String markdown, Map<String, Object> data) {
	}

	@FunctionalInterface
	interface Body {

		Output apply(Map<String, Object> args) throws IOException;

	}

	private FlakeHunterServer() {
	}

	public static McpSyncServer start() {
		return start(new StdioServerTransportProvider(McpJsonDefaults.getMapper()));
	}

	public static McpSyncServer start(McpServerTransportProvider transport) {
		return McpServer.sync(transport)
			.serverInfo(NAME, Main.VERSION)
			.instructions(INSTRUCTIONS)
			.capabilities(ServerCapabilities.builder().tools(false).build())
			.tools(tools())
			.build();
	}

	static List<SyncToolSpecification> tools() {
		return List.of(diagnose(), scan(), runInOrder(), listTests());
	}

	private static Map<String, Object> projectProperties() {
		Map<String, Object> p = new LinkedHashMap<>();
		p.put("project_dir", string("Absolute path of the build root (the directory with pom.xml or build.gradle)."));
		p.put("module", string("Module directory relative to project_dir in a multi-module build, e.g. services/api. "
				+ "Omit for a single-module project."));
		p.put("jvm_args", Map.of("type", "array", "items", Map.of("type", "string"), "description",
				"Extra JVM arguments for every test run, e.g. [\"-Xmx1g\", \"-Dspring.profiles.active=test\"]."));
		return p;
	}

	private static SyncToolSpecification diagnose() {
		Map<String, Object> props = projectProperties();
		props.put("test", string("The flaky test: com.example.FooTest#bar, FooTest#bar or FooTest.bar."));
		props.put("isolated_runs", integer("How often to run the test alone (default 5).", 1, 50));
		props.put("shuffled_orders", integer("Shuffled suite orders to try if the default orders don't break it (default 4).", 0, 50));
		props.put("time_budget_minutes", integer("Stop and report what was found after this long (default 15).", 1, 240));
		props.put("try_environments", Map.of("type", "boolean", "description",
				"Also run the test under other time zones and locales (default true)."));
		Tool tool = Tool.builder("diagnose_flaky_test", schema(props, List.of("project_dir", "test")))
			.title("Diagnose a flaky JUnit test")
			.description("Finds out why one JUnit test is flaky. Runs it alone several times, then in several suite "
					+ "orders; if another test breaks it, shrinks the tests that ran before it to the smallest set "
					+ "that still breaks it (the polluter), checks it again, compares the global state the test "
					+ "starts with (static fields, system properties, default time zone and locale, threads, files) "
					+ "alone versus after the polluter, and looks for a test that undoes it. Also tries other time "
					+ "zones and locales. Reports findings, the changed state, fixes and commands to reproduce. "
					+ "Builds the project and runs its tests in fresh JVMs.")
			.annotations(annotations("Diagnose a flaky JUnit test"))
			.build();
		return spec(tool, args -> {
			try (Session session = Session.open(config(args, minutes(args, "time_budget_minutes", 15)), FlakeHunterServer::log)) {
				TestId target = TargetResolver.resolve(requireString(args, "test"), session.tests());
				Diagnoser.Options defaults = Diagnoser.Options.defaults();
				Diagnoser.Options options = new Diagnoser.Options(optionalInt(args, "isolated_runs", defaults.isolatedRuns()),
						optionalInt(args, "shuffled_orders", defaults.randomOrders()), defaults.seed(),
						!Boolean.FALSE.equals(args.get("try_environments")), true, true, defaults.confirmRuns(),
						defaults.maxCleanerCandidates());
				Diagnosis diagnosis = new Diagnoser(session.runner(), options, FlakeHunterServer::log,
						tests -> runCommand(args, tests)).diagnose(target, session.tests());
				return new Output(Report.markdown(diagnosis), Report.map(diagnosis));
			}
		});
	}

	private static SyncToolSpecification scan() {
		Map<String, Object> props = projectProperties();
		props.put("shuffled_orders", integer("Shuffled orders to run after the default order (default 3).", 0, 50));
		props.put("time_budget_minutes", integer("Stop and report what was found after this long (default 15).", 1, 240));
		Tool tool = Tool.builder("scan_test_order", schema(props, List.of("project_dir")))
			.title("Find order-dependent tests")
			.description("Runs the whole test suite in the default order and in shuffled orders, each in a fresh JVM, "
					+ "and lists tests that pass in some orders and fail in others, plus tests that fail in every "
					+ "order but pass alone. Pass each one to diagnose_flaky_test to find the cause.")
			.annotations(annotations("Find order-dependent tests"))
			.build();
		return spec(tool, args -> {
			try (Session session = Session.open(config(args, minutes(args, "time_budget_minutes", 15)), FlakeHunterServer::log)) {
				Scanner.Result result = Scanner.scan(session.runner(), session.tests(),
						optionalInt(args, "shuffled_orders", 3), 42L, FlakeHunterServer::log);
				return new Output(Report.markdown(result), Report.map(result));
			}
		});
	}

	private static SyncToolSpecification runInOrder() {
		Map<String, Object> props = projectProperties();
		props.put("tests", Map.of("type", "array", "minItems", 1, "items", Map.of("type", "string"), "description",
				"Tests to run, in this order, e.g. [\"PolluterTest#setsMode\", \"VictimTest#readsMode\"]."));
		Tool tool = Tool.builder("run_tests_in_order", schema(props, List.of("project_dir", "tests")))
			.title("Run tests in an exact order")
			.description("Runs the given JUnit tests in exactly this order in one fresh JVM and reports each result. "
					+ "Use it to check a fix: the order that used to fail should pass.")
			.annotations(annotations("Run tests in an exact order"))
			.build();
		return spec(tool, args -> {
			try (Session session = Session.open(config(args, 15), FlakeHunterServer::log)) {
				List<TestId> order = new ArrayList<>();
				Object tests = args.get("tests");
				if (!(tests instanceof List<?> list) || list.isEmpty()) {
					throw new IllegalArgumentException("Missing required argument: tests");
				}
				for (Object name : list) {
					order.add(TargetResolver.resolve(String.valueOf(name), session.tests()));
				}
				Trial trial = session.runner().run(order);
				return new Output(Report.markdown(trial), Report.map(trial));
			}
		});
	}

	private static SyncToolSpecification listTests() {
		Map<String, Object> props = projectProperties();
		props.put("filter", string("Only tests whose full name contains this text."));
		Tool tool = Tool.builder("list_tests", schema(props, List.of("project_dir")))
			.title("List JUnit tests")
			.description("Builds the project and lists its JUnit test methods in the order JUnit runs them by default.")
			.annotations(annotations("List JUnit tests"))
			.build();
		return spec(tool, args -> {
			try (Session session = Session.open(config(args, 10), FlakeHunterServer::log)) {
				String filter = args.get("filter") instanceof String f ? f : "";
				List<String> names = new ArrayList<>();
				for (TestId test : session.tests()) {
					if (test.fullName().contains(filter)) {
						names.add(test.fullName());
					}
				}
				List<String> shown = names.subList(0, Math.min(names.size(), 500));
				String md = "# " + names.size() + " tests\n\n" + String.join("\n", shown)
						+ (names.size() > shown.size() ? "\n..." : "") + "\n";
				return new Output(md, Map.of("count", names.size(), "tests", shown));
			}
		});
	}

	static Session.Config config(Map<String, Object> args, int budgetMinutes) {
		Path project = Path.of(requireString(args, "project_dir"));
		if (!project.isAbsolute()) {
			throw new IllegalArgumentException("project_dir must be an absolute path");
		}
		String module = args.get("module") instanceof String m && !m.isBlank() ? m : null;
		List<String> jvmArgs = new ArrayList<>();
		if (args.get("jvm_args") instanceof List<?> list) {
			for (Object arg : list) {
				jvmArgs.add(String.valueOf(arg));
			}
		}
		return new Session.Config(project, module, "auto", null, List.of(), jvmArgs, null, null, Duration.ofMinutes(15),
				Duration.ofMinutes(budgetMinutes), 400, false);
	}

	static String runCommand(Map<String, Object> args, List<TestId> tests) {
		StringBuilder out = new StringBuilder("flake-hunter run --project ").append(quote(String.valueOf(args.get("project_dir"))));
		if (args.get("module") instanceof String m && !m.isBlank()) {
			out.append(" --module ").append(quote(m));
		}
		if (args.get("jvm_args") instanceof List<?> list) {
			for (Object arg : list) {
				out.append(" --jvm-arg ").append(quote(String.valueOf(arg)));
			}
		}
		for (TestId test : tests) {
			out.append(' ').append(quote(test.fullName()));
		}
		return out.toString();
	}

	private static String quote(String text) {
		return text.matches("[A-Za-z0-9_./:=@,+-]+") ? text : "'" + text.replace("'", "'\\''") + "'";
	}

	private static int minutes(Map<String, Object> args, String name, int fallback) {
		return Math.max(1, optionalInt(args, name, fallback));
	}

	private static void log(String message) {
		System.err.println("[flake-hunter] " + message);
	}

	private static SyncToolSpecification spec(Tool tool, Body body) {
		return SyncToolSpecification.builder().tool(tool).callHandler((exchange, request) -> {
			Map<String, Object> args = request.arguments() == null ? Map.of() : request.arguments();
			try {
				Output output = body.apply(args);
				return CallToolResult.builder()
					.content(List.of(new McpSchema.TextContent(output.markdown())))
					.structuredContent(output.data())
					.isError(false)
					.build();
			}
			catch (IOException | RuntimeException e) {
				String message = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
				return CallToolResult.builder()
					.content(List.of(new McpSchema.TextContent("Error: " + message)))
					.isError(true)
					.build();
			}
		}).build();
	}

	private static ToolAnnotations annotations(String title) {
		// Runs the project's build and tests, which can write files.
		return ToolAnnotations.builder()
			.title(title)
			.readOnlyHint(false)
			.destructiveHint(true)
			.idempotentHint(false)
			.openWorldHint(true)
			.build();
	}

	private static Map<String, Object> schema(Map<String, Object> properties, List<String> required) {
		Map<String, Object> schema = new LinkedHashMap<>();
		schema.put("type", "object");
		schema.put("properties", properties);
		schema.put("required", required);
		schema.put("additionalProperties", false);
		return schema;
	}

	private static Map<String, Object> string(String description) {
		return Map.of("type", "string", "minLength", 1, "description", description);
	}

	private static Map<String, Object> integer(String description, int min, int max) {
		return Map.of("type", "integer", "minimum", min, "maximum", max, "description", description);
	}

	static String requireString(Map<String, Object> args, String name) {
		Object value = args.get(name);
		if (!(value instanceof String text) || text.isBlank()) {
			throw new IllegalArgumentException("Missing required argument: " + name);
		}
		return text.trim();
	}

	static int optionalInt(Map<String, Object> args, String name, int fallback) {
		return args.get(name) instanceof Number n ? n.intValue() : fallback;
	}

}

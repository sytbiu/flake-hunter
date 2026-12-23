package io.github.sytbiu.flakehunter.harness;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;

import org.junit.platform.engine.DiscoverySelector;
import org.junit.platform.engine.Filter;
import org.junit.platform.engine.TestExecutionResult;
import org.junit.platform.engine.TestSource;
import org.junit.platform.engine.discovery.ClassNameFilter;
import org.junit.platform.engine.discovery.DiscoverySelectors;
import org.junit.platform.engine.support.descriptor.ClassSource;
import org.junit.platform.engine.support.descriptor.MethodSource;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.TagFilter;
import org.junit.platform.launcher.TestExecutionListener;
import org.junit.platform.launcher.TestIdentifier;
import org.junit.platform.launcher.TestPlan;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;

/**
 * Runs inside a fresh test JVM started by the tool. Two modes, chosen by the request file:
 * {@code discover} lists the test methods, {@code run} runs the given test methods in the given order
 * and writes one result per method, and can write a snapshot of global state just before one test.
 */
public final class HarnessMain {

	private HarnessMain() {
	}

	public static void main(String[] args) throws Exception {
		int exit = 0;
		try {
			Properties request = new Properties();
			try (var in = Files.newBufferedReader(Paths.get(args[0]), StandardCharsets.UTF_8)) {
				request.load(in);
			}
			String mode = request.getProperty("mode");
			Path results = Paths.get(request.getProperty("results"));
			try (Writer out = Files.newBufferedWriter(results, StandardCharsets.UTF_8)) {
				if ("discover".equals(mode)) {
					discover(request, out);
				}
				else if ("run".equals(mode)) {
					run(request, out);
				}
				else {
					throw new IllegalArgumentException("Unknown mode: " + mode);
				}
				out.write("DONE\n");
			}
		}
		catch (Throwable t) {
			t.printStackTrace();
			exit = 3;
		}
		System.out.flush();
		System.err.flush();
		// Tests may leave non-daemon threads behind; they must not keep this JVM alive.
		Runtime.getRuntime().halt(exit);
	}

	/**
	 * JUnit settings for a run. Discovery keeps the project's own orderers, so that it reports the
	 * order the project really runs in; a run uses the tool's orderers. Both run sequentially.
	 */
	private static Map<String, String> configuration(boolean requestedOrder) {
		Map<String, String> config = new HashMap<>();
		if (requestedOrder) {
			config.put("junit.jupiter.testmethod.order.default", RequestedOrder.Methods.class.getName());
			config.put("junit.jupiter.testclass.order.default", RequestedOrder.Classes.class.getName());
		}
		config.put("junit.jupiter.execution.parallel.enabled", "false");
		return config;
	}

	private static void discover(Properties request, Writer out) throws IOException {
		List<Path> roots = StateCapture.roots(request.getProperty("testRoots"));
		List<Filter<?>> filters = new ArrayList<>();
		filters.add(ClassNameFilter.includeClassNamePatterns(request.getProperty("include", ".*")));
		if (request.getProperty("exclude") != null) {
			filters.add(ClassNameFilter.excludeClassNamePatterns(request.getProperty("exclude")));
		}
		if (request.getProperty("includeTags") != null) {
			filters.add(TagFilter.includeTags(lines(request.getProperty("includeTags"))));
		}
		if (request.getProperty("excludeTags") != null) {
			filters.add(TagFilter.excludeTags(lines(request.getProperty("excludeTags"))));
		}
		LauncherDiscoveryRequest discovery = LauncherDiscoveryRequestBuilder.request()
			.selectors(DiscoverySelectors.selectClasspathRoots(new LinkedHashSet<>(roots)))
			.filters(filters.toArray(new Filter<?>[0]))
			.configurationParameters(configuration(false))
			.build();
		Launcher launcher = LauncherFactory.create();
		TestPlan plan = launcher.discover(discovery);
		for (TestIdentifier root : plan.getRoots()) {
			writeTests(plan, root, out);
		}
	}

	private static List<String> lines(String value) {
		List<String> out = new ArrayList<>();
		for (String line : value.split("\n")) {
			if (!line.isBlank()) {
				out.add(line.strip());
			}
		}
		return out;
	}

	private static void writeTests(TestPlan plan, TestIdentifier node, Writer out) throws IOException {
		if (isMethodLevel(plan, node)) {
			MethodSource source = (MethodSource) node.getSource().get();
			out.write(Wire.line("TEST", node.getUniqueId(), source.getClassName(), source.getMethodName(),
					source.getMethodParameterTypes(), node.getDisplayName(), node.isContainer() ? "container" : "test")
					+ "\n");
			return;
		}
		for (TestIdentifier child : plan.getChildren(node)) {
			writeTests(plan, child, out);
		}
	}

	static boolean isMethodLevel(TestPlan plan, TestIdentifier node) {
		Optional<TestSource> source = node.getSource();
		if (source.isEmpty() || !(source.get() instanceof MethodSource)) {
			return false;
		}
		Optional<TestIdentifier> parent = plan.getParent(node);
		return parent.isPresent() && parent.get().getSource().map(s -> s instanceof ClassSource).orElse(false);
	}

	private static void run(Properties request, Writer out) throws IOException {
		List<String> ids = Files.readAllLines(Paths.get(request.getProperty("selectors")), StandardCharsets.UTF_8);
		List<DiscoverySelector> selectors = new ArrayList<>();
		for (String id : ids) {
			if (!id.isEmpty()) {
				selectors.add(DiscoverySelectors.selectUniqueId(id));
			}
		}
		String snapshotTarget = request.getProperty("snapshotTarget");
		Path snapshotOut = request.getProperty("snapshotOut") == null ? null : Paths.get(request.getProperty("snapshotOut"));
		List<Path> projectRoots = StateCapture.roots(request.getProperty("projectRoots"));
		List<String> initClasses = request.getProperty("initClasses") == null ? List.of()
				: Files.readAllLines(Paths.get(request.getProperty("initClasses")), StandardCharsets.UTF_8);
		LauncherDiscoveryRequest discovery = LauncherDiscoveryRequestBuilder.request()
			.selectors(selectors)
			.configurationParameters(configuration(true))
			.build();
		Launcher launcher = LauncherFactory.create();
		ResultListener listener = new ResultListener(out, snapshotTarget, snapshotOut, projectRoots, initClasses);
		launcher.execute(discovery, listener);
		listener.finish();
	}

	/** Writes one START line when a test method starts and one RESULT line when it ends. */
	static final class ResultListener implements TestExecutionListener {

		private final Writer out;

		private final String snapshotTarget;

		private final Path snapshotOut;

		private final List<Path> projectRoots;

		private final List<String> initClasses;

		private TestPlan plan;

		private final Map<String, Long> startTimes = new HashMap<>();

		/** First failure seen inside a method-level node (parameterized invocations, dynamic tests). */
		private final Map<String, Throwable> childFailures = new HashMap<>();

		/** Failures of class-level containers ({@code @BeforeAll} and friends). */
		private final Map<String, Throwable> containerFailures = new HashMap<>();

		private final Map<String, String> skippedContainers = new HashMap<>();

		private final Set<String> reported = new HashSet<>();

		ResultListener(Writer out, String snapshotTarget, Path snapshotOut, List<Path> projectRoots,
				List<String> initClasses) {
			this.out = out;
			this.initClasses = initClasses;
			this.snapshotTarget = snapshotTarget;
			this.snapshotOut = snapshotOut;
			this.projectRoots = projectRoots;
		}

		@Override
		public void testPlanExecutionStarted(TestPlan testPlan) {
			this.plan = testPlan;
		}

		@Override
		public void executionStarted(TestIdentifier node) {
			if (!isMethodLevel(plan, node)) {
				return;
			}
			startTimes.put(node.getUniqueId(), System.nanoTime());
			write(Wire.line("START", node.getUniqueId()));
			if (node.getUniqueId().equals(snapshotTarget) && snapshotOut != null) {
				initialize(initClasses);
				try (Writer snapshot = new BufferedWriter(Files.newBufferedWriter(snapshotOut, StandardCharsets.UTF_8))) {
					StateCapture.write(snapshot, HarnessAgent.instrumentation(), projectRoots);
				}
				catch (IOException | RuntimeException e) {
					write(Wire.line("NOTE", "snapshot failed: " + e));
				}
			}
		}

		/**
		 * Runs the static initializers of classes that the other side of a comparison had already
		 * initialized, so both sides show those classes' fields: fresh values here, possibly
		 * changed values there.
		 */
		private static void initialize(List<String> classNames) {
			ClassLoader loader = Thread.currentThread().getContextClassLoader();
			for (String name : classNames) {
				if (name.isEmpty()) {
					continue;
				}
				try {
					Class.forName(name, true, loader);
				}
				catch (Throwable e) {
					// A class that cannot be initialized here simply shows up as missing.
				}
			}
		}

		@Override
		public void executionSkipped(TestIdentifier node, String reason) {
			if (isMethodLevel(plan, node)) {
				report(node.getUniqueId(), "SKIPPED", 0, null, reason);
			}
			else if (node.isContainer()) {
				skippedContainers.put(node.getUniqueId(), reason);
			}
		}

		@Override
		public void executionFinished(TestIdentifier node, TestExecutionResult result) {
			Throwable failure = result.getThrowable().orElse(null);
			if (isMethodLevel(plan, node)) {
				Long started = startTimes.get(node.getUniqueId());
				long millis = started == null ? 0 : (System.nanoTime() - started) / 1_000_000;
				Throwable child = childFailures.get(node.getUniqueId());
				switch (result.getStatus()) {
					case SUCCESSFUL:
						if (child != null) {
							report(node.getUniqueId(), "FAILED", millis, child, null);
						}
						else {
							report(node.getUniqueId(), "PASSED", millis, null, null);
						}
						break;
					case ABORTED:
						report(node.getUniqueId(), child != null ? "FAILED" : "ABORTED", millis,
								child != null ? child : failure, null);
						break;
					default:
						report(node.getUniqueId(), "FAILED", millis, failure, null);
				}
				return;
			}
			if (result.getStatus() == TestExecutionResult.Status.FAILED) {
				String owner = methodLevelAncestor(node);
				if (owner != null) {
					childFailures.putIfAbsent(owner, failure);
				}
				else if (node.isContainer()) {
					containerFailures.put(node.getUniqueId(), failure);
				}
			}
		}

		private String methodLevelAncestor(TestIdentifier node) {
			Optional<TestIdentifier> current = plan.getParent(node);
			while (current.isPresent()) {
				if (isMethodLevel(plan, current.get())) {
					return current.get().getUniqueId();
				}
				current = plan.getParent(current.get());
			}
			return null;
		}

		/** Tests that never started because their class failed or was skipped as a whole. */
		void finish() {
			if (plan == null) {
				return;
			}
			for (TestIdentifier root : plan.getRoots()) {
				finishUnder(root, null, null);
			}
		}

		private void finishUnder(TestIdentifier node, Throwable containerFailure, String skipReason) {
			Throwable failure = containerFailures.getOrDefault(node.getUniqueId(), containerFailure);
			String skipped = skippedContainers.getOrDefault(node.getUniqueId(), skipReason);
			if (isMethodLevel(plan, node)) {
				if (!reported.contains(node.getUniqueId())) {
					if (failure != null) {
						report(node.getUniqueId(), "FAILED", 0, failure, "its class failed before the test ran");
					}
					else if (skipped != null) {
						report(node.getUniqueId(), "SKIPPED", 0, null, skipped);
					}
				}
				return;
			}
			for (TestIdentifier child : plan.getChildren(node)) {
				finishUnder(child, failure, skipped);
			}
		}

		private void report(String id, String status, long millis, Throwable failure, String note) {
			if (!reported.add(id)) {
				return;
			}
			String type = failure == null ? "" : failure.getClass().getName();
			String message = failure == null ? (note == null ? "" : note) : String.valueOf(failure.getMessage());
			if (message.length() > 2000) {
				message = message.substring(0, 2000) + "...";
			}
			write(Wire.line("RESULT", id, status, Long.toString(millis), type, message, stack(failure)));
		}

		private static String stack(Throwable failure) {
			if (failure == null) {
				return "";
			}
			StringWriter text = new StringWriter();
			failure.printStackTrace(new PrintWriter(text));
			String[] lines = text.toString().split("\\R");
			StringBuilder kept = new StringBuilder();
			for (int i = 0; i < Math.min(lines.length, 40); i++) {
				kept.append(lines[i]).append('\n');
			}
			return kept.toString();
		}

		private void write(String line) {
			try {
				out.write(line);
				out.write('\n');
				out.flush();
			}
			catch (IOException e) {
				throw new java.io.UncheckedIOException(e);
			}
		}

	}

}

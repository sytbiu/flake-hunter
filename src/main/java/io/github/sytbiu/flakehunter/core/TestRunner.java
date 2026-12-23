package io.github.sytbiu.flakehunter.core;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.TimeUnit;

import io.github.sytbiu.flakehunter.harness.RequestedOrder;
import io.github.sytbiu.flakehunter.harness.Wire;
import io.github.sytbiu.flakehunter.project.ProjectSetup;
import io.github.sytbiu.flakehunter.project.TestFilter;

/** Starts a fresh JVM for each run, so that no state survives from one run to the next. */
public final class TestRunner {

	/** Extra time on top of the tests' own durations: JVM start, class loading, JUnit discovery. */
	private static final Duration STARTUP_ALLOWANCE = Duration.ofSeconds(30);

	private final ProjectSetup setup;

	private final Path harnessJar;

	private final Path workDir;

	private final Budget budget;

	private final Duration maxRunTime;

	private final Map<String, TestId> byUniqueId = new HashMap<>();

	private final Map<TestId, Long> durations = new HashMap<>();

	private int counter;

	private Path lastLog;

	public TestRunner(ProjectSetup setup, Path harnessJar, Path workDir, Budget budget, Duration maxRunTime) {
		this.setup = setup;
		this.harnessJar = harnessJar;
		this.workDir = workDir;
		this.budget = budget;
		this.maxRunTime = maxRunTime;
	}

	public Budget budget() {
		return budget;
	}

	public ProjectSetup setup() {
		return setup;
	}

	/** Lists the project's test methods in the order JUnit runs them by default. */
	public List<TestId> discover() throws IOException {
		Path dir = nextDir("discover");
		Path results = dir.resolve("results.txt");
		Properties request = new Properties();
		request.setProperty("mode", "discover");
		request.setProperty("results", results.toString());
		request.setProperty("testRoots", join(setup.testRoots()));
		TestFilter filter = setup.filter();
		request.setProperty("include", filter.include());
		if (filter.exclude() != null) {
			request.setProperty("exclude", filter.exclude());
		}
		if (!filter.includeTags().isEmpty()) {
			request.setProperty("includeTags", String.join("\n", filter.includeTags()));
		}
		if (!filter.excludeTags().isEmpty()) {
			request.setProperty("excludeTags", String.join("\n", filter.excludeTags()));
		}
		Process process = start(dir, request, List.of(), null);
		boolean finished = waitFor(process, maxRunTime);
		List<TestId> tests = new ArrayList<>();
		boolean done = false;
		if (Files.exists(results)) {
			for (String line : Files.readAllLines(results, StandardCharsets.UTF_8)) {
				if (line.equals("DONE")) {
					done = true;
					continue;
				}
				List<String> f = Wire.split(line);
				if (f.size() >= 6 && f.get(0).equals("TEST")) {
					TestId id = new TestId(f.get(1), f.get(2), f.get(3), f.get(4), f.get(5));
					if (byUniqueId.putIfAbsent(id.uniqueId(), id) == null) {
						tests.add(id);
					}
				}
			}
		}
		if (!finished || !done) {
			throw new IOException("Test discovery failed" + (finished ? "" : " (timed out)") + ". Output of the test JVM:\n"
					+ tail(dir.resolve("output.log"), 40));
		}
		return tests;
	}

	/** Runs the tests in the given order in a fresh JVM. */
	public Trial run(List<TestId> order) throws IOException {
		return run(order, List.of(), null);
	}

	/**
	 * Runs the tests in the given order in a fresh JVM.
	 *
	 * @param extraJvmArgs arguments for this run only (time zone, locale)
	 * @param snapshotTarget write a snapshot of global state just before this test starts, or null
	 */
	public Trial run(List<TestId> order, List<String> extraJvmArgs, TestId snapshotTarget) throws IOException {
		return run(order, extraJvmArgs, snapshotTarget, List.of());
	}

	/**
	 * Like {@link #run(List, List, TestId)}, and first initializes the given classes just before
	 * the snapshot, so their static fields can be compared with a run where they were already in use.
	 */
	public Trial run(List<TestId> order, List<String> extraJvmArgs, TestId snapshotTarget, List<String> initClasses)
			throws IOException {
		budget.spend();
		List<TestId> requested = List.copyOf(new LinkedHashSet<>(order));
		Path dir = nextDir("run");
		Path results = dir.resolve("results.txt");
		Path selectors = dir.resolve("selectors.txt");
		Path orderFile = dir.resolve("order.txt");
		List<String> ids = new ArrayList<>();
		List<String> keys = new ArrayList<>();
		for (TestId test : requested) {
			ids.add(test.uniqueId());
			keys.add(test.orderKey());
		}
		Files.write(selectors, ids, StandardCharsets.UTF_8);
		Files.write(orderFile, keys, StandardCharsets.UTF_8);
		Properties request = new Properties();
		request.setProperty("mode", "run");
		request.setProperty("results", results.toString());
		request.setProperty("selectors", selectors.toString());
		request.setProperty("projectRoots", join(setup.projectRoots()));
		Path snapshotFile = null;
		if (snapshotTarget != null) {
			snapshotFile = dir.resolve("snapshot.txt");
			request.setProperty("snapshotTarget", snapshotTarget.uniqueId());
			request.setProperty("snapshotOut", snapshotFile.toString());
			if (!initClasses.isEmpty()) {
				Path initFile = dir.resolve("init-classes.txt");
				Files.write(initFile, initClasses, StandardCharsets.UTF_8);
				request.setProperty("initClasses", initFile.toString());
			}
		}
		Process process = start(dir, request, extraJvmArgs, orderFile);
		Duration timeout = timeoutFor(requested);
		boolean finished = waitFor(process, timeout);
		lastLog = dir.resolve("output.log");

		List<TestId> started = new ArrayList<>();
		Map<TestId, Outcome> outcomes = new LinkedHashMap<>();
		boolean done = false;
		if (Files.exists(results)) {
			for (String line : Files.readAllLines(results, StandardCharsets.UTF_8)) {
				if (line.equals("DONE")) {
					done = true;
					continue;
				}
				List<String> f = Wire.split(line);
				TestId test = f.size() > 1 ? byUniqueId.get(f.get(1)) : null;
				if (test == null) {
					continue;
				}
				if (f.get(0).equals("START")) {
					started.add(test);
				}
				else if (f.get(0).equals("RESULT") && f.size() >= 7) {
					Outcome outcome = new Outcome(Outcome.Status.valueOf(f.get(2)), Long.parseLong(f.get(3)), f.get(4),
							f.get(5), f.get(6));
					outcomes.put(test, outcome);
					if (outcome.status() == Outcome.Status.PASSED || outcome.status() == Outcome.Status.FAILED) {
						durations.merge(test, outcome.millis(), Math::max);
					}
				}
			}
		}
		for (TestId test : requested) {
			if (!outcomes.containsKey(test)) {
				boolean wasRunning = started.contains(test);
				outcomes.put(test, Outcome.of(!finished && wasRunning ? Outcome.Status.TIMED_OUT : Outcome.Status.NOT_RUN));
			}
		}
		String problem = null;
		if (!finished) {
			problem = "The test JVM did not finish within " + timeout.toSeconds() + " s and was stopped.";
		}
		else if (!done) {
			problem = "The test JVM ended early (exit " + process.exitValue() + "). Last output:\n" + tail(lastLog, 30);
		}
		Snapshot snapshot = snapshotFile != null && Files.exists(snapshotFile) ? Snapshot.read(snapshotFile) : null;
		return new Trial(requested, started, outcomes, !finished, snapshot, problem);
	}

	public Path lastLog() {
		return lastLog;
	}

	private Duration timeoutFor(List<TestId> tests) {
		long known = 0;
		for (TestId test : tests) {
			known += durations.getOrDefault(test, 1000L);
		}
		Duration timeout = STARTUP_ALLOWANCE.plusMillis(known * 5);
		return timeout.compareTo(maxRunTime) > 0 ? maxRunTime : timeout;
	}

	private Process start(Path dir, Properties request, List<String> extraJvmArgs, Path orderFile) throws IOException {
		Path requestFile = dir.resolve("request.properties");
		try (var out = Files.newBufferedWriter(requestFile, StandardCharsets.UTF_8)) {
			request.store(out, null);
		}
		List<String> args = new ArrayList<>(setup.jvmArgs());
		args.addAll(extraJvmArgs);
		args.add("--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED");
		args.add("-javaagent:" + harnessJar);
		if (orderFile != null) {
			args.add("-D" + RequestedOrder.ORDER_FILE_PROPERTY + "=" + orderFile);
		}
		args.add("-cp");
		args.add(harnessJar + File.pathSeparator + setup.classpathString());
		args.add("io.github.sytbiu.flakehunter.harness.HarnessMain");
		args.add(requestFile.toString());
		Path argFile = dir.resolve("jvm.args");
		List<String> quoted = new ArrayList<>();
		for (String arg : args) {
			quoted.add(quote(arg));
		}
		Files.write(argFile, quoted, StandardCharsets.UTF_8);
		ProcessBuilder builder = new ProcessBuilder(setup.java().toString(), "@" + argFile)
			.directory(setup.workDir().toFile())
			.redirectErrorStream(true)
			.redirectOutput(dir.resolve("output.log").toFile());
		builder.environment().putAll(setup.environment());
		return builder.start();
	}

	/** Quotes one argument for a JVM {@code @argfile}. */
	static String quote(String arg) {
		return "\"" + arg.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
	}

	private static boolean waitFor(Process process, Duration timeout) throws IOException {
		try {
			if (process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
				return true;
			}
			process.descendants().forEach(ProcessHandle::destroyForcibly);
			process.destroyForcibly();
			process.waitFor(30, TimeUnit.SECONDS);
			return false;
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			process.destroyForcibly();
			throw new IOException("Interrupted", e);
		}
	}

	private Path nextDir(String kind) throws IOException {
		Path dir = workDir.resolve(String.format("%04d-%s", ++counter, kind));
		Files.createDirectories(dir);
		return dir;
	}

	private static String join(List<Path> paths) {
		List<String> parts = new ArrayList<>();
		for (Path path : paths) {
			parts.add(path.toAbsolutePath().toString());
		}
		return String.join(File.pathSeparator, parts);
	}

	static String tail(Path file, int lines) {
		try {
			List<String> all = Files.readAllLines(file, StandardCharsets.UTF_8);
			return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
		}
		catch (IOException | RuntimeException e) {
			return "(no output)";
		}
	}

	/** Finds a discovered test by unique id. */
	public TestId byUniqueId(String uniqueId) {
		return byUniqueId.get(uniqueId);
	}

}

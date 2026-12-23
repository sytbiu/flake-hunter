package io.github.sytbiu.flakehunter.core;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import io.github.sytbiu.flakehunter.project.BuildTool;
import io.github.sytbiu.flakehunter.project.JUnitJars;
import io.github.sytbiu.flakehunter.project.ProjectSetup;
import io.github.sytbiu.flakehunter.project.TestFilter;

/** Sets up a project once (build, classpath, test list) and holds the runner for its tests. */
public final class Session implements AutoCloseable {

	/**
	 * How to find and run the project's tests.
	 *
	 * @param projectDir the build's root directory
	 * @param module module directory relative to the root, or null
	 * @param build "auto", "maven", "gradle" or "none"
	 * @param classpath with build "none": the test runtime classpath
	 * @param testClasses with build "none": directories with compiled test classes
	 * @param jvmArgs extra arguments for every test JVM
	 * @param java java executable for the test JVMs, or null for this tool's own
	 * @param include regex of test class names, or null for the usual *Test, *Tests, Test*, *TestCase, *IT
	 * @param maxRunTime longest a single test JVM may run
	 * @param budgetTime longest the whole command may run
	 * @param maxRuns most test JVMs the command may start
	 * @param keepWork keep the work directory (requests, results, JVM output) for inspection
	 */
	public record Config(Path projectDir, String module, String build, String classpath, List<Path> testClasses,
			List<String> jvmArgs, Path java, String include, Duration maxRunTime, Duration budgetTime, int maxRuns,
			boolean keepWork) {

		public Config {
			testClasses = testClasses == null ? List.of() : List.copyOf(testClasses);
			jvmArgs = jvmArgs == null ? List.of() : List.copyOf(jvmArgs);
		}

	}

	private final Config config;

	private final Path workDir;

	private final TestRunner runner;

	private final List<TestId> tests;

	private Session(Config config, Path workDir, TestRunner runner, List<TestId> tests) {
		this.config = config;
		this.workDir = workDir;
		this.runner = runner;
		this.tests = tests;
	}

	public static Session open(Config config, Diagnoser.Progress progress) throws IOException {
		Path workDir = Files.createTempDirectory("flake-hunter-");
		boolean ok = false;
		try {
			Path cache = cacheDir();
			Path java = config.java() != null ? config.java() : ProjectSetup.currentJava();
			ProjectSetup setup = setup(config, java, workDir, progress);
			if (config.include() != null) {
				setup = setup.withFilter(new TestFilter(config.include(), null, setup.filter().includeTags(),
						setup.filter().excludeTags()));
			}
			setup = new JUnitJars(JUnitJars.defaultRepository(), cache.resolve("jars")).complete(setup);
			Path harness = HarnessJar.build(cache);
			TestRunner runner = new TestRunner(setup, harness, workDir, new Budget(config.budgetTime(), config.maxRuns()),
					config.maxRunTime());
			progress.step("Finding tests");
			List<TestId> tests = runner.discover();
			if (tests.isEmpty()) {
				throw new IOException("No JUnit tests found in " + setup.testRoots() + " matching " + setup.filter().include()
						+ ". Change the class name pattern with --include.");
			}
			ok = true;
			return new Session(config, workDir, runner, tests);
		}
		finally {
			if (!ok && !config.keepWork()) {
				delete(workDir);
			}
		}
	}

	private static ProjectSetup setup(Config config, Path java, Path workDir, Diagnoser.Progress progress)
			throws IOException {
		Path project = config.projectDir().toAbsolutePath().normalize();
		String build = config.build() == null ? "auto" : config.build();
		if (config.classpath() != null && !config.classpath().isBlank()) {
			build = "none";
		}
		if (build.equals("none")) {
			if (config.classpath() == null || config.classpath().isBlank()) {
				throw new IllegalArgumentException("With --build none, pass --classpath and --test-classes.");
			}
			List<Path> classpath = new ArrayList<>();
			for (String part : config.classpath().split(File.pathSeparator)) {
				if (!part.isBlank()) {
					classpath.add(project.resolve(part).normalize());
				}
			}
			List<Path> testRoots = new ArrayList<>();
			for (Path dir : config.testClasses()) {
				testRoots.add(project.resolve(dir).normalize());
			}
			if (testRoots.isEmpty()) {
				throw new IllegalArgumentException("Pass --test-classes with the directory of compiled test classes.");
			}
			List<Path> projectRoots = new ArrayList<>(testRoots);
			for (Path entry : classpath) {
				if (Files.isDirectory(entry) && entry.startsWith(project) && !projectRoots.contains(entry)) {
					projectRoots.add(entry);
				}
			}
			return new ProjectSetup(project, classpath, testRoots, projectRoots, config.jvmArgs(), java, Map.of(),
					TestFilter.SUREFIRE_DEFAULTS, List.of("Classpath given on the command line."));
		}
		BuildTool.Kind kind = switch (build) {
			case "maven" -> BuildTool.Kind.MAVEN;
			case "gradle" -> BuildTool.Kind.GRADLE;
			case "auto" -> BuildTool.detect(project);
			default -> throw new IllegalArgumentException("--build must be auto, maven, gradle or none");
		};
		if (kind == null) {
			throw new IllegalArgumentException(project + " has no pom.xml or build.gradle. Point --project at the build's "
					+ "root, or pass --classpath and --test-classes.");
		}
		progress.step("Compiling tests and reading the classpath with " + (kind == BuildTool.Kind.MAVEN ? "Maven" : "Gradle"));
		return BuildTool.resolve(kind, project, config.module(), config.jvmArgs(), java, workDir, 1800);
	}

	static Path cacheDir() {
		String fromEnv = System.getenv("FLAKE_HUNTER_CACHE");
		if (fromEnv != null && !fromEnv.isBlank()) {
			return Path.of(fromEnv);
		}
		return Path.of(System.getProperty("user.home"), ".cache", "flake-hunter");
	}

	public List<TestId> tests() {
		return tests;
	}

	public TestRunner runner() {
		return runner;
	}

	public Path workDir() {
		return workDir;
	}

	@Override
	public void close() {
		if (!config.keepWork()) {
			delete(workDir);
		}
	}

	static void delete(Path dir) {
		if (dir == null || !Files.exists(dir)) {
			return;
		}
		try (Stream<Path> walk = Files.walk(dir)) {
			for (Path path : walk.sorted(Comparator.reverseOrder()).toList()) {
				Files.deleteIfExists(path);
			}
		}
		catch (IOException e) {
			// Leftovers in the temp directory are harmless.
		}
	}

}

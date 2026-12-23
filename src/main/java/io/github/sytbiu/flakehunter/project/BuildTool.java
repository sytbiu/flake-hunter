package io.github.sytbiu.flakehunter.project;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Asks Maven or Gradle for the project's test classpath, compiling the tests first. Nothing in the
 * project's build files is changed: Maven gets a standard plugin goal on the command line, Gradle
 * gets a temporary init script.
 */
public final class BuildTool {

	public enum Kind {
		MAVEN, GRADLE
	}

	private static final String GRADLE_INIT = """
			allprojects { p ->
			    p.afterEvaluate {
			        if (!p.plugins.hasPlugin('java')) {
			            return
			        }
			        p.tasks.register('flakeHunterClasspath') {
			            dependsOn 'testClasses'
			            def sourceSets = p.extensions.getByName('sourceSets')
			            def testTask = p.tasks.findByName('test')
			            def out = new File(System.getProperty('flakehunter.out'))
			            doLast {
			                def lines = []
			                sourceSets.getByName('test').runtimeClasspath.files.each { lines << "CP\\t" + it.absolutePath }
			                sourceSets.getByName('test').output.classesDirs.files.each { lines << "TEST\\t" + it.absolutePath }
			                sourceSets.getByName('main').output.classesDirs.files.each { lines << "MAIN\\t" + it.absolutePath }
			                lines << "DIR\\t" + p.projectDir.absolutePath
			                if (testTask != null) {
			                    testTask.systemProperties.each { k, v -> lines << "JVMARG\\t-D" + k + "=" + v }
			                    testTask.jvmArgs.each { lines << "JVMARG\\t" + it }
			                    def opts = testTask.options
			                    if (opts.hasProperty('includeTags')) {
			                        opts.includeTags.each { lines << "INCLUDETAG\\t" + it }
			                        opts.excludeTags.each { lines << "EXCLUDETAG\\t" + it }
			                    }
			                }
			                out.text = lines.join('\\n') + '\\n'
			            }
			        }
			    }
			}
			""";

	private BuildTool() {
	}

	/** Which build tool a project directory uses, or null. */
	public static Kind detect(Path projectDir) {
		if (Files.exists(projectDir.resolve("pom.xml"))) {
			return Kind.MAVEN;
		}
		for (String name : List.of("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")) {
			if (Files.exists(projectDir.resolve(name))) {
				return Kind.GRADLE;
			}
		}
		return null;
	}

	/**
	 * Builds the test classes and reads the classpath.
	 *
	 * @param projectDir the build's root directory
	 * @param module a module directory relative to the root, or null for the root itself
	 */
	public static ProjectSetup resolve(Kind kind, Path projectDir, String module, List<String> extraJvmArgs, Path java,
			Path workDir, long timeoutSeconds) throws IOException {
		Path root = projectDir.toAbsolutePath().normalize();
		return kind == Kind.MAVEN ? maven(root, module, extraJvmArgs, java, workDir, timeoutSeconds)
				: gradle(root, module, extraJvmArgs, java, workDir, timeoutSeconds);
	}

	private static ProjectSetup maven(Path root, String module, List<String> extraJvmArgs, Path java, Path workDir,
			long timeoutSeconds) throws IOException {
		Path moduleDir = module == null ? root : root.resolve(module).normalize();
		Path out = workDir.resolve("maven-classpath.txt");
		Path effectivePom = workDir.resolve("effective-pom.xml");
		List<String> command = new ArrayList<>(executable(root, "mvnw", "mvn"));
		command.addAll(List.of("-B", "-q", "test-compile", "org.apache.maven.plugins:maven-dependency-plugin:3.8.1:build-classpath",
				"-Dmdep.outputFile=" + out, "-Dmdep.includeScope=test",
				"org.apache.maven.plugins:maven-help-plugin:3.5.1:effective-pom", "-Doutput=" + effectivePom));
		if (module != null) {
			command.addAll(List.of("-pl", module, "-am"));
		}
		run(command, root, workDir.resolve("build.log"), timeoutSeconds);
		String dependencies = Files.readString(out, StandardCharsets.UTF_8).strip();
		Path testClasses = moduleDir.resolve("target/test-classes");
		Path mainClasses = moduleDir.resolve("target/classes");
		List<Path> classpath = new ArrayList<>(List.of(testClasses, mainClasses));
		for (String part : dependencies.split(File.pathSeparator)) {
			if (!part.isBlank()) {
				classpath.add(Path.of(part));
			}
		}
		if (!Files.isDirectory(testClasses)) {
			throw new IOException("Maven built the project but " + testClasses + " does not exist. Does the module have tests?");
		}
		SurefireSettings surefire = SurefireSettings.none();
		String surefireProblem = null;
		if (Files.exists(effectivePom)) {
			try {
				surefire = SurefireSettings.read(effectivePom, moduleDir.resolve("target"));
			}
			catch (IOException | RuntimeException e) {
				surefireProblem = "Could not read Surefire's settings (" + e.getMessage()
						+ "); using its defaults. Pass JVM options with --jvm-arg.";
			}
		}
		List<String> jvmArgs = new ArrayList<>(surefire.jvmArgs());
		jvmArgs.addAll(extraJvmArgs);
		List<String> notes = new ArrayList<>();
		notes.add("Classpath from Maven (" + (module == null ? "root module" : module) + ").");
		notes.addAll(surefire.notes());
		if (surefireProblem != null) {
			notes.add(surefireProblem);
		}
		return new ProjectSetup(moduleDir, classpath, List.of(testClasses), List.of(mainClasses, testClasses), jvmArgs,
				java, surefire.environment(), surefire.filter(), notes);
	}

	private static ProjectSetup gradle(Path root, String module, List<String> extraJvmArgs, Path java, Path workDir,
			long timeoutSeconds) throws IOException {
		Path init = workDir.resolve("flake-hunter-init.gradle");
		Files.writeString(init, GRADLE_INIT, StandardCharsets.UTF_8);
		Path out = workDir.resolve("gradle-classpath.txt");
		String task = module == null ? ":flakeHunterClasspath"
				: ":" + module.replace('\\', '/').replaceAll("^/+|/+$", "").replace('/', ':') + ":flakeHunterClasspath";
		List<String> command = new ArrayList<>(executable(root, "gradlew", "gradle"));
		command.addAll(List.of("-q", "--console=plain", "-I", init.toString(), "-Dflakehunter.out=" + out, task));
		run(command, root, workDir.resolve("build.log"), timeoutSeconds);
		List<Path> classpath = new ArrayList<>();
		List<Path> tests = new ArrayList<>();
		List<Path> mains = new ArrayList<>();
		List<String> jvmArgs = new ArrayList<>();
		List<String> includeTags = new ArrayList<>();
		List<String> excludeTags = new ArrayList<>();
		Path dir = module == null ? root : root.resolve(module);
		for (String line : Files.readAllLines(out, StandardCharsets.UTF_8)) {
			int tab = line.indexOf('\t');
			if (tab < 0) {
				continue;
			}
			String kind = line.substring(0, tab);
			String value = line.substring(tab + 1);
			switch (kind) {
				case "CP" -> classpath.add(Path.of(value));
				case "TEST" -> tests.add(Path.of(value));
				case "MAIN" -> mains.add(Path.of(value));
				case "DIR" -> dir = Path.of(value);
				case "JVMARG" -> jvmArgs.add(value);
				case "INCLUDETAG" -> includeTags.add(value);
				case "EXCLUDETAG" -> excludeTags.add(value);
				default -> {
				}
			}
		}
		List<Path> projectRoots = new ArrayList<>(mains);
		projectRoots.addAll(tests);
		List<String> notes = new ArrayList<>();
		notes.add("Classpath from Gradle (" + task + ").");
		if (!jvmArgs.isEmpty()) {
			notes.add("Using the test task's JVM settings: " + String.join(" ", jvmArgs));
		}
		jvmArgs.addAll(extraJvmArgs);
		if (!includeTags.isEmpty() || !excludeTags.isEmpty()) {
			notes.add("Using the test task's tags: " + (includeTags.isEmpty() ? "all" : String.join(", ", includeTags))
					+ (excludeTags.isEmpty() ? "" : ", excluding " + String.join(", ", excludeTags)));
		}
		// Gradle runs every top-level class in the test output that has tests, whatever its name.
		TestFilter filter = new TestFilter("^.*$", "^.*\\$.*$", includeTags, excludeTags);
		return new ProjectSetup(dir, classpath, tests, projectRoots, jvmArgs, java, Map.of(), filter, notes);
	}

	private static List<String> executable(Path root, String wrapper, String plain) {
		boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
		Path script = root.resolve(windows ? wrapper + ".cmd" : wrapper);
		if (windows && !Files.exists(script)) {
			script = root.resolve(wrapper + ".bat");
		}
		if (Files.exists(script)) {
			return List.of(script.toAbsolutePath().toString());
		}
		return windows ? List.of("cmd", "/c", plain) : List.of(plain);
	}

	private static void run(List<String> command, Path dir, Path log, long timeoutSeconds) throws IOException {
		ProcessBuilder builder = new ProcessBuilder(command).directory(dir.toFile()).redirectErrorStream(true)
			.redirectOutput(log.toFile());
		Process process = builder.start();
		try {
			if (!process.waitFor(timeoutSeconds, TimeUnit.SECONDS)) {
				process.descendants().forEach(ProcessHandle::destroyForcibly);
				process.destroyForcibly();
				throw new IOException("The build did not finish within " + timeoutSeconds + " s: " + String.join(" ", command));
			}
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			process.destroyForcibly();
			throw new IOException("Interrupted while building", e);
		}
		if (process.exitValue() != 0) {
			throw new IOException("The build failed (exit " + process.exitValue() + "): " + String.join(" ", command)
					+ "\n" + tail(log, 40));
		}
	}

	static String tail(Path file, int lines) {
		try {
			List<String> all = Files.readAllLines(file, StandardCharsets.UTF_8);
			return String.join("\n", all.subList(Math.max(0, all.size() - lines), all.size()));
		}
		catch (IOException | RuntimeException e) {
			return "";
		}
	}

}

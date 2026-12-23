package io.github.sytbiu.flakehunter;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import javax.tools.JavaCompiler;
import javax.tools.ToolProvider;

import io.github.sytbiu.flakehunter.core.Session;

/** Compiles small test projects for the integration tests and opens sessions on them. */
public final class Fixtures {

	private Fixtures() {
	}

	/** The JUnit jars of this test run, which the fixture projects run on. */
	public static List<Path> junitJars() {
		List<Path> jars = new ArrayList<>();
		for (String entry : System.getProperty("java.class.path").split(File.pathSeparator)) {
			String name = Path.of(entry).getFileName().toString();
			if (name.endsWith(".jar") && (name.startsWith("junit-") || name.startsWith("opentest4j")
					|| name.startsWith("apiguardian"))) {
				jars.add(Path.of(entry));
			}
		}
		return jars;
	}

	/** Compiles all .java files under the source roots into {@code out}. */
	public static Path compile(Path out, Path... sourceRoots) throws IOException {
		List<String> files = new ArrayList<>();
		for (Path root : sourceRoots) {
			try (Stream<Path> walk = Files.walk(root)) {
				walk.filter(p -> p.toString().endsWith(".java")).forEach(p -> files.add(p.toString()));
			}
		}
		Files.createDirectories(out);
		List<String> args = new ArrayList<>(List.of("-d", out.toString(), "-cp", classpath(junitJars()), "--release", "17",
				"-proc:none"));
		args.addAll(files);
		JavaCompiler compiler = ToolProvider.getSystemJavaCompiler();
		StringWriter errors = new StringWriter();
		int result = compiler.run(null, null, null, args.toArray(String[]::new));
		assertTrue(result == 0, "fixture did not compile: " + errors);
		return out;
	}

	static String classpath(List<Path> entries) {
		List<String> parts = new ArrayList<>();
		entries.forEach(p -> parts.add(p.toString()));
		return String.join(File.pathSeparator, parts);
	}

	/** A session on compiled classes, without a build tool. */
	public static Session open(Path projectDir, Path classes, List<String> jvmArgs) throws IOException {
		List<Path> cp = new ArrayList<>();
		cp.add(classes);
		cp.addAll(junitJars());
		Session.Config config = new Session.Config(projectDir, null, "none", classpath(cp), List.of(classes), jvmArgs, null,
				null, Duration.ofMinutes(2), Duration.ofMinutes(10), 400, false);
		return Session.open(config, message -> {
		});
	}

	/** The demo project shipped in examples/. */
	public static Path demoSources() {
		Path demo = Path.of("examples/demo-shop/src");
		assertTrue(Files.isDirectory(demo), "run the tests from the project root");
		return demo;
	}

	/** Extra scenarios: system property, time zone, thread, non-deterministic, nested. */
	public static Path extraSources() {
		return Path.of("src/test/resources/fixture-extra");
	}

}

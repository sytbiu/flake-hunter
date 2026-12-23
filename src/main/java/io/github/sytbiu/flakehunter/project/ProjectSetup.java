package io.github.sytbiu.flakehunter.project;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Everything needed to start the project's tests in a fresh JVM.
 *
 * @param workDir working directory of the test JVM (the module's directory, as Surefire and Gradle use)
 * @param classpath test runtime classpath, project output first
 * @param testRoots directories holding compiled test classes, scanned for tests
 * @param projectRoots directories holding the project's own compiled classes (main and test), whose
 *        static fields are compared
 * @param jvmArgs arguments every test JVM gets
 * @param java the java executable
 * @param environment extra environment variables for the test JVM
 * @param filter which test classes and tags the build runs
 * @param notes what the tool found or changed while setting up, shown in the report
 */
public record ProjectSetup(Path workDir, List<Path> classpath, List<Path> testRoots, List<Path> projectRoots,
		List<String> jvmArgs, Path java, Map<String, String> environment, TestFilter filter, List<String> notes) {

	public ProjectSetup {
		classpath = List.copyOf(classpath);
		testRoots = List.copyOf(testRoots);
		projectRoots = List.copyOf(projectRoots);
		jvmArgs = List.copyOf(jvmArgs);
		environment = Map.copyOf(environment);
		notes = List.copyOf(notes);
	}

	public String classpathString() {
		List<String> parts = new ArrayList<>();
		for (Path path : classpath) {
			parts.add(path.toString());
		}
		return String.join(File.pathSeparator, parts);
	}

	public ProjectSetup withClasspath(List<Path> newClasspath, List<String> moreNotes) {
		List<String> allNotes = new ArrayList<>(notes);
		allNotes.addAll(moreNotes);
		return new ProjectSetup(workDir, newClasspath, testRoots, projectRoots, jvmArgs, java, environment, filter, allNotes);
	}

	public ProjectSetup withFilter(TestFilter newFilter) {
		return new ProjectSetup(workDir, classpath, testRoots, projectRoots, jvmArgs, java, environment, newFilter, notes);
	}

	/** The java executable this tool itself runs on. */
	public static Path currentJava() {
		String home = System.getProperty("java.home");
		boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
		return Path.of(home, "bin", windows ? "java.exe" : "java");
	}

}

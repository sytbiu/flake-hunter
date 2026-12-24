package io.github.sytbiu.flakehunter.harness;

import java.io.File;
import java.io.IOException;
import java.io.Writer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.CodeSource;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;
import java.util.TimeZone;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * Writes down the global state a test can leak to the next one, just before the target test runs:
 * system properties, the default time zone and locale, live threads, files in the working
 * directory, and the static fields of the project's own classes that are already initialized.
 */
final class StateCapture {

	/** System properties that differ between any two JVMs and say nothing about a test. */
	private static final Set<String> VOLATILE_PROPERTIES = Set.of("sun.java.command", "jdk.debug",
			"sun.jvm.args", "java.vm.info");

	private static final Set<String> JVM_THREADS = Set.of("Reference Handler", "Finalizer", "Signal Dispatcher",
			"Attach Listener", "Common-Cleaner", "Notification Thread", "DestroyJavaVM", "process reaper",
			"C1 CompilerThread0", "C2 CompilerThread0", "Monitor Deflation Thread", "Service Thread",
			"Sweeper thread", "JFR Recorder Thread", "JFR Periodic Tasks");

	private static final Set<String> SKIPPED_DIRECTORIES = Set.of("target", "build", ".git", ".gradle", ".idea",
			"node_modules", "out", ".mvn", ".settings", "bin");

	private static final int MAX_FILES = 5000;

	private StateCapture() {
	}

	static void write(Writer out, Instrumentation instrumentation, List<Path> projectRoots) throws IOException {
		writeProperties(out);
		out.write(Wire.line("TIMEZONE", "default", TimeZone.getDefault().getID()) + "\n");
		out.write(Wire.line("LOCALE", "default", Locale.getDefault().toLanguageTag()) + "\n");
		out.write(Wire.line("LOCALE", "format", Locale.getDefault(Locale.Category.FORMAT).toLanguageTag()) + "\n");
		out.write(Wire.line("LOCALE", "display", Locale.getDefault(Locale.Category.DISPLAY).toLanguageTag()) + "\n");
		writeThreads(out);
		writeFiles(out);
		writeStatics(out, instrumentation, projectRoots);
		out.flush();
	}

	private static void writeProperties(Writer out) throws IOException {
		Properties properties = System.getProperties();
		TreeMap<String, String> sorted = new TreeMap<>();
		for (String name : properties.stringPropertyNames()) {
			if (VOLATILE_PROPERTIES.contains(name) || name.startsWith("flakehunter.")) {
				continue;
			}
			sorted.put(name, properties.getProperty(name));
		}
		for (var entry : sorted.entrySet()) {
			out.write(Wire.line("PROPERTY", entry.getKey(), entry.getValue()) + "\n");
		}
	}

	private static void writeThreads(Writer out) throws IOException {
		Thread current = Thread.currentThread();
		List<String> names = new ArrayList<>();
		for (Thread thread : Thread.getAllStackTraces().keySet()) {
			if (thread == current || !thread.isAlive()) {
				continue;
			}
			String name = thread.getName();
			if (JVM_THREADS.contains(name) || name.startsWith("ForkJoinPool.commonPool-worker")
					|| name.startsWith("C1 CompilerThread") || name.startsWith("C2 CompilerThread")
					|| name.startsWith("GC Thread") || name.startsWith("flakehunter-")) {
				continue;
			}
			names.add(name + (thread.isDaemon() ? " (daemon)" : ""));
		}
		Collections.sort(names);
		for (String name : names) {
			out.write(Wire.line("THREAD", name, "alive") + "\n");
		}
	}

	private static void writeFiles(Writer out) throws IOException {
		Path root = Paths.get("").toAbsolutePath();
		TreeSet<String> files = new TreeSet<>();
		collect(root, root, 0, files);
		for (String file : files) {
			out.write(Wire.line("FILE", file, "exists") + "\n");
		}
	}

	private static void collect(Path root, Path dir, int depth, TreeSet<String> files) {
		if (depth > 4 || files.size() >= MAX_FILES) {
			return;
		}
		File[] children = dir.toFile().listFiles();
		if (children == null) {
			return;
		}
		for (File child : children) {
			if (files.size() >= MAX_FILES) {
				return;
			}
			if (child.isDirectory()) {
				if (!SKIPPED_DIRECTORIES.contains(child.getName())) {
					collect(root, child.toPath(), depth + 1, files);
				}
			}
			else {
				files.add(root.relativize(child.toPath()).toString().replace(File.separatorChar, '/'));
			}
		}
	}

	private static void writeStatics(Writer out, Instrumentation instrumentation, List<Path> projectRoots)
			throws IOException {
		if (instrumentation == null) {
			out.write(Wire.line("NOTE", "statics", "Static fields were not read: the harness agent did not start.") + "\n");
			return;
		}
		InitializationCheck initialized = InitializationCheck.create();
		if (initialized == null) {
			out.write(Wire.line("NOTE", "statics",
					"Static fields were not read: this JVM does not let the harness check which classes are initialized.") + "\n");
			return;
		}
		TreeMap<String, String> values = new TreeMap<>();
		Map<String, Boolean> locations = new HashMap<>();
		for (Class<?> type : instrumentation.getAllLoadedClasses()) {
			if (type.isArray() || type.isPrimitive() || type.isSynthetic() || type.getName().contains("$$Lambda")
					|| type.getName().startsWith("io.github.sytbiu.flakehunter.harness.")
					|| !inProject(type, projectRoots, locations) || !initialized.isInitialized(type)) {
				continue;
			}
			Field[] fields;
			try {
				fields = type.getDeclaredFields();
			}
			catch (LinkageError e) {
				continue;
			}
			for (Field field : fields) {
				int modifiers = field.getModifiers();
				if (!Modifier.isStatic(modifiers) || field.isSynthetic() || field.getName().startsWith("$")
						|| field.getName().equals("serialVersionUID")
						|| (Modifier.isFinal(modifiers) && (field.getType().isPrimitive() || field.getType() == String.class))) {
					continue;
				}
				String rendered;
				try {
					field.setAccessible(true);
					rendered = new ValueRenderer().render(field.get(null), ValueRenderer.MAX_DEPTH);
				}
				catch (RuntimeException | IllegalAccessException | LinkageError e) {
					rendered = "<unreadable>";
				}
				values.put(type.getName() + "." + field.getName(), rendered);
			}
		}
		for (var entry : values.entrySet()) {
			out.write(Wire.line("STATIC", entry.getKey(), entry.getValue()) + "\n");
		}
	}

	private static boolean inProject(Class<?> type, List<Path> projectRoots, Map<String, Boolean> locations) {
		CodeSource source;
		try {
			source = type.getProtectionDomain().getCodeSource();
		}
		catch (SecurityException e) {
			return false;
		}
		if (source == null || source.getLocation() == null) {
			return false;
		}
		URL location = source.getLocation();
		if (!"file".equals(location.getProtocol())) {
			return false;
		}
		// Keyed by text: URL's own hashCode may look the host up on the network.
		return locations.computeIfAbsent(location.toString(), text -> {
			Path path;
			try {
				path = real(Paths.get(location.toURI()));
			}
			catch (URISyntaxException | IllegalArgumentException e) {
				return false;
			}
			for (Path root : projectRoots) {
				if (path.startsWith(root)) {
					return true;
				}
			}
			return false;
		});
	}

	/**
	 * The real path, so that symbolic links (macOS's /var is /private/var) and Windows short names
	 * (RUNNER~1) don't make the same directory look like two.
	 */
	static Path real(Path path) {
		Path absolute = path.toAbsolutePath().normalize();
		try {
			return absolute.toRealPath();
		}
		catch (IOException | RuntimeException e) {
			return absolute;
		}
	}

	/**
	 * Tells whether a class's static initializer has already run, so that reading its fields does
	 * not run it early. Uses the JDK's internal {@code Unsafe}, which the tool exports to the harness.
	 */
	static final class InitializationCheck {

		private final Object unsafe;

		private final Method shouldBeInitialized;

		private InitializationCheck(Object unsafe, Method shouldBeInitialized) {
			this.unsafe = unsafe;
			this.shouldBeInitialized = shouldBeInitialized;
		}

		static InitializationCheck create() {
			try {
				Class<?> unsafeClass = Class.forName("jdk.internal.misc.Unsafe");
				Object unsafe = unsafeClass.getMethod("getUnsafe").invoke(null);
				Method method = unsafeClass.getMethod("shouldBeInitialized", Class.class);
				InitializationCheck check = new InitializationCheck(unsafe, method);
				// String is always initialized: the check must say so, or it does not work here.
				return check.isInitialized(String.class) ? check : null;
			}
			catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				return null;
			}
		}

		boolean isInitialized(Class<?> type) {
			try {
				return !(Boolean) shouldBeInitialized.invoke(unsafe, type);
			}
			catch (ReflectiveOperationException | RuntimeException e) {
				return false;
			}
		}

	}

	static List<Path> roots(String value) {
		List<Path> roots = new ArrayList<>();
		if (value == null || value.isEmpty()) {
			return roots;
		}
		for (String part : value.split(File.pathSeparator)) {
			if (!part.isEmpty()) {
				roots.add(real(Paths.get(part)));
			}
		}
		return roots;
	}

}

package io.github.sytbiu.flakehunter.core;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HexFormat;
import java.util.List;
import java.util.TreeMap;
import java.util.jar.Attributes;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.jar.JarOutputStream;
import java.util.jar.Manifest;
import java.util.stream.Stream;

import io.github.sytbiu.flakehunter.harness.HarnessAgent;
import io.github.sytbiu.flakehunter.harness.HarnessMain;

/**
 * Packs the harness classes (and nothing else) into a small jar that goes in front of the
 * project's test classpath and doubles as the Java agent.
 */
public final class HarnessJar {

	private static final String PACKAGE = "io/github/sytbiu/flakehunter/harness/";

	private HarnessJar() {
	}

	public static Path build(Path cacheDir) throws IOException {
		TreeMap<String, byte[]> classes = readHarnessClasses();
		String hash = hash(classes);
		Path jar = cacheDir.resolve("flake-hunter-harness-" + hash.substring(0, 16) + ".jar");
		if (Files.exists(jar)) {
			return jar;
		}
		Files.createDirectories(cacheDir);
		Manifest manifest = new Manifest();
		Attributes main = manifest.getMainAttributes();
		main.put(Attributes.Name.MANIFEST_VERSION, "1.0");
		main.put(Attributes.Name.MAIN_CLASS, HarnessMain.class.getName());
		main.put(new Attributes.Name("Premain-Class"), HarnessAgent.class.getName());
		Path temp = Files.createTempFile(cacheDir, "harness", ".part");
		try (OutputStream file = Files.newOutputStream(temp); JarOutputStream out = new JarOutputStream(file, manifest)) {
			for (var entry : classes.entrySet()) {
				out.putNextEntry(new JarEntry(entry.getKey()));
				out.write(entry.getValue());
				out.closeEntry();
			}
		}
		Files.move(temp, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		return jar;
	}

	private static TreeMap<String, byte[]> readHarnessClasses() throws IOException {
		Path location;
		try {
			location = Path.of(HarnessMain.class.getProtectionDomain().getCodeSource().getLocation().toURI());
		}
		catch (URISyntaxException e) {
			throw new IOException(e);
		}
		TreeMap<String, byte[]> classes = new TreeMap<>();
		if (Files.isDirectory(location)) {
			Path dir = location.resolve(PACKAGE);
			try (Stream<Path> files = Files.list(dir)) {
				List<Path> list = new ArrayList<>(files.filter(p -> p.toString().endsWith(".class")).toList());
				for (Path file : list) {
					classes.put(PACKAGE + file.getFileName(), Files.readAllBytes(file));
				}
			}
		}
		else {
			try (JarFile jar = new JarFile(location.toFile())) {
				Enumeration<JarEntry> entries = jar.entries();
				while (entries.hasMoreElements()) {
					JarEntry entry = entries.nextElement();
					String name = entry.getName();
					if (name.startsWith(PACKAGE) && name.endsWith(".class") && name.indexOf('/', PACKAGE.length()) < 0) {
						try (InputStream in = jar.getInputStream(entry)) {
							classes.put(name, in.readAllBytes());
						}
					}
				}
			}
		}
		if (classes.isEmpty()) {
			throw new IOException("Harness classes not found next to " + location);
		}
		return classes;
	}

	private static String hash(TreeMap<String, byte[]> classes) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			for (var entry : classes.entrySet()) {
				digest.update(entry.getKey().getBytes(java.nio.charset.StandardCharsets.UTF_8));
				digest.update(entry.getValue());
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}

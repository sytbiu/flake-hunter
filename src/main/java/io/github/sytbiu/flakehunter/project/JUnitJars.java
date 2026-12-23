package io.github.sytbiu.flakehunter.project;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Makes sure the test classpath can start JUnit. Surefire and Gradle add the JUnit Platform
 * launcher themselves, so a project's own classpath often lacks it; this adds the launcher of the
 * same version as the project's JUnit, downloaded from Maven Central and checked against its SHA-1.
 */
public final class JUnitJars {

	private static final Pattern VERSIONED = Pattern.compile("(junit-platform-launcher|junit-platform-engine|junit-jupiter-engine|junit-jupiter-api)-(\\d[^/\\\\]*?)\\.jar$");

	private final String repository;

	private final Path cache;

	public JUnitJars(String repository, Path cache) {
		this.repository = repository.endsWith("/") ? repository.substring(0, repository.length() - 1) : repository;
		this.cache = cache;
	}

	public static String defaultRepository() {
		String fromEnv = System.getenv("FLAKE_HUNTER_MAVEN_REPO");
		return fromEnv == null || fromEnv.isBlank() ? "https://repo.maven.apache.org/maven2" : fromEnv;
	}

	/** Returns the setup with the launcher (and the Jupiter engine, if only the API is there) added. */
	public ProjectSetup complete(ProjectSetup setup) throws IOException {
		String launcher = null;
		String platformEngine = null;
		String jupiterEngine = null;
		String jupiterApi = null;
		for (Path entry : setup.classpath()) {
			Matcher m = VERSIONED.matcher(entry.getFileName() == null ? "" : entry.getFileName().toString());
			if (!m.find()) {
				continue;
			}
			switch (m.group(1)) {
				case "junit-platform-launcher" -> launcher = m.group(2);
				case "junit-platform-engine" -> platformEngine = m.group(2);
				case "junit-jupiter-engine" -> jupiterEngine = m.group(2);
				default -> jupiterApi = m.group(2);
			}
		}
		if (launcher == null && platformEngine == null && jupiterApi == null && hasLauncherClass(setup)) {
			return setup;
		}
		List<Path> added = new ArrayList<>();
		List<String> notes = new ArrayList<>();
		if (jupiterEngine == null && jupiterApi != null) {
			added.add(fetch("org.junit.jupiter", "junit-jupiter-engine", jupiterApi));
			notes.add("Added junit-jupiter-engine " + jupiterApi + " (the project has only the Jupiter API, as Surefire allows).");
			if (platformEngine == null) {
				platformEngine = platformVersionFor(jupiterApi);
				added.add(fetch("org.junit.platform", "junit-platform-engine", platformEngine));
			}
		}
		if (launcher == null) {
			String version = platformEngine != null ? platformEngine : jupiterApi != null ? platformVersionFor(jupiterApi) : null;
			if (version == null) {
				throw new IOException("No JUnit 5 or 6 jars on the test classpath. flake-hunter runs JUnit Platform tests "
						+ "(JUnit Jupiter 5.8 or newer; JUnit 4 tests through the Vintage engine).");
			}
			added.add(fetch("org.junit.platform", "junit-platform-launcher", version));
			notes.add("Added junit-platform-launcher " + version + " to match the project's JUnit.");
		}
		if (added.isEmpty()) {
			return setup;
		}
		List<Path> classpath = new ArrayList<>(setup.classpath());
		classpath.addAll(added);
		return setup.withClasspath(classpath, notes);
	}

	private static boolean hasLauncherClass(ProjectSetup setup) {
		for (Path entry : setup.classpath()) {
			if (Files.isDirectory(entry) && Files.exists(entry.resolve("org/junit/platform/launcher/Launcher.class"))) {
				return true;
			}
		}
		return false;
	}

	/** Jupiter 5.x.y goes with Platform 1.x.y; from JUnit 6 on, both have the same version. */
	static String platformVersionFor(String jupiterVersion) {
		if (jupiterVersion.startsWith("5.")) {
			return "1." + jupiterVersion.substring(2);
		}
		return jupiterVersion;
	}

	Path fetch(String group, String artifact, String version) throws IOException {
		Path target = cache.resolve(artifact + "-" + version + ".jar");
		if (Files.exists(target)) {
			return target;
		}
		// Maven users usually have it already.
		Path local = Path.of(System.getProperty("user.home"), ".m2", "repository", group.replace('.', '/'), artifact, version,
				artifact + "-" + version + ".jar");
		if (Files.isRegularFile(local)) {
			return local;
		}
		Files.createDirectories(cache);
		String url = repository + "/" + group.replace('.', '/') + "/" + artifact + "/" + version + "/" + artifact + "-" + version + ".jar";
		HttpClient client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(20)).build();
		try {
			HttpResponse<String> sha = send(client, url + ".sha1", HttpResponse.BodyHandlers.ofString());
			if (sha.statusCode() != 200) {
				throw new IOException("Could not download " + url + ".sha1 (HTTP " + sha.statusCode() + ")");
			}
			String expected = sha.body().strip().split("\\s+")[0].toLowerCase();
			Path temp = Files.createTempFile(cache, artifact, ".part");
			HttpResponse<InputStream> jar = send(client, url, HttpResponse.BodyHandlers.ofInputStream());
			if (jar.statusCode() != 200) {
				throw new IOException("Could not download " + url + " (HTTP " + jar.statusCode() + ")");
			}
			try (InputStream in = jar.body()) {
				Files.copy(in, temp, StandardCopyOption.REPLACE_EXISTING);
			}
			String actual = sha1(temp);
			if (!actual.equals(expected)) {
				Files.deleteIfExists(temp);
				throw new IOException("Checksum mismatch for " + url + ": expected " + expected + ", got " + actual);
			}
			Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			return target;
		}
		catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IOException("Interrupted while downloading " + url, e);
		}
	}

	/** Retries with backoff when the server is busy (429) or failing (5xx). */
	private static <T> HttpResponse<T> send(HttpClient client, String url, HttpResponse.BodyHandler<T> handler)
			throws IOException, InterruptedException {
		HttpResponse<T> response = null;
		for (int attempt = 0; attempt < 5; attempt++) {
			if (attempt > 0) {
				Thread.sleep(1000L << attempt);
			}
			response = client.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2)).build(), handler);
			int status = response.statusCode();
			if (status != 429 && status < 500) {
				return response;
			}
			if (response.body() instanceof InputStream in) {
				in.close();
			}
		}
		return response;
	}

	static String sha1(Path file) throws IOException {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-1");
			try (InputStream in = Files.newInputStream(file)) {
				byte[] buffer = new byte[65536];
				int read;
				while ((read = in.read(buffer)) > 0) {
					digest.update(buffer, 0, read);
				}
			}
			return HexFormat.of().formatHex(digest.digest());
		}
		catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}

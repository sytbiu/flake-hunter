package io.github.sytbiu.flakehunter.project;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Reads the Surefire settings that change how tests behave (argLine, system properties,
 * environment variables, includes/excludes, groups) from Maven's effective POM, so a test runs
 * under flake-hunter the way it runs under {@code mvn test}.
 *
 * @param jvmArgs arguments from argLine and systemPropertyVariables
 * @param environment environment variables
 * @param filter which classes and tags Surefire runs
 * @param notes what was read, for the report
 */
public record SurefireSettings(List<String> jvmArgs, Map<String, String> environment, TestFilter filter,
		List<String> notes) {

	public static SurefireSettings none() {
		return new SurefireSettings(List.of(), Map.of(), TestFilter.SUREFIRE_DEFAULTS, List.of());
	}

	/**
	 * @param effectivePom output of {@code mvn help:effective-pom}
	 * @param buildDirectory the module's build directory, to pick the module when the file holds several
	 */
	public static SurefireSettings read(Path effectivePom, Path buildDirectory) throws IOException {
		Document doc = parse(effectivePom);
		Element project = pickProject(doc.getDocumentElement(), buildDirectory);
		if (project == null) {
			return none();
		}
		Element build = child(project, "build");
		Element plugin = null;
		if (build != null && child(build, "plugins") != null) {
			for (Element candidate : children(child(build, "plugins"), "plugin")) {
				if ("maven-surefire-plugin".equals(text(child(candidate, "artifactId")))) {
					plugin = candidate;
				}
			}
		}
		if (plugin == null) {
			return none();
		}
		// Execution-level configuration (default-test) overrides plugin-level configuration.
		List<Element> configs = new ArrayList<>();
		if (child(plugin, "configuration") != null) {
			configs.add(child(plugin, "configuration"));
		}
		Element executions = child(plugin, "executions");
		if (executions != null) {
			for (Element execution : children(executions, "execution")) {
				if ("default-test".equals(text(child(execution, "id"))) && child(execution, "configuration") != null) {
					configs.add(child(execution, "configuration"));
				}
			}
		}
		String argLine = null;
		Map<String, String> properties = new LinkedHashMap<>();
		Map<String, String> environment = new LinkedHashMap<>();
		List<String> includes = null;
		List<String> excludes = null;
		String groups = null;
		String excludedGroups = null;
		for (Element config : configs) {
			if (child(config, "argLine") != null) {
				argLine = text(child(config, "argLine"));
			}
			for (String name : List.of("systemProperties", "systemPropertyVariables")) {
				Element props = child(config, name);
				if (props != null) {
					for (Element prop : children(props, null)) {
						if (prop.getTagName().equals("property")) {
							properties.put(text(child(prop, "name")), text(child(prop, "value")));
						}
						else {
							properties.put(prop.getTagName(), text(prop));
						}
					}
				}
			}
			Element env = child(config, "environmentVariables");
			if (env != null) {
				for (Element var : children(env, null)) {
					environment.put(var.getTagName(), text(var));
				}
			}
			if (child(config, "includes") != null) {
				includes = texts(child(config, "includes"), "include");
			}
			if (child(config, "excludes") != null) {
				excludes = texts(child(config, "excludes"), "exclude");
			}
			if (child(config, "groups") != null) {
				groups = text(child(config, "groups"));
			}
			if (child(config, "excludedGroups") != null) {
				excludedGroups = text(child(config, "excludedGroups"));
			}
		}
		List<String> notes = new ArrayList<>();
		List<String> jvmArgs = new ArrayList<>(splitArgLine(argLine));
		for (var entry : properties.entrySet()) {
			if (entry.getKey() != null && !entry.getKey().isBlank() && entry.getValue() != null && !unresolved(entry.getValue())) {
				jvmArgs.add("-D" + entry.getKey() + "=" + entry.getValue());
			}
		}
		environment.values().removeIf(v -> v == null || unresolved(v));
		if (!jvmArgs.isEmpty()) {
			notes.add("Using Surefire's JVM settings: " + String.join(" ", jvmArgs));
		}
		if (!environment.isEmpty()) {
			notes.add("Using Surefire's environment variables: " + String.join(", ", environment.keySet()));
		}
		TestFilter filter = TestFilter.SUREFIRE_DEFAULTS;
		if (includes != null && !includes.isEmpty()) {
			String regex = TestFilter.antToRegex(includes);
			if (regex != null) {
				filter = filter.withInclude(regex);
				notes.add("Using Surefire's includes: " + String.join(", ", includes));
			}
			else {
				notes.add("Surefire's includes could not be translated; using its defaults: " + String.join(", ", includes));
			}
		}
		if (excludes != null) {
			String regex = excludes.isEmpty() ? null : TestFilter.antToRegex(excludes);
			if (regex != null || excludes.isEmpty()) {
				filter = new TestFilter(filter.include(), regex, filter.includeTags(), filter.excludeTags());
				if (!excludes.isEmpty()) {
					notes.add("Using Surefire's excludes: " + String.join(", ", excludes));
				}
			}
		}
		List<String> includeTags = tags(groups);
		List<String> excludeTags = tags(excludedGroups);
		if (!includeTags.isEmpty() || !excludeTags.isEmpty()) {
			filter = new TestFilter(filter.include(), filter.exclude(), includeTags, excludeTags);
			notes.add("Using Surefire's groups: " + (includeTags.isEmpty() ? "all" : String.join(", ", includeTags))
					+ (excludeTags.isEmpty() ? "" : ", excluding " + String.join(", ", excludeTags)));
		}
		return new SurefireSettings(jvmArgs, environment, filter, notes);
	}

	private static List<String> tags(String value) {
		List<String> out = new ArrayList<>();
		if (value == null || unresolved(value)) {
			return out;
		}
		for (String part : value.split(",")) {
			if (!part.isBlank()) {
				out.add(part.strip());
			}
		}
		return out;
	}

	private static boolean unresolved(String value) {
		return value.contains("${") || value.contains("@{");
	}

	/**
	 * Splits an argLine into arguments. Late-bound {@code @{...}} references (usually JaCoCo's
	 * agent) and properties Maven left unresolved are dropped.
	 */
	static List<String> splitArgLine(String argLine) {
		List<String> args = new ArrayList<>();
		if (argLine == null) {
			return args;
		}
		StringBuilder current = new StringBuilder();
		boolean inToken = false;
		char quote = 0;
		for (int i = 0; i < argLine.length(); i++) {
			char c = argLine.charAt(i);
			if (quote != 0) {
				if (c == quote) {
					quote = 0;
				}
				else {
					current.append(c);
				}
			}
			else if (c == '"' || c == '\'') {
				quote = c;
				inToken = true;
			}
			else if (Character.isWhitespace(c)) {
				if (inToken) {
					args.add(current.toString());
					current.setLength(0);
					inToken = false;
				}
			}
			else {
				current.append(c);
				inToken = true;
			}
		}
		if (inToken) {
			args.add(current.toString());
		}
		args.removeIf(arg -> arg.isBlank() || unresolved(arg));
		return args;
	}

	private static Document parse(Path file) throws IOException {
		try {
			DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
			factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
			factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
			factory.setExpandEntityReferences(false);
			factory.setNamespaceAware(false);
			DocumentBuilder builder = factory.newDocumentBuilder();
			builder.setErrorHandler(new DefaultHandler() {

				@Override
				public void fatalError(SAXParseException e) throws SAXException {
					// Thrown to the caller instead of printed on stderr.
					throw e;
				}

			});
			return builder.parse(new InputSource(new StringReader(clean(Files.readString(file, StandardCharsets.UTF_8)))));
		}
		catch (ParserConfigurationException | SAXException e) {
			throw new IOException("Could not read Maven's effective POM: " + e.getMessage(), e);
		}
	}

	/**
	 * The help plugin's output is not always well-formed: it writes a comment banner before a
	 * second XML declaration, and copies property names that are not valid XML names (seen in
	 * the wild: {@code <javaTarget.qualifier?>}). Properties are not needed here, so they go.
	 */
	static String clean(String effectivePom) {
		return effectivePom.replaceAll("<\\?xml[^>]*\\?>", "")
			.replaceAll("(?s)<properties>.*?</properties>", "");
	}

	private static Element pickProject(Element root, Path buildDirectory) {
		if (root.getTagName().equals("project")) {
			return root;
		}
		Element fallback = null;
		for (Element project : children(root, "project")) {
			fallback = project;
			Element build = child(project, "build");
			String dir = build == null ? null : text(child(build, "directory"));
			if (dir != null && Path.of(dir).toAbsolutePath().normalize().equals(buildDirectory.toAbsolutePath().normalize())) {
				return project;
			}
		}
		return fallback;
	}

	private static Element child(Element parent, String name) {
		if (parent == null) {
			return null;
		}
		for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element e && e.getTagName().equals(name)) {
				return e;
			}
		}
		return null;
	}

	private static List<Element> children(Element parent, String name) {
		List<Element> out = new ArrayList<>();
		for (Node node = parent.getFirstChild(); node != null; node = node.getNextSibling()) {
			if (node instanceof Element e && (name == null || e.getTagName().equals(name))) {
				out.add(e);
			}
		}
		return out;
	}

	private static List<String> texts(Element parent, String name) {
		List<String> out = new ArrayList<>();
		for (Element e : children(parent, name)) {
			String t = text(e);
			if (t != null && !t.isBlank()) {
				out.add(t.strip());
			}
		}
		return out;
	}

	private static String text(Element e) {
		return e == null ? null : e.getTextContent().strip();
	}

}

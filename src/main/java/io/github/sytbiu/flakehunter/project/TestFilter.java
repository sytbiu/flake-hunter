package io.github.sytbiu.flakehunter.project;

import java.util.List;

/**
 * Which test classes and tags the project's build runs.
 *
 * @param include regex of class names to include
 * @param exclude regex of class names to exclude, or null
 * @param includeTags JUnit tag expressions to include (empty: all)
 * @param excludeTags JUnit tag expressions to exclude
 */
public record TestFilter(String include, String exclude, List<String> includeTags, List<String> excludeTags) {

	/** Maven Surefire's defaults: Test*, *Test, *Tests, *TestCase, and no nested classes. */
	public static final TestFilter SUREFIRE_DEFAULTS = new TestFilter(
			"^(?:(?:.*\\.)?Test[^.]*|(?:.*\\.)?[^.]*Test|(?:.*\\.)?[^.]*Tests|(?:.*\\.)?[^.]*TestCase)$", "^.*\\$.*$",
			List.of(), List.of());

	public TestFilter {
		includeTags = includeTags == null ? List.of() : List.copyOf(includeTags);
		excludeTags = excludeTags == null ? List.of() : List.copyOf(excludeTags);
	}

	public TestFilter withInclude(String regex) {
		return new TestFilter(regex, exclude, includeTags, excludeTags);
	}

	/**
	 * Turns Ant-style path patterns as Surefire and Gradle use them ({@code **}{@code /*Test.java})
	 * into one regex over fully qualified class names. Returns null if any pattern can't be
	 * translated (for example Surefire's {@code %regex[...]}).
	 */
	public static String antToRegex(List<String> patterns) {
		if (patterns.isEmpty()) {
			return null;
		}
		StringBuilder out = new StringBuilder("^(?:");
		for (int p = 0; p < patterns.size(); p++) {
			String pattern = patterns.get(p).strip().replace('\\', '/');
			if (pattern.startsWith("%regex[") || pattern.startsWith("!")) {
				return null;
			}
			int hash = pattern.indexOf('#');
			if (hash >= 0) {
				// Surefire's Class#method form: keep the class part.
				pattern = pattern.substring(0, hash);
			}
			for (String suffix : List.of(".java", ".class")) {
				if (pattern.endsWith(suffix)) {
					pattern = pattern.substring(0, pattern.length() - suffix.length());
				}
			}
			if (p > 0) {
				out.append('|');
			}
			for (int i = 0; i < pattern.length(); i++) {
				char c = pattern.charAt(i);
				if (pattern.startsWith("**/", i)) {
					out.append("(?:.*\\.)?");
					i += 2;
				}
				else if (pattern.startsWith("**", i)) {
					out.append(".*");
					i += 1;
				}
				else if (c == '*') {
					out.append("[^.]*");
				}
				else if (c == '?') {
					out.append("[^.]");
				}
				else if (c == '/') {
					out.append("\\.");
				}
				else if (Character.isLetterOrDigit(c) || c == '_') {
					out.append(c);
				}
				else {
					out.append('\\').append(c);
				}
			}
		}
		return out.append(")$").toString();
	}

}

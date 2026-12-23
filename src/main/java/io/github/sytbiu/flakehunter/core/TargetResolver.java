package io.github.sytbiu.flakehunter.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Finds a test from what a person types: {@code com.x.FooTest#bar}, {@code FooTest#bar},
 * {@code FooTest.bar}, {@code FooTest#bar(int)}, {@code Outer$Inner#bar}, {@code Outer.Inner#bar}
 * or a JUnit unique id.
 */
public final class TargetResolver {

	private TargetResolver() {
	}

	public static TestId resolve(String text, List<TestId> tests) {
		List<TestId> matches = matches(text, tests);
		if (matches.size() == 1) {
			return matches.get(0);
		}
		if (matches.isEmpty()) {
			List<String> close = new ArrayList<>();
			String method = methodPart(text).toLowerCase(Locale.ROOT);
			for (TestId test : tests) {
				if (!method.isEmpty() && test.methodName().toLowerCase(Locale.ROOT).contains(method)) {
					close.add(test.fullName());
				}
				if (close.size() == 8) {
					break;
				}
			}
			throw new IllegalArgumentException("No test matches \"" + text + "\"" + (close.isEmpty() ? "." + countHint(tests)
					: ". Similar: " + String.join(", ", close)));
		}
		List<String> names = new ArrayList<>();
		for (TestId test : matches.subList(0, Math.min(10, matches.size()))) {
			names.add(test.fullName());
		}
		throw new IllegalArgumentException("\"" + text + "\" matches " + matches.size() + " tests: " + String.join(", ", names)
				+ (matches.size() > 10 ? ", ..." : "") + ". Use the full class name and method name.");
	}

	private static String countHint(List<TestId> tests) {
		return " The project has " + tests.size() + " test methods; `flake-hunter list` shows them.";
	}

	public static List<TestId> matches(String raw, List<TestId> tests) {
		String text = raw.strip();
		List<TestId> found = new ArrayList<>();
		if (text.startsWith("[")) {
			for (TestId test : tests) {
				if (test.uniqueId().equals(text)) {
					found.add(test);
				}
			}
			return found;
		}
		String classPart = classPart(text);
		String methodPart = methodPart(text);
		String params = null;
		int paren = methodPart.indexOf('(');
		if (paren >= 0) {
			params = methodPart.substring(paren + 1, methodPart.lastIndexOf(')') < 0 ? methodPart.length() : methodPart.lastIndexOf(')'));
			methodPart = methodPart.substring(0, paren);
		}
		for (TestId test : tests) {
			if (!test.methodName().equals(methodPart) || !classMatches(test.className(), classPart)) {
				continue;
			}
			if (params != null && !paramsMatch(test.parameterTypes(), params)) {
				continue;
			}
			found.add(test);
		}
		return found;
	}

	private static String classPart(String text) {
		int hash = text.indexOf('#');
		if (hash >= 0) {
			return text.substring(0, hash);
		}
		int paren = text.indexOf('(');
		String head = paren >= 0 ? text.substring(0, paren) : text;
		int dot = head.lastIndexOf('.');
		return dot < 0 ? "" : head.substring(0, dot);
	}

	private static String methodPart(String text) {
		int hash = text.indexOf('#');
		if (hash >= 0) {
			return text.substring(hash + 1);
		}
		int paren = text.indexOf('(');
		String head = paren >= 0 ? text.substring(0, paren) : text;
		int dot = head.lastIndexOf('.');
		return dot < 0 ? text : text.substring(dot + 1);
	}

	static boolean classMatches(String className, String typed) {
		if (typed.isEmpty()) {
			return false;
		}
		String dotted = className.replace('$', '.');
		String typedDotted = typed.replace('$', '.');
		return dotted.equals(typedDotted) || dotted.endsWith("." + typedDotted);
	}

	private static boolean paramsMatch(String actual, String typed) {
		String[] a = actual.isEmpty() ? new String[0] : actual.split(",\\s*");
		String[] t = typed.isBlank() ? new String[0] : typed.split(",\\s*");
		if (a.length != t.length) {
			return false;
		}
		for (int i = 0; i < a.length; i++) {
			String full = a[i].strip();
			String want = t[i].strip();
			if (!full.equals(want) && !full.endsWith("." + want)) {
				return false;
			}
		}
		return true;
	}

}

package io.github.sytbiu.flakehunter.core;

import io.github.sytbiu.flakehunter.harness.RequestedOrder;

/**
 * One test method as JUnit sees it. A parameterized or repeated test, or a test factory, is one
 * {@code TestId}: all its invocations run and pass or fail together.
 *
 * @param uniqueId JUnit's unique id of the method-level node
 * @param className binary class name, {@code com.x.Outer$Inner} for a nested class
 * @param methodName method name
 * @param parameterTypes JUnit's text for the parameter types, e.g. {@code java.lang.String, int}
 * @param displayName JUnit's display name
 */
public record TestId(String uniqueId, String className, String methodName, String parameterTypes,
		String displayName) {

	public TestId {
		parameterTypes = parameterTypes == null ? "" : parameterTypes;
	}

	/** The key the harness's orderers use for this method. */
	public String orderKey() {
		return RequestedOrder.methodKey(className, methodName, parameterTypes);
	}

	/** The outermost class: JUnit runs a top-level class with all its nested classes as one unit. */
	public String topLevelClass() {
		int dollar = className.indexOf('$');
		return dollar < 0 ? className : className.substring(0, dollar);
	}

	/** {@code FooTest#bar} or {@code FooTest$Inner#bar}, plus parameter types when there are any. */
	public String shortName() {
		int dot = className.lastIndexOf('.');
		String simple = dot < 0 ? className : className.substring(dot + 1);
		return simple + "#" + methodName + (parameterTypes.isEmpty() ? "" : "(" + simpleParams() + ")");
	}

	/** {@code com.x.FooTest#bar}, plus parameter types when there are any. */
	public String fullName() {
		return className + "#" + methodName + (parameterTypes.isEmpty() ? "" : "(" + parameterTypes + ")");
	}

	private String simpleParams() {
		StringBuilder out = new StringBuilder();
		for (String part : parameterTypes.split(",\\s*")) {
			if (out.length() > 0) {
				out.append(", ");
			}
			int dot = part.lastIndexOf('.');
			out.append(dot < 0 ? part : part.substring(dot + 1));
		}
		return out.toString();
	}

	@Override
	public String toString() {
		return fullName();
	}

}

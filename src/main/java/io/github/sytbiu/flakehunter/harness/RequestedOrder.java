package io.github.sytbiu.flakehunter.harness;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.ClassDescriptor;
import org.junit.jupiter.api.ClassOrderer;
import org.junit.jupiter.api.ClassOrdererContext;
import org.junit.jupiter.api.MethodDescriptor;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.MethodOrdererContext;

/**
 * Makes JUnit Jupiter run classes and methods in the order the tool asked for. The harness installs
 * these as the default orderers; a class with its own {@code @TestMethodOrder} keeps its order, and
 * the tool reads the order that really ran from the results.
 */
public final class RequestedOrder {

	/** System property that names the file holding the requested order, one method key per line. */
	public static final String ORDER_FILE_PROPERTY = "flakehunter.orderFile";

	private static volatile Map<String, Integer> methodPositions;

	private static volatile Map<String, Integer> classPositions;

	private RequestedOrder() {
	}

	/** The key that names one test method: {@code com.x.FooTest#bar(java.lang.String, int)}. */
	public static String methodKey(String className, String methodName, String parameterTypes) {
		return className + "#" + methodName + "(" + (parameterTypes == null ? "" : parameterTypes) + ")";
	}

	static String methodKey(Class<?> testClass, Method method) {
		StringBuilder params = new StringBuilder();
		Class<?>[] types = method.getParameterTypes();
		for (int i = 0; i < types.length; i++) {
			if (i > 0) {
				params.append(", ");
			}
			params.append(types[i].getName());
		}
		return methodKey(testClass.getName(), method.getName(), params.toString());
	}

	static synchronized void load() {
		if (methodPositions != null) {
			return;
		}
		Map<String, Integer> methods = new HashMap<>();
		Map<String, Integer> classes = new HashMap<>();
		String file = System.getProperty(ORDER_FILE_PROPERTY);
		if (file != null) {
			try {
				List<String> lines = Files.readAllLines(Path.of(file), StandardCharsets.UTF_8);
				for (String line : lines) {
					if (line.isEmpty()) {
						continue;
					}
					methods.putIfAbsent(line, methods.size());
					String className = line.substring(0, line.indexOf('#'));
					// Nested classes are ordered by their own position too; top-level classes by
					// the first method of any class nested in them.
					classes.putIfAbsent(className, classes.size());
					int dollar = className.indexOf('$');
					if (dollar > 0) {
						classes.putIfAbsent(className.substring(0, dollar), classes.size());
					}
				}
			}
			catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}
		classPositions = classes;
		methodPositions = methods;
	}

	static int methodPosition(String key) {
		load();
		return methodPositions.getOrDefault(key, Integer.MAX_VALUE);
	}

	static int classPosition(String className) {
		load();
		return classPositions.getOrDefault(className, Integer.MAX_VALUE);
	}

	/** Orders test methods by their position in the requested order. */
	public static final class Methods implements MethodOrderer {

		@Override
		public void orderMethods(MethodOrdererContext context) {
			Class<?> testClass = context.getTestClass();
			context.getMethodDescriptors()
				.sort(Comparator.comparingInt((MethodDescriptor d) -> methodPosition(methodKey(testClass, d.getMethod()))));
		}

	}

	/** Orders test classes by the position of their first method in the requested order. */
	public static final class Classes implements ClassOrderer {

		@Override
		public void orderClasses(ClassOrdererContext context) {
			context.getClassDescriptors()
				.sort(Comparator.comparingInt((ClassDescriptor d) -> classPosition(d.getTestClass().getName())));
		}

	}

}

package io.github.sytbiu.flakehunter.harness;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
import java.util.SortedSet;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Renders a value as text that is the same in two JVMs whenever the value's content is the same.
 * It never calls {@code toString}, {@code equals} or {@code hashCode} on the project's objects and
 * never prints identity hash codes, so the text of two runs can be compared line by line.
 */
final class ValueRenderer {

	static final int MAX_DEPTH = 3;

	private static final int MAX_ELEMENTS = 8;

	private static final int MAX_FIELDS = 12;

	private static final int MAX_STRING = 160;

	private final IdentityHashMap<Object, Boolean> inProgress = new IdentityHashMap<>();

	String render(Object value, int depth) {
		if (value == null) {
			return "null";
		}
		Class<?> type = value.getClass();
		if (value instanceof String) {
			return quote((String) value);
		}
		if (value instanceof Character) {
			return "'" + value + "'";
		}
		if (value instanceof Number || value instanceof Boolean) {
			if (type.getName().startsWith("java.")) {
				return renderJdkNumber(value);
			}
		}
		if (value instanceof Enum) {
			return ((Enum<?>) value).getDeclaringClass().getName() + "." + ((Enum<?>) value).name();
		}
		if (value instanceof Class) {
			return "class " + ((Class<?>) value).getName();
		}
		if (type.isSynthetic() || type.getName().contains("$$Lambda")) {
			return "lambda";
		}
		if (inProgress.containsKey(value)) {
			return "<cycle " + typeName(type) + ">";
		}
		inProgress.put(value, Boolean.TRUE);
		try {
			return renderStructured(value, type, depth);
		}
		catch (RuntimeException | LinkageError e) {
			return typeName(type) + "{unreadable}";
		}
		finally {
			inProgress.remove(value);
		}
	}

	private String renderJdkNumber(Object value) {
		if (value instanceof AtomicInteger || value instanceof AtomicLong) {
			return value.getClass().getSimpleName() + "(" + ((Number) value).longValue() + ")";
		}
		return String.valueOf(value);
	}

	private String renderStructured(Object value, Class<?> type, int depth) {
		if (value instanceof AtomicBoolean) {
			return "AtomicBoolean(" + ((AtomicBoolean) value).get() + ")";
		}
		if (value instanceof AtomicReference) {
			return "AtomicReference(" + render(((AtomicReference<?>) value).get(), depth - 1) + ")";
		}
		if (value instanceof Optional) {
			Optional<?> optional = (Optional<?>) value;
			return optional.isPresent() ? "Optional[" + render(optional.get(), depth - 1) + "]" : "Optional.empty";
		}
		if (value instanceof ThreadLocal) {
			return renderThreadLocal((ThreadLocal<?>) value, type, depth);
		}
		if (type.isArray()) {
			return renderArray(value, type, depth);
		}
		if (value instanceof Collection && isJdk(type)) {
			return renderCollection((Collection<?>) value, type, depth);
		}
		if (value instanceof Map && isJdk(type)) {
			return renderMap((Map<?, ?>) value, type, depth);
		}
		if (isJdk(type)) {
			// Other JDK objects (threads, locks, executors, ...): their class says enough, and their
			// internals are not ours to compare.
			return typeName(type);
		}
		if (depth <= 0) {
			return typeName(type) + "{...}";
		}
		return renderFields(value, type, depth);
	}

	/**
	 * Shows the value the current thread (the one that runs the tests) sees. Only for the JDK's
	 * own ThreadLocal classes: a plain ThreadLocal starts as null, and {@code withInitial} creates
	 * the same value the test would get on its first {@code get()}. A project's own subclass may
	 * do anything in {@code initialValue()}, so it is not touched.
	 */
	private String renderThreadLocal(ThreadLocal<?> local, Class<?> type, int depth) {
		String name = type.getName();
		if (!name.equals("java.lang.ThreadLocal") && !name.equals("java.lang.InheritableThreadLocal")
				&& !name.equals("java.lang.ThreadLocal$SuppliedThreadLocal")) {
			return typeName(type) + "{per-thread}";
		}
		return "ThreadLocal(this thread: " + render(local.get(), depth - 1) + ")";
	}

	private String renderArray(Object array, Class<?> type, int depth) {
		int length = Array.getLength(array);
		StringBuilder out = new StringBuilder(type.getComponentType().getSimpleName()).append('[').append(length).append(']');
		if (depth <= 0 || length == 0) {
			return out.toString();
		}
		out.append('{');
		for (int i = 0; i < Math.min(length, MAX_ELEMENTS); i++) {
			if (i > 0) {
				out.append(", ");
			}
			out.append(render(Array.get(array, i), depth - 1));
		}
		if (length > MAX_ELEMENTS) {
			out.append(", ...");
		}
		return out.append('}').toString();
	}

	private String renderCollection(Collection<?> collection, Class<?> type, int depth) {
		List<String> items = new ArrayList<>();
		int size = 0;
		boolean ordered = collection instanceof List || collection instanceof SortedSet
				|| type.getName().startsWith("java.util.LinkedHash") || collection instanceof java.util.Queue;
		for (Object item : collection) {
			size++;
			if (depth > 0) {
				items.add(render(item, depth - 1));
			}
		}
		return typeName(type) + "(size=" + size + ")" + elements(items, ordered, depth);
	}

	private String renderMap(Map<?, ?> map, Class<?> type, int depth) {
		List<String> items = new ArrayList<>();
		int size = 0;
		boolean ordered = map instanceof SortedMap || type.getName().startsWith("java.util.LinkedHash");
		for (Map.Entry<?, ?> entry : map.entrySet()) {
			size++;
			if (depth > 0) {
				items.add(render(entry.getKey(), depth - 1) + "=" + render(entry.getValue(), depth - 1));
			}
		}
		return typeName(type) + "(size=" + size + ")" + elements(items, ordered, depth);
	}

	private static String elements(List<String> items, boolean ordered, int depth) {
		if (depth <= 0 || items.isEmpty()) {
			return "";
		}
		if (!ordered) {
			// Hash order can differ between JVMs for the same content.
			Collections.sort(items);
		}
		StringBuilder out = new StringBuilder("[");
		for (int i = 0; i < Math.min(items.size(), MAX_ELEMENTS); i++) {
			if (i > 0) {
				out.append(", ");
			}
			out.append(items.get(i));
		}
		if (items.size() > MAX_ELEMENTS) {
			out.append(", ...");
		}
		return out.append(']').toString();
	}

	private String renderFields(Object value, Class<?> type, int depth) {
		StringBuilder out = new StringBuilder(typeName(type)).append('{');
		int shown = 0;
		for (Class<?> c = type; c != null && c != Object.class && !isJdk(c); c = c.getSuperclass()) {
			for (Field field : c.getDeclaredFields()) {
				if (Modifier.isStatic(field.getModifiers()) || field.isSynthetic()) {
					continue;
				}
				if (shown == MAX_FIELDS) {
					return out.append(", ...}").toString();
				}
				if (shown > 0) {
					out.append(", ");
				}
				out.append(field.getName()).append('=');
				try {
					field.setAccessible(true);
					out.append(render(field.get(value), depth - 1));
				}
				catch (RuntimeException | IllegalAccessException e) {
					out.append("?");
				}
				shown++;
			}
		}
		return out.append('}').toString();
	}

	static boolean isJdk(Class<?> type) {
		String name = type.getName();
		return name.startsWith("java.") || name.startsWith("javax.") || name.startsWith("jdk.")
				|| name.startsWith("sun.") || name.startsWith("com.sun.");
	}

	static String typeName(Class<?> type) {
		return isJdk(type) ? type.getSimpleName() : type.getName();
	}

	static String quote(String text) {
		String shown = text.length() > MAX_STRING ? text.substring(0, MAX_STRING) + "..." : text;
		return "\"" + shown.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n") + "\"";
	}

}

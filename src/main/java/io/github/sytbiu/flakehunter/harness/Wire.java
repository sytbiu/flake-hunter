package io.github.sytbiu.flakehunter.harness;

import java.util.ArrayList;
import java.util.List;

/**
 * The line format shared by the harness (inside the test JVM) and the tool. One record per line,
 * fields separated by tabs; backslash, tab, CR and LF inside a field are escaped.
 */
public final class Wire {

	private Wire() {
	}

	public static String escape(String value) {
		if (value == null) {
			return "\\0";
		}
		StringBuilder out = new StringBuilder(value.length() + 8);
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			switch (c) {
				case '\\':
					out.append("\\\\");
					break;
				case '\t':
					out.append("\\t");
					break;
				case '\n':
					out.append("\\n");
					break;
				case '\r':
					out.append("\\r");
					break;
				default:
					out.append(c);
			}
		}
		return out.toString();
	}

	public static String unescape(String value) {
		if ("\\0".equals(value)) {
			return null;
		}
		StringBuilder out = new StringBuilder(value.length());
		for (int i = 0; i < value.length(); i++) {
			char c = value.charAt(i);
			if (c == '\\' && i + 1 < value.length()) {
				char next = value.charAt(++i);
				switch (next) {
					case 't':
						out.append('\t');
						break;
					case 'n':
						out.append('\n');
						break;
					case 'r':
						out.append('\r');
						break;
					default:
						out.append(next);
				}
			}
			else {
				out.append(c);
			}
		}
		return out.toString();
	}

	public static String line(String... fields) {
		StringBuilder out = new StringBuilder();
		for (int i = 0; i < fields.length; i++) {
			if (i > 0) {
				out.append('\t');
			}
			out.append(escape(fields[i]));
		}
		return out.toString();
	}

	public static List<String> split(String line) {
		List<String> fields = new ArrayList<>();
		int start = 0;
		for (int i = 0; i <= line.length(); i++) {
			if (i == line.length() || line.charAt(i) == '\t') {
				fields.add(unescape(line.substring(start, i)));
				start = i + 1;
			}
		}
		return fields;
	}

}

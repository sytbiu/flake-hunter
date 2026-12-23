package io.github.sytbiu.flakehunter.core;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Compares the state the target test starts with in two situations (for example alone, and after
 * the polluter). Each side is captured twice in separate JVMs; only differences that are the same
 * both times are reported, so that values that change on their own (thread counters, timestamps)
 * do not show up.
 */
public final class StateDiff {

	/**
	 * One difference.
	 *
	 * @param kind STATIC, PROPERTY, TIMEZONE, LOCALE, THREAD or FILE
	 * @param name field, property, thread or file name
	 * @param before value in the first situation, or null when it did not exist
	 * @param after value in the second situation, or null when it did not exist
	 */
	public record Change(String kind, String name, String before, String after) {
	}

	/**
	 * @param changes stable differences, most telling first
	 * @param unstable how many entries changed between two captures of the same situation
	 * @param notes what could not be captured
	 */
	public record Result(List<Change> changes, int unstable, List<String> notes) {
	}

	private static final List<String> KIND_ORDER = List.of("STATIC", "PROPERTY", "TIMEZONE", "LOCALE", "THREAD", "FILE");

	private StateDiff() {
	}

	public static Result compare(List<Snapshot> before, List<Snapshot> after) {
		Set<Snapshot.Key> keys = new LinkedHashSet<>();
		List<String> notes = new ArrayList<>();
		for (List<Snapshot> side : List.of(before, after)) {
			for (Snapshot snapshot : side) {
				keys.addAll(snapshot.entries().keySet());
				for (String note : snapshot.notes()) {
					if (!notes.contains(note)) {
						notes.add(note);
					}
				}
			}
		}
		List<Change> changes = new ArrayList<>();
		int unstable = 0;
		for (Snapshot.Key key : keys) {
			String b = agreed(before, key);
			String a = agreed(after, key);
			if (b == UNSTABLE || a == UNSTABLE) {
				unstable++;
				continue;
			}
			if (!Objects.equals(b, a)) {
				changes.add(new Change(key.kind(), key.name(), b, a));
			}
		}
		changes.sort(Comparator.comparingInt((Change c) -> rank(c.kind())).thenComparing(Change::name));
		return new Result(changes, unstable, notes);
	}

	private static final String UNSTABLE = new String("<unstable>");

	/** The value all snapshots agree on (null if absent in all), or {@link #UNSTABLE}. */
	private static String agreed(List<Snapshot> snapshots, Snapshot.Key key) {
		String first = null;
		boolean seen = false;
		for (Snapshot snapshot : snapshots) {
			String value = snapshot.entries().get(key);
			if (!seen) {
				first = value;
				seen = true;
			}
			else if (!Objects.equals(first, value)) {
				return UNSTABLE;
			}
		}
		return first;
	}

	private static int rank(String kind) {
		int index = KIND_ORDER.indexOf(kind);
		return index < 0 ? KIND_ORDER.size() : index;
	}

	/** Classes whose static fields appear in any of the snapshots. */
	public static List<String> staticClasses(List<Snapshot> snapshots) {
		Set<String> classes = new LinkedHashSet<>();
		for (Snapshot snapshot : snapshots) {
			for (Map.Entry<Snapshot.Key, String> entry : snapshot.entries().entrySet()) {
				if (entry.getKey().kind().equals("STATIC")) {
					String name = entry.getKey().name();
					classes.add(name.substring(0, name.lastIndexOf('.')));
				}
			}
		}
		return new ArrayList<>(classes);
	}

}

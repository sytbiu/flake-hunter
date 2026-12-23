package io.github.sytbiu.flakehunter.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Zeller's ddmin: shrinks a list to a 1-minimal sublist that still makes the predicate true,
 * keeping the elements' order. Each predicate call is one test run, so results are cached.
 */
public final class DeltaDebug {

	/** A check that may run tests. */
	@FunctionalInterface
	public interface Check<T> {

		boolean test(List<T> candidate) throws IOException;

	}

	private DeltaDebug() {
	}

	/**
	 * @param items a list for which {@code check} is true
	 * @return a sublist for which {@code check} is true and that loses that property if any single
	 *         element is removed
	 */
	public static <T> List<T> minimize(List<T> items, Check<T> check) throws IOException {
		Map<List<T>, Boolean> cache = new HashMap<>();
		Check<T> cached = candidate -> {
			Boolean known = cache.get(candidate);
			if (known == null) {
				known = check.test(candidate);
				cache.put(List.copyOf(candidate), known);
			}
			return known;
		};
		List<T> current = new ArrayList<>(items);
		int n = 2;
		while (current.size() >= 2) {
			List<List<T>> chunks = split(current, n);
			boolean reduced = false;
			for (List<T> chunk : chunks) {
				if (cached.test(chunk)) {
					current = new ArrayList<>(chunk);
					n = 2;
					reduced = true;
					break;
				}
			}
			if (!reduced && n > 2) {
				for (List<T> chunk : chunks) {
					List<T> complement = new ArrayList<>(current);
					complement.removeAll(chunk);
					if (cached.test(complement)) {
						current = complement;
						n = Math.max(n - 1, 2);
						reduced = true;
						break;
					}
				}
			}
			if (!reduced) {
				if (n >= current.size()) {
					break;
				}
				n = Math.min(n * 2, current.size());
			}
		}
		return List.copyOf(current);
	}

	static <T> List<List<T>> split(List<T> items, int n) {
		List<List<T>> chunks = new ArrayList<>();
		int start = 0;
		for (int i = 0; i < n; i++) {
			int end = start + (items.size() - start) / (n - i);
			chunks.add(new ArrayList<>(items.subList(start, end)));
			start = end;
		}
		return chunks;
	}

}

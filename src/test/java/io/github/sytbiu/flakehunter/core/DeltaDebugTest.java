package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DeltaDebugTest {

	private static List<Integer> range(int n) {
		return IntStream.range(0, n).boxed().toList();
	}

	@ParameterizedTest
	@ValueSource(ints = { 0, 1, 7, 50, 99 })
	void findsASingleCulpritInFewRuns(int culprit) throws Exception {
		AtomicInteger calls = new AtomicInteger();
		List<Integer> found = DeltaDebug.minimize(range(100), c -> {
			calls.incrementAndGet();
			return c.contains(culprit);
		});
		assertEquals(List.of(culprit), found);
		// Binary search territory: far fewer runs than testing all 100 one by one.
		assertTrue(calls.get() <= 20, "used " + calls.get() + " checks");
	}

	@Test
	void findsAPairThatIsOnlyHarmfulTogether() throws Exception {
		List<Integer> found = DeltaDebug.minimize(range(64), c -> c.contains(3) && c.contains(60));
		assertEquals(List.of(3, 60), found);
	}

	@Test
	void keepsTheOriginalOrder() throws Exception {
		List<Integer> items = new ArrayList<>(List.of(9, 2, 7, 4, 1));
		List<Integer> found = DeltaDebug.minimize(items, c -> c.contains(7) && c.contains(1) && c.contains(9));
		assertEquals(List.of(9, 7, 1), found);
	}

	@Test
	void resultIsOneMinimal() throws Exception {
		// Any two of {5, 10, 15} together are harmful.
		DeltaDebug.Check<Integer> check = c -> c.stream().filter(i -> i == 5 || i == 10 || i == 15).count() >= 2;
		List<Integer> found = DeltaDebug.minimize(range(20), check);
		assertEquals(2, found.size());
		for (Integer item : found) {
			List<Integer> without = new ArrayList<>(found);
			without.remove(item);
			assertTrue(!check.test(without));
		}
	}

	@Test
	void singleItemIsReturnedAsIs() throws Exception {
		assertEquals(List.of(4), DeltaDebug.minimize(List.of(4), c -> true));
	}

	@Test
	void splitCoversEverythingOnce() {
		List<List<Integer>> chunks = DeltaDebug.split(range(10), 3);
		assertEquals(List.of(List.of(0, 1, 2), List.of(3, 4, 5), List.of(6, 7, 8, 9)), chunks);
	}

}

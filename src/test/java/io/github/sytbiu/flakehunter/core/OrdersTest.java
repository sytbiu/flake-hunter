package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;

import org.junit.jupiter.api.Test;

class OrdersTest {

	static TestId t(String cls, String method) {
		return new TestId("[engine:junit-jupiter]/[class:" + cls + "]/[method:" + method + "()]", cls, method, "", method + "()");
	}

	private final TestId a1 = t("p.A", "one");
	private final TestId a2 = t("p.A", "two");
	private final TestId b1 = t("p.B", "one");
	private final TestId n1 = t("p.A$Inner", "nested");
	private final TestId c1 = t("p.C", "one");

	@Test
	void runnableNeedsEachClassTogether() {
		assertTrue(Orders.runnable(List.of(a1, a2, b1, c1)));
		assertTrue(Orders.runnable(List.of(a2, a1, n1, b1)));
		assertFalse(Orders.runnable(List.of(a1, b1, a2)));
		assertFalse(Orders.runnable(List.of(a1, b1, n1)));
	}

	@Test
	void targetLastPutsItsClassAtTheEnd() {
		assertEquals(List.of(b1, c1, a2, a1), Orders.targetLast(List.of(a1, a2, b1, c1), a1));
	}

	@Test
	void shuffledKeepsClassesTogetherAndKeepsAllTests() {
		List<TestId> all = List.of(a1, a2, n1, b1, c1);
		for (long seed = 0; seed < 20; seed++) {
			List<TestId> order = Orders.shuffled(all, seed);
			assertTrue(Orders.runnable(order), order.toString());
			assertEquals(new HashSet<>(all), new HashSet<>(order));
			assertEquals(all.size(), order.size());
		}
		assertEquals(Orders.shuffled(all, 7), Orders.shuffled(all, 7));
	}

	@Test
	void betweenMakesRunnableOrders() {
		// polluter in A, target in C; middle has tests of A, B and C.
		List<TestId> order = Orders.between(List.of(a1), List.of(c1, b1, a2), List.of(t("p.C", "target")));
		assertTrue(Orders.runnable(order), order.toString());
		assertEquals(a1, order.get(0));
		assertEquals(a2, order.get(1));
		assertEquals("target", order.get(order.size() - 1).methodName());
		List<TestId> middle = new ArrayList<>(order.subList(1, order.size() - 1));
		assertTrue(middle.containsAll(List.of(a2, b1, c1)));
	}

}

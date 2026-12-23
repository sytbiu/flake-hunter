package io.github.sytbiu.flakehunter.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.Test;

class ValueRendererTest {

	static final class Node {
		String name = "n";
		Node next;
		final List<String> tags = new ArrayList<>(List.of("x"));
	}

	enum Mode {
		FAST
	}

	private static String render(Object value) {
		return new ValueRenderer().render(value, ValueRenderer.MAX_DEPTH);
	}

	@Test
	void rendersSimpleValues() {
		assertEquals("null", render(null));
		assertEquals("\"a\\\"b\"", render("a\"b"));
		assertEquals("42", render(42));
		assertEquals("AtomicInteger(3)", render(new AtomicInteger(3)));
		assertEquals(Mode.class.getName() + ".FAST", render(Mode.FAST));
		assertEquals("Optional[\"x\"]", render(Optional.of("x")));
	}

	@Test
	void unorderedCollectionsRenderTheSameWhateverTheInsertionOrder() {
		Map<String, Integer> one = new HashMap<>();
		Map<String, Integer> two = new HashMap<>(64);
		for (int i = 0; i < 6; i++) {
			one.put("k" + i, i);
			two.put("k" + (5 - i), 5 - i);
		}
		assertEquals(render(one), render(two));
		assertEquals(render(new HashSet<>(List.of(new Object[] { 3, 1, 2 }))), render(new HashSet<>(List.of(new Object[] { 2, 3, 1 }))));
	}

	@Test
	void objectsShowTheirFieldsWithoutIdentityAndSurviveCycles() {
		Node a = new Node();
		a.next = a;
		String text = render(a);
		assertTrue(text.startsWith(Node.class.getName() + "{name=\"n\", next=<cycle"), text);
		assertTrue(text.contains("tags=ArrayList(size=1)[\"x\"]"), text);
		assertTrue(!text.contains("@"), text);
	}

	@Test
	void threadLocalsShowThisThreadsValue() {
		ThreadLocal<List<String>> registry = ThreadLocal.withInitial(ArrayList::new);
		assertEquals("ThreadLocal(this thread: ArrayList(size=0))", render(registry));
		registry.get().add("leak");
		assertEquals("ThreadLocal(this thread: ArrayList(size=1)[\"leak\"])", render(registry));
		assertEquals("ThreadLocal(this thread: null)", render(new ThreadLocal<String>()));
		ThreadLocal<String> custom = new ThreadLocal<>() {
			@Override
			protected String initialValue() {
				throw new AssertionError("must not be called");
			}
		};
		assertTrue(render(custom).endsWith("{per-thread}"), render(custom));
	}

	@Test
	void longCollectionsAreCut() {
		List<Integer> big = new ArrayList<>();
		for (int i = 0; i < 100; i++) {
			big.add(i);
		}
		String text = render(big);
		assertTrue(text.startsWith("ArrayList(size=100)[0, 1, 2"), text);
		assertTrue(text.endsWith(", ...]"), text);
	}

}

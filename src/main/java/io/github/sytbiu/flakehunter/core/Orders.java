package io.github.sytbiu.flakehunter.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Test orders JUnit Jupiter can actually run. Jupiter runs a top-level class (with its nested
 * classes) as one block, so an order is a sequence of class blocks; inside a block the methods can
 * be in any order.
 */
public final class Orders {

	private Orders() {
	}

	/** Groups tests into class blocks, keeping the order of first appearance. */
	static Map<String, List<TestId>> blocks(List<TestId> tests) {
		Map<String, List<TestId>> blocks = new LinkedHashMap<>();
		for (TestId test : tests) {
			blocks.computeIfAbsent(test.topLevelClass(), k -> new ArrayList<>()).add(test);
		}
		return blocks;
	}

	/** Whether JUnit can run the tests in exactly this order: each class's tests must be together. */
	public static boolean runnable(List<TestId> order) {
		List<String> seen = new ArrayList<>();
		String current = null;
		for (TestId test : order) {
			String block = test.topLevelClass();
			if (!block.equals(current)) {
				if (seen.contains(block)) {
					return false;
				}
				seen.add(block);
				current = block;
			}
		}
		return true;
	}

	/** All other classes first, then the target's class with the target as its last test. */
	public static List<TestId> targetLast(List<TestId> all, TestId target) {
		List<TestId> order = new ArrayList<>();
		List<TestId> own = new ArrayList<>();
		for (TestId test : all) {
			if (test.equals(target)) {
				continue;
			}
			if (test.topLevelClass().equals(target.topLevelClass())) {
				own.add(test);
			}
			else {
				order.add(test);
			}
		}
		order.addAll(own);
		order.add(target);
		return order;
	}

	/** Shuffles the class blocks and the tests inside each block. */
	public static List<TestId> shuffled(List<TestId> all, long seed) {
		Random random = new Random(seed);
		List<List<TestId>> blocks = new ArrayList<>();
		for (List<TestId> block : blocks(all).values()) {
			List<TestId> copy = new ArrayList<>(block);
			Collections.shuffle(copy, random);
			blocks.add(copy);
		}
		Collections.shuffle(blocks, random);
		List<TestId> order = new ArrayList<>();
		blocks.forEach(order::addAll);
		return order;
	}

	/**
	 * Puts {@code middle} between {@code first} and {@code last} in a runnable way: tests of the
	 * same class as the end of {@code first} go right after it, tests of the same class as the
	 * start of {@code last} go right before it, other classes stay in blocks in between.
	 */
	public static List<TestId> between(List<TestId> first, List<TestId> middle, List<TestId> last) {
		String firstBlock = first.isEmpty() ? null : first.get(first.size() - 1).topLevelClass();
		String lastBlock = last.isEmpty() ? null : last.get(0).topLevelClass();
		List<TestId> head = new ArrayList<>();
		List<TestId> tail = new ArrayList<>();
		List<TestId> rest = new ArrayList<>();
		for (TestId test : middle) {
			if (test.topLevelClass().equals(firstBlock)) {
				head.add(test);
			}
			else if (test.topLevelClass().equals(lastBlock)) {
				tail.add(test);
			}
			else {
				rest.add(test);
			}
		}
		List<TestId> order = new ArrayList<>(first);
		order.addAll(head);
		blocks(rest).values().forEach(order::addAll);
		order.addAll(tail);
		order.addAll(last);
		return order;
	}

}

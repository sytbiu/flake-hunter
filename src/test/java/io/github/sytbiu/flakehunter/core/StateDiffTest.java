package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

class StateDiffTest {

	private static Snapshot snap(String... kv) {
		Map<Snapshot.Key, String> entries = new LinkedHashMap<>();
		for (int i = 0; i < kv.length; i += 3) {
			entries.put(new Snapshot.Key(kv[i], kv[i + 1]), kv[i + 2]);
		}
		return new Snapshot(entries, List.of());
	}

	@Test
	void reportsStableDifferencesOnly() {
		Snapshot b1 = snap("STATIC", "a.Config.mode", "\"default\"", "THREAD", "pool-1-thread-1", "alive", "PROPERTY", "x", "1");
		Snapshot b2 = snap("STATIC", "a.Config.mode", "\"default\"", "PROPERTY", "x", "1");
		Snapshot a1 = snap("STATIC", "a.Config.mode", "\"fast\"", "PROPERTY", "x", "1", "FILE", "out.txt", "exists");
		Snapshot a2 = snap("STATIC", "a.Config.mode", "\"fast\"", "PROPERTY", "x", "1", "FILE", "out.txt", "exists");
		StateDiff.Result result = StateDiff.compare(List.of(b1, b2), List.of(a1, a2));
		assertEquals(List.of(new StateDiff.Change("STATIC", "a.Config.mode", "\"default\"", "\"fast\""),
				new StateDiff.Change("FILE", "out.txt", null, "exists")), result.changes());
		// The thread was there in one baseline capture and not the other.
		assertEquals(1, result.unstable());
	}

	@Test
	void listsClassesWithStatics() {
		assertEquals(List.of("a.Config", "b.Cache"), StateDiff.staticClasses(List.of(
				snap("STATIC", "a.Config.mode", "1", "STATIC", "a.Config.level", "2", "PROPERTY", "p", "v"),
				snap("STATIC", "b.Cache.MAP", "x"))));
	}

}

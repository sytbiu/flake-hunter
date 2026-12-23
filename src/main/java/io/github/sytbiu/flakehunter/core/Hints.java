package io.github.sytbiu.flakehunter.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Likely causes for a failure that happens even when a test runs alone, read from its signature. */
final class Hints {

	private Hints() {
	}

	static List<String> forFailure(String signature) {
		String s = signature.toLowerCase(Locale.ROOT);
		List<String> hints = new ArrayList<>();
		if (s.contains("timeout") || s.contains("timed out") || s.contains("conditiontimeout")) {
			hints.add("It times out: replace fixed sleeps with waiting for the condition (e.g. Awaitility), "
					+ "and give asynchronous work a deadline that a slow CI machine can meet.");
		}
		if (s.contains("bindexception") || s.contains("address already in use")) {
			hints.add("A port is already taken: let the server pick a free port (port 0) instead of a fixed one.");
		}
		if (s.contains("connectexception") || s.contains("connection refused") || s.contains("unknownhost")) {
			hints.add("It depends on a network service being up: start it in the test (Testcontainers, an in-process "
					+ "server) or wait until it accepts connections.");
		}
		if (s.contains("concurrentmodification")) {
			hints.add("A collection is changed while it is read, probably from another thread: use a concurrent "
					+ "collection or synchronize, and wait for background work before asserting.");
		}
		if (s.contains("expected") && (s.contains("[") || s.contains("{")) && s.contains("but was")) {
			hints.add("The assertion compares collections: if the order of a HashMap/HashSet leaks into it, compare "
					+ "as sets or sort first. NonDex (github.com/TestingResearchIllinois/NonDex) shuffles such "
					+ "orders on purpose to prove it.");
		}
		return hints;
	}

}

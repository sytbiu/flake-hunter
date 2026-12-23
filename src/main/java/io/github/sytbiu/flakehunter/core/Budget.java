package io.github.sytbiu.flakehunter.core;

import java.time.Duration;
import java.time.Instant;

/** Limits how many test JVMs a diagnosis starts and how long it takes. */
public final class Budget {

	/** Thrown when the budget runs out; the diagnosis reports what it found so far. */
	public static final class Exhausted extends RuntimeException {

		private static final long serialVersionUID = 1L;

		Exhausted(String message) {
			super(message);
		}

	}

	private final Instant deadline;

	private final int maxRuns;

	private int runs;

	public Budget(Duration time, int maxRuns) {
		this.deadline = Instant.now().plus(time);
		this.maxRuns = maxRuns;
	}

	public static Budget unlimited() {
		return new Budget(Duration.ofDays(365), Integer.MAX_VALUE);
	}

	void spend() {
		if (runs >= maxRuns) {
			throw new Exhausted("used all " + maxRuns + " test runs allowed");
		}
		if (Instant.now().isAfter(deadline)) {
			throw new Exhausted("ran out of time");
		}
		runs++;
	}

	public int runs() {
		return runs;
	}

	public Duration remaining() {
		Duration left = Duration.between(Instant.now(), deadline);
		return left.isNegative() ? Duration.ZERO : left;
	}

}

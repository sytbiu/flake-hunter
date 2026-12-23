package io.github.sytbiu.flakehunter.core;

import java.util.List;
import java.util.Map;

/**
 * Everything a diagnosis found out about one test.
 *
 * @param target the test
 * @param findings conclusions, most important first
 * @param isolation the test run alone, several times
 * @param orderAttempts suite orders tried
 * @param polluters smallest set of tests that makes the target fail when run before it, or null
 * @param stateSetters smallest set of tests the target needs to run before it to pass, or null
 * @param cleaners tests that, run between polluter and target, make the target pass again
 * @param stateDiff what is different when the target starts, or null
 * @param stateDiffLabels names of the two compared situations, e.g. "alone" and "after the polluter"
 * @param environment the target run alone under other time zones and locales
 * @param reproduce commands that reproduce the findings
 * @param fixes suggested fixes
 * @param runs test JVMs started
 * @param stoppedEarly why the diagnosis stopped before it finished, or null
 * @param notes setup notes
 */
public record Diagnosis(TestId target, List<Finding> findings, Isolation isolation, List<OrderAttempt> orderAttempts,
		Culprits polluters, Culprits stateSetters, List<TestId> cleaners, StateDiff.Result stateDiff,
		List<String> stateDiffLabels, List<ProbeResult> environment, List<String> reproduce, List<String> fixes, int runs,
		String stoppedEarly, List<String> notes) {

	public enum Kind {
		/** Fails when certain tests run before it. */
		ORDER_DEPENDENT,
		/** Fails alone; passes only when certain tests run before it. */
		NEEDS_OTHER_TEST,
		/** Fails or passes depending on time zone or locale. */
		ENVIRONMENT_DEPENDENT,
		/** Fails sometimes even alone, with nothing changed. */
		NON_DETERMINISTIC,
		/** Fails every time. */
		ALWAYS_FAILS,
		/** Never failed in this diagnosis. */
		NOT_REPRODUCED,
		/** JUnit skipped or aborted it. */
		NOT_RUNNABLE
	}

	/** One conclusion, with a sentence that explains it. */
	public record Finding(Kind kind, String summary) {
	}

	/**
	 * @param runs how often the test ran alone
	 * @param failures how often it failed
	 * @param otherOutcomes runs that neither passed nor failed (skipped, aborted, timed out)
	 * @param signatures each failure signature and how often it was seen
	 */
	public record Isolation(int runs, int failures, int otherOutcomes, Map<String, Integer> signatures) {

		public int passes() {
			return runs - failures - otherOutcomes;
		}

	}

	/**
	 * @param label how the order was made
	 * @param testsBefore how many tests ran before the target
	 * @param outcome what happened to the target
	 * @param signature failure signature, if it failed
	 */
	public record OrderAttempt(String label, int testsBefore, Outcome.Status outcome, String signature) {
	}

	/**
	 * @param tests the smallest set found, in the order they run
	 * @param checks how often the set was run again before the target to check it
	 * @param confirmed how many of those checks gave the expected result
	 * @param signature the target's failure signature when the polluter runs first (null for state-setters)
	 */
	public record Culprits(List<TestId> tests, int checks, int confirmed, String signature) {
	}

	/**
	 * @param probe the setting
	 * @param runs runs under that setting
	 * @param differing how many of them had a different result from the default setting
	 * @param signature failure signature under that setting, if it failed
	 */
	public record ProbeResult(EnvProbe probe, int runs, int differing, String signature) {

		public boolean differs() {
			return runs > 0 && differing == runs;
		}

	}

	public boolean has(Kind kind) {
		return findings.stream().anyMatch(f -> f.kind() == kind);
	}

}

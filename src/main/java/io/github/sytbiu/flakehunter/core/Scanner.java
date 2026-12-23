package io.github.sytbiu.flakehunter.core;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Runs the whole suite in several orders to find tests whose result depends on the order. It
 * does not explain them; {@link Diagnoser} does that for one test at a time.
 */
public final class Scanner {

	/**
	 * @param orders the label of each suite run
	 * @param suspects tests that passed in some orders and failed in others
	 * @param alwaysFailing tests that failed in every order, with whether they pass alone
	 * @param testsRun how many tests the suite has
	 * @param runs test JVMs started
	 * @param stoppedEarly why the scan stopped early, or null
	 */
	public record Result(List<String> orders, List<Suspect> suspects, List<Suspect> alwaysFailing, int testsRun, int runs,
			String stoppedEarly) {
	}

	/**
	 * @param test the test
	 * @param outcomes its status in each order, in the same order as {@link Result#orders()}
	 * @param signature the first failure signature seen
	 * @param passesAlone for always-failing tests, whether it passed when run alone (null if not checked)
	 */
	public record Suspect(TestId test, List<Outcome.Status> outcomes, String signature, Boolean passesAlone) {
	}

	private Scanner() {
	}

	public static Result scan(TestRunner runner, List<TestId> suite, int randomOrders, long seed,
			Diagnoser.Progress progress) throws IOException {
		List<String> labels = new ArrayList<>();
		Map<TestId, List<Outcome.Status>> outcomes = new LinkedHashMap<>();
		Map<TestId, String> signatures = new LinkedHashMap<>();
		for (TestId test : suite) {
			outcomes.put(test, new ArrayList<>());
		}
		String stopped = null;
		List<Suspect> suspects = new ArrayList<>();
		List<Suspect> failing = new ArrayList<>();
		try {
			for (int i = -1; i < randomOrders; i++) {
				String label = i < 0 ? "default order" : "shuffled (seed " + (seed + i) + ")";
				List<TestId> order = i < 0 ? suite : Orders.shuffled(suite, seed + i);
				progress.step("Running the suite (" + label + ")");
				Trial trial = runner.run(order);
				if (i < 0 && trial.jvmProblem() != null && trial.started().isEmpty()) {
					throw new IOException("Could not run the suite. " + trial.jvmProblem());
				}
				labels.add(label);
				for (TestId test : suite) {
					Outcome outcome = trial.outcome(test);
					outcomes.get(test).add(outcome.status());
					if (outcome.failed()) {
						signatures.putIfAbsent(test, outcome.signature());
					}
				}
			}
			for (TestId test : suite) {
				List<Outcome.Status> list = outcomes.get(test);
				boolean anyPass = list.contains(Outcome.Status.PASSED);
				boolean anyFail = list.contains(Outcome.Status.FAILED);
				if (anyPass && anyFail) {
					suspects.add(new Suspect(test, list, signatures.get(test), null));
				}
				else if (anyFail && !anyPass) {
					failing.add(new Suspect(test, list, signatures.get(test), null));
				}
			}
			for (int i = 0; i < failing.size() && i < 20; i++) {
				Suspect s = failing.get(i);
				progress.step("Running " + s.test().shortName() + " alone");
				boolean passes = runner.run(List.of(s.test())).passed(s.test());
				failing.set(i, new Suspect(s.test(), s.outcomes(), s.signature(), passes));
			}
		}
		catch (Budget.Exhausted e) {
			stopped = "Stopped early: " + e.getMessage() + ".";
		}
		return new Result(labels, suspects, failing, suite.size(), runner.budget().runs(), stopped);
	}

}

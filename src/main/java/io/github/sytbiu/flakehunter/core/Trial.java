package io.github.sytbiu.flakehunter.core;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * One run of some tests in a fresh JVM.
 *
 * @param requested the order the tool asked for
 * @param started the tests in the order they really started
 * @param outcomes what happened to each requested test
 * @param timedOut whether the JVM had to be stopped
 * @param snapshot state written just before the snapshot target, or null
 * @param jvmProblem why the JVM failed as a whole, or null
 */
public record Trial(List<TestId> requested, List<TestId> started, Map<TestId, Outcome> outcomes, boolean timedOut,
		Snapshot snapshot, String jvmProblem) {

	public Trial {
		outcomes = new LinkedHashMap<>(outcomes);
	}

	public Outcome outcome(TestId test) {
		return outcomes.getOrDefault(test, Outcome.of(Outcome.Status.NOT_RUN));
	}

	public boolean failed(TestId test) {
		return outcome(test).failed();
	}

	public boolean passed(TestId test) {
		return outcome(test).passed();
	}

	/** The tests that started before {@code test}, in the order they ran. */
	public List<TestId> before(TestId test) {
		int index = started.indexOf(test);
		return index < 0 ? List.of() : List.copyOf(started.subList(0, index));
	}

	/** Whether the tests ran in the order that was asked for (JUnit can refuse, e.g. {@code @TestMethodOrder}). */
	public boolean ranAsRequested() {
		List<TestId> ranRequested = started.stream().filter(requested::contains).toList();
		return ranRequested.equals(requested);
	}

}

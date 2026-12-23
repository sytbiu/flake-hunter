package io.github.sytbiu.flakehunter.core;

import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;

import io.github.sytbiu.flakehunter.core.Diagnosis.Culprits;
import io.github.sytbiu.flakehunter.core.Diagnosis.Finding;
import io.github.sytbiu.flakehunter.core.Diagnosis.Isolation;
import io.github.sytbiu.flakehunter.core.Diagnosis.Kind;
import io.github.sytbiu.flakehunter.core.Diagnosis.OrderAttempt;
import io.github.sytbiu.flakehunter.core.Diagnosis.ProbeResult;

/**
 * Finds out why one test is flaky. Every claim in the result comes from test runs in fresh JVMs,
 * and every culprit is checked again before it is reported.
 */
public final class Diagnoser {

	/**
	 * @param isolatedRuns how often to run the target alone
	 * @param randomOrders how many shuffled suite orders to try after the default ones
	 * @param seed seed for the shuffles
	 * @param environment whether to try other time zones and locales
	 * @param findCleaners whether to look for a test that undoes the pollution
	 * @param compareState whether to compare global state with and without the culprit
	 * @param confirmRuns how often to re-run a culprit before the target to confirm it
	 * @param maxCleanerCandidates how many tests to try as cleaners at most
	 */
	public record Options(int isolatedRuns, int randomOrders, long seed, boolean environment, boolean findCleaners,
			boolean compareState, int confirmRuns, int maxCleanerCandidates) {

		public static Options defaults() {
			return new Options(5, 4, 42L, true, true, true, 2, 400);
		}

	}

	/** Receives a line about each step, for a progress display. */
	public interface Progress {

		void step(String message);

	}

	private final TestRunner runner;

	private final Options options;

	private final Progress progress;

	/** Turns an ordered list of tests into a command that runs them, for the "reproduce" section. */
	private final Function<List<TestId>, String> runCommand;

	private final List<OrderAttempt> attempts = new ArrayList<>();

	private final List<Finding> findings = new ArrayList<>();

	private final List<String> reproduce = new ArrayList<>();

	private final List<String> fixes = new ArrayList<>();

	private final List<ProbeResult> environment = new ArrayList<>();

	private final List<TestId> cleaners = new ArrayList<>();

	private Isolation isolation = new Isolation(0, 0, 0, Map.of());

	private Culprits polluters;

	private Culprits stateSetters;

	private StateDiff.Result stateDiff;

	private List<String> stateDiffLabels = List.of();

	public Diagnoser(TestRunner runner, Options options, Progress progress, Function<List<TestId>, String> runCommand) {
		this.runner = runner;
		this.options = options;
		this.progress = progress;
		this.runCommand = runCommand;
	}

	public Diagnosis diagnose(TestId target, List<TestId> suite) throws IOException {
		String stopped = null;
		try {
			run(target, suite);
		}
		catch (Budget.Exhausted e) {
			stopped = "Stopped early: " + e.getMessage() + ". The findings above are what was confirmed before that.";
		}
		if (findings.isEmpty()) {
			findings.add(new Finding(Kind.NOT_REPRODUCED, "Nothing conclusive yet."));
		}
		return new Diagnosis(target, List.copyOf(findings), isolation, List.copyOf(attempts), polluters, stateSetters,
				List.copyOf(cleaners), stateDiff, stateDiffLabels, List.copyOf(environment), List.copyOf(reproduce),
				List.copyOf(fixes), runner.budget().runs(), stopped, runner.setup().notes());
	}

	private void run(TestId target, List<TestId> suite) throws IOException {
		progress.step("Running " + target.shortName() + " alone " + options.isolatedRuns() + " times");
		runIsolated(target);
		if (isolation.runs() == 0) {
			return;
		}
		int other = isolation.otherOutcomes();
		if (other == isolation.runs()) {
			findings.add(new Finding(Kind.NOT_RUNNABLE, target.shortName()
					+ " did not pass or fail when run alone (JUnit skipped or aborted it, or it timed out)."));
			return;
		}
		boolean allPass = isolation.passes() == isolation.runs();
		boolean allFail = isolation.failures() == isolation.runs();
		if (!allPass && !allFail) {
			nonDeterministic(target);
			return;
		}
		if (options.environment()) {
			probeEnvironment(target, allPass);
		}
		if (allPass) {
			huntPolluter(target, suite);
		}
		else {
			huntStateSetter(target, suite);
		}
	}

	// ---------------------------------------------------------------- alone

	private void runIsolated(TestId target) throws IOException {
		int failures = 0;
		int other = 0;
		Map<String, Integer> signatures = new LinkedHashMap<>();
		int runs = 0;
		for (int i = 0; i < options.isolatedRuns(); i++) {
			Trial trial = runner.run(List.of(target));
			Outcome outcome = trial.outcome(target);
			if (i == 0 && outcome.status() == Outcome.Status.NOT_RUN && trial.jvmProblem() != null) {
				throw new IOException("Could not run " + target.fullName() + ". " + trial.jvmProblem());
			}
			runs++;
			if (outcome.failed()) {
				failures++;
				signatures.merge(outcome.signature(), 1, Integer::sum);
			}
			else if (!outcome.passed()) {
				other++;
				signatures.merge(outcome.status().name() + (outcome.message().isEmpty() ? "" : ": " + outcome.message()), 1,
						Integer::sum);
			}
			isolation = new Isolation(runs, failures, other, signatures);
		}
	}

	private void nonDeterministic(TestId target) {
		findings.add(new Finding(Kind.NON_DETERMINISTIC, target.shortName() + " failed " + isolation.failures() + " of "
				+ isolation.runs() + " times when run alone, with nothing else running. Test order is not the cause; "
				+ "the test or the code it calls depends on timing, threads, randomness, the network or the clock."));
		Set<String> hints = new LinkedHashSet<>();
		for (String signature : isolation.signatures().keySet()) {
			hints.addAll(Hints.forFailure(signature));
		}
		if (hints.isEmpty()) {
			hints.add("Look for unseeded Random, Thread.sleep-based waits, System.currentTimeMillis/LocalDateTime.now() "
					+ "comparisons and iteration over HashMap/HashSet in the assertion.");
		}
		fixes.addAll(hints);
		reproduce.add(runCommand.apply(List.of(target)) + "    # repeat it a few times");
	}

	// ---------------------------------------------------------------- environment

	private void probeEnvironment(TestId target, boolean passesByDefault) throws IOException {
		List<EnvProbe> probes = EnvProbe.defaults(Instant.now());
		progress.step("Trying " + probes.size() + " time zones and locales");
		List<String> differing = new ArrayList<>();
		for (EnvProbe probe : probes) {
			Trial first = runner.run(List.of(target), probe.jvmArgs(), null);
			Outcome outcome = first.outcome(target);
			boolean differs = passesByDefault ? outcome.failed() : outcome.passed();
			if (!differs) {
				environment.add(new ProbeResult(probe, 1, 0, outcome.failed() ? outcome.signature() : null));
				continue;
			}
			// Confirm before blaming the setting.
			Trial second = runner.run(List.of(target), probe.jvmArgs(), null);
			Outcome again = second.outcome(target);
			boolean stillDiffers = passesByDefault ? again.failed() : again.passed();
			environment.add(new ProbeResult(probe, 2, stillDiffers ? 2 : 1, outcome.failed() ? outcome.signature() : null));
			if (stillDiffers) {
				differing.add(probe.name());
				reproduce.add(runCommand.apply(List.of(target)) + " " + jvmArgFlags(probe.jvmArgs()));
			}
		}
		if (differing.isEmpty()) {
			return;
		}
		String verb = passesByDefault ? "fails" : "passes";
		findings.add(new Finding(Kind.ENVIRONMENT_DEPENDENT, target.shortName() + " " + verb + " under "
				+ String.join(", ", differing) + " (checked twice each), and " + (passesByDefault ? "passes" : "fails")
				+ " under this machine's default settings. A CI machine or a teammate in another time zone or language "
				+ "sees a different result."));
		boolean zone = differing.stream().anyMatch(d -> d.startsWith("timezone="));
		boolean locale = differing.stream().anyMatch(d -> d.startsWith("locale="));
		if (zone) {
			fixes.add("Time zone: don't compare LocalDate.now()/LocalDateTime.now() with values made in another zone. "
					+ "Pass a java.time.Clock (Clock.fixed in tests) or a ZoneId into the code. To pin a test's zone, "
					+ "JUnit Pioneer's @DefaultTimeZone restores it afterwards.");
		}
		if (locale) {
			fixes.add("Locale: use Locale.ROOT for toLowerCase/toUpperCase/String.format on machine-readable text, "
					+ "and pass a Locale explicitly to formatters. To pin a test's locale, JUnit Pioneer's @DefaultLocale "
					+ "restores it afterwards.");
		}
	}

	private static String jvmArgFlags(List<String> args) {
		StringBuilder out = new StringBuilder();
		for (String arg : args) {
			if (out.length() > 0) {
				out.append(' ');
			}
			out.append("--jvm-arg ").append(arg);
		}
		return out.toString();
	}

	// ---------------------------------------------------------------- polluters

	private void huntPolluter(TestId target, List<TestId> suite) throws IOException {
		Trial failing = findOrder(target, suite, true);
		if (failing == null) {
			if (!has(Kind.ENVIRONMENT_DEPENDENT)) {
				findings.add(new Finding(Kind.NOT_REPRODUCED, target.shortName() + " passed alone " + isolation.runs()
						+ " times and in all " + attempts.size() + " suite orders tried. If it fails on CI, the cause is "
						+ "probably there: other JVM settings (pass them with --jvm-arg), parallel test execution, "
						+ "slower machines, or an outside service."));
			}
			return;
		}
		List<TestId> prefix = failing.before(target);
		progress.step("Narrowing down " + prefix.size() + " tests that ran before it");
		Map<List<TestId>, Boolean> seen = new LinkedHashMap<>();
		seen.put(prefix, true);
		List<TestId> minimal = DeltaDebug.minimize(prefix, subset -> {
			Boolean known = seen.get(subset);
			if (known != null) {
				return known;
			}
			Trial trial = runner.run(concat(subset, target));
			boolean fails = trial.failed(target);
			seen.put(List.copyOf(subset), fails);
			return fails;
		});
		progress.step("Checking " + names(minimal) + " again");
		int confirmed = 0;
		String signature = null;
		List<TestId> polluted = concat(minimal, target);
		for (int i = 0; i < options.confirmRuns(); i++) {
			Trial trial = runner.run(polluted);
			if (trial.failed(target)) {
				confirmed++;
				signature = trial.outcome(target).signature();
			}
		}
		polluters = new Culprits(minimal, options.confirmRuns(), confirmed, signature);
		String reliability = confirmed == options.confirmRuns() ? "every time"
				: confirmed + " of " + options.confirmRuns() + " times when checked again";
		findings.add(0, new Finding(Kind.ORDER_DEPENDENT, target.shortName() + " passes alone but fails when "
				+ names(minimal) + (minimal.size() == 1 ? " runs" : " run") + " before it (" + reliability + ")."
				+ (minimal.size() > 1 ? " All of these tests are needed: none of them alone is enough." : "")
				+ " Other tests could pollute it too; this is the smallest set found in the failing order."));
		reproduce.add(0, runCommand.apply(polluted) + "    # fails");
		reproduce.add(1, runCommand.apply(List.of(target)) + "    # passes");

		if (options.compareState()) {
			compareState(target, polluted, "alone", "after " + names(minimal));
		}
		if (options.findCleaners()) {
			findCleaner(target, minimal, suite);
		}
		addStateFixes(minimal, true);
	}

	private void findCleaner(TestId target, List<TestId> minimal, List<TestId> suite) throws IOException {
		List<TestId> candidates = new ArrayList<>();
		for (TestId test : suite) {
			if (test.equals(target) || minimal.contains(test)) {
				continue;
			}
			if (Orders.runnable(Orders.between(minimal, List.of(test), List.of(target)))) {
				candidates.add(test);
			}
			if (candidates.size() >= options.maxCleanerCandidates()) {
				break;
			}
		}
		if (candidates.isEmpty()) {
			return;
		}
		progress.step("Looking for a test that undoes the pollution among " + candidates.size() + " tests");
		int chunkSize = 32;
		for (int start = 0; start < candidates.size(); start += chunkSize) {
			List<TestId> chunk = candidates.subList(start, Math.min(candidates.size(), start + chunkSize));
			Trial trial = runner.run(Orders.between(minimal, chunk, List.of(target)));
			if (!trial.passed(target)) {
				continue;
			}
			List<TestId> found = DeltaDebug.minimize(List.copyOf(chunk), subset -> runner
				.run(Orders.between(minimal, subset, List.of(target)))
				.passed(target));
			Trial check = runner.run(Orders.between(minimal, found, List.of(target)));
			if (check.passed(target)) {
				cleaners.addAll(found);
				reproduce.add(runCommand.apply(Orders.between(minimal, found, List.of(target))) + "    # passes again");
				fixes.add(names(found) + " undoes the pollution: whatever " + (found.size() == 1 ? "it does" : "they do")
						+ " to reset the shared state belongs in an @AfterEach of " + names(minimal) + ".");
				return;
			}
		}
	}

	// ---------------------------------------------------------------- state-setters

	private void huntStateSetter(TestId target, List<TestId> suite) throws IOException {
		Trial passing = findOrder(target, suite, false);
		if (passing == null) {
			if (!has(Kind.ENVIRONMENT_DEPENDENT)) {
				findings.add(new Finding(Kind.ALWAYS_FAILS, target.shortName() + " failed alone " + isolation.runs()
						+ " times and in all " + attempts.size() + " suite orders tried: it is broken, not flaky. "
						+ "Failure: " + firstSignature()));
			}
			return;
		}
		List<TestId> prefix = passing.before(target);
		progress.step("Narrowing down " + prefix.size() + " tests that ran before it");
		List<TestId> minimal = DeltaDebug.minimize(prefix, subset -> runner.run(concat(subset, target)).passed(target));
		int confirmed = 0;
		List<TestId> helped = concat(minimal, target);
		for (int i = 0; i < options.confirmRuns(); i++) {
			if (runner.run(helped).passed(target)) {
				confirmed++;
			}
		}
		stateSetters = new Culprits(minimal, options.confirmRuns(), confirmed, null);
		findings.add(0, new Finding(Kind.NEEDS_OTHER_TEST, target.shortName() + " fails alone (" + firstSignature()
				+ ") but passes when " + names(minimal) + (minimal.size() == 1 ? " runs" : " run") + " before it ("
				+ (confirmed == options.confirmRuns() ? "every time" : confirmed + " of " + options.confirmRuns() + " times")
				+ " when checked again). It relies on state that another test sets up, so it breaks when run alone, "
				+ "in a different order, or when that test is removed."));
		reproduce.add(0, runCommand.apply(List.of(target)) + "    # fails");
		reproduce.add(1, runCommand.apply(helped) + "    # passes");
		if (options.compareState()) {
			compareState(target, helped, "alone", "after " + names(minimal));
		}
		addStateFixes(minimal, false);
	}

	// ---------------------------------------------------------------- shared steps

	/**
	 * Tries suite orders until the target fails (or passes, if {@code wantFailure} is false) twice in
	 * the same order. Returns the confirming run, or null.
	 */
	private Trial findOrder(TestId target, List<TestId> suite, boolean wantFailure) throws IOException {
		List<String> labels = new ArrayList<>();
		List<List<TestId>> orders = new ArrayList<>();
		labels.add("default order");
		orders.add(suite);
		labels.add("all other classes first, " + target.shortName() + " last");
		orders.add(Orders.targetLast(suite, target));
		for (int i = 0; i < options.randomOrders(); i++) {
			labels.add("shuffled (seed " + (options.seed() + i) + ")");
			orders.add(Orders.shuffled(suite, options.seed() + i));
		}
		Set<List<TestId>> tried = new HashSet<>();
		for (int i = 0; i < orders.size(); i++) {
			if (!tried.add(orders.get(i))) {
				continue;
			}
			progress.step("Running the suite (" + labels.get(i) + ")");
			Trial trial = runner.run(orders.get(i));
			Outcome outcome = trial.outcome(target);
			attempts.add(new OrderAttempt(labels.get(i), trial.before(target).size(), outcome.status(),
					outcome.failed() ? outcome.signature() : null));
			boolean wanted = wantFailure ? outcome.failed() : outcome.passed();
			if (!wanted) {
				continue;
			}
			List<TestId> actual = trial.started();
			Trial again = runner.run(actual);
			Outcome repeat = again.outcome(target);
			attempts.add(new OrderAttempt("same order again", again.before(target).size(), repeat.status(),
					repeat.failed() ? repeat.signature() : null));
			if (wantFailure ? repeat.failed() : repeat.passed()) {
				return again;
			}
		}
		return null;
	}

	private void compareState(TestId target, List<TestId> affected, String beforeLabel, String afterLabel)
			throws IOException {
		progress.step("Comparing global state " + beforeLabel + " and " + afterLabel);
		List<Snapshot> after = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			Trial trial = runner.run(affected, List.of(), target);
			if (trial.snapshot() != null) {
				after.add(trial.snapshot());
			}
		}
		List<String> classes = StateDiff.staticClasses(after);
		List<Snapshot> before = new ArrayList<>();
		for (int i = 0; i < 2; i++) {
			Trial trial = runner.run(List.of(target), List.of(), target, classes);
			if (trial.snapshot() != null) {
				before.add(trial.snapshot());
			}
		}
		if (after.size() < 2 || before.size() < 2) {
			return;
		}
		stateDiff = StateDiff.compare(before, after);
		stateDiffLabels = List.of(beforeLabel, afterLabel);
	}

	private void addStateFixes(List<TestId> culprits, boolean pollution) {
		if (stateDiff == null) {
			return;
		}
		Set<String> kinds = new HashSet<>();
		for (StateDiff.Change change : stateDiff.changes()) {
			kinds.add(change.kind());
		}
		String who = names(culprits);
		if (kinds.contains("STATIC")) {
			fixes.add(pollution
					? "Static state: reset the static fields listed above in an @AfterEach of " + who
							+ ", or better, stop sharing them (inject the object, or create a fresh one per test)."
					: "Static state: the test uses static fields that only " + who + " sets up. Set them up in the "
							+ "test's own @BeforeEach (and reset them in @AfterEach).");
		}
		if (kinds.contains("PROPERTY")) {
			fixes.add("System properties: restore them in a finally block or @AfterEach, or use JUnit Pioneer's "
					+ "@SetSystemProperty / @ClearSystemProperty, which restore them automatically.");
		}
		if (kinds.contains("TIMEZONE")) {
			fixes.add("Default time zone: use JUnit Pioneer's @DefaultTimeZone, or restore TimeZone.setDefault in @AfterEach.");
		}
		if (kinds.contains("LOCALE")) {
			fixes.add("Default locale: use JUnit Pioneer's @DefaultLocale, or restore Locale.setDefault in @AfterEach.");
		}
		if (kinds.contains("THREAD")) {
			fixes.add("Threads left running: shut down executors and stop servers in @AfterEach/@AfterAll.");
		}
		if (kinds.contains("FILE")) {
			fixes.add("Files: write to a JUnit @TempDir instead of the working directory, so every test starts clean.");
		}
		List<String> production = productionClasses();
		if (pollution && !production.isEmpty()) {
			fixes.add("The leaked state lives in production code (" + String.join(", ", production) + "), not in a test. "
					+ "If " + who + " only calls that code, it may have found a real bug: check that the code cleans up "
					+ "after itself on every path, including when it throws.");
		}

	}

	/** Classes with changed static fields that are not in the test output directories. */
	private List<String> productionClasses() {
		Set<String> classes = new LinkedHashSet<>();
		for (StateDiff.Change change : stateDiff.changes()) {
			if (!change.kind().equals("STATIC")) {
				continue;
			}
			String className = change.name().substring(0, change.name().lastIndexOf('.'));
			String file = className.replace('.', '/') + ".class";
			boolean inTests = runner.setup().testRoots().stream().anyMatch(root -> java.nio.file.Files.exists(root.resolve(file)));
			if (!inTests) {
				int dot = className.lastIndexOf('.');
				classes.add(dot < 0 ? className : className.substring(dot + 1));
			}
		}
		return new ArrayList<>(classes);
	}

	private boolean has(Kind kind) {
		return findings.stream().anyMatch(f -> f.kind() == kind);
	}

	private String firstSignature() {
		return isolation.signatures().keySet().stream().findFirst().orElse("unknown failure");
	}

	static List<TestId> concat(List<TestId> first, TestId last) {
		List<TestId> all = new ArrayList<>(first);
		all.add(last);
		return all;
	}

	static String names(List<TestId> tests) {
		List<String> names = new ArrayList<>();
		for (TestId test : tests) {
			names.add(test.shortName());
		}
		return String.join(" + ", names);
	}

}

package io.github.sytbiu.flakehunter.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.github.sytbiu.flakehunter.core.Diagnosis.Finding;
import io.github.sytbiu.flakehunter.core.Diagnosis.OrderAttempt;
import io.github.sytbiu.flakehunter.core.Diagnosis.ProbeResult;

/** Turns results into Markdown for people and maps (JSON) for programs. */
public final class Report {

	private static final int MAX_CHANGES = 25;

	private Report() {
	}

	// ---------------------------------------------------------------- diagnosis

	public static String markdown(Diagnosis d) {
		StringBuilder md = new StringBuilder();
		md.append("# flake-hunter: ").append(d.target().fullName()).append("\n\n");
		for (Finding finding : d.findings()) {
			md.append("**").append(title(finding.kind())).append(".** ").append(finding.summary()).append("\n\n");
		}
		if (d.stateDiff() != null) {
			md.append("## What is different when the test starts\n\n");
			List<StateDiff.Change> changes = d.stateDiff().changes();
			if (changes.isEmpty()) {
				md.append("No difference in static fields of the project's classes, system properties, default time zone "
						+ "and locale, threads or files in the working directory. The shared state is somewhere else: "
						+ "a library's static state, a database, a server, or a file outside the working directory.\n\n");
			}
			else {
				md.append("| What | ").append(cell(d.stateDiffLabels().get(0))).append(" | ")
					.append(cell(d.stateDiffLabels().get(1))).append(" |\n|---|---|---|\n");
				for (StateDiff.Change change : changes.subList(0, Math.min(MAX_CHANGES, changes.size()))) {
					md.append("| ").append(kindLabel(change.kind())).append(" `").append(cell(change.name())).append("` | ")
						.append(value(change.before())).append(" | ").append(value(change.after())).append(" |\n");
				}
				if (changes.size() > MAX_CHANGES) {
					md.append("\n...and ").append(changes.size() - MAX_CHANGES).append(" more (see the JSON report).\n");
				}
				md.append('\n');
			}
			md.append("Each side was captured in two separate JVMs; only differences that were the same both times are shown")
				.append(d.stateDiff().unstable() > 0 ? " (" + d.stateDiff().unstable() + " values changed between captures of the same side and were left out)" : "")
				.append(".\n\n");
			for (String note : d.stateDiff().notes()) {
				md.append("> ").append(note).append("\n\n");
			}
		}
		if (!d.cleaners().isEmpty()) {
			md.append("## A test that undoes it\n\n").append(Diagnoser.names(d.cleaners()))
				.append(" makes the test pass again when it runs between the polluter and the test.\n\n");
		}
		if (!d.fixes().isEmpty()) {
			md.append("## How to fix it\n\n");
			for (String fix : d.fixes()) {
				md.append("- ").append(fix).append('\n');
			}
			md.append('\n');
		}
		if (!d.reproduce().isEmpty()) {
			md.append("## Reproduce\n\n```sh\n");
			for (String command : d.reproduce()) {
				md.append(command).append('\n');
			}
			md.append("```\n\n");
		}
		md.append("## Evidence\n\n");
		md.append("- Alone: ").append(d.isolation().runs()).append(" runs, ").append(d.isolation().passes())
			.append(" passed, ").append(d.isolation().failures()).append(" failed");
		if (d.isolation().otherOutcomes() > 0) {
			md.append(", ").append(d.isolation().otherOutcomes()).append(" neither");
		}
		md.append(".\n");
		for (var entry : d.isolation().signatures().entrySet()) {
			md.append("  - ").append(entry.getValue()).append("× `").append(inline(entry.getKey())).append("`\n");
		}
		for (OrderAttempt attempt : d.orderAttempts()) {
			md.append("- Suite, ").append(attempt.label()).append(" (").append(attempt.testsBefore())
				.append(" tests before it): ").append(attempt.outcome());
			if (attempt.signature() != null) {
				md.append(" — `").append(inline(attempt.signature())).append('`');
			}
			md.append('\n');
		}
		if (!d.environment().isEmpty()) {
			List<String> same = new ArrayList<>();
			for (ProbeResult probe : d.environment()) {
				if (probe.differs()) {
					md.append("- ").append(probe.probe().name()).append(" (").append(probe.probe().why()).append("): different result in ")
						.append(probe.differing()).append(" of ").append(probe.runs()).append(" runs");
					if (probe.signature() != null) {
						md.append(" — `").append(inline(probe.signature())).append('`');
					}
					md.append('\n');
				}
				else {
					same.add(probe.probe().name());
				}
			}
			if (!same.isEmpty()) {
				md.append("- Same result as by default under: ").append(String.join(", ", same)).append('\n');
			}
		}
		if (d.polluters() != null) {
			md.append("- Polluter checked again ").append(d.polluters().checks()).append(" times: failed ")
				.append(d.polluters().confirmed()).append(" times");
			if (d.polluters().signature() != null) {
				md.append(" — `").append(inline(d.polluters().signature())).append('`');
			}
			md.append('\n');
		}
		if (d.stateSetters() != null) {
			md.append("- State-setter checked again ").append(d.stateSetters().checks()).append(" times: passed ")
				.append(d.stateSetters().confirmed()).append(" times\n");
		}
		md.append("- ").append(d.runs()).append(" test JVMs started.\n");
		for (String note : d.notes()) {
			md.append("- ").append(note).append('\n');
		}
		if (d.stoppedEarly() != null) {
			md.append("\n> ").append(d.stoppedEarly()).append('\n');
		}
		return md.toString();
	}

	public static Map<String, Object> map(Diagnosis d) {
		Map<String, Object> out = new LinkedHashMap<>();
		out.put("test", test(d.target()));
		List<Object> findings = new ArrayList<>();
		for (Finding finding : d.findings()) {
			findings.add(ordered("kind", finding.kind().name(), "summary", finding.summary()));
		}
		out.put("findings", findings);
		out.put("alone", ordered("runs", d.isolation().runs(), "passed", d.isolation().passes(), "failed",
				d.isolation().failures(), "other", d.isolation().otherOutcomes(), "signatures", d.isolation().signatures()));
		List<Object> attempts = new ArrayList<>();
		for (OrderAttempt attempt : d.orderAttempts()) {
			attempts.add(ordered("order", attempt.label(), "tests_before", attempt.testsBefore(), "outcome",
					attempt.outcome().name(), "signature", attempt.signature()));
		}
		out.put("suite_orders", attempts);
		if (d.polluters() != null) {
			out.put("polluters", culprits(d.polluters()));
		}
		if (d.stateSetters() != null) {
			out.put("state_setters", culprits(d.stateSetters()));
		}
		out.put("cleaners", tests(d.cleaners()));
		if (d.stateDiff() != null) {
			List<Object> changes = new ArrayList<>();
			for (StateDiff.Change change : d.stateDiff().changes()) {
				changes.add(ordered("kind", change.kind(), "name", change.name(), "before", change.before(), "after",
						change.after()));
			}
			out.put("state_diff", ordered("before", d.stateDiffLabels().get(0), "after", d.stateDiffLabels().get(1),
					"changes", changes, "unstable_values_left_out", d.stateDiff().unstable(), "notes", d.stateDiff().notes()));
		}
		List<Object> env = new ArrayList<>();
		for (ProbeResult probe : d.environment()) {
			env.add(ordered("setting", probe.probe().name(), "jvm_args", probe.probe().jvmArgs(), "runs", probe.runs(),
					"different_result", probe.differing(), "signature", probe.signature()));
		}
		out.put("environment", env);
		out.put("fixes", d.fixes());
		out.put("reproduce", d.reproduce());
		out.put("test_jvms_started", d.runs());
		out.put("stopped_early", d.stoppedEarly());
		out.put("notes", d.notes());
		return out;
	}

	private static Map<String, Object> culprits(Diagnosis.Culprits c) {
		return ordered("tests", tests(c.tests()), "checked_again", c.checks(), "confirmed", c.confirmed(), "signature",
				c.signature());
	}

	// ---------------------------------------------------------------- scan

	public static String markdown(Scanner.Result r) {
		StringBuilder md = new StringBuilder("# flake-hunter scan\n\n");
		md.append("Ran ").append(r.testsRun()).append(" tests in ").append(r.orders().size()).append(" orders: ")
			.append(String.join("; ", r.orders())).append(".\n\n");
		if (r.suspects().isEmpty()) {
			md.append("**No order-dependent tests found:** every test had the same result in every order.\n\n");
		}
		else {
			md.append("## Order-dependent (").append(r.suspects().size()).append(")\n\n")
				.append("These passed in some orders and failed in others. Run `flake-hunter diagnose <test>` on each to find the "
						+ "polluter and the leaked state.\n\n");
			for (Scanner.Suspect s : r.suspects()) {
				md.append("- `").append(s.test().fullName()).append("`: ").append(statuses(s.outcomes()));
				if (s.signature() != null) {
					md.append(" — `").append(inline(s.signature())).append('`');
				}
				md.append('\n');
			}
			md.append('\n');
		}
		if (!r.alwaysFailing().isEmpty()) {
			md.append("## Failed in every order (").append(r.alwaysFailing().size()).append(")\n\n");
			for (Scanner.Suspect s : r.alwaysFailing()) {
				md.append("- `").append(s.test().fullName()).append('`');
				if (Boolean.TRUE.equals(s.passesAlone())) {
					md.append(": **passes alone**, so a test that always runs before it breaks it; diagnose it");
				}
				else if (Boolean.FALSE.equals(s.passesAlone())) {
					md.append(": fails alone too");
				}
				if (s.signature() != null) {
					md.append(" — `").append(inline(s.signature())).append('`');
				}
				md.append('\n');
			}
			md.append('\n');
		}
		md.append(r.runs()).append(" test JVMs started.\n");
		if (r.stoppedEarly() != null) {
			md.append("\n> ").append(r.stoppedEarly()).append('\n');
		}
		return md.toString();
	}

	public static Map<String, Object> map(Scanner.Result r) {
		List<Object> suspects = new ArrayList<>();
		for (Scanner.Suspect s : r.suspects()) {
			suspects.add(suspect(s));
		}
		List<Object> failing = new ArrayList<>();
		for (Scanner.Suspect s : r.alwaysFailing()) {
			failing.add(suspect(s));
		}
		return ordered("orders", r.orders(), "order_dependent", suspects, "failed_in_every_order", failing, "tests",
				r.testsRun(), "test_jvms_started", r.runs(), "stopped_early", r.stoppedEarly());
	}

	private static Map<String, Object> suspect(Scanner.Suspect s) {
		List<String> statuses = new ArrayList<>();
		s.outcomes().forEach(o -> statuses.add(o.name()));
		return ordered("test", test(s.test()), "outcomes", statuses, "signature", s.signature(), "passes_alone",
				s.passesAlone());
	}

	private static String statuses(List<Outcome.Status> outcomes) {
		List<String> parts = new ArrayList<>();
		for (Outcome.Status status : outcomes) {
			parts.add(status == Outcome.Status.PASSED ? "pass" : status == Outcome.Status.FAILED ? "FAIL" : status.name().toLowerCase());
		}
		return String.join(", ", parts);
	}

	// ---------------------------------------------------------------- single run

	public static String markdown(Trial trial) {
		StringBuilder md = new StringBuilder("# flake-hunter run\n\n");
		if (!trial.ranAsRequested()) {
			md.append("> JUnit did not run the tests in the requested order (a class may have its own @TestMethodOrder, "
					+ "or tests of one class were split up). The order below is the one that ran.\n\n");
		}
		int i = 1;
		List<TestId> shown = new ArrayList<>(trial.started());
		for (TestId test : trial.requested()) {
			if (!shown.contains(test)) {
				shown.add(test);
			}
		}
		for (TestId test : shown) {
			Outcome outcome = trial.outcome(test);
			md.append(i++).append(". `").append(test.fullName()).append("`: ").append(outcome.status());
			if (outcome.failed()) {
				md.append(" — `").append(inline(outcome.signature())).append('`');
			}
			md.append('\n');
		}
		if (trial.jvmProblem() != null) {
			md.append("\n> ").append(trial.jvmProblem().replace("\n", "\n> ")).append('\n');
		}
		return md.toString();
	}

	public static Map<String, Object> map(Trial trial) {
		List<Object> results = new ArrayList<>();
		for (TestId test : trial.requested()) {
			Outcome o = trial.outcome(test);
			results.add(ordered("test", test(test), "status", o.status().name(), "millis", o.millis(), "exception",
					o.exceptionType().isEmpty() ? null : o.exceptionType(), "message", o.message().isEmpty() ? null : o.message()));
		}
		List<String> started = new ArrayList<>();
		trial.started().forEach(t -> started.add(t.fullName()));
		return ordered("ran_as_requested", trial.ranAsRequested(), "order_that_ran", started, "results", results,
				"problem", trial.jvmProblem());
	}

	// ---------------------------------------------------------------- helpers

	static Map<String, Object> test(TestId test) {
		return ordered("name", test.fullName(), "class", test.className(), "method", test.methodName(), "parameter_types",
				test.parameterTypes(), "unique_id", test.uniqueId());
	}

	private static List<Object> tests(List<TestId> tests) {
		List<Object> out = new ArrayList<>();
		tests.forEach(t -> out.add(test(t)));
		return out;
	}

	static Map<String, Object> ordered(Object... pairs) {
		Map<String, Object> out = new LinkedHashMap<>();
		for (int i = 0; i < pairs.length; i += 2) {
			out.put((String) pairs[i], pairs[i + 1]);
		}
		return out;
	}

	private static String title(Diagnosis.Kind kind) {
		return switch (kind) {
			case ORDER_DEPENDENT -> "Order-dependent";
			case NEEDS_OTHER_TEST -> "Depends on another test";
			case ENVIRONMENT_DEPENDENT -> "Depends on time zone or locale";
			case NON_DETERMINISTIC -> "Flaky on its own";
			case ALWAYS_FAILS -> "Always fails";
			case NOT_REPRODUCED -> "Not reproduced";
			case NOT_RUNNABLE -> "Did not run";
		};
	}

	private static String kindLabel(String kind) {
		return switch (kind) {
			case "STATIC" -> "static field";
			case "PROPERTY" -> "system property";
			case "TIMEZONE" -> "default time zone";
			case "LOCALE" -> "default locale";
			case "THREAD" -> "thread";
			case "FILE" -> "file";
			default -> kind.toLowerCase();
		};
	}

	private static String value(String value) {
		return value == null ? "*(none)*" : "`" + cell(value) + "`";
	}

	private static String cell(String text) {
		return text.replace("|", "\\|").replace("`", "'").replace("\n", " ");
	}

	private static String inline(String text) {
		return text.replace("`", "'").replace("\n", " ");
	}

}

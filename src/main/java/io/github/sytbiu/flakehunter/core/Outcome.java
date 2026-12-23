package io.github.sytbiu.flakehunter.core;

/**
 * What happened to one test in one run.
 *
 * @param status the result
 * @param millis how long the test took
 * @param exceptionType class of the failure, empty when it passed
 * @param message failure message, or skip reason
 * @param stack first lines of the stack trace
 */
public record Outcome(Status status, long millis, String exceptionType, String message, String stack) {

	public enum Status {
		PASSED, FAILED, ABORTED, SKIPPED,
		/** The JVM ended or was stopped before the test ran or finished. */
		NOT_RUN, TIMED_OUT
	}

	public static Outcome of(Status status) {
		return new Outcome(status, 0, "", "", "");
	}

	public boolean passed() {
		return status == Status.PASSED;
	}

	public boolean failed() {
		return status == Status.FAILED;
	}

	/** Exception type and the first line of its message, which groups failures with the same cause. */
	public String signature() {
		if (status != Status.FAILED) {
			return status.name();
		}
		String type = exceptionType == null || exceptionType.isEmpty() ? "failure" : exceptionType;
		String first = message == null ? "" : message.lines().findFirst().orElse("").strip();
		if (first.length() > 140) {
			first = first.substring(0, 140) + "...";
		}
		return first.isEmpty() || "null".equals(first) ? type : type + ": " + first;
	}

}

package io.github.sytbiu.flakehunter.harness;

import java.lang.instrument.Instrumentation;

/** Java agent entry point. It only keeps the {@link Instrumentation} so the harness can list loaded classes. */
public final class HarnessAgent {

	private static volatile Instrumentation instrumentation;

	private HarnessAgent() {
	}

	public static void premain(String args, Instrumentation inst) {
		instrumentation = inst;
	}

	static Instrumentation instrumentation() {
		return instrumentation;
	}

}

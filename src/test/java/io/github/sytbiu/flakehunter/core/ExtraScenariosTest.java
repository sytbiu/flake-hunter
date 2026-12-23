package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.sytbiu.flakehunter.Fixtures;
import io.github.sytbiu.flakehunter.core.Diagnosis.Kind;

/** System properties, the default time zone, leaked threads, nested classes and plain randomness. */
class ExtraScenariosTest {

	@TempDir
	static Path work;

	static Path classes;

	@BeforeAll
	static void compile() throws Exception {
		classes = Fixtures.compile(work.resolve("classes"), Fixtures.extraSources());
	}

	private static Diagnosis diagnose(String test, List<String> jvmArgs) throws Exception {
		try (Session session = Fixtures.open(work, classes, jvmArgs)) {
			TestId target = TargetResolver.resolve(test, session.tests());
			Diagnoser.Options options = new Diagnoser.Options(4, 2, 42L, false, false, true, 2, 400);
			return new Diagnoser(session.runner(), options, m -> {
			}, tests -> "run").diagnose(target, session.tests());
		}
	}

	private static StateDiff.Change only(Diagnosis d) {
		assertEquals(1, d.stateDiff().changes().size(), d.stateDiff().changes().toString());
		return d.stateDiff().changes().get(0);
	}

	@Test
	void systemProperty() throws Exception {
		Diagnosis d = diagnose("RegionTest#defaultRegionIsUs", List.of());
		assertEquals(Kind.ORDER_DEPENDENT, d.findings().get(0).kind());
		assertEquals("PropertyPolluterTest#setsRegion", d.polluters().tests().get(0).shortName());
		assertEquals(new StateDiff.Change("PROPERTY", "shop.region", null, "eu"), only(d));
	}

	@Test
	void defaultTimeZone() throws Exception {
		Diagnosis d = diagnose("ZoneVictimTest#zoneIsNotTokyo", List.of("-Duser.timezone=UTC"));
		assertEquals("ZonePolluterTest#switchesToTokyo", d.polluters().tests().get(0).shortName());
		assertEquals(new StateDiff.Change("TIMEZONE", "default", "UTC", "Asia/Tokyo"), only(d));
	}

	@Test
	void leakedThread() throws Exception {
		Diagnosis d = diagnose("WorkerVictimTest#noWorkerRunning", List.of());
		assertEquals("WorkerLeakTest#startsWorker", d.polluters().tests().get(0).shortName());
		assertEquals(new StateDiff.Change("THREAD", "report-worker", null, "alive"), only(d));
	}

	@Test
	void flakyOnItsOwn() throws Exception {
		Path counter = work.resolve("counter.txt");
		Diagnosis d = diagnose("AlternatingTest#failsEveryOtherRun", List.of("-Dfixture.counter=" + counter));
		assertEquals(Kind.NON_DETERMINISTIC, d.findings().get(0).kind());
		assertEquals(4, d.isolation().runs());
		assertEquals(2, d.isolation().failures());
		assertTrue(d.orderAttempts().isEmpty(), "order search is pointless when it fails alone");
	}

	@Test
	void nestedClassesAreFoundAndRun() throws Exception {
		try (Session session = Fixtures.open(work, classes, List.of())) {
			TestId inner = TargetResolver.resolve("NestingTest.Inner#inner", session.tests());
			assertEquals("fixture.NestingTest$Inner", inner.className());
			Trial trial = session.runner().run(List.of(inner));
			assertTrue(trial.passed(inner));
		}
	}

}

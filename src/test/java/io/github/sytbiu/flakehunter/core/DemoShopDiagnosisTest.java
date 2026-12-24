package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.sytbiu.flakehunter.Fixtures;
import io.github.sytbiu.flakehunter.core.Diagnosis.Kind;

/** End to end on examples/demo-shop: real test JVMs, real JUnit. */
class DemoShopDiagnosisTest {

	@TempDir
	static Path work;

	static Path classes;

	@BeforeAll
	static void compile() throws Exception {
		classes = Fixtures.compile(work.resolve("classes"), Fixtures.demoSources());
	}

	private static Diagnosis diagnose(String test, boolean environment) throws Exception {
		return diagnose(test, environment, classes);
	}

	private static Diagnosis diagnose(String test, boolean environment, Path classes) throws Exception {
		try (Session session = Fixtures.open(work, classes, List.of())) {
			TestId target = TargetResolver.resolve(test, session.tests());
			Diagnoser.Options options = new Diagnoser.Options(3, 4, 42L, environment, true, true, 2, 400);
			return new Diagnoser(session.runner(), options, m -> {
			}, tests -> "run " + tests).diagnose(target, session.tests());
		}
	}

	private static Set<String> names(List<TestId> tests) {
		return tests.stream().map(TestId::shortName).collect(Collectors.toSet());
	}

	@Test
	void findsThePolluterTheChangedFieldAndTheCleaner() throws Exception {
		Diagnosis d = diagnose("CheckoutTest#rejectsHugeOrders", false);
		assertEquals(Kind.ORDER_DEPENDENT, d.findings().get(0).kind(), d.findings().toString());
		assertEquals(Set.of("BulkOrderTest#wholesaleCustomersBuyMore"), names(d.polluters().tests()));
		assertEquals(2, d.polluters().confirmed());
		assertNotNull(d.stateDiff());
		assertEquals(List.of(new StateDiff.Change("STATIC", "demo.shop.Settings.maxItemsPerOrder", "10", "100")),
				d.stateDiff().changes());
		assertEquals(Set.of("SettingsResetTest#defaultsCanBeRestored"), names(d.cleaners()));
		assertTrue(d.isolation().passes() == d.isolation().runs());
		assertEquals(null, d.stoppedEarly());
	}

	/** macOS keeps temp files under /var, a link to /private/var; the JVM reports the real path. */
	@Test
	void findsStaticFieldsWhenTheClassesAreReachedThroughALink() throws Exception {
		Path link = work.resolve("linked-classes");
		try {
			java.nio.file.Files.createSymbolicLink(link, classes);
		}
		catch (UnsupportedOperationException | java.io.IOException e) {
			org.junit.jupiter.api.Assumptions.abort("cannot create symbolic links here: " + e);
		}
		Diagnosis d = diagnose("CheckoutTest#rejectsHugeOrders", false, link);
		assertEquals(List.of(new StateDiff.Change("STATIC", "demo.shop.Settings.maxItemsPerOrder", "10", "100")),
				d.stateDiff().changes());
	}

	@Test
	void findsTheTestAnotherTestDependsOn() throws Exception {
		Diagnosis d = diagnose("DiscountTest#vipGetsAQuarterOff", false);
		assertEquals(Kind.NEEDS_OTHER_TEST, d.findings().get(0).kind(), d.findings().toString());
		assertEquals(Set.of("DiscountTest#loadsCodes"), names(d.stateSetters().tests()));
		StateDiff.Change change = d.stateDiff().changes().get(0);
		assertEquals("demo.shop.Discounts.CODES", change.name());
		assertEquals("HashMap(size=0)", change.before());
		assertEquals("HashMap(size=2)[\"VIP\"=25, \"WELCOME10\"=10]", change.after());
	}

	@Test
	void findsLocaleSensitivity() throws Exception {
		Diagnosis d = diagnose("FormattingTest#formatsCents", true);
		assertTrue(d.has(Kind.ENVIRONMENT_DEPENDENT), d.findings().toString());
		Set<String> differing = d.environment().stream().filter(Diagnosis.ProbeResult::differs)
			.map(p -> p.probe().name()).collect(Collectors.toSet());
		assertTrue(differing.contains("locale=de-DE"), differing.toString());
		assertTrue(differing.contains("locale=ar-SA"), differing.toString());
		assertFalse(differing.stream().anyMatch(name -> name.startsWith("timezone=")), differing.toString());
		assertEquals(null, d.polluters());
	}

	@Test
	void findsTheTurkishI() throws Exception {
		Diagnosis d = diagnose("FormattingTest#slugsAreLowercase", true);
		Set<String> differing = d.environment().stream().filter(Diagnosis.ProbeResult::differs)
			.map(p -> p.probe().name()).collect(Collectors.toSet());
		assertEquals(Set.of("locale=tr-TR"), differing);
	}

	@Test
	void findsTimeZoneSensitivity() throws Exception {
		Diagnosis d = diagnose("FormattingTest#invoiceIsDueInThirtyDays", true);
		Set<String> differing = d.environment().stream().filter(Diagnosis.ProbeResult::differs)
			.map(p -> p.probe().name()).collect(Collectors.toSet());
		// UTC+14 or UTC-12 is on another date than UTC at any time of day; which one depends on the hour.
		assertTrue(differing.contains("timezone=Pacific/Kiritimati") || differing.contains("timezone=Etc/GMT+12"),
				differing.toString());
		assertFalse(differing.stream().anyMatch(name -> name.startsWith("locale=")), differing.toString());
	}

	@Test
	void scanFindsOnlyRealOrderDependentTests() throws Exception {
		try (Session session = Fixtures.open(work, classes, List.of())) {
			Scanner.Result result = Scanner.scan(session.runner(), session.tests(), 4, 42L, m -> {
			});
			Set<String> found = result.suspects().stream().map(s -> s.test().shortName()).collect(Collectors.toSet());
			Set<String> possible = Set.of("CheckoutTest#rejectsHugeOrders", "CheckoutTest#addsUpTheCart",
					"CheckoutTest#emptyCartIsFree", "DiscountTest#vipGetsAQuarterOff");
			assertFalse(found.isEmpty());
			assertTrue(possible.containsAll(found), found.toString());
		}
	}

	@Test
	void runsTestsInTheRequestedOrder() throws Exception {
		try (Session session = Fixtures.open(work, classes, List.of())) {
			TestId euro = TargetResolver.resolve("EuroStoreTest#pricesInEuros", session.tests());
			TestId total = TargetResolver.resolve("CheckoutTest#addsUpTheCart", session.tests());
			Trial polluted = session.runner().run(List.of(euro, total));
			assertTrue(polluted.ranAsRequested());
			assertTrue(polluted.failed(total));
			Trial clean = session.runner().run(List.of(total, euro));
			assertEquals(List.of(total, euro), clean.started());
			assertTrue(clean.passed(total));
		}
	}

}

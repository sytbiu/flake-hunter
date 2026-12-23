package io.github.sytbiu.flakehunter.project;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

class TestFilterTest {

	private static boolean matches(String regex, String className) {
		return Pattern.compile(regex).matcher(className).matches();
	}

	@Test
	void surefireDefaults() {
		String include = TestFilter.SUREFIRE_DEFAULTS.include();
		String exclude = TestFilter.SUREFIRE_DEFAULTS.exclude();
		for (String name : List.of("a.b.FooTest", "FooTest", "a.TestFoo", "a.FooTests", "a.FooTestCase")) {
			assertTrue(matches(include, name), name);
		}
		for (String name : List.of("a.b.Foo", "a.FooIT", "a.Testing.Foo", "a.FooTestHelper")) {
			assertFalse(matches(include, name), name);
		}
		assertTrue(matches(exclude, "a.FooTest$Inner"));
		assertFalse(matches(exclude, "a.FooTest"));
	}

	@Test
	void antPatternsBecomeClassNameRegexes() {
		String regex = TestFilter.antToRegex(List.of("**/*Test.java", "com/shop/**/Check*.class", "org/x/Exact.java"));
		assertTrue(matches(regex, "a.b.FooTest"));
		assertTrue(matches(regex, "FooTest"));
		assertTrue(matches(regex, "com.shop.CheckoutSpec"));
		assertTrue(matches(regex, "com.shop.deep.CheckoutSpec"));
		assertTrue(matches(regex, "org.x.Exact"));
		assertFalse(matches(regex, "org.y.Exact"));
		assertFalse(matches(regex, "com.other.CheckoutSpec"));
		assertFalse(matches(regex, "a.FooTestHelper"));
	}

	@Test
	void regexPatternsAreNotGuessed() {
		assertNull(TestFilter.antToRegex(List.of("%regex[.*Foo.*]")));
	}

}

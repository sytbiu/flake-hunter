package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

class HelpersTest {

	@Test
	void trims() {
		assertEquals("a", " a ".trim());
	}

	@Test
	void joins() {
		assertEquals("a,b", String.join(",", "a", "b"));
	}

	@ParameterizedTest
	@ValueSource(ints = { 1, 2, 3 })
	void positive(int n) {
		assertTrue(n > 0);
	}

	@Test
	void repeats() {
		assertEquals("abab", "ab".repeat(2));
	}

}

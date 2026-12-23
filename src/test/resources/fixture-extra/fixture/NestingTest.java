package fixture;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

class NestingTest {

	@Test
	void outer() {
		assertTrue(true);
	}

	@Nested
	class Inner {

		@Test
		void inner() {
			assertTrue(true);
		}

	}

}

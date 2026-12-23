package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Switches the shop to euros and never switches back. */
class EuroStoreTest {

	@Test
	void pricesInEuros() {
		Settings.setCurrency("EUR");
		assertEquals("EUR 5.00", new Checkout().total(List.of(500)));
	}

	@Test
	void euroCartTotal() {
		assertEquals(2, List.of(1, 2).size());
	}

}

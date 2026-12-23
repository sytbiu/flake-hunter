package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;

import org.junit.jupiter.api.Test;

class CheckoutTest {

	@Test
	void addsUpTheCart() {
		assertEquals("USD 12.50", new Checkout().total(List.of(1000, 250)));
	}

	@Test
	void rejectsHugeOrders() {
		assertThrows(IllegalArgumentException.class, () -> new Checkout().total(List.of(1, 1, 1, 1, 1, 1, 1, 1, 1, 1, 1)));
	}

	@Test
	void emptyCartIsFree() {
		assertEquals("USD 0.00", new Checkout().total(List.of()));
	}

}

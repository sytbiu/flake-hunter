package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Raises the item limit for itself and leaves it raised. */
class BulkOrderTest {

	@Test
	void wholesaleCustomersBuyMore() {
		Settings.setMaxItemsPerOrder(100);
		assertEquals(100, Settings.maxItemsPerOrder());
	}

}

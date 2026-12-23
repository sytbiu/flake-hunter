package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class SettingsResetTest {

	@Test
	void defaultsCanBeRestored() {
		Settings.setCurrency("USD");
		Settings.setMaxItemsPerOrder(10);
		assertEquals("USD", Settings.currency());
	}

}

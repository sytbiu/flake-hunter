package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;

import org.junit.jupiter.api.Test;

class DiscountTest {

	@Test
	void loadsCodes() {
		Discounts.load(Map.of("WELCOME10", 10, "VIP", 25));
		assertEquals(10, Discounts.percentOff("WELCOME10"));
	}

	/** Only works if loadsCodes ran first. */
	@Test
	void vipGetsAQuarterOff() {
		assertEquals(25, Discounts.percentOff("VIP"));
	}

}

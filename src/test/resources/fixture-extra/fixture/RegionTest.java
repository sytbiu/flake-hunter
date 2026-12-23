package fixture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class RegionTest {

	@Test
	void defaultRegionIsUs() {
		assertEquals("us", System.getProperty("shop.region", "us"));
	}

}

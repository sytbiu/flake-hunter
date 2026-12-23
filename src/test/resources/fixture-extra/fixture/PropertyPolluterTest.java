package fixture;

import org.junit.jupiter.api.Test;

class PropertyPolluterTest {

	@Test
	void setsRegion() {
		System.setProperty("shop.region", "eu");
	}

}

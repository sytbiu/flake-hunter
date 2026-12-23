package fixture;

import java.util.TimeZone;

import org.junit.jupiter.api.Test;

class ZonePolluterTest {

	@Test
	void switchesToTokyo() {
		TimeZone.setDefault(TimeZone.getTimeZone("Asia/Tokyo"));
	}

}

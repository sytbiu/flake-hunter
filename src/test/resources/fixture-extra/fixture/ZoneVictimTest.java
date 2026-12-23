package fixture;

import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.util.TimeZone;

import org.junit.jupiter.api.Test;

class ZoneVictimTest {

	@Test
	void zoneIsNotTokyo() {
		assertNotEquals("Asia/Tokyo", TimeZone.getDefault().getID());
	}

}

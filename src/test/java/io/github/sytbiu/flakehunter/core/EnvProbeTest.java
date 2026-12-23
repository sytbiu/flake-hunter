package io.github.sytbiu.flakehunter.core;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import org.junit.jupiter.api.Test;

class EnvProbeTest {

	@Test
	void lateNightZoneIsReallyLateAtNight() {
		for (int hour = 0; hour < 24; hour++) {
			Instant now = Instant.parse(String.format("2026-12-23T%02d:30:00Z", hour));
			EnvProbe probe = EnvProbe.lateNight(now);
			String zone = probe.jvmArgs().get(0).substring("-Duser.timezone=".length());
			assertEquals(23, ZonedDateTime.ofInstant(now, ZoneId.of(zone)).getHour(), zone);
		}
	}

	@Test
	void datelineZonesDisagreeWithUtcOnTheDate() {
		// For any hour, at least one of UTC+14 and UTC-12 is on another date than UTC.
		for (int hour = 0; hour < 24; hour++) {
			Instant now = Instant.parse(String.format("2026-12-23T%02d:00:00Z", hour));
			var utc = ZonedDateTime.ofInstant(now, ZoneId.of("UTC")).toLocalDate();
			var ahead = ZonedDateTime.ofInstant(now, ZoneId.of("Pacific/Kiritimati")).toLocalDate();
			var behind = ZonedDateTime.ofInstant(now, ZoneId.of("Etc/GMT+12")).toLocalDate();
			assertEquals(true, !ahead.equals(utc) || !behind.equals(utc), "hour " + hour);
		}
	}

}

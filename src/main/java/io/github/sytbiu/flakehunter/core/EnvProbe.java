package io.github.sytbiu.flakehunter.core;

import java.time.Instant;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;

/**
 * A JVM setting that commonly differs between a developer's machine and CI.
 *
 * @param name short name, e.g. {@code timezone=Pacific/Kiritimati}
 * @param why why this setting is worth trying
 * @param jvmArgs the arguments that apply it
 */
public record EnvProbe(String name, String why, List<String> jvmArgs) {

	public static List<EnvProbe> defaults(Instant now) {
		List<EnvProbe> probes = new ArrayList<>();
		probes.add(timeZone("UTC", "the usual time zone on CI machines"));
		probes.add(timeZone("America/New_York", "a zone with daylight saving time, behind UTC"));
		probes.add(timeZone("Asia/Kolkata", "a half-hour offset (UTC+5:30)"));
		probes.add(timeZone("Pacific/Kiritimati", "UTC+14: today's date here is often a day ahead of UTC"));
		probes.add(timeZone("Etc/GMT+12", "UTC-12: today's date here is often a day behind UTC"));
		EnvProbe lateNight = lateNight(now);
		if (lateNight != null) {
			probes.add(lateNight);
		}
		probes.add(locale("tr", "TR", "Turkish: \"TITLE\".toLowerCase() gives a dotless i, and numbers use a decimal comma"));
		probes.add(locale("de", "DE", "German: numbers use a decimal comma (1,5)"));
		probes.add(locale("ar", "SA", "Arabic: numbers may be written with Arabic-Indic digits"));
		return probes;
	}

	static EnvProbe timeZone(String zone, String why) {
		return new EnvProbe("timezone=" + zone, why, List.of("-Duser.timezone=" + zone));
	}

	static EnvProbe locale(String language, String country, String why) {
		return new EnvProbe("locale=" + language + "-" + country, why,
				List.of("-Duser.language=" + language, "-Duser.country=" + country));
	}

	/** A whole-hour zone where it is currently between 23:00 and midnight, for tests that break near midnight. */
	static EnvProbe lateNight(Instant now) {
		int utcHour = ZonedDateTime.ofInstant(now, ZoneOffset.UTC).getHour();
		for (int offset = -12; offset <= 14; offset++) {
			if (Math.floorMod(utcHour + offset, 24) == 23) {
				// Etc/GMT zones have inverted signs: Etc/GMT-3 is UTC+3.
				String zone = offset == 0 ? "UTC" : "Etc/GMT" + (offset > 0 ? "-" : "+") + Math.abs(offset);
				return new EnvProbe("timezone=" + zone, "it is between 23:00 and midnight there right now", List.of("-Duser.timezone=" + zone));
			}
		}
		return null;
	}

}

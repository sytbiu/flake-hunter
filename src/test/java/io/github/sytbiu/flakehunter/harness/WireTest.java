package io.github.sytbiu.flakehunter.harness;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class WireTest {

	@Test
	void roundTripsAwkwardText() {
		List<String> fields = Arrays.asList("plain", "tab\there", "line\nbreak\r\n", "back\\slash", "", null, "\\0", "\\t");
		String line = Wire.line(fields.toArray(String[]::new));
		assertEquals(-1, line.indexOf('\n'));
		assertEquals(fields, Wire.split(line));
	}

}

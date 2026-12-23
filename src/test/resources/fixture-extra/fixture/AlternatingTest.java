package fixture;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** Fails on every other run, using a counter file, to stand in for a timing-dependent test. */
class AlternatingTest {

	@Test
	void failsEveryOtherRun() throws Exception {
		Path counter = Path.of(System.getProperty("fixture.counter"));
		int n = Files.exists(counter) ? Integer.parseInt(Files.readString(counter).trim()) : 0;
		Files.writeString(counter, Integer.toString(n + 1));
		assertEquals(0, n % 2, "odd run");
	}

}

package fixture;

import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.Test;

class WorkerVictimTest {

	@Test
	void noWorkerRunning() {
		boolean running = Thread.getAllStackTraces().keySet().stream().anyMatch(t -> t.getName().equals("report-worker"));
		assertFalse(running, "report-worker is still running");
	}

}

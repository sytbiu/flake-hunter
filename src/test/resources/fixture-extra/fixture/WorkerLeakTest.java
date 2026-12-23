package fixture;

import org.junit.jupiter.api.Test;

class WorkerLeakTest {

	@Test
	void startsWorker() {
		Thread worker = new Thread(() -> {
			try {
				Thread.sleep(Long.MAX_VALUE);
			}
			catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}, "report-worker");
		worker.start();
	}

}

package demo.shop;

import java.time.LocalDate;

/** Invoice dates. */
public final class Invoices {

	private Invoices() {
	}

	/** Payment is due 30 days from today, in the JVM's default time zone. */
	public static LocalDate dueDate() {
		return LocalDate.now().plusDays(30);
	}

}

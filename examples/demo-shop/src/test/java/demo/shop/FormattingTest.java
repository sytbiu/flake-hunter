package demo.shop;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.LocalDate;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

class FormattingTest {

	@Test
	void formatsCents() {
		assertEquals("12.50", PriceFormat.cents(1250));
	}

	@Test
	void slugsAreLowercase() {
		assertEquals("big-iron-pan", Slugs.slug("Big IRON Pan"));
	}

	@Test
	void invoiceIsDueInThirtyDays() {
		// Written on a server that runs in UTC.
		assertEquals(LocalDate.now(ZoneOffset.UTC).plusDays(30), Invoices.dueDate());
	}

}

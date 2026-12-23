package demo.shop;

/** Formats prices. */
public final class PriceFormat {

	private PriceFormat() {
	}

	/** 1250 -> "12.50". Uses the default locale, so it prints "12,50" in Germany. */
	public static String cents(long cents) {
		return String.format("%.2f", cents / 100.0);
	}

}

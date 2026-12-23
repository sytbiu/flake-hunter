package demo.shop;

/** Shop-wide settings. Static and mutable, which is what makes some of the tests flaky. */
public final class Settings {

	private static String currency = "USD";

	private static int maxItemsPerOrder = 10;

	private Settings() {
	}

	public static String currency() {
		return currency;
	}

	public static void setCurrency(String value) {
		currency = value;
	}

	public static int maxItemsPerOrder() {
		return maxItemsPerOrder;
	}

	public static void setMaxItemsPerOrder(int value) {
		maxItemsPerOrder = value;
	}

}

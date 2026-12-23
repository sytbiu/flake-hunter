package demo.shop;

import java.util.HashMap;
import java.util.Map;

/** Discount codes, loaded once and kept in a static map. */
public final class Discounts {

	private static final Map<String, Integer> CODES = new HashMap<>();

	private Discounts() {
	}

	public static void load(Map<String, Integer> codes) {
		CODES.putAll(codes);
	}

	public static int percentOff(String code) {
		Integer percent = CODES.get(code);
		if (percent == null) {
			throw new IllegalArgumentException("Unknown code " + code);
		}
		return percent;
	}

}

package demo.shop;

import java.util.List;

/** Adds up a cart. */
public final class Checkout {

	public String total(List<Integer> pricesInCents) {
		if (pricesInCents.size() > Settings.maxItemsPerOrder()) {
			throw new IllegalArgumentException("Too many items");
		}
		long sum = 0;
		for (int price : pricesInCents) {
			sum += price;
		}
		return Settings.currency() + " " + PriceFormat.cents(sum);
	}

}

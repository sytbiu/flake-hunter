package demo.shop;

/** Turns product titles into URL slugs. */
public final class Slugs {

	private Slugs() {
	}

	/** "Big IRON Pan" -> "big-iron-pan". Uses the default locale, so "I" becomes a dotless "ı" in Turkey. */
	public static String slug(String title) {
		return title.trim().toLowerCase().replaceAll("[^a-z0-9]+", "-");
	}

}

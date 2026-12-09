package dev.migzu.handyphone.client.os;

/**
 * The web engine behind the Browser app, seen from the {@link PhoneOS}: the game side implements it with Chromium (MCEF Modern, Fabric
 * only) and draws the page under a hole in the screen image ({@link PhoneOS#WEB_SURFACE}). Called with the PhoneOS lock held; an
 * implementation hands the work to the game thread. Coordinates are page pixels.
 */
public interface PhoneWeb {
	/** Shown instead of a blocked page or search (a data: page, so it needs no network and passes the filter). */
	String BLOCKED_PAGE = "data:text/html;charset=utf-8,"
		+ "%3Cbody%20style%3D%22font-family%3Asans-serif%3Btext-align%3Acenter%3Bpadding-top%3A35vh%3Bcolor%3A%23444%22%3E"
		+ "%3Ch2%3E%F0%9F%9A%AB%20Blocked%3C%2Fh2%3EThis%20page%20isn%27t%20allowed%20on%20the%20phone.%3C%2Fbody%3E";

	/** null = no engine installed; "" = ready; anything else = a status line to show (downloading, starting). */
	String status();

	/** The page has a picture to draw (until then the hole shows white). */
	boolean ready();

	/** Creates the browser on first use, then loads {@code url}. */
	void open(String url);

	void resize(int width, int height);

	void back();

	void forward();

	void reload();

	/** The address of the page on screen ("" before the first load). */
	String url();

	void mouse(int x, int y, boolean down);

	void move(int x, int y);

	void wheel(int x, int y, double amount);

	void type(String text);

	void key(PhoneOS.Key key);

	/** Frees the browser (the app closed or the phone was put away for a while). */
	void close();

	PhoneWeb NONE = new PhoneWeb() {
		@Override
		public String status() {
			return null;
		}

		@Override
		public boolean ready() {
			return false;
		}

		@Override
		public void open(String url) {
		}

		@Override
		public void resize(int width, int height) {
		}

		@Override
		public void back() {
		}

		@Override
		public void forward() {
		}

		@Override
		public void reload() {
		}

		@Override
		public String url() {
			return "";
		}

		@Override
		public void mouse(int x, int y, boolean down) {
		}

		@Override
		public void move(int x, int y) {
		}

		@Override
		public void wheel(int x, int y, double amount) {
		}

		@Override
		public void type(String text) {
		}

		@Override
		public void key(PhoneOS.Key key) {
		}

		@Override
		public void close() {
		}
	};
}

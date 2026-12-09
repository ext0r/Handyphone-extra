package dev.migzu.handyphone.client.os;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.net.URI;
import dev.migzu.handyphone.ContentFilter;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Browser: a real Chromium page (through {@link PhoneWeb}) above a Safari-style bar with the address and back, forward, reload and home.
 * The page is not drawn here: the screen image gets a hole and the game draws the browser texture under it. Taps, drags, the wheel
 * and typing on the page go to the engine in page pixels.
 */
final class BrowserApp extends AppContent {
	static final String HOME = "https://www.google.com/";
	/** The app that last drove the shared browser: opening another one (Browser, Shorts, TikTok) goes to its own start page. */
	private static BrowserApp driver;
	private final String home;
	private static final float BAR_H = 46f;
	private static final Color BAR = new Color(0xF2F2F7), PILL = new Color(0xE3E3E8), BLUE = new Color(0x0A84FF);

	private final Field address = new Field(512, false);
	/** The page has the keyboard (the player tapped into it). */
	private boolean pageFocus;
	private boolean started;
	private PhoneWeb web = PhoneWeb.NONE;
	/** Where the page is on the face (points) in the last drawing, and the pixel scale. */
	private float pageX, pageY, pageW, pageH, scale = 1f;
	private boolean pagePressed;

	/** A line shown above the page until the player closes it (lang key), or null. */
	private final String notice;
	private boolean noticeClosed;
	private static final float NOTICE_H = 24f;

	BrowserApp(String home) {
		this(home, null);
	}

	BrowserApp(String home, String notice) {
		this.home = home;
		this.notice = notice;
	}

	@Override
	void opened(PhoneOS os) {
		focus = null;
		pageFocus = false;
		if (driver != this) {
			driver = this;
			started = false;
		}
	}

	@Override
	boolean back(PhoneOS os) {
		if (focus != null || pageFocus) {
			focus = null;
			pageFocus = false;
			return true;
		}
		return false;
	}

	@Override
	void blur() {
		super.blur();
		pageFocus = false;
	}

	@Override
	boolean wantsKeyboard() {
		return focus != null || pageFocus;
	}

	@Override
	void typed(PhoneOS os, String text) {
		if (pageFocus) {
			web.type(text);
		} else {
			super.typed(os, text);
		}
	}

	@Override
	void key(PhoneOS os, PhoneOS.Key key) {
		if (pageFocus) {
			web.key(key);
			return;
		}
		super.key(os, key);
		if (key == PhoneOS.Key.ENTER && focus == address) {
			go(address.value());
			focus = null;
		}
	}

	@Override
	boolean smoothScroll() {
		return false;
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		boolean over = inPage(pointerX, pointerY);
		float px = over ? pointerX : pageX + pageW / 2f, py = over ? pointerY : pageY + pageH / 2f;
		web.wheel(toPageX(px), toPageY(py), amount);
	}

	@Override
	void pointerPressed(float x, float y) {
		pagePressed = inPage(x, y);
		if (pagePressed) {
			focus = null;
			pageFocus = true;
			web.move(toPageX(x), toPageY(y));
			web.mouse(toPageX(x), toPageY(y), true);
		}
	}

	@Override
	void pointerMoved(PhoneOS os, float x, float y) {
		if (pagePressed) {
			web.move(toPageX(x), toPageY(y));
		}
	}

	@Override
	void pointerLifted(PhoneOS os, float x, float y) {
		if (pagePressed) {
			pagePressed = false;
			web.mouse(toPageX(x), toPageY(y), false);
		}
	}

	@Override
	void pointerReleased() {
		if (pagePressed) {
			pagePressed = false;
			web.mouse(toPageX(pointerX), toPageY(pointerY), false);
		}
	}

	private boolean inPage(float x, float y) {
		return x >= pageX && x < pageX + pageW && y >= pageY && y < pageY + pageH;
	}

	private int toPageX(float x) {
		return Math.round((Math.max(pageX, Math.min(x, pageX + pageW)) - pageX) * scale);
	}

	private int toPageY(float y) {
		return Math.round((Math.max(pageY, Math.min(y, pageY + pageH)) - pageY) * scale);
	}

	private void go(String typed) {
		String url = toUrl(typed);
		if (ContentFilter.blockedUrl(url)) {
			web.open(PhoneWeb.BLOCKED_PAGE);
		} else if (!url.isEmpty()) {
			web.open(ContentFilter.safeSearch(url));
		}
	}


	/** What the player typed, as an address: a URL as-is (https added when missing), anything else a search. */
	static String toUrl(String typed) {
		String t = typed.trim();
		if (t.isEmpty()) {
			return "";
		}
		if (t.startsWith("http://") || t.startsWith("https://")) {
			return t;
		}
		if (!t.contains(" ") && t.contains(".") && !t.startsWith(".") && !t.endsWith(".")) {
			return "https://" + t;
		}
		return "https://www.google.com/search?q=" + URLEncoder.encode(t, StandardCharsets.UTF_8);
	}

	/** The host of an address, for the bar when it is not being edited ("www." dropped, like Safari). */
	static String host(String url) {
		try {
			String h = new URI(url).getHost();
			if (h == null) {
				return url;
			}
			return h.startsWith("www.") ? h.substring(4) : h;
		} catch (Exception e) {
			return url;
		}
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		web = os.web();
		scale = os.renderScale();
		float top = notice != null && !noticeClosed ? NOTICE_H : 0;
		pageX = x;
		pageY = y + top;
		pageW = w;
		pageH = h - BAR_H - top;
		String status = web.status();
		if (top > 0) {
			drawNotice(g, x, y, w);
		}

		if (status == null || !status.isEmpty()) {
			drawMessage(g, x, pageY, w, pageH, status);
		} else {
			if (!started) {
				started = true;
				web.open(home);
			}
			web.resize(Math.max(1, Math.round(pageW * scale)), Math.max(1, Math.round(pageH * scale)));
			if (!web.ready() || !os.webHole(g, pageX, pageY, pageW, pageH)) {
				g.setColor(Color.WHITE);
				g.fill(new Rectangle2D.Float(pageX, pageY, pageW, pageH));
			}
		}
		drawBar(g, os, x, y + h - BAR_H, w, status != null && status.isEmpty());
	}

	private void drawNotice(Graphics2D g, float x, float y, float w) {
		g.setColor(new Color(0xFFF4CC));
		g.fill(new Rectangle2D.Float(x, y, w, NOTICE_H));
		g.setColor(INK);
		g.setFont(Ui.font(Font.PLAIN, 7.2f));
		Ui.text(g, fit(g, Lang.t(notice), w - 30), x + 8, y + 15);
		boolean down = hit("notice_close", x + w - 22, y + 3, 18, 18, PhoneSound.BUTTON, () -> noticeClosed = true);
		g.setColor(down ? MUTED : INK);
		g.setFont(Ui.font(Font.BOLD, 9f));
		Ui.centered(g, "×", x + w - 13, y + 15.5f);
	}

	private void drawMessage(Graphics2D g, float x, float y, float w, float h, String status) {
		g.setColor(Color.WHITE);
		g.fill(new Rectangle2D.Float(x, y, w, h));
		float cx = x + w / 2f, cy = y + h * 0.38f;
		g.setColor(new Color(0xD8DAE2));
		g.fill(new Ellipse2D.Float(cx - 22, cy - 22, 44, 44));
		java.awt.geom.AffineTransform t = g.getTransform();
		g.translate(cx - 13, cy - 13);
		g.scale(26 / 34f, 26 / 34f);
		Ui.glyph(g, "browser", new Color(0x8E8E98), new Color(0xD8DAE2));
		g.setTransform(t);
		g.setStroke(new BasicStroke(1f));
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 10f));
		if (status == null) {
			Ui.centered(g, Lang.t("handyphone.browser.missing"), cx, cy + 40);
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.8f));
			Ui.centered(g, Lang.t("handyphone.browser.missing.line1"), cx, cy + 55);
			Ui.centered(g, Lang.t("handyphone.browser.missing.line2"), cx, cy + 65);
		} else {
			Ui.centered(g, Lang.t("handyphone.browser.starting"), cx, cy + 40);
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.8f));
			Ui.centered(g, status, cx, cy + 55);
		}
	}

	private void drawBar(Graphics2D g, PhoneOS os, float x, float y, float w, boolean on) {
		g.setColor(BAR);
		g.fill(new Rectangle2D.Float(x, y, w, BAR_H));
		g.setColor(new Color(0xC6C6C8));
		g.fill(new Rectangle2D.Float(x, y, w, 0.6f));
		float px = x + 8, py = y + 5, pw = w - 16, ph = 17;
		if (focus == address) {
			field(g, os, "address", address, Lang.t("handyphone.browser.search"), px, py, pw, ph, BLUE);
		} else {
			boolean down = hit("address", px, py, pw, ph, PhoneSound.FIELD_FOCUS, () -> {
				address.set(web.url());
				focus = address;
				pageFocus = false;
			});
			g.setColor(down ? Ui.shade(PILL, 0.92f) : PILL);
			g.fill(new RoundRectangle2D.Float(px, py, pw, ph, 9, 9));
			String url = web.url();
			g.setFont(Ui.font(Font.PLAIN, 8.4f));
			g.setColor(url.isEmpty() ? new Color(0x8E8E93) : INK);
			Ui.centered(g, fit(g, url.isEmpty() ? Lang.t("handyphone.browser.search") : host(url), pw - 16), px + pw / 2f, py + ph / 2f + 3f);
		}
		float by = y + 33, step = w / 5f;
		Color ink = on ? BLUE : new Color(0xB4B4BA);
		navButton(g, "nav_back", x + step, by, ink, on, () -> web.back(), (p, cx, cy) -> {
			p.moveTo(cx + 2.5f, cy - 5);
			p.lineTo(cx - 2.5f, cy);
			p.lineTo(cx + 2.5f, cy + 5);
		});
		navButton(g, "nav_forward", x + step * 2, by, ink, on, () -> web.forward(), (p, cx, cy) -> {
			p.moveTo(cx - 2.5f, cy - 5);
			p.lineTo(cx + 2.5f, cy);
			p.lineTo(cx - 2.5f, cy + 5);
		});
		navButton(g, "nav_reload", x + step * 3, by, ink, on, () -> web.reload(), (p, cx, cy) -> {
			p.append(new java.awt.geom.Arc2D.Float(cx - 5, cy - 5, 10, 10, 60, 280, java.awt.geom.Arc2D.OPEN), false);
			p.moveTo(cx + 5.5f, cy - 6);
			p.lineTo(cx + 3f, cy - 3.6f);
			p.lineTo(cx + 6f, cy - 1.6f);
		});
		navButton(g, "nav_home", x + step * 4, by, ink, on, () -> web.open(home), (p, cx, cy) -> {
			p.moveTo(cx - 6, cy);
			p.lineTo(cx, cy - 5.5f);
			p.lineTo(cx + 6, cy);
			p.moveTo(cx - 4, cy - 1.5f);
			p.lineTo(cx - 4, cy + 5);
			p.lineTo(cx + 4, cy + 5);
			p.lineTo(cx + 4, cy - 1.5f);
		});
	}

	private interface Shape {
		void build(Path2D p, float cx, float cy);
	}

	private void navButton(Graphics2D g, String key, float cx, float cy, Color ink, boolean on, Runnable action, Shape shape) {
		boolean down = on && hit(key, cx - 11, cy - 10, 22, 20, PhoneSound.BUTTON, () -> {
			focus = null;
			action.run();
		});
		Path2D p = new Path2D.Float();
		shape.build(p, cx, cy);
		g.setColor(down ? Ui.shade(ink, 0.7f) : ink);
		g.setStroke(new BasicStroke(1.6f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
		g.draw(p);
		g.setStroke(new BasicStroke(1f));
	}

	/** Self-check for the address rules (run with {@code java -ea}); no game needed. */
	static void selfCheck() {
		assert toUrl("example.com").equals("https://example.com");
		assert toUrl("http://a.b/c").equals("http://a.b/c");
		assert toUrl("minecraft wiki").equals("https://www.google.com/search?q=minecraft+wiki");
		assert toUrl("   ").isEmpty();
		assert host("https://www.youtube.com/watch?v=1").equals("youtube.com");
	}
}

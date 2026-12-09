package dev.migzu.handyphone.fabric.client;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.textures.GpuTextureView;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.phone.PhoneController;
import dev.migzu.handyphone.client.phone.PhoneDisplay;
import dev.migzu.handyphone.client.os.Lang;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.client.os.PhoneWeb;
import dev.migzu.handyphone.ContentFilter;
import net.dimaskama.mcef.api.MCEFApi;
import net.dimaskama.mcef.api.MCEFBrowser;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import org.cef.browser.CefBrowser;
import org.cef.browser.CefFrame;
import org.cef.handler.CefRequestHandlerAdapter;
import org.cef.handler.CefResourceRequestHandler;
import org.cef.handler.CefResourceRequestHandlerAdapter;
import org.cef.misc.BoolRef;
import org.cef.network.CefRequest;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.input.MouseButtonInfo;
import net.minecraft.client.renderer.texture.AbstractTexture;
import org.lwjgl.glfw.GLFW;

/**
 * The Browser app's engine: Chromium through MCEF Modern (optional mod, only loaded when installed). Every browser call runs on the game
 * thread; the PhoneOS side only reads the volatile state. The page is drawn by {@code PhoneHandRenderer} from {@link PhoneDisplay#WEB_TEXTURE},
 * a texture that lends MCEF's own view (it never owns or frees it).
 */
public final class McefWeb implements PhoneWeb {
	/** The browser is closed after this long out of sight (Chromium keeps a process busy); it reopens on the last address. */
	private static final long IDLE_CLOSE_MS = 60_000;

	private final PhoneOS os;
	private MCEFBrowser browser;
	private volatile boolean ready;
	private volatile String url = "";
	private volatile String lastUrl;
	private volatile int width = 1, height = 1;
	private long lastSeenMs = System.currentTimeMillis();
	private boolean textureRegistered;
	private int waitTicks;
	/** Chromium's IO thread refused a page; the next tick shows the blocked page instead. */
	private volatile boolean blockedNavigation;

	private McefWeb(PhoneOS os) {
		this.os = os;
	}

	/** Called once at start, only when the mcef-modern mod is loaded. */
	public static void install(PhoneOS os) {
		McefWeb web = new McefWeb(os);
		synchronized (os) {
			os.setWeb(web);
		}
		PhoneDisplay.webReady = () -> web.ready;
		ClientTickEvents.END_CLIENT_TICK.register(mc -> web.tick());
	}

	@Override
	public String status() {
		MCEFApi.Initialization init = MCEFApi.initialize();
		if (init.getFuture().isCompletedExceptionally()) {
			return Lang.t("handyphone.browser.failed");
		}
		if (init.isDone()) {
			return "";
		}
		float pct = init.getPercentage();
		return init.getStage() == MCEFApi.Initialization.Stage.DOWNLOADING
			? Lang.t("handyphone.browser.downloading", pct >= 0 ? Math.round(pct) + "%" : "")
			: Lang.t("handyphone.browser.preparing");
	}

	@Override
	public boolean ready() {
		return ready;
	}

	@Override
	public String url() {
		return url;
	}

	private static void run(Runnable task) {
		Minecraft.getInstance().execute(task);
	}

	/** Game thread: the browser, created on first use (or again after an idle close) once Chromium is ready. */
	private MCEFBrowser browser() {
		if (browser == null && lastUrl != null && MCEFApi.initialize().isDone()) {
			try {
				browser = MCEFApi.getInstance().createBrowser(ContentFilter.blockedUrl(lastUrl) ? PhoneWeb.BLOCKED_PAGE : ContentFilter.safeSearch(lastUrl), false);
				browser.resize(width, height);
				installFilter(browser.getCefBrowser());
			} catch (RuntimeException e) {
				HandyPhoneCore.LOGGER.warn("Couldn't start the phone browser", e);
				browser = null;
			}
		}
		return browser;
	}

	@Override
	public void open(String address) {
		run(() -> {
			boolean fresh = browser == null;
			lastUrl = address;
			MCEFBrowser b = browser();
			if (b != null && !fresh) {
				b.getCefBrowser().loadURL(address);
			}
		});
	}

	@Override
	public void resize(int w, int h) {
		if (w == width && h == height && (browser != null || lastUrl == null)) {
			return;
		}
		width = w;
		height = h;
		run(() -> {
			MCEFBrowser b = browser();
			if (b != null) {
				b.resize(w, h);
			}
		});
	}

	@Override
	public void back() {
		run(() -> {
			if (browser != null) {
				browser.getCefBrowser().goBack();
			}
		});
	}

	@Override
	public void forward() {
		run(() -> {
			if (browser != null) {
				browser.getCefBrowser().goForward();
			}
		});
	}

	@Override
	public void reload() {
		run(() -> {
			if (browser != null) {
				browser.getCefBrowser().reload();
			}
		});
	}

	@Override
	public void mouse(int x, int y, boolean down) {
		run(() -> {
			if (browser == null) {
				return;
			}
			// Button 0 is "left" for MCEF (only right and middle are mapped to other buttons).
			MouseButtonEvent event = new MouseButtonEvent(x, y, new MouseButtonInfo(0, 0));
			if (down) {
				browser.setFocus(true);
				browser.onMouseClicked(event, false);
			} else {
				browser.onMouseReleased(event);
			}
		});
	}

	@Override
	public void move(int x, int y) {
		run(() -> {
			if (browser != null) {
				browser.onMouseMoved(x, y);
			}
		});
	}

	@Override
	public void wheel(int x, int y, double amount) {
		run(() -> {
			if (browser != null) {
				browser.onMouseScrolled(x, y, amount);
			}
		});
	}

	@Override
	public void type(String text) {
		run(() -> {
			if (browser != null) {
				text.codePoints().forEach(cp -> browser.onCharTyped(new CharacterEvent(cp, 0)));
			}
		});
	}

	@Override
	public void key(PhoneOS.Key key) {
		int code = switch (key) {
			case BACKSPACE -> GLFW.GLFW_KEY_BACKSPACE;
			case ENTER -> GLFW.GLFW_KEY_ENTER;
			case TAB -> GLFW.GLFW_KEY_TAB;
		};
		run(() -> {
			if (browser != null) {
				KeyEvent event = new KeyEvent(code, 0, 0);
				browser.onKeyPressed(event);
				browser.onKeyReleased(event);
				if (key == PhoneOS.Key.ENTER) {
					// Chromium submits forms on the typed "\r", not on the key press alone.
					browser.onCharTyped(new CharacterEvent('\r', 0));
				}
			}
		});
	}

	@Override
	public void close() {
		run(this::closeNow);
	}

	/**
	 * Content filter inside Chromium, before anything loads: blocked sites and searches never reach the page, searches get strict safe
	 * search, and YouTube gets Google's "YouTube-Restrict: Strict" header (Restricted Mode). Only for the phone's own page.
	 * shortcut: MCEF shares one CefClient, so this replaces another mod's request handler if one set it; MCEF itself sets none (0.3.3).
	 */
	private void installFilter(CefBrowser ours) {
		ours.getClient().addRequestHandler(new CefRequestHandlerAdapter() {
			@Override
			public CefResourceRequestHandler getResourceRequestHandler(CefBrowser browser, CefFrame frame, CefRequest request, boolean navigation, boolean download, String initiator, BoolRef disableDefault) {
				return browser == ours ? filter : null;
			}
		});
	}

	private final CefResourceRequestHandler filter = new CefResourceRequestHandlerAdapter() {
		@Override
		public boolean onBeforeResourceLoad(CefBrowser browser, CefFrame frame, CefRequest request) {
			String address = request.getURL();
			if (ContentFilter.blockedUrl(address)) {
				if (request.getResourceType() == CefRequest.ResourceType.RT_MAIN_FRAME) {
					blockedNavigation = true;
				}
				return true;
			}
			String safe = ContentFilter.safeSearch(address);
			if (!safe.equals(address)) {
				request.setURL(safe);
			}
			if (ContentFilter.youtube(address)) {
				request.setHeaderByName("YouTube-Restrict", "Strict", true);
			}
			return false;
		}
	};

	private void closeNow() {
		if (browser != null) {
			browser.close();
			browser = null;
		}
		ready = false;
	}

	/** Game thread, each tick: publishes the state the phone reads and closes the browser after a while out of sight. */
	private void tick() {
		if (!textureRegistered) {
			// Here and not in install(): the game and its render system are up by the first tick.
			textureRegistered = true;
			Minecraft.getInstance().getTextureManager().register(PhoneDisplay.WEB_TEXTURE, new WebTexture());
		}
		boolean seen;
		synchronized (os) {
			seen = PhoneController.INSTANCE.isShown() && os.webAppOpen();
		}
		if (browser == null) {
			// Chromium still downloading or starting: redraw twice a second so the progress moves and the page opens when it is ready.
			if (seen && ++waitTicks % 10 == 0) {
				synchronized (os) {
					os.markDirty();
				}
			}
			return;
		}
		if (blockedNavigation) {
			blockedNavigation = false;
			browser.getCefBrowser().loadURL(PhoneWeb.BLOCKED_PAGE);
		}
		long now = System.currentTimeMillis();
		if (seen) {
			lastSeenMs = now;
		} else if (now - lastSeenMs > IDLE_CLOSE_MS) {
			closeNow();
			return;
		}
		freshTexture(browser);
		boolean nowReady = browser.getTextureView() != null;
		String nowUrl = browser.getCefBrowser().getURL();
		nowUrl = nowUrl == null ? "" : nowUrl;
		if (nowReady != ready || !nowUrl.equals(url)) {
			ready = nowReady;
			url = nowUrl;
			if (!nowUrl.isEmpty()) {
				lastUrl = nowUrl;
			}
			synchronized (os) {
				os.markDirty();
			}
		}
	}

	/** The MCEF texture last cleared (MCEF makes a new one whenever the page changes size). */
	private GpuTexture clearedTexture;
	private static java.lang.reflect.Method invalidate;

	/**
	 * A texture MCEF just made holds whatever was in video memory before (on some drivers, pieces of the game's own textures) until Chromium
	 * repaints all of it, and Chromium may only send the changed part. So a new one is cleared to white and a full repaint is asked for.
	 */
	private void freshTexture(MCEFBrowser b) {
		GpuTexture texture = b.getTexture();
		if (texture == null || texture == clearedTexture || texture.isClosed()) {
			return;
		}
		clearedTexture = texture;
		try {
			RenderSystem.getDevice().createCommandEncoder().clearColorTexture(texture, 0xFFFFFFFF);
		} catch (RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("HandyPhone: couldn't clear the browser texture", e);
		}
		try {
			if (invalidate == null) {
				invalidate = Class.forName("org.cef.browser.CefBrowser_N", false, b.getCefBrowser().getClass().getClassLoader()).getDeclaredMethod("invalidate");
				invalidate.setAccessible(true);
			}
			invalidate.invoke(b.getCefBrowser());
		} catch (ReflectiveOperationException | RuntimeException e) {
			// Older JCEF: a resize to the same size also repaints everything on most builds.
			b.resize(width, height);
		}
	}

	/** Lends MCEF's texture to the game under {@link PhoneDisplay#WEB_TEXTURE}; MCEF owns it, so closing this frees nothing. */
	private final class WebTexture extends AbstractTexture {
		WebTexture() {
			this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		}

		@Override
		public GpuTexture getTexture() {
			MCEFBrowser b = browser;
			return b != null ? b.getTexture() : null;
		}

		@Override
		public GpuTextureView getTextureView() {
			MCEFBrowser b = browser;
			GpuTextureView view = b != null ? b.getTextureView() : null;
			// A view MCEF already closed (it was just replaced) must never be drawn: its texture may belong to something else now.
			return view != null && !view.isClosed() ? view : null;
		}

		@Override
		public void close() {
		}
	}
}

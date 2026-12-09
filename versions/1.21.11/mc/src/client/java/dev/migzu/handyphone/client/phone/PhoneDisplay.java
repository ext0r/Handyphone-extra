package dev.migzu.handyphone.client.phone;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.os.PhoneClock;
import dev.migzu.handyphone.client.os.PhoneOS;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.lwjgl.system.MemoryUtil;

/**
 * A "tela" do celular como textura do jogo. O sistema ({@link PhoneOS}) é desenhado
 * em uma thread separada para não derrubar o FPS; a thread do jogo só copia o
 * último quadro pronto para a placa de vídeo.
 */
public final class PhoneDisplay {
	public static final Identifier SCREEN_TEXTURE = HandyPhoneMc.id("dynamic/phone_screen");
	public static final Identifier BODY_TEXTURE = HandyPhoneMc.id("dynamic/phone_body");
	public static final Identifier BACK_TEXTURE = HandyPhoneMc.id("dynamic/phone_back");
	/** O quadro do clipe desenhado no vidro, por baixo do furo da tela (1.6, {@link PhoneOS.VideoSurface}). */
	public static final Identifier VIDEO_TEXTURE = HandyPhoneMc.id("dynamic/phone_video");
	/** Browser page (registered by the Fabric module when MCEF Modern is installed), drawn under the page hole ({@link PhoneOS#WEB_SURFACE}). */
	public static final Identifier WEB_TEXTURE = HandyPhoneMc.id("dynamic/phone_web");
	/** Render thread: the browser texture has a picture. Set by the Fabric module; without a browser, never. */
	public static volatile java.util.function.BooleanSupplier webReady = () -> false;
	/** Cursor de mão (Ajustes > Destaque e cursor > Cursor), desenhado uma vez pela mesma arte da figurinha ({@code CursorArt}). */
	/** Cursor de mão em pixels (1.5): aberta e fechada (botão apertado), com filtro sem suavizar (pixel nítido). */
	public static final Identifier CURSOR_HAND_TEXTURE = HandyPhoneMc.id("dynamic/phone_cursor_hand");
	public static final Identifier CURSOR_FIST_TEXTURE = HandyPhoneMc.id("dynamic/phone_cursor_fist");
	private static final float PIXEL_SCALE = 2.5f;
	public static final int WIDTH = Math.round(PhoneOS.FACE_W * PIXEL_SCALE);
	public static final int HEIGHT = Math.round(PhoneOS.FACE_H * PIXEL_SCALE);

	private final PhoneOS os;
	private LinearTexture screen;
	private LinearTexture body;
	private LinearTexture back;

	private final Object frameLock = new Object();
	private int[] readyFrame;
	private int[] spareFrame = new int[WIDTH * HEIGHT];
	private volatile long lastRequestNanos;
	private Thread worker;

	// Vídeo no vidro (1.6): a área do vídeo anda junto com a imagem da tela em que o furo foi aberto (senão, rolando uma lista, o vídeo
	// escorregaria um quadro dentro do furo); o quadro do clipe é convertido na thread de desenho e só subido aqui.
	private PhoneOS.VideoSurface readySurface;
	/** Thread de render: a área do vídeo da imagem da tela que está na textura agora. */
	private PhoneOS.VideoSurface shownSurface;
	private int[] readyVideo, spareVideo;
	private int readyVideoW, readyVideoH;
	private long readyVideoClip;
	private LinearTexture video;
	private int videoW, videoH;
	/** Thread de render: de que clipe é o quadro na textura do vídeo (-1 = nenhum). */
	private long videoClip = -1;

	public PhoneDisplay(PhoneOS os) {
		this.os = os;
	}

	/** Corpo e traseira prontos (thread de render), para desenhar o celular de outro jogador sem ter puxado o próprio. */
	public void ensureTextures() {
		if (screen == null) {
			createTextures();
		}
	}

	// Tela vista de fora (terceira pessoa): uma imagem parada por tema (PhoneOS.renderStill), desenhada numa thread à parte na primeira vez
	// que alguém com aquele tema aparece e de novo a cada minuto (o relógio dos widgets), e subida na thread de render. Até a primeira ficar
	// pronta, a tela sai preta.
	private static final int THEMES = PhoneOS.THEME_IDS.size();
	private static final Identifier[] STILL_IDS = new Identifier[THEMES];
	private static final LinearTexture[] STILL_TEXTURES = new LinearTexture[THEMES];
	private static final int[][] STILL_READY = new int[THEMES][];
	private static final boolean[] STILL_PENDING = new boolean[THEMES];
	private static final long[] STILL_MINUTE = new long[THEMES];
	private static final float STILL_SCALE = 1f;
	static final int STILL_W = Math.round(PhoneOS.FACE_W * STILL_SCALE), STILL_H = Math.round(PhoneOS.FACE_H * STILL_SCALE);

	/** Textura da tela parada do tema {@code index} (ordem de {@link PhoneOS#THEME_IDS}), ou null se ainda não está pronta. Thread de render. */
	public static Identifier stillTexture(int index) {
		if (index < 0 || index >= THEMES) {
			index = PhoneOS.THEME_IDS.indexOf("flat");
		}
		long minute = System.currentTimeMillis() / 60_000L;
		int[] ready;
		synchronized (STILL_READY) {
			ready = STILL_READY[index];
			STILL_READY[index] = null;
			if (ready == null && !STILL_PENDING[index] && STILL_MINUTE[index] != minute) {
				STILL_PENDING[index] = true;
				STILL_MINUTE[index] = minute;
				drawStill(index);
			}
		}
		if (ready != null) {
			if (STILL_TEXTURES[index] == null) {
				Identifier id = HandyPhoneMc.id("dynamic/phone_still_" + PhoneOS.THEME_IDS.get(index));
				LinearTexture texture = new LinearTexture("handyphone still " + PhoneOS.THEME_IDS.get(index), STILL_W, STILL_H);
				Minecraft.getInstance().getTextureManager().register(id, texture);
				STILL_TEXTURES[index] = texture;
				STILL_IDS[index] = id;
			}
			upload(STILL_TEXTURES[index], ready);
		}
		return STILL_IDS[index];
	}

	private static void drawStill(int index) {
		Thread t = new Thread(() -> {
			int[] px;
			try {
				BufferedImage img = PhoneOS.renderStill(PhoneOS.THEME_IDS.get(index), STILL_SCALE);
				px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
				toAbgr(px, px);
			} catch (RuntimeException | LinkageError e) {
				HandyPhoneCore.LOGGER.warn("Couldn't draw the phone screen seen by others", e);
				px = new int[STILL_W * STILL_H];
				Arrays.fill(px, 0xFF000000);
			}
			synchronized (STILL_READY) {
				STILL_READY[index] = px;
				STILL_PENDING[index] = false;
			}
		}, "HandyPhone-Still");
		t.setDaemon(true);
		t.start();
	}

	/** Chamado na thread de render a cada quadro em que o celular aparece. */
	public void prepare() {
		lastRequestNanos = System.nanoTime();
		if (screen == null) {
			createTextures();
		}
		if (PhoneClock.VIRTUAL) {
			prepareVirtual();
			return;
		}
		if (worker == null || !worker.isAlive()) {
			worker = new Thread(this::drawLoop, "HandyPhone-Display");
			worker.setDaemon(true);
			worker.start();
		}
		int[] frame;
		PhoneOS.VideoSurface surface;
		synchronized (frameLock) {
			frame = readyFrame;
			surface = readySurface;
			readyFrame = null;
		}
		if (frame != null) {
			long t0 = System.nanoTime();
			upload(screen, frame);
			PhoneStats.displayUploadNanos += System.nanoTime() - t0;
			PhoneStats.displayUploads++;
			shownSurface = surface;
			if (surface == null) {
				videoClip = -1;
			}
			synchronized (frameLock) {
				spareFrame = frame;
			}
		}
		uploadVideo();
	}

	/** O quadro novo do clipe, se a thread de desenho deixou um (thread de render). */
	private void uploadVideo() {
		int[] px;
		int w, h;
		long clip;
		synchronized (frameLock) {
			px = readyVideo;
			readyVideo = null;
			w = readyVideoW;
			h = readyVideoH;
			clip = readyVideoClip;
		}
		if (px == null) {
			return;
		}
		if (video == null || videoW != w || videoH != h) {
			// O tamanho vem do clipe (320x180 na gravação; outro tamanho troca a textura, e o gerenciador fecha a antiga).
			video = new LinearTexture("handyphone video", w, h);
			videoW = w;
			videoH = h;
			Minecraft.getInstance().getTextureManager().register(VIDEO_TEXTURE, video);
		}
		upload(video, px);
		videoClip = clip;
		PhoneStats.videoUploads++;
		synchronized (frameLock) {
			spareVideo = px;
		}
	}

	/** Thread de render: o vídeo a desenhar no vidro com a imagem da tela deste quadro, ou null. */
	public PhoneOS.VideoSurface videoSurface() {
		return shownSurface;
	}

	/** Thread de render: a textura do vídeo já tem um quadro do clipe de {@code surface} (senão, o furo sai preto). */
	public boolean videoReady(PhoneOS.VideoSurface surface) {
		return surface != null && videoClip == surface.clipId();
	}

	// Modo de gravação das cenas (PhoneClock.VIRTUAL): sem thread própria; a tela é desenhada aqui mesmo, na thread de render, com o tempo
	// virtual, para que cada captura mostre exatamente o passo de tempo que o teste mandou (a thread solta andaria com o relógio de verdade).
	private BufferedImage virtualImage;
	private double lastVirtualSeconds = -1;
	private boolean virtualFirst = true;

	private void prepareVirtual() {
		if (virtualImage == null) {
			virtualImage = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		}
		double now = PhoneClock.seconds();
		double dt = lastVirtualSeconds < 0 ? 0 : now - lastVirtualSeconds;
		lastVirtualSeconds = now;
		synchronized (os) {
			os.step(dt);
			if (os.consumeDirty() || virtualFirst) {
				virtualFirst = false;
				Graphics2D g = virtualImage.createGraphics();
				g.scale(PIXEL_SCALE, PIXEL_SCALE);
				os.render(g, PIXEL_SCALE);
				g.dispose();
				int[] src = ((DataBufferInt) virtualImage.getRaster().getDataBuffer()).getData();
				int[] out = new int[WIDTH * HEIGHT];
				toAbgr(src, out);
				upload(screen, out);
			}
		}
	}

	private void createTextures() {
		screen = new LinearTexture("handyphone screen", WIDTH, HEIGHT);
		body = new LinearTexture("handyphone body", WIDTH, HEIGHT);
		Minecraft.getInstance().getTextureManager().register(SCREEN_TEXTURE, screen);
		Minecraft.getInstance().getTextureManager().register(BODY_TEXTURE, body);
		// Vídeo no vidro só com a thread de desenho (na gravação das cenas o quadro vai na imagem, no tempo virtual).
		synchronized (os) {
			os.setVideoOnGlass(!PhoneClock.VIRTUAL);
		}
		back = new LinearTexture("handyphone back", WIDTH, HEIGHT);
		Minecraft.getInstance().getTextureManager().register(BACK_TEXTURE, back);
		for (boolean closed : new boolean[] {false, true}) {
			BufferedImage art = dev.migzu.handyphone.client.os.CursorArt.pixelHandImage(closed);
			NearestTexture tex = new NearestTexture(closed ? "handyphone cursor fist" : "handyphone cursor hand", art.getWidth(), art.getHeight());
			Minecraft.getInstance().getTextureManager().register(closed ? CURSOR_FIST_TEXTURE : CURSOR_HAND_TEXTURE, tex);
			int[] artPx = art.getRGB(0, 0, art.getWidth(), art.getHeight(), null, 0, art.getWidth());
			toAbgr(artPx, artPx);
			upload(tex, artPx);
		}

		// Textura toda branca: a malha do corpo usa só a cor dos vértices.
		int[] white = new int[WIDTH * HEIGHT];
		Arrays.fill(white, 0xFFFFFFFF);
		upload(body, white);

		BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		Graphics2D g = img.createGraphics();
		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
		g.scale(PIXEL_SCALE, PIXEL_SCALE);
		drawBack(g);
		g.dispose();
		int[] px = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
		toAbgr(px, px);
		upload(back, px);
	}

	/** Logo da traseira em pixels: um bloco de grama mordido, em tons de cinza. G/g = grama, D/d = terra. */
	private static final String[] LOGO = {
		".....GG...",
		"....GG....",
		"GGGGGGGG..",
		"GgGGgGGG..",
		"gDgGDgG...",
		"DDDdDDD...",
		"DdDDDDDD..",
		"DDDDdDDDDD",
		"DDdDDDDdDD",
		"dDDDDdDDDD",
		"DDDdDDDDDD",
	};

	/** Traseira do aparelho: cor lisa do corpo e o logo. As câmeras são geometria (ver PhoneMesh). */
	private static void drawBack(Graphics2D g) {
		// Frosted glass back in the frame's titanium tone, a touch lighter at the top.
		g.setPaint(new java.awt.GradientPaint(0, 0, new Color(0xCCC8BE), 0, PhoneOS.FACE_H, new Color(0xBEBAB0)));
		g.fill(new RoundRectangle2D.Float(0, 0, PhoneOS.FACE_W, PhoneOS.FACE_H, PhoneOS.FACE_R * 2, PhoneOS.FACE_R * 2));

		g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_OFF);
		int cell = 5;
		int left = PhoneOS.FACE_W / 2 - LOGO[0].length() * cell / 2, top = PhoneOS.FACE_H / 2 - LOGO.length * cell / 2;
		for (int row = 0; row < LOGO.length; row++) {
			for (int col = 0; col < LOGO[row].length(); col++) {
				int color = switch (LOGO[row].charAt(col)) {
					// Tone on tone, like a glossy logo on frosted glass.
					case 'G' -> 0xDAD6CC;
					case 'g' -> 0xD2CEC4;
					case 'D' -> 0xB2AEA4;
					case 'd' -> 0xAAA69C;
					default -> -1;
				};
				if (color >= 0) {
					g.setColor(new Color(color));
					g.fillRect(left + col * cell, top + row * cell, cell, cell);
				}
			}
		}
	}

	private void drawLoop() {
		BufferedImage img = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_ARGB);
		int[] src = ((DataBufferInt) img.getRaster().getDataBuffer()).getData();
		long last = System.nanoTime();
		boolean first = true;
		PhoneOS.VideoSurface surface = null;
		BufferedImage lastVideo = null;
		try {
			while (System.nanoTime() - lastRequestNanos < 3_000_000_000L) {
				long start = System.nanoTime();
				PhoneStats.displayWakeups++;
				double dt = (start - last) / 1e9;
				last = start;
				boolean drew = false;
				synchronized (os) {
					os.step(dt);
					if (os.consumeDirty() || first) {
						Graphics2D g = img.createGraphics();
						g.scale(PIXEL_SCALE, PIXEL_SCALE);
						os.render(g, PIXEL_SCALE);
						g.dispose();
						PhoneStats.displayDrawNanos += System.nanoTime() - start;
						PhoneStats.displayDraws++;
						drew = true;
						first = false;
						surface = os.videoSurface();
					}
				}
				// O quadro do clipe da vez (o decodificador troca a imagem a cada quadro): convertido aqui, subido pela thread de render.
				// Antes de publicar a imagem da tela: a tela com o furo nunca chega sem o quadro (o furo sairia preto por um quadro do jogo).
				BufferedImage clipFrame = surface != null ? surface.frames().get() : null;
				if (clipFrame != null && clipFrame != lastVideo) {
					lastVideo = clipFrame;
					int w = clipFrame.getWidth(), h = clipFrame.getHeight();
					int[] px;
					synchronized (frameLock) {
						px = spareVideo != null && spareVideo.length == w * h ? spareVideo : new int[w * h];
						spareVideo = null;
					}
					clipFrame.getRGB(0, 0, w, h, px, 0, w);
					toAbgr(px, px);
					synchronized (frameLock) {
						if (readyVideo != null && readyVideo.length == w * h) {
							spareVideo = readyVideo;
						}
						readyVideo = px;
						readyVideoW = w;
						readyVideoH = h;
						readyVideoClip = surface.clipId();
					}
				} else if (clipFrame == null) {
					lastVideo = null;
				}
				if (drew) {
					int[] out;
					synchronized (frameLock) {
						out = spareFrame != null ? spareFrame : new int[WIDTH * HEIGHT];
						spareFrame = null;
					}
					toAbgr(src, out);
					synchronized (frameLock) {
						if (readyFrame != null) {
							spareFrame = readyFrame;
						}
						readyFrame = out;
						readySurface = surface;
					}
				}
				long sleepMs = 16 - (System.nanoTime() - start) / 1_000_000L;
				Thread.sleep(Math.max(1, sleepMs));
			}
		} catch (InterruptedException ignored) {
			Thread.currentThread().interrupt();
		} catch (Throwable t) {
			HandyPhoneCore.LOGGER.error("Failed to draw the phone screen", t);
		}
	}

	private static void toAbgr(int[] argb, int[] out) {
		for (int i = 0; i < argb.length; i++) {
			int c = argb[i];
			out[i] = (c & 0xFF00FF00) | ((c >> 16) & 0xFF) | ((c & 0xFF) << 16);
		}
	}

	private static void upload(DynamicTexture texture, int[] abgr) {
		NativeImage pixels = texture.getPixels();
		MemoryUtil.memIntBuffer(pixels.getPointer(), abgr.length).put(abgr, 0, abgr.length);
		texture.upload();
	}

	/** Textura com pixels nítidos (sem suavizar): a mão em pixels do cursor. */
	private static final class NearestTexture extends DynamicTexture {
		NearestTexture(String label, int width, int height) {
			super(label, width, height, true);
			this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
		}
	}

	private static final class LinearTexture extends DynamicTexture {
		LinearTexture(String label, int width, int height) {
			super(label, width, height, true);
			this.sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR);
		}
	}
}

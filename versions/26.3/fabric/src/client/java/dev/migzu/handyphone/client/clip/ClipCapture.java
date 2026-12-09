package dev.migzu.handyphone.client.clip;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.commands.RenderPass;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import dev.migzu.handyphone.HandyPhone;
import dev.migzu.handyphone.clip.HpClip;
import java.util.List;
import java.util.Optional;
import net.minecraft.client.renderer.RenderPipelines;

/**
 * Grava os quadros de um clipe (1.6 B) do mesmo ponto do quadro que a foto e o visor (mundo desenhado, sem a mão e sem a interface;
 * ver {@code PhoneCameraSource}): o quadro inteiro é reduzido na placa de vídeo para 320x180 e lido de forma assíncrona, num anel de 3
 * buffers, a 20 quadros por segundo. Sem buffer livre ou com o codificador atrasado, o quadro é pulado; nada espera a placa nem a CPU.
 * Tudo aqui roda na thread de renderização, menos {@link ClipEncoder}.
 */
public final class ClipCapture {
	public static final ClipCapture INSTANCE = new ClipCapture();

	public static final int FPS = 24;
	/** Tamanho máximo do clipe (decisão do Migzu: 320x180). */
	public static final int MAX_W = 320, MAX_H = 180;
	private static final long INTERVAL_NANOS = 1_000_000_000L / FPS;
	private static final int RING = 3;

	/** Só para medições: recebe uma cópia de cada quadro cru (RGBA de baixo para cima), na thread do codificador. Null = nada. */
	public static volatile java.util.function.Consumer<byte[]> rawSink;

	private volatile boolean recording;
	/** Os recursos do jogo (para ler os OGG ao misturar), guardados na thread de renderização ao começar. */
	private volatile net.minecraft.server.packs.resources.ResourceManager resources;
	private long startNanos;
	private long nextIndex;
	private ClipEncoder encoder;

	private GpuTexture texture;
	private GpuTextureView view;
	private final GpuBuffer[] ring = new GpuBuffer[RING];
	private final boolean[] busy = new boolean[RING];
	private int width, height, sourceW, sourceH;

	// Medição.
	public volatile long captures, captureNanos, readbackNanos, droppedRing, droppedPool, lastFrames;

	private ClipCapture() {
	}

	public boolean recording() {
		return recording;
	}

	/** O clipe chegou perto do teto de bytes (quem grava deve parar). */
	public boolean full() {
		ClipEncoder current = encoder;
		return current != null && current.full();
	}

	/** Tempo gasto codificando até agora, na gravação atual (medição). */
	public long encodeNanos() {
		ClipEncoder current = encoder;
		return current != null ? current.encodeNanos : 0;
	}

	/** A qualidade do JPEG que o codificador está usando agora (medição). */
	public float quality() {
		ClipEncoder current = encoder;
		return current != null ? current.qualityNow : 0;
	}

	/** Começa a gravar (thread de renderização ou qualquer outra: só liga a chave; os recursos nascem no próximo quadro). */
	public synchronized void start() {
		if (recording) {
			return;
		}
		startNanos = 0;
		nextIndex = 0;
		recording = true;
	}

	/** O resultado de uma gravação: o clipe e o que foi medido. */
	public record Result(byte[] clip, int frames, int width, int height, int durationMs, long encodeNanos, long encoded, long dropped,
		int sounds, long mixNanos, long opusNanos, int audioBytes) {
	}

	/** Para de gravar e monta o clipe (espera o codificador esvaziar a fila; chamar fora da thread de renderização). */
	public Result stop() {
		ClipEncoder current;
		ClipSounds.Session sounds;
		List<ClipVoice.Chunk> voices;
		synchronized (this) {
			recording = false;
			current = encoder;
			encoder = null;
			sounds = ClipSounds.endSession(System.nanoTime());
			voices = ClipVoice.stop();
		}
		if (current == null) {
			return null;
		}
		List<HpClip.Frame> frames = current.finish();
		if (frames == null || frames.isEmpty()) {
			return null;
		}
		int duration = frames.getLast().timeMs() + 1000 / FPS;
		// O som: o que o jogo tocou, misturado e codificado agora (alguns décimos de segundo, fora da thread de renderização). Se falhar,
		// o clipe sai mudo em vez de não sair.
		List<byte[]> packets = List.of();
		int preSkip = 0, audioBytes = 0;
		long mixNanos = 0, opusNanos = 0;
		if (sounds != null && resources != null) {
			try {
				long t0 = System.nanoTime();
				short[] pcm = ClipAudioMix.mix(sounds, voices, duration, resources);
				long t1 = System.nanoTime();
				ClipOpus.Encoded opus = ClipOpus.encode(pcm, duration);
				opusNanos = System.nanoTime() - t1;
				mixNanos = t1 - t0;
				packets = opus.packets();
				preSkip = opus.preSkip();
				for (byte[] p : packets) {
					audioBytes += p.length;
				}
			} catch (Exception | LinkageError e) {
				HandyPhone.LOGGER.warn("HandyPhone: couldn't record the sound of a video clip; it will be silent", e);
				packets = List.of();
			}
		}
		byte[] clip = HpClip.write(current.width, current.height, FPS, duration, frames, ClipOpus.CHANNELS, preSkip, packets);
		lastFrames = frames.size();
		return new Result(clip, frames.size(), current.width, current.height, duration, current.encodeNanos, current.encoded,
			current.droppedQueue + droppedRing + droppedPool, sounds != null ? sounds.tracks().size() : 0, mixNanos, opusNanos, audioBytes);
	}

	/** Chamado a cada quadro pelo {@code PhoneCameraSource}, com o mundo desenhado e sem a mão. */
	public void onWorldRendered(RenderTarget target) {
		if (!recording) {
			if (texture != null && !anyBusy()) {
				close();
			}
			return;
		}
		if (target.getColorTexture() == null || target.width < 16 || target.height < 16) {
			return;
		}
		long now = System.nanoTime();
		ClipEncoder current;
		synchronized (this) {
			if (!recording) {
				return;
			}
			if (startNanos == 0) {
				startNanos = now;
				ClipSounds.startSession(now);
				ClipVoice.start();
				resources = net.minecraft.client.Minecraft.getInstance().getResourceManager();
			}
			if (now < startNanos + nextIndex * INTERVAL_NANOS) {
				return;
			}
			ensureResources(target.width, target.height);
			if (encoder == null) {
				encoder = new ClipEncoder(width, height, MAX_W, MAX_H, FPS);
			}
			current = encoder;
		}
		// Quadro atrasado (FPS baixo): o índice pula para o instante de agora, e o tempo do quadro é o do índice.
		long index = Math.max(nextIndex, (now - startNanos) / INTERVAL_NANOS);
		nextIndex = index + 1;
		int slot = freeSlot();
		if (slot < 0) {
			droppedRing++;
			return;
		}
		long t0 = System.nanoTime();
		try {
			capture(target, slot, current, (int) (index * 1000 / FPS));
		} catch (RuntimeException e) {
			busy[slot] = false;
			HandyPhone.LOGGER.warn("HandyPhone: couldn't capture a video clip frame", e);
		}
		net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
		ClipSounds.sampleListener(mc.getSoundManager().getListenerTransform());
		if (mc.level != null) {
			for (var player : mc.level.players()) {
				ClipVoice.position(player.getUUID(), player.getX(), player.getEyeY(), player.getZ());
			}
		}
		captureNanos += System.nanoTime() - t0;
		captures++;
	}

	private void capture(RenderTarget target, int slot, ClipEncoder current, int timeMs) {
		GpuDevice device = RenderSystem.getDevice();
		try (RenderPass pass = device.createCommandEncoder().createRenderPass(() -> "HandyPhone clip blit", view, Optional.empty())) {
			RenderSystem.bindDefaultUniforms(pass);
			pass.setPipeline(RenderSystem.getCompiledPipeline(RenderPipelines.TRACY_BLIT));
			pass.setUniform("InSampler", target.getColorTextureView(), RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
			pass.draw(3, 1, 0, 0);
		}
		GpuBuffer buffer = ring[slot];
		busy[slot] = true;
		int bytes = width * height * 4;
		device.createCommandEncoder().copyTextureToBuffer(texture, buffer, 0L, () -> {
			long t0 = System.nanoTime();
			try (GpuBufferSlice.MappedView mapped = buffer.map(true, false)) {
				byte[] rgba = current.borrow();
				if (rgba == null) {
					droppedPool++;
				} else {
					mapped.data().get(0, rgba, 0, bytes);
					current.offer(rgba, timeMs);
				}
			} catch (RuntimeException e) {
				HandyPhone.LOGGER.warn("HandyPhone: couldn't read a video clip frame", e);
			} finally {
				busy[slot] = false;
				readbackNanos += System.nanoTime() - t0;
			}
		}, 0);
	}

	private int freeSlot() {
		for (int i = 0; i < RING; i++) {
			if (!busy[i]) {
				return i;
			}
		}
		return -1;
	}

	private boolean anyBusy() {
		for (boolean b : busy) {
			if (b) {
				return true;
			}
		}
		return false;
	}

	private void ensureResources(int sourceWidth, int sourceHeight) {
		if (texture != null && (sourceW == sourceWidth && sourceH == sourceHeight || encoder != null)) {
			// O tamanho do clipe é fixado no primeiro quadro (redimensionar a janela no meio só muda a escala da redução).
			return;
		}
		if (anyBusy()) {
			return;
		}
		close();
		// A redução cobre 320x180 mantendo a proporção da janela; o codificador corta o centro: o clipe sai sempre 320x180 (16:9), como o
		// visor do modo Vídeo mostra.
		float scale = Math.max((float) MAX_W / sourceWidth, (float) MAX_H / sourceHeight);
		width = Math.max(MAX_W, Math.round(sourceWidth * scale) + 1 & ~1);
		height = Math.max(MAX_H, Math.round(sourceHeight * scale) + 1 & ~1);
		sourceW = sourceWidth;
		sourceH = sourceHeight;
		GpuDevice device = RenderSystem.getDevice();
		texture = device.createTexture("HandyPhone clip", GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_RENDER_ATTACHMENT, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
		view = device.createTextureView(texture);
		for (int i = 0; i < RING; i++) {
			ring[i] = device.createBuffer(() -> "HandyPhone clip buffer", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, (long) width * height * 4);
		}
	}

	private void close() {
		if (view != null) {
			view.close();
			texture.close();
			for (int i = 0; i < RING; i++) {
				ring[i].close();
				ring[i] = null;
			}
		}
		view = null;
		texture = null;
		sourceW = sourceH = 0;
	}
}

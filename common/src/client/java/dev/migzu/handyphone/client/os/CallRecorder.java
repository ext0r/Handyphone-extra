package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.clip.HpClip;
import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;

/**
 * FaceTime recording: the call screen's pictures (15 per second, 320x180 JPEG) and the voices of the call (own microphone, the people in
 * the call, and voices around), mixed to one mono track, saved as a normal video clip. Everyone in the call sees that it is being recorded.
 * Voices come from Simple Voice Chat's thread through {@link #voice}; pictures from the phone's thread through {@link #frame}.
 */
public final class CallRecorder {
	public static final int FPS = 15, W = 320, H = 180;
	private static final int RATE = 48_000, FRAME = 960, BITRATE = 48_000;
	/** Stop before the clip format's size limit. */
	private static final int STOP_BYTES = HpClip.MAX_BYTES - 400 * 1024;
	/** A voice piece arriving this close after the previous one from the same source continues it (network jitter). */
	private static final int JOIN_SAMPLES = RATE * 80 / 1000;

	private static volatile CallRecorder active;

	private final long startNanos = System.nanoTime();
	private final List<HpClip.Frame> frames = new ArrayList<>();
	private final ExecutorService encoder = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "HandyPhone-CallRecord");
		t.setDaemon(true);
		return t;
	});
	private final AtomicBoolean encoding = new AtomicBoolean();
	private volatile long bytes;
	private int nextFrame;

	private record Piece(int at, short[] pcm, float gain) {
	}

	private final List<Piece> pieces = new ArrayList<>();
	private final Map<Object, Integer> ends = new HashMap<>();
	private volatile Set<UUID> callChannels = Set.of();
	/** Own microphone goes in (off while muted in the call). */
	volatile boolean micOn = true;

	private CallRecorder() {
	}

	/** The recording going on now, or null. */
	public static CallRecorder active() {
		return active;
	}

	static CallRecorder start() {
		CallRecorder r = new CallRecorder();
		active = r;
		return r;
	}

	/** Which voice-chat channels are the phone call's (worked out by the game layer from the players online). */
	public void setPlayers(Collection<UUID> players) {
		Set<UUID> set = new java.util.HashSet<>();
		for (UUID p : players) {
			set.add(UUID.nameUUIDFromBytes(("handyphone-call:" + p).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
			set.add(UUID.nameUUIDFromBytes(("handyphone-callbg:" + p).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		}
		callChannels = Set.copyOf(set);
	}

	public boolean hasPlayers() {
		return !callChannels.isEmpty();
	}

	/** A voice-chat channel that carries the call (other channels, such as voice-chat groups, are not recorded). */
	public boolean callChannel(UUID channel) {
		return callChannels.contains(channel);
	}

	public boolean micOn() {
		return micOn;
	}

	/** 20 ms of 48 kHz mono voice from {@code source} (any key: a channel, "mic"), just received. */
	public synchronized void voice(Object source, short[] pcm, float gain) {
		if (active != this || pcm == null || pcm.length == 0 || pieces.size() > 20_000) {
			return;
		}
		int arrival = (int) ((System.nanoTime() - startNanos) * RATE / 1_000_000_000L) - pcm.length;
		Integer end = ends.get(source);
		int at = end != null && arrival - end < JOIN_SAMPLES && arrival > end - JOIN_SAMPLES ? end : Math.max(0, arrival);
		pieces.add(new Piece(at, pcm.clone(), gain));
		ends.put(source, at + pcm.length);
	}

	/** Is it time for the next picture? */
	boolean wantsFrame() {
		return encoding.get() ? false : System.nanoTime() - startNanos >= nextFrame * 1_000_000_000L / FPS;
	}

	/** The call screen as it looks now ({@link #W}x{@link #H}); compressed on the recorder's own thread. */
	void frame(BufferedImage picture) {
		long index = Math.max(nextFrame, (System.nanoTime() - startNanos) * FPS / 1_000_000_000L);
		nextFrame = (int) index + 1;
		int timeMs = (int) (index * 1000 / FPS);
		if (!encoding.compareAndSet(false, true)) {
			return;
		}
		encoder.execute(() -> {
			try {
				byte[] jpeg = jpeg(picture);
				if (jpeg != null) {
					synchronized (frames) {
						frames.add(new HpClip.Frame(jpeg, timeMs, true));
					}
					bytes += jpeg.length + HpClip.FRAME_ENTRY_BYTES;
				}
			} finally {
				encoding.set(false);
			}
		});
	}

	/** Seconds recorded so far. */
	double seconds() {
		return (System.nanoTime() - startNanos) / 1e9;
	}

	/** Near the clip size limit (stop now). */
	boolean full() {
		return bytes + seconds() * BITRATE / 8 >= STOP_BYTES;
	}

	/** Ends the recording and builds the clip (null if nothing was recorded). Slow: call off the phone's thread. */
	byte[] finish() throws Exception {
		if (active == this) {
			active = null;
		}
		encoder.shutdown();
		encoder.awaitTermination(5, TimeUnit.SECONDS);
		List<HpClip.Frame> list;
		synchronized (frames) {
			list = List.copyOf(frames);
		}
		if (list.isEmpty()) {
			return null;
		}
		// The clip starts at the first picture that made it (an early one may have been skipped): pictures and voices move back together.
		int base = list.get(0).timeMs();
		if (base > 0) {
			List<HpClip.Frame> moved = new ArrayList<>(list.size());
			for (HpClip.Frame f : list) {
				moved.add(new HpClip.Frame(f.data(), f.timeMs() - base, f.key()));
			}
			list = moved;
		}
		int shift = (int) ((long) base * RATE / 1000);
		int duration = list.get(list.size() - 1).timeMs() + 1000 / FPS;
		float[] mix = new float[(int) ((long) duration * RATE / 1000)];
		synchronized (this) {
			for (Piece p : pieces) {
				for (int i = 0; i < p.pcm().length; i++) {
					int at = p.at() - shift + i;
					if (at >= 0 && at < mix.length) {
						mix[at] += p.pcm()[i] * p.gain();
					}
				}
			}
		}
		OpusEncoder opus = new OpusEncoder(RATE, 1, OpusApplication.OPUS_APPLICATION_VOIP);
		opus.setBitrate(BITRATE);
		int preSkip = opus.getLookahead();
		long needed = (long) duration * RATE / 1000 + preSkip;
		int count = (int) ((needed + FRAME - 1) / FRAME);
		List<byte[]> packets = new ArrayList<>(count);
		short[] frame = new short[FRAME];
		byte[] buffer = new byte[1500];
		for (int p = 0; p < count; p++) {
			for (int i = 0; i < FRAME; i++) {
				int at = p * FRAME + i;
				float v = at < mix.length ? mix[at] : 0;
				frame[i] = (short) Math.max(Short.MIN_VALUE, Math.min(Short.MAX_VALUE, Math.round(v)));
			}
			int n = opus.encode(frame, 0, FRAME, buffer, 0, buffer.length);
			packets.add(Arrays.copyOf(buffer, n));
		}
		return HpClip.write(W, H, FPS, duration, list, 1, preSkip, packets);
	}

	/** Drops the recording without a clip (the call ended badly, the phone was reset). */
	void cancel() {
		if (active == this) {
			active = null;
		}
		encoder.shutdownNow();
	}

	private static byte[] jpeg(BufferedImage picture) {
		try {
			ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
			ImageWriteParam param = writer.getDefaultWriteParam();
			param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
			param.setCompressionQuality(0.7f);
			ByteArrayOutputStream out = new ByteArrayOutputStream(16 * 1024);
			try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(out)) {
				writer.setOutput(stream);
				writer.write(null, new IIOImage(picture, null, null), param);
			} finally {
				writer.dispose();
			}
			return out.size() <= HpClip.MAX_FRAME_BYTES ? out.toByteArray() : null;
		} catch (Exception e) {
			return null;
		}
	}

	/** Self-check: a few frames and a voice make a clip the server's validator accepts. */
	public static void main(String[] args) throws Exception {
		CallRecorder r = start();
		short[] tone = new short[960];
		for (int i = 0; i < tone.length; i++) {
			tone[i] = (short) (8000 * Math.sin(i * 2 * Math.PI * 440 / RATE));
		}
		for (int f = 0; f < 20; f++) {
			while (!r.wantsFrame()) {
				Thread.sleep(2);
			}
			BufferedImage img = new BufferedImage(W, H, BufferedImage.TYPE_INT_RGB);
			img.getGraphics().fillRect(f * 10, 0, 40, 40);
			r.frame(img);
			r.voice("mic", tone, 1f);
			r.voice("mic", tone, 1f);
			r.voice("mic", tone, 1f);
		}
		Thread.sleep(100);
		byte[] clip = r.finish();
		HpClip.Info info = dev.migzu.handyphone.clip.ClipValidator.validate(clip);
		if (info.frames() < 10 || info.channels() != 1 || active() != null) {
			throw new AssertionError("bad clip " + info);
		}
		System.out.println("CallRecorder self-check ok: " + info.frames() + " frames, " + info.durationMs() + " ms, " + clip.length + " bytes");
	}
}

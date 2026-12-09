package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.net.PhonePayloads;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * FaceTime surroundings: the game sounds this player hears while their camera is on, queued by the game layer's sound listener and sent
 * by the phone each step; and the sounds that come back from the others, played quietly. Phone music, jukeboxes, game music and the
 * interface are never sent.
 */
public final class CallSoundRelay {
	private CallSoundRelay() {
	}

	/** Categories (lowercase {@code SoundSource} names) a call carries. */
	public static final Set<String> SOURCES = Set.of("ambient", "blocks", "hostile", "neutral", "players", "weather");
	/** Sounds heard through the call are this much quieter than the same sound next to you. */
	public static final float GAIN = 0.6f;
	private static final int MAX_QUEUED = 64, MAX_PLAYED_PER_SECOND = 30;

	private static volatile boolean capturing;
	private static final ConcurrentLinkedQueue<PhonePayloads.CallSound> QUEUE = new ConcurrentLinkedQueue<>();
	private static final AtomicInteger QUEUED = new AtomicInteger();
	private static long playWindow;
	private static int played;

	/** The game layer asks before looking at a sound: is a FaceTime camera on now? */
	public static boolean capturing() {
		return capturing;
	}

	static void setCapturing(boolean on) {
		capturing = on;
		if (!on) {
			QUEUE.clear();
			QUEUED.set(0);
		}
	}

	/**
	 * A sound this player heard: {@code volume} 0..1 already lowered by distance. Dropped when too many wait (a modified client would be cut by
	 * the server anyway).
	 */
	public static void offer(String sound, String source, float volume, float pitch) {
		if (!capturing || !SOURCES.contains(source) || volume <= 0.01f || QUEUED.get() >= MAX_QUEUED) {
			return;
		}
		QUEUED.incrementAndGet();
		QUEUE.add(new PhonePayloads.CallSound(sound, source, Math.round(Math.min(volume, 1f) * 255),
			Math.round(Math.max(0.5f, Math.min(pitch, 2f)) * 100)));
	}

	/** Up to one packet's worth of queued sounds (empty if none). */
	static List<PhonePayloads.CallSound> drain() {
		List<PhonePayloads.CallSound> out = new ArrayList<>();
		for (PhonePayloads.CallSound s; out.size() < PhonePayloads.MAX_CALL_SOUNDS && (s = QUEUE.poll()) != null;) {
			QUEUED.decrementAndGet();
			out.add(s);
		}
		return out;
	}

	/** Receiving side: may one more relayed sound play now? (At most 30 a second, whatever the server sends.) */
	public static synchronized boolean mayPlay() {
		long now = System.currentTimeMillis();
		if (now - playWindow >= 1000) {
			playWindow = now;
			played = 0;
		}
		return played++ < MAX_PLAYED_PER_SECOND;
	}
}

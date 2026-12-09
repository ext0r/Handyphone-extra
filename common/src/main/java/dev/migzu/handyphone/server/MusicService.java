package dev.migzu.handyphone.server;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Phone music heard nearby: players send their MP3 player's audio as small Opus frames (already quiet), and this plays them through
 * Simple Voice Chat at the player's position. Frames arrive in bunches (packets are handled on the server tick), so each player has a
 * short queue that one background thread drains at the real rate, one 20 ms frame per player per beat; anything past the queue is
 * dropped, so a client can't make the server buffer or flood more than real time.
 */
final class MusicService {
	/** 0.5 s of audio per player at most. */
	private static final int QUEUE_FRAMES = 25;
	private static final long FRAME_MS = 20;

	private final PhoneService owner;
	private final Map<UUID, ArrayBlockingQueue<byte[]>> queues = new ConcurrentHashMap<>();
	/** Who must not hear each sender (blocks either way), refreshed on the server thread with each packet. */
	private final Map<UUID, Set<UUID>> excluded = new ConcurrentHashMap<>();
	private ScheduledExecutorService pacer;
	private volatile boolean failureLogged;

	MusicService(PhoneService owner) {
		this.owner = owner;
	}

	/** Server thread: the next frames from {@code from} (count and size already capped by the packet decoder). */
	void audio(PhonePlayer from, byte[][] frames) {
		PhoneConfig config = PhoneService.config();
		UUID who = from.getUUID();
		if (!config.musicNearbyEnabled || VoiceStatus.musicSink() == null || owner.isMuted(who) || from.isSpectator()) {
			return;
		}
		Set<UUID> without = new HashSet<>();
		for (PhonePlayer other : owner.onlinePlayers()) {
			UUID id = other.getUUID();
			if (owner.isBlocked(id, who) || owner.isBlocked(who, id)) {
				without.add(id);
			}
		}
		excluded.put(who, without);
		ArrayBlockingQueue<byte[]> queue = queues.computeIfAbsent(who, k -> new ArrayBlockingQueue<>(QUEUE_FRAMES));
		for (byte[] frame : frames) {
			if (frame.length > 0 && !queue.offer(frame)) {
				break;
			}
		}
		startPacer();
	}

	void onDisconnect(UUID who) {
		queues.remove(who);
		excluded.remove(who);
	}

	private synchronized void startPacer() {
		if (pacer != null) {
			return;
		}
		pacer = Executors.newSingleThreadScheduledExecutor(r -> {
			Thread t = new Thread(r, "HandyPhone-Music");
			t.setDaemon(true);
			return t;
		});
		pacer.scheduleAtFixedRate(this::beat, FRAME_MS, FRAME_MS, TimeUnit.MILLISECONDS);
	}

	private void beat() {
		try {
			VoiceStatus.MusicSink sink = VoiceStatus.musicSink();
			if (sink == null) {
				queues.clear();
				return;
			}
			float distance = PhoneService.config().musicNearbyDistance;
			for (Map.Entry<UUID, ArrayBlockingQueue<byte[]>> e : queues.entrySet()) {
				byte[] frame = e.getValue().poll();
				if (frame != null) {
					sink.send(e.getKey(), frame, distance, excluded.getOrDefault(e.getKey(), Set.of()));
				}
			}
		} catch (Throwable t) {
			// A failure here must not kill the scheduled task (later beats would never run); logged once.
			if (!failureLogged) {
				failureLogged = true;
				dev.migzu.handyphone.HandyPhoneCore.LOGGER.error("HandyPhone: error while playing phone music nearby", t);
			}
		}
	}
}

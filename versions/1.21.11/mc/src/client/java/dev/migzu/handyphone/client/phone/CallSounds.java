package dev.migzu.handyphone.client.phone;

import dev.migzu.handyphone.client.os.CallRecorder;
import dev.migzu.handyphone.client.os.CallSoundRelay;
import dev.migzu.handyphone.net.PhonePayloads;
import java.util.List;
import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEventListener;
import net.minecraft.client.sounds.WeighedSoundEvents;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.phys.Vec3;

/**
 * FaceTime surroundings, game side: listens to the sounds the game plays (the same hook as subtitles, no mixin) and queues the ones around
 * the player while their camera is on; plays the sounds the others send, quietly and without a position. Those carry a marker so they are
 * never sent back (no echo between two phones).
 */
public final class CallSounds implements SoundEventListener {
	private static final CallSounds INSTANCE = new CallSounds();
	private static boolean registered;

	/** A sound heard through the call. */
	private static final class Relayed extends SimpleSoundInstance {
		Relayed(Identifier sound, SoundSource source, float volume, float pitch) {
			super(sound, source, volume, pitch, RandomSource.create(), false, 0, SoundInstance.Attenuation.NONE, 0, 0, 0, true);
		}
	}

	private CallSounds() {
	}

	/** Each client tick: registers the listener once, and tells a running call recording which voice channels are the call's. */
	public static void tick(Minecraft mc) {
		if (!registered && mc.getSoundManager() != null) {
			mc.getSoundManager().addListener(INSTANCE);
			registered = true;
		}
		CallRecorder recorder = CallRecorder.active();
		if (recorder != null && mc.getConnection() != null && mc.level != null && (!recorder.hasPlayers() || mc.level.getGameTime() % 20 == 0)) {
			recorder.setPlayers(mc.getConnection().getOnlinePlayerIds());
		}
	}

	@Override
	public void onPlaySound(SoundInstance sound, WeighedSoundEvents events, float range) {
		if (!CallSoundRelay.capturing() || sound instanceof Relayed || sound.isRelative() || sound.isLooping()) {
			return;
		}
		try {
			Identifier id = sound.getIdentifier();
			if (id == null || "handyphone".equals(id.getNamespace())) {
				return;
			}
			Vec3 ear = Minecraft.getInstance().getSoundManager().getListenerTransform().position();
			double dx = sound.getX() - ear.x, dy = sound.getY() - ear.y, dz = sound.getZ() - ear.z;
			double distance = Math.sqrt(dx * dx + dy * dy + dz * dz);
			float reach = sound.getAttenuation() == SoundInstance.Attenuation.NONE ? Float.MAX_VALUE : Math.max(1f, range);
			if (distance > reach) {
				return;
			}
			float near = reach == Float.MAX_VALUE ? 1f : (float) (1 - distance / reach);
			CallSoundRelay.offer(id.toString(), sound.getSource().name().toLowerCase(Locale.ROOT), sound.getVolume() * near, sound.getPitch());
		} catch (RuntimeException e) {
			// Never get in the way of the game's sound.
		}
	}

	/** Plays the sounds around someone in the call (game thread). */
	public static void play(List<PhonePayloads.CallSound> sounds) {
		Minecraft mc = Minecraft.getInstance();
		for (PhonePayloads.CallSound s : sounds) {
			Identifier id = Identifier.tryParse(s.sound());
			if (id == null || !CallSoundRelay.SOURCES.contains(s.source()) || !CallSoundRelay.mayPlay()) {
				continue;
			}
			SoundSource source;
			try {
				source = SoundSource.valueOf(s.source().toUpperCase(Locale.ROOT));
			} catch (IllegalArgumentException e) {
				continue;
			}
			float volume = Math.min(s.volume(), 255) / 255f * CallSoundRelay.GAIN;
			float pitch = Math.max(50, Math.min(s.pitch(), 200)) / 100f;
			mc.getSoundManager().play(new Relayed(id, source, volume, pitch));
		}
	}
}

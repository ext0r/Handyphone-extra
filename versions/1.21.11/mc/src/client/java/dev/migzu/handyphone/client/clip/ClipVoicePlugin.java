package dev.migzu.handyphone.client.clip;

import de.maxhenkel.voicechat.api.Position;
import dev.migzu.handyphone.client.os.CallRecorder;
import de.maxhenkel.voicechat.api.events.ClientReceiveSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;

/**
 * Eventos do Simple Voice Chat no cliente, só para os clipes (1.6 B): a única classe do lado do cliente que toca a API do SVC (sem o SVC
 * ela nunca é carregada). Registrada pelo {@code VoiceLink} (o plugin do HandyPhone no SVC), por reflexão. Ouve o próprio microfone e as vozes de entidades e de pontos do mundo; as estáticas (ligações do HandyPhone,
 * grupos do SVC) ficam de fora. Nunca altera o áudio.
 */
public final class ClipVoicePlugin {
	private ClipVoicePlugin() {
	}

	public static void register(EventRegistration registration) {
		// Só no cliente, sem citar o carregador (como no versions/1.21.1/mc): no servidor dedicado as classes do cliente nem existem.
		ClassLoader loader = ClipVoicePlugin.class.getClassLoader();
		if (loader.getResource("net/minecraft/client/Minecraft.class") == null && loader.getResource("net/minecraft/class_310.class") == null) {
			return;
		}
		registration.registerEvent(ClientSoundEvent.class, event -> {
			ClipVoice.onMicrophone(event.getRawAudio());
			CallRecorder call = CallRecorder.active();
			if (call != null && call.micOn()) {
				call.voice("mic", event.getRawAudio(), 1f);
			}
		});
		registration.registerEvent(ClientReceiveSoundEvent.EntitySound.class, event -> {
			ClipVoice.onEntity(event.getId(), event.getEntityId(), event.getRawAudio(), event.getDistance());
			CallRecorder call = CallRecorder.active();
			if (call != null) {
				call.voice(event.getId(), event.getRawAudio(), 0.6f);
			}
		});
		// FaceTime recording (everyone in the call is shown it): the call's voices, and only those (not voice-chat groups).
		registration.registerEvent(ClientReceiveSoundEvent.StaticSound.class, event -> {
			CallRecorder call = CallRecorder.active();
			if (call != null && call.callChannel(event.getId())) {
				call.voice(event.getId(), event.getRawAudio(), 1f);
			}
		});
		registration.registerEvent(ClientReceiveSoundEvent.LocationalSound.class, event -> {
			CallRecorder call = CallRecorder.active();
			if (call != null) {
				call.voice(event.getId(), event.getRawAudio(), 0.6f);
			}
			Position p = event.getPosition();
			ClipVoice.onLocational(event.getId(), p.getX(), p.getY(), p.getZ(), event.getRawAudio(), event.getDistance());
		});
	}
}

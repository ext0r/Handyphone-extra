package dev.migzu.handyphone.server;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.net.PhonePayloads;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Opções do dono do servidor, em {@code config/handyphone-server.json}. O arquivo é
 * criado com os valores padrão na primeira vez, para o dono ter onde mexer.
 */
public final class PhoneConfig {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/**
	 * Texto que acompanha o arquivo (JSON não tem comentários). É regravado a cada inicialização com o texto
	 * da versão em uso; o que o dono escrever aqui não é guardado.
	 */
	public String _leia_me = LEIA_ME;

	private static final String LEIA_ME = "allowComputerUpload is a CONVENIENCE, not protection: the server can't tell a camera photo from an image "
		+ "from the computer by its bytes, so a modified client can still upload. What limits the damage is validation, size, quota and "
		+ "rate limits, which always apply. | mapRadiusBlocks: the smallest map tile is 512 blocks, so the effective minimum is about 512 "
		+ "blocks (smaller values still deliver the whole 512x512 region that touches the square). | photosEnabled=false refuses new photos "
		+ "(camera, gallery, sending in a chat); photos already in conversations can still be downloaded by the people in them; to remove "
		+ "content use /handyphone wipe. | The server owner can read everything: messages, photos and places are stored as unencrypted JSON "
		+ "and JPEG files in <world>/handyphone/. | If this file has a JSON error, live location, map, location messages, computer upload, "
		+ "photos, calls, scroll.in and video clips (with voice recording and GIFs) are turned OFF until you fix it (see the server log). | Calls: they need the Simple Voice Chat mod (on the server "
		+ "and on every player); without it the Phone app says calls aren't available. Call audio is relayed by the server and is NOT "
		+ "recorded. crossDimensionCalls=false stops people in another dimension from hearing the call. Muting someone (/handyphone mute) "
		+ "also removes their voice from calls. Call audio passes through the server (which, with another plugin, could record it): "
		+ "this mod records nothing. | 'Busy' and 'declined' tell the caller that the number is online (only callers who were not blocked). | "
		+ "scroll.in (publicFeed): photos posted there are seen by EVERYONE on the server; the post never carries where the photo was taken. "
		+ "feedPhotoSource=any (default) also accepts pictures from the computer; feedPhotoSource=camera only accepts photos taken with the phone "
		+ "Camera (like allowComputerUpload this is a CONVENIENCE, not protection: a modified client can claim a picture came from the camera). "
		+ "Moderation: /handyphone post remove <id>, /handyphone reports, and /handyphone wipe also removes posts, likes and comments. | "
		+ "Profile photos: avatarAllowComputerPhotos=true (default) lets players use pictures from the computer as their profile photo; false "
		+ "only accepts Camera photos (a convenience, not protection, like feedPhotoSource). /handyphone avatar remove <player> takes one down. | "
		+ "Video clips (clipsEnabled): short videos with sound recorded with the phone Camera, stored in <world>/handyphone/clips/ with their own "
		+ "quota (clipQuotaMb per player, clipTotalMb for the whole server). A clip records the game sound and, with Simple Voice Chat, the voice of "
		+ "the player and of the people nearby (the audio relayed by a HandyPhone call is never recorded, but someone nearby talking on a call "
		+ "is heard like any nearby voice). clipVoiceRecording=false tells phones not to record voices "
		+ "and allowComputerGifs=false refuses GIFs from the computer: both are a CONVENIENCE, not protection (a modified client can ignore the "
		+ "first and claim a GIF came from the camera). The server checks every clip and decodes each of its frames (JPEG) before storing it. "
		+ "maxClipSeconds is at most 15; a clip is at most 4 MB (about 2 MB per 10 s of fast movement). Moderation: /handyphone clip remove <id>; /handyphone wipe also "
		+ "removes clips.";

	/**
	 * Aceita fotos enviadas do computador (arrastar ou colar). Desligado, o servidor
	 * recusa tudo o que o cliente declara como "do computador" e o app esconde a opção.
	 * <b>É conveniência, não proteção contra clientes modificados</b>: o servidor não tem como
	 * distinguir, pelos bytes, uma foto da câmera de uma imagem qualquer, então um
	 * cliente alterado pode declarar que a imagem veio da câmera. O que realmente
	 * limita o estrago são o tamanho, a cota, a taxa e a validação, valendo sempre.
	 */
	public boolean allowComputerUpload = true;
	/**
	 * Liga o recurso de fotos inteiro. Desligado, o servidor recusa novos envios (câmera, galeria) e o envio de
	 * uma foto em uma conversa ({@code SendPhoto}). Fotos que já estão em conversas continuam podendo ser baixadas
	 * por quem participa delas (esconder o que já existe é com {@code /handyphone wipe}).
	 */
	public boolean photosEnabled = true;
	/** Cota de armazenamento de fotos por jogador, em megabytes. */
	public int photoQuotaMb = 30;
	/** Teto de fotos por jogador, só para o índice não crescer sem limite (no máximo {@link PhonePayloads#MAX_GALLERY}). */
	public int maxPhotosPerPlayer = PhonePayloads.MAX_GALLERY;
	/** Teto de todas as fotos do servidor somadas, em megabytes: contas demais vezes a cota por jogador não podem encher o disco. */
	public int photoTotalMb = 2048;

	/**
	 * Clipes de vídeo (1.6): gravar pela Câmera, guardar e assistir. Desligado, o servidor recusa novos clipes e o celular esconde o modo
	 * Vídeo; clipes que já estão em conversas continuam podendo ser baixados por quem participa (como {@link #photosEnabled}).
	 */
	public boolean clipsEnabled = true;
	/** Cota de clipes por jogador, em megabytes (separada da cota de fotos). Um clipe de 10 s tem de 1,2 a 2 MB (JPEG por quadro). */
	public int clipQuotaMb = 30;
	/** Duração máxima de um clipe, em segundos (1 a 15; padrão 15, decisão do Migzu em 2026-11-30). */
	public int maxClipSeconds = 15;
	/** Teto de clipes por jogador (no máximo {@link PhonePayloads#MAX_GALLERY}). */
	public int maxClipsPerPlayer = 100;
	/** Teto de todos os clipes do servidor somados, em megabytes. */
	public int clipTotalMb = 2048;
	/**
	 * O clipe pode gravar vozes (a do próprio jogador e a de quem está perto, pelo Simple Voice Chat). Falso = o celular grava só o som do
	 * jogo. <b>Conveniência, não proteção:</b> quem obedece é o celular, e um cliente modificado pode ignorar.
	 */
	public boolean clipVoiceRecording = true;
	/**
	 * Aceita GIFs do computador (viram clipes sem som). Desligado, o servidor recusa o que o cliente declara como "do computador". Como o
	 * {@link #allowComputerUpload}, é conveniência, não proteção.
	 */
	public boolean allowComputerGifs = true;

	/** Mandar a localização (a atual ou um ponto marcado) em mensagem. Desligado, o servidor recusa e o app esconde as opções. */
	public boolean locationMessagesEnabled = true;
	/** Compartilhar a localização ao vivo com contatos. Desligado, o servidor recusa e o app esconde a opção. */
	public boolean liveLocationEnabled = true;
	/**
	 * Entregar os tiles do squaremap ao app Mapa. O mapa do squaremap mostra tudo o que já foi explorado,
	 * inclusive bases escondidas; o dono que não quer isso desliga aqui (ou limita com {@link #mapRadiusBlocks}).
	 */
	public boolean mapTilesEnabled = true;
	/**
	 * Só entrega tiles que tocam um quadrado de tantos blocos de raio em volta da posição ATUAL do jogador. 0 = sem limite.
	 * <b>O mínimo efetivo é de cerca de 512 blocos:</b> o menor tile tem 512x512 blocos, então qualquer raio entrega
	 * ao menos a região inteira que toca o quadrado (e até 4 regiões perto de uma borda). Um valor como 64 NÃO
	 * mostra "só 64 blocos".
	 */
	public int mapRadiusBlocks = 0;
	/** Locais salvos por jogador. */
	public int maxSavedPlaces = 32;

	/**
	 * Liga as ligações de voz (precisam do Simple Voice Chat no servidor). Desligado, o servidor recusa ligar e o app
	 * Telefone avisa que não estão disponíveis; chamadas em andamento terminam.
	 */
	public boolean callsEnabled = true;
	/** A voz da ligação atravessa dimensões (quem está no Nether fala com quem está no Overworld). Desligado, só se ouvem na mesma dimensão. */
	public boolean crossDimensionCalls = true;
	/** Pessoas ao mesmo tempo em uma chamada em grupo (etapa 5b); ligações entre duas pessoas não são afetadas. */
	public int maxCallParticipants = 8;
	/** Segundos que a ligação toca antes de virar "não atendeu". */
	public int ringSeconds = 30;
	/** FaceTime: callers can turn their camera on during a call. Frames are only relayed, never stored. */
	public boolean videoCallsEnabled = true;
	/** Most people in one call while video is relayed (each frame is sent to every other person). */
	public int maxVideoParticipants = 4;
	/** Frames per second a player may send; extra frames are dropped. */
	public int maxVideoFps = 24;
	/**
	 * Without squaremap, phones draw their own map from the chunks the game already sent them: surface only, no caves, no players, no
	 * Nether. Off = the map is a plain grid, as before.
	 */
	public boolean exploredMapEnabled = true;
	/**
	 * Music: players can let people near them hear the MP3s they play on the phone, quietly, through Simple Voice Chat (listeners can turn
	 * the "Phone music" volume down or off in its settings). Players muted with /handyphone mute can't. Audio can't be word-filtered.
	 */
	public boolean musicNearbyEnabled = true;
	/** Blocks around a player who hear their music. */
	public int musicNearbyDistance = 12;
	/**
	 * FaceTime surroundings: while a caller's camera is on, the others also hear the game sounds around them and the voices of players near
	 * them (Simple Voice Chat, volume bar "Call background"). Phone music from other players is never sent.
	 */
	public boolean callBackgroundAudio = true;
	/** FaceTime: callers can record the call (both pictures and everyone's voices) as a clip; everyone in the call sees a red badge. */
	public boolean callRecording = true;

	/** Liga o scroll.in (fotos públicas para o servidor todo, 1.4). Desligado, o servidor recusa tudo e o ícone some do celular. */
	public boolean publicFeed = true;
	/**
	 * De onde podem vir as fotos publicadas: {@code any} (padrão desde a 1.5) = também as do computador; {@code camera} = só as tiradas com a
	 * Câmera do celular. É conveniência, não proteção: um cliente modificado pode declarar "câmera" (como no {@link #allowComputerUpload}).
	 * Servidor que já tinha o arquivo da 1.4 continua com o valor gravado nele.
	 */
	public String feedPhotoSource = "any";
	/**
	 * Fotos do computador podem virar foto de perfil (1.5; padrão: sim). Falso = só as tiradas com a Câmera do celular, como o
	 * {@code feedPhotoSource=camera}: conveniência, não proteção (um cliente modificado pode declarar "câmera").
	 */
	public boolean avatarAllowComputerPhotos = true;
	/** Publicações por jogador a cada 24 horas. */
	public int feedPostsPerDay = 10;
	/** Publicações no servidor todo (no máximo 10.000); passando disso, as mais antigas saem do feed (a foto continua na galeria do dono). */
	public int feedMaxPosts = 2000;

	/**
	 * Verdadeiro se o arquivo existe mas não pôde ser lido (JSON inválido): as opções sensíveis estão
	 * desligadas à força e o arquivo do dono não foi tocado. Não vai para o arquivo.
	 */
	private transient boolean failedClosed;

	public boolean failedClosed() {
		return failedClosed;
	}

	public long quotaBytes() {
		return Math.max(1, photoQuotaMb) * 1024L * 1024L;
	}

	public long totalBytes() {
		return Math.max(1, photoTotalMb) * 1024L * 1024L;
	}

	public long clipQuotaBytes() {
		return Math.max(1, clipQuotaMb) * 1024L * 1024L;
	}

	public long clipTotalBytes() {
		return Math.max(1, clipTotalMb) * 1024L * 1024L;
	}

	/**
	 * Lê as opções. <b>Falha fechada:</b> com o arquivo ilegível (uma vírgula a mais, um valor de tipo errado), as
	 * opções que expõem dados (localização ao vivo, mapa, localização em mensagem, envio do computador e fotos) ficam
	 * DESLIGADAS, o log recebe um {@code error} e o arquivo não é sobrescrito, para o dono corrigir o que errou.
	 * Antes, um arquivo ruim fazia tudo voltar ao padrão (tudo ligado) com só um aviso.
	 */
	public static PhoneConfig load(Path configDir) {
		LegacyMigration.migrateConfig(configDir);
		Path file = configDir.resolve("handyphone-server.json");
		PhoneConfig config = new PhoneConfig();
		try {
			if (Files.exists(file)) {
				PhoneConfig read = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), PhoneConfig.class);
				if (read != null) {
					config = read;
				}
			}
		} catch (IOException | RuntimeException e) {
			HandyPhoneCore.LOGGER.error(
				"HandyPhone: {} couldn't be read ({}). For safety these were turned OFF: liveLocationEnabled, mapTilesEnabled, "
					+ "locationMessagesEnabled, allowComputerUpload, photosEnabled, callsEnabled, videoCallsEnabled, exploredMapEnabled, musicNearbyEnabled, callBackgroundAudio, callRecording, publicFeed, clipsEnabled, clipVoiceRecording and allowComputerGifs. The file was not changed; fix the error and restart the server.",
				file, e.toString()
			);
			return failClosed();
		}
		try {
			// Regrava sempre: opções novas de versões futuras aparecem no arquivo com o padrão.
			config.normalize();
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(config) + "\n", StandardCharsets.UTF_8);
		} catch (IOException | RuntimeException e) {
			HandyPhoneCore.LOGGER.warn("Couldn't write {}; the options that were read stay in effect", file, e);
		}
		return config;
	}

	/** As opções com os recursos sensíveis desligados (arquivo de configuração ilegível). */
	static PhoneConfig failClosed() {
		PhoneConfig config = new PhoneConfig();
		config.liveLocationEnabled = false;
		config.mapTilesEnabled = false;
		config.locationMessagesEnabled = false;
		config.allowComputerUpload = false;
		// O dono pode ter desligado as fotos por causa de menores: um erro de vírgula não pode ligá-las de volta.
		config.photosEnabled = false;
		// Ligações também: o dono pode tê-las desligado, e um erro de vírgula não pode ligá-las de volta.
		config.callsEnabled = false;
		config.videoCallsEnabled = false;
		config.exploredMapEnabled = false;
		config.musicNearbyEnabled = false;
		config.callBackgroundAudio = false;
		config.callRecording = false;
		// O feed é público: um erro de vírgula não pode ligá-lo de volta.
		config.publicFeed = false;
		// Clipes gravam a voz de quem está perto: um erro de vírgula não pode ligar de volta nada disso.
		config.clipsEnabled = false;
		config.clipVoiceRecording = false;
		config.allowComputerGifs = false;
		config.failedClosed = true;
		return config;
	}

	/** Corrige valores fora da faixa (um número absurdo no arquivo não pode virar um limite absurdo no servidor). */
	void normalize() {
		_leia_me = LEIA_ME;
		photoQuotaMb = Math.max(1, Math.min(photoQuotaMb, 4096));
		maxPhotosPerPlayer = Math.max(1, Math.min(maxPhotosPerPlayer, PhonePayloads.MAX_GALLERY));
		photoTotalMb = Math.max(photoQuotaMb, Math.min(photoTotalMb, 1_000_000));
		mapRadiusBlocks = Math.max(0, Math.min(mapRadiusBlocks, 30_000_000));
		maxSavedPlaces = Math.max(1, Math.min(maxSavedPlaces, 100));
		maxCallParticipants = Math.max(2, Math.min(maxCallParticipants, 32));
		ringSeconds = Math.max(5, Math.min(ringSeconds, 120));
		maxVideoParticipants = Math.max(2, Math.min(maxVideoParticipants, 8));
		maxVideoFps = Math.max(1, Math.min(maxVideoFps, 30));
		musicNearbyDistance = Math.max(4, Math.min(musicNearbyDistance, 32));
		if (!"any".equals(feedPhotoSource)) {
			feedPhotoSource = "camera";
		}
		feedPostsPerDay = Math.max(1, Math.min(feedPostsPerDay, 200));
		feedMaxPosts = Math.max(10, Math.min(feedMaxPosts, 10_000));
		clipQuotaMb = Math.max(1, Math.min(clipQuotaMb, 4096));
		maxClipSeconds = Math.max(1, Math.min(maxClipSeconds, 15));
		maxClipsPerPlayer = Math.max(1, Math.min(maxClipsPerPlayer, PhonePayloads.MAX_GALLERY));
		clipTotalMb = Math.max(clipQuotaMb, Math.min(clipTotalMb, 1_000_000));
	}
}

package dev.migzu.handyphone.client.net;

import dev.migzu.handyphone.client.os.Lang;
import dev.migzu.handyphone.client.os.PhoneBackend;
import dev.migzu.handyphone.client.os.PhoneData;
import dev.migzu.handyphone.client.os.PhoneOS;
import dev.migzu.handyphone.client.phone.PhoneController;
import dev.migzu.handyphone.fabric.client.FabricClientNet;
import dev.migzu.handyphone.net.PhonePayloads;
import dev.migzu.handyphone.photo.PhotoCodec;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;

/**
 * Ponte entre a rede do jogo e o celular: transforma os pacotes do servidor em
 * dados do {@link PhoneOS} e os pedidos do celular em pacotes.
 */
public final class PhoneClientNet implements PhoneBackend {
	private static final PhoneClientNet INSTANCE = new PhoneClientNet();
	/** Quanto esperar pela resposta do servidor a um envio de foto antes de desistir dele. */
	private static final long UPLOAD_RESULT_TIMEOUT_MS = 30_000;

	/** Um envio de foto (ou de clipe de vídeo, 1.6) aguardando a vez ou em andamento. */
	private static final class PendingUpload {
		final int token;
		final byte[] bytes;
		final int source;
		final boolean clip;
		int nextChunk;
		boolean endSent;
		long startedAt;

		PendingUpload(int token, byte[] bytes, int source) {
			this(token, bytes, source, false);
		}

		PendingUpload(int token, byte[] bytes, int source, boolean clip) {
			this.token = token;
			this.bytes = bytes;
			this.source = source;
			this.clip = clip;
		}
	}

	/** Partes de clipe mandadas por tick (um clipe tem até 256; uma foto vai uma por tick, como sempre). */
	private static final int CLIP_CHUNKS_PER_TICK = 4;

	private record TileKey(int epoch, int zoom, int x, int z) {
	}

	/** Partes de uma foto sendo recebidas. */
	private static final class Download {
		final int count;
		int next;
		final ByteArrayOutputStream bytes = new ByteArrayOutputStream();

		Download(int count) {
			this.count = count;
		}
	}

	// Tudo abaixo só é mexido na thread do jogo.
	private final ArrayDeque<PendingUpload> uploadQueue = new ArrayDeque<>();
	private PendingUpload activeUpload;
	private int nextToken = 1;
	/** Muda a cada desconexão: trabalho de uma sessão (decodificação, envio na fila) nunca vale na seguinte. */
	private volatile int generation;
	/** Fotos pedidas e ainda não recebidas (chave: id * 2, mais 1 para foto inteira); só o que foi pedido é aceito. */
	private final Set<Long> requested = new HashSet<>();
	private final Map<Long, Download> downloads = new HashMap<>();
	/** O clipe pedido agora (1.6 C; um de cada vez), ou -1, e as partes dele chegando. */
	private long requestedClip = -1;
	private Download clipDownload;
	/** Tiles pedidos e ainda não recebidos; só o que foi pedido é aceito. */
	private final Set<TileKey> requestedTiles = new HashSet<>();
	private final Map<TileKey, Download> tileDownloads = new HashMap<>();
	/** Decodificar JPEG não pode acontecer na thread do jogo nem na de desenho. */
	private final ExecutorService decoder = Executors.newSingleThreadExecutor(r -> {
		Thread thread = new Thread(r, "HandyPhone-PhotoDecode");
		thread.setDaemon(true);
		return thread;
	});

	private PhoneClientNet() {
	}

	/** Ticks desde que entrou no servidor (o anúncio dos canais chega logo depois da entrada). */
	private int joinedTicks;

	/**
	 * Servidor sem o HandyPhone (nenhum canal do celular anunciado uns segundos depois de entrar): a câmera e a Galeria passam a usar só a
	 * pasta deste computador. Se o servidor anunciar os canais depois, volta ao normal.
	 */
	private void tickLocalMode(net.minecraft.client.Minecraft mc, PhoneOS os) {
		if (mc.getConnection() == null) {
			return;
		}
		joinedTicks++;
		boolean modded = FabricClientNet.canSend(PhonePayloads.UploadBegin.TYPE);
		if (modded || joinedTicks > 60) {
			synchronized (os) {
				os.setLocalOnly(!modded);
			}
		}
	}

	/** Nome da pasta das fotos locais: o endereço do servidor, ou o nome do mundo de um jogador (o LocalPhotos limpa os caracteres). */
	private static String placeName(net.minecraft.client.Minecraft mc) {
		net.minecraft.client.multiplayer.ServerData server = mc.getCurrentServer();
		if (server != null && server.ip != null && !server.ip.isBlank()) {
			return server.ip;
		}
		var single = mc.getSingleplayerServer();
		if (single != null) {
			return "singleplayer_" + single.getWorldData().getLevelName();
		}
		return "unknown";
	}

	public static void register() {
		PhoneOS os = PhoneController.INSTANCE.os;

		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> {
			INSTANCE.joinedTicks = 0;
			synchronized (os) {
				os.setBackend(INSTANCE);
				os.setLocalPhotoPlace(placeName(mc));
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			INSTANCE.resetPhotoState();
			dev.migzu.handyphone.client.clip.ClipRules.clear();
			synchronized (os) {
				os.clearData();
			}
		});
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			INSTANCE.tickUploads();
			INSTANCE.tickLocalMode(mc, os);
		});

		FabricClientNet.receive(PhonePayloads.Sync.TYPE, (packet, ctx) -> {
			Map<String, String> contacts = new LinkedHashMap<>();
			for (PhonePayloads.ContactEntry contact : packet.contacts()) {
				contacts.put(contact.number(), contact.name());
			}
			List<PhoneData.Conversation> conversations = new ArrayList<>();
			for (PhonePayloads.ConversationEntry entry : packet.conversations()) {
				conversations.add(conversationOf(entry));
			}
			synchronized (os) {
				os.applySync(packet.number(), contacts, conversations);
			}
		});
		FabricClientNet.receive(PhonePayloads.ConvUpdate.TYPE, (packet, ctx) -> {
			PhoneData.Conversation c = conversationOf(packet.entry());
			synchronized (os) {
				os.applyConversation(c);
			}
		});
		FabricClientNet.receive(PhonePayloads.Blocked.TYPE, (packet, ctx) -> {
			List<String> numbers = List.copyOf(packet.numbers());
			synchronized (os) {
				os.applyBlocked(numbers);
			}
		});

		FabricClientNet.receive(PhonePayloads.Messages.TYPE, (packet, ctx) -> {
			List<PhoneData.Message> messages = new ArrayList<>();
			for (PhonePayloads.MessageEntry m : packet.messages()) {
				PhonePayloads.Loc l = m.loc();
				PhoneData.Loc loc = l == null ? null : new PhoneData.Loc(l.stamped(), l.dimension(), l.x(), l.hasY(), l.y(), l.z(), l.label());
				messages.add(new PhoneData.Message(m.seq(), m.sender(), m.time(), m.text(), m.photo(), loc));
			}
			synchronized (os) {
				os.applyMessages(packet.conversation(), packet.history(), packet.focus(), messages);
			}
		});

		FabricClientNet.receive(PhonePayloads.Notice.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.notify(Lang.t("handyphone.banner.notice"), Lang.notice(packet.key(), packet.args()), -1);
			}
		});

		// Clipes de vídeo (1.6): as regras do servidor e a lista; sem este pacote (servidor antigo) não há modo Vídeo.
		FabricClientNet.receive(PhonePayloads.ClipGallery.TYPE, (packet, ctx) -> {
			dev.migzu.handyphone.client.clip.ClipRules.apply(packet);
			List<PhoneData.GalleryClip> clips = new ArrayList<>();
			for (PhonePayloads.ClipEntry entry : packet.clips()) {
				clips.add(new PhoneData.GalleryClip(entry.id(), entry.time(), entry.size(), entry.durationMs(), entry.audio()));
			}
			synchronized (os) {
				os.applyClipGallery(clips, packet.usedBytes(), packet.quotaBytes(), packet.enabled(), packet.maxSeconds(), packet.gifs());
			}
		});

		FabricClientNet.receive(PhonePayloads.Gallery.TYPE, (packet, ctx) -> {
			List<PhoneData.GalleryPhoto> photos = new ArrayList<>();
			for (PhonePayloads.PhotoEntry entry : packet.photos()) {
				photos.add(new PhoneData.GalleryPhoto(entry.id(), entry.time(), entry.size()));
			}
			synchronized (os) {
				os.applyGallery(photos, packet.usedBytes(), packet.quotaBytes(), packet.importAllowed());
			}
		});
		FabricClientNet.receive(PhonePayloads.PhotoData.TYPE, (packet, ctx) -> INSTANCE.onPhotoData(os, packet));
		FabricClientNet.receive(PhonePayloads.ClipData.TYPE, (packet, ctx) -> INSTANCE.onClipData(os, packet));
		FabricClientNet.receive(PhonePayloads.ClipMeta.TYPE, (packet, ctx) -> {
			List<PhoneData.GalleryClip> clips = new ArrayList<>();
			for (PhonePayloads.ClipEntry entry : packet.clips()) {
				clips.add(new PhoneData.GalleryClip(entry.id(), entry.time(), entry.size(), entry.durationMs(), entry.audio()));
			}
			synchronized (os) {
				os.applyClipMeta(clips);
			}
		});
		FabricClientNet.receive(PhonePayloads.ConvLastClips.TYPE, (packet, ctx) -> {
			java.util.Map<Long, Integer> clips = new java.util.HashMap<>();
			for (PhonePayloads.LastClip entry : packet.clips()) {
				clips.put(entry.conversation(), entry.seq());
			}
			synchronized (os) {
				os.applyLastClips(clips);
			}
		});
		FabricClientNet.receive(PhonePayloads.PhotoUnavailable.TYPE, (packet, ctx) -> {
			if (!packet.thumb() && packet.id() == INSTANCE.requestedClip) {
				INSTANCE.requestedClip = -1;
				INSTANCE.clipDownload = null;
				synchronized (os) {
					os.applyClipUnavailable(packet.id(), packet.retry());
				}
				return;
			}
			long key = photoKey(packet.id(), packet.thumb());
			INSTANCE.requested.remove(key);
			INSTANCE.downloads.remove(key);
			synchronized (os) {
				os.applyPhotoFailed(packet.id(), packet.thumb(), packet.retry());
			}
		});
		FabricClientNet.receive(PhonePayloads.UploadResult.TYPE, (packet, ctx) -> INSTANCE.onUploadResult(os, packet));
		FabricClientNet.receive(PhonePayloads.PhotoInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyPhotoInfo(new PhoneData.PhotoInfo(packet.id(), packet.time(), packet.width(), packet.height(), packet.size(), packet.imported(),
					packet.dimension(), packet.x(), packet.y(), packet.z()));
			}
		});

		// scroll.in (1.4). Servidor antigo nunca manda o FeedInfo: o ícone nem aparece.
		FabricClientNet.receive(PhonePayloads.FeedInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyFeedInfo(packet.available(), packet.cameraOnly(), packet.maxCaption(), packet.maxComment(), packet.me(), packet.meName(), packet.admin());
			}
		});
		FabricClientNet.receive(PhonePayloads.FeedPage.TYPE, (packet, ctx) -> {
			java.util.List<PhoneData.FeedPost> posts = new java.util.ArrayList<>();
			for (PhonePayloads.FeedPostEntry e : packet.posts()) {
				posts.add(feedPost(e));
			}
			synchronized (os) {
				os.applyFeedPage(packet.author(), packet.before(), posts, packet.more());
			}
		});
		FabricClientNet.receive(PhonePayloads.FeedPost.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyFeedPost(feedPost(packet.entry()));
			}
		});
		FabricClientNet.receive(PhonePayloads.FeedGone.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyFeedGone(packet.id());
			}
		});
		FabricClientNet.receive(PhonePayloads.FeedComments.TYPE, (packet, ctx) -> {
			java.util.List<PhoneData.FeedComment> list = new java.util.ArrayList<>();
			for (PhonePayloads.FeedCommentEntry c : packet.comments()) {
				list.add(new PhoneData.FeedComment(c.id(), c.author(), c.name(), c.time(), c.text(), c.mine()));
			}
			synchronized (os) {
				os.applyFeedComments(packet.post(), list);
			}
		});
		FabricClientNet.receive(PhonePayloads.FeedEligible.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyFeedEligible(packet.ids());
			}
		});
		FabricClientNet.receive(PhonePayloads.FeedActivity.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyFeedActivity(packet.kind(), packet.name(), packet.post());
			}
		});
		// Grupos (1.5).
		FabricClientNet.receive(PhonePayloads.GroupInvites.TYPE, (packet, ctx) -> {
			List<PhoneData.Invite> list = new ArrayList<>();
			for (PhonePayloads.InviteEntry e : packet.invites()) {
				list.add(new PhoneData.Invite(e.conversation(), e.title(), e.inviter(), e.members(), e.time()));
			}
			synchronized (os) {
				os.applyGroupInvites(list);
			}
		});
		// Fotos de perfil (1.5): decodificadas aqui, fora da trava (imagens pequenas; ilegível = sem foto).
		FabricClientNet.receive(PhonePayloads.AvatarData.TYPE, (packet, ctx) -> {
			java.awt.image.BufferedImage image = null;
			if (packet.version() > 0 && packet.jpeg().length > 0) {
				try {
					image = dev.migzu.handyphone.photo.PhotoCodec.decodeStored(packet.jpeg());
				} catch (dev.migzu.handyphone.photo.PhotoCodec.PhotoException | RuntimeException e) {
					image = null;
				}
			}
			java.awt.image.BufferedImage decoded = image;
			synchronized (os) {
				os.applyAvatar(packet.kind(), packet.key(), decoded == null && packet.version() > 0 ? 0 : packet.version(), decoded);
			}
		});
		FabricClientNet.receive(PhonePayloads.GroupInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyGroupInfo(new PhoneData.GroupInfo(packet.conversation(), packet.owner(), packet.members(), packet.pending(), packet.manage()));
			}
		});

		FabricClientNet.receive(PhonePayloads.MapInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyMapInfo(
					packet.installed(), packet.rendered(), packet.maxZoom(), packet.dimension(), packet.epoch(),
					packet.liveEnabled(), packet.messagesEnabled(), packet.maxPlaces()
				);
			}
			// Os pedidos e as partes da época anterior não valem mais.
			INSTANCE.requestedTiles.removeIf(key -> key.epoch() != packet.epoch());
			INSTANCE.tileDownloads.keySet().removeIf(key -> key.epoch() != packet.epoch());
		});
		FabricClientNet.receive(PhonePayloads.TileData.TYPE, (packet, ctx) -> INSTANCE.onTileData(os, packet));
		FabricClientNet.receive(PhonePayloads.TileUnavailable.TYPE, (packet, ctx) -> {
			TileKey key = new TileKey(packet.epoch(), packet.zoom(), packet.x(), packet.z());
			INSTANCE.requestedTiles.remove(key);
			INSTANCE.tileDownloads.remove(key);
			synchronized (os) {
				if (packet.reason() == PhonePayloads.TILE_UNCHANGED) {
					os.applyTileUnchanged(packet.epoch(), packet.zoom(), packet.x(), packet.z());
				} else {
					os.applyTileFailed(packet.epoch(), packet.zoom(), packet.x(), packet.z(), packet.reason() != PhonePayloads.TILE_MISSING);
				}
			}
		});
		FabricClientNet.receive(PhonePayloads.Live.TYPE, (packet, ctx) -> {
			long now = System.currentTimeMillis();
			List<PhoneData.Live> entries = new ArrayList<>();
			for (PhonePayloads.LiveEntry e : packet.entries()) {
				entries.add(new PhoneData.Live(e.number(), e.state(), e.dimension(), e.x(), e.y(), e.z(), now + e.secondsLeft() * 1000L));
			}
			synchronized (os) {
				os.applyLive(entries);
			}
		});
		FabricClientNet.receive(PhonePayloads.ShareStatus.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyShareStatus(packet.active(), packet.secondsLeft(), packet.audience());
			}
		});
		FabricClientNet.receive(PhonePayloads.Places.TYPE, (packet, ctx) -> {
			List<PhoneData.Place> places = new ArrayList<>();
			for (PhonePayloads.PlaceEntry p : packet.places()) {
				places.add(new PhoneData.Place(p.id(), p.name(), p.dimension(), p.x(), p.hasY(), p.y(), p.z(), p.color()));
			}
			synchronized (os) {
				os.applyPlaces(places);
			}
		});
		FabricClientNet.receive(PhonePayloads.CallSoundsFrom.TYPE, (packet, ctx) -> {
			boolean wanted;
			synchronized (os) {
				wanted = os.wantsCallSounds(packet.number());
			}
			if (wanted) {
				Minecraft.getInstance().execute(() -> dev.migzu.handyphone.client.phone.CallSounds.play(packet.sounds()));
			}
		});
		// Only listened on, so the server sees this version (see PhonePayloads.Protocol).
		FabricClientNet.receive(PhonePayloads.Protocol.TYPE, (packet, ctx) -> {
		});
		FabricClientNet.receive(PhonePayloads.CallRecording.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyCallRecording(packet.number(), packet.on());
			}
		});
		FabricClientNet.receive(PhonePayloads.ExtrasInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyExtrasInfo(packet.exploredMap(), packet.musicNearby(), packet.callSounds(), packet.callRecording());
			}
		});
		FabricClientNet.receive(PhonePayloads.VideoInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyVideoInfo(packet.enabled());
			}
		});
		FabricClientNet.receive(PhonePayloads.CallVideoFrame.TYPE, (packet, ctx) -> {
			// Parts put back together, then decoded before taking the lock; a frame that is not a small JPEG is ignored (empty = camera off).
			byte[] jpeg = VIDEO_PARTS.add(packet.number(), packet.seq(), packet.part(), packet.parts(), packet.data());
			if (jpeg == null) {
				return;
			}
			java.awt.image.BufferedImage frame = PhoneOS.decodeVideoFrame(jpeg);
			if (frame == null && jpeg.length > 0) {
				return;
			}
			synchronized (os) {
				os.applyVideoFrame(packet.number(), frame);
			}
		});
		FabricClientNet.receive(PhonePayloads.CallInfo.TYPE, (packet, ctx) -> {
			synchronized (os) {
				os.applyCallInfo(packet.available(), packet.crossDimension());
			}
		});
		FabricClientNet.receive(PhonePayloads.CallLog.TYPE, (packet, ctx) -> {
			List<PhoneData.CallLogEntry> entries = new ArrayList<>();
			for (PhonePayloads.CallLogEntry e : packet.entries()) {
				entries.add(new PhoneData.CallLogEntry(e.time(), e.conversation(), e.number(), e.group(), e.outgoing(), e.answered(), e.seconds()));
			}
			synchronized (os) {
				os.applyCallLog(entries);
			}
		});
		FabricClientNet.receive(PhonePayloads.CallUpdate.TYPE, (packet, ctx) -> {
			List<PhoneData.CallPart> parts = new ArrayList<>();
			for (PhonePayloads.CallPart part : packet.parts()) {
				parts.add(new PhoneData.CallPart(part.number(), part.joined(), part.voice(), part.muted()));
			}
			synchronized (os) {
				os.applyCall(packet.id(), packet.state(), packet.reason(), packet.conversation(), packet.muted(), packet.voice(), packet.seconds(), parts);
			}
		});
	}

	private static PhoneData.Conversation conversationOf(PhonePayloads.ConversationEntry entry) {
		PhoneData.Conversation c = new PhoneData.Conversation();
		c.id = entry.id();
		c.group = entry.group();
		c.title = entry.title();
		c.members = List.copyOf(entry.members());
		c.unread = entry.unread();
		c.lastSeq = entry.lastSeq();
		c.lastSender = entry.lastSender();
		c.lastText = entry.lastText();
		c.lastPhoto = entry.lastPhoto();
		c.lastLocation = entry.lastLocation();
		c.lastTime = entry.lastTime();
		return c;
	}

	private static long photoKey(long id, boolean thumb) {
		return id * 2 + (thumb ? 0 : 1);
	}

	private void resetPhotoState() {
		generation++;
		Minecraft.getInstance().execute(() -> {
			uploadQueue.clear();
			activeUpload = null;
			requestedClip = -1;
			clipDownload = null;
			requested.clear();
			downloads.clear();
			requestedTiles.clear();
			tileDownloads.clear();
		});
	}

	// ------------------------------------------------------------------ fotos: download

	/** Junta as partes de uma foto pedida e a decodifica fora da thread do jogo. Tudo é conferido: o servidor também pode errar. */
	/** Partes do clipe pedido: só o id pedido, em ordem, com teto de partes e de bytes (o servidor pode ser hostil). */
	private void onClipData(PhoneOS os, PhonePayloads.ClipData packet) {
		if (packet.id() != requestedClip) {
			return;
		}
		int maxParts = dev.migzu.handyphone.clip.HpClip.MAX_BYTES / PhonePayloads.MAX_CHUNK + 1;
		if (packet.index() == 0) {
			if (packet.count() < 1 || packet.count() > maxParts) {
				requestedClip = -1;
				synchronized (os) {
					os.applyClipUnavailable(packet.id(), false);
				}
				return;
			}
			clipDownload = new Download(packet.count());
		}
		Download download = clipDownload;
		if (download == null || packet.index() != download.next || packet.count() != download.count
			|| download.bytes.size() + packet.data().length > dev.migzu.handyphone.clip.HpClip.MAX_BYTES) {
			clipDownload = null;
			long id = requestedClip;
			requestedClip = -1;
			synchronized (os) {
				os.applyClipUnavailable(id, false);
			}
			return;
		}
		download.bytes.writeBytes(packet.data());
		download.next++;
		if (download.next < download.count) {
			return;
		}
		clipDownload = null;
		requestedClip = -1;
		byte[] bytes = download.bytes.toByteArray();
		synchronized (os) {
			os.applyClipData(packet.id(), bytes);
		}
	}

	@Override
	public void requestClip(long id) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.getConnection() != null && FabricClientNet.canSend(PhonePayloads.ClipGet.TYPE)) {
				if (requestedClip == id && clipDownload != null) {
					return; // já chegando: pedir de novo jogaria fora as partes que ainda vêm (e o clipe ia para "erro")
				}
				requestedClip = id;
				clipDownload = null;
				FabricClientNet.send(new PhonePayloads.ClipGet(id));
			} else {
				PhoneOS os = PhoneController.INSTANCE.os;
				synchronized (os) {
					os.applyClipUnavailable(id, false);
				}
			}
		});
	}

	private void onPhotoData(PhoneOS os, PhonePayloads.PhotoData packet) {
		long key = photoKey(packet.id(), packet.thumb());
		if (!requested.contains(key)) {
			return;
		}
		int maxParts = PhotoCodec.MAX_PHOTO_BYTES / PhonePayloads.MAX_CHUNK + 1;
		Download download = downloads.get(key);
		if (packet.index() == 0) {
			if (packet.count() < 1 || packet.count() > maxParts) {
				requested.remove(key);
				return;
			}
			download = new Download(packet.count());
			downloads.put(key, download);
		}
		if (download == null || packet.index() != download.next || packet.count() != download.count
			|| download.bytes.size() + packet.data().length > PhotoCodec.MAX_PHOTO_BYTES) {
			downloads.remove(key);
			requested.remove(key);
			return;
		}
		download.bytes.writeBytes(packet.data());
		download.next++;
		if (download.next < download.count) {
			return;
		}
		downloads.remove(key);
		requested.remove(key);
		byte[] bytes = download.bytes.toByteArray();
		long id = packet.id();
		boolean thumb = packet.thumb();
		int session = generation;
		decoder.execute(() -> {
			try {
				BufferedImage image = PhotoCodec.decodeStored(bytes);
				synchronized (os) {
					if (session == generation) {
						os.applyPhoto(id, thumb, image);
					}
				}
			} catch (PhotoCodec.PhotoException | RuntimeException e) {
				synchronized (os) {
					if (session == generation) {
						os.applyPhotoFailed(id, thumb, false);
					}
				}
			}
		});
	}

	// ------------------------------------------------------------------ tiles do mapa

	/** Junta as partes de um tile pedido e o decodifica fora da thread do jogo. O cabeçalho do PNG é conferido antes. */
	private void onTileData(PhoneOS os, PhonePayloads.TileData packet) {
		TileKey key = new TileKey(packet.epoch(), packet.zoom(), packet.x(), packet.z());
		if (!requestedTiles.contains(key)) {
			return;
		}
		int maxParts = PhonePayloads.MAX_TILE_BYTES / PhonePayloads.MAX_CHUNK + 1;
		Download download = tileDownloads.get(key);
		if (packet.index() == 0) {
			if (packet.count() < 1 || packet.count() > maxParts) {
				requestedTiles.remove(key);
				return;
			}
			download = new Download(packet.count());
			tileDownloads.put(key, download);
		}
		if (download == null || packet.index() != download.next || packet.count() != download.count
			|| download.bytes.size() + packet.data().length > PhonePayloads.MAX_TILE_BYTES) {
			tileDownloads.remove(key);
			requestedTiles.remove(key);
			return;
		}
		download.bytes.writeBytes(packet.data());
		download.next++;
		if (download.next < download.count) {
			return;
		}
		tileDownloads.remove(key);
		requestedTiles.remove(key);
		byte[] bytes = download.bytes.toByteArray();
		int session = generation;
		long stamp = packet.stamp();
		decoder.execute(() -> {
			BufferedImage image = decodeTile(bytes);
			synchronized (os) {
				if (session == generation) {
					if (image != null) {
						os.applyTile(key.epoch(), key.zoom(), key.x(), key.z(), image, stamp);
					} else {
						os.applyTileFailed(key.epoch(), key.zoom(), key.x(), key.z(), false);
					}
				}
			}
		});
	}

	/** Lê o PNG só se as dimensões declaradas couberem em 512x512 (nenhuma imagem gigante decodificada por engano). Null se inválido. */
	private static BufferedImage decodeTile(byte[] bytes) {
		try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(bytes))) {
			var readers = ImageIO.getImageReadersByFormatName("png");
			if (input == null || !readers.hasNext()) {
				return null;
			}
			ImageReader reader = readers.next();
			try {
				reader.setInput(input, true, true);
				int width = reader.getWidth(0), height = reader.getHeight(0);
				if (width < 1 || height < 1 || width > 512 || height > 512) {
					return null;
				}
				return reader.read(0);
			} finally {
				reader.dispose();
			}
		} catch (IOException | RuntimeException e) {
			return null;
		}
	}

	// ------------------------------------------------------------------ fotos: envio

	/**
	 * Um envio por vez (o servidor também só aceita um): começa, manda uma parte por tick,
	 * termina e espera a resposta antes de passar para o próximo da fila.
	 */
	/** Fotos a apagar num servidor antigo (sem o pacote de várias), mandadas aos poucos. */
	private final java.util.ArrayDeque<Long> slowDeletes = new java.util.ArrayDeque<>();
	private int slowDeleteTicks;

	private void tickUploads() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.getConnection() == null) {
			slowDeletes.clear();
			return;
		}
		if (!slowDeletes.isEmpty() && ++slowDeleteTicks % 4 == 0) {
			deletePhoto(slowDeletes.poll());
		}
		if (activeUpload == null) {
			activeUpload = uploadQueue.poll();
			if (activeUpload == null) {
				return;
			}
			activeUpload.startedAt = System.currentTimeMillis();
			if (activeUpload.clip) {
				FabricClientNet.send(new PhonePayloads.ClipUploadBegin(activeUpload.token, activeUpload.bytes.length, activeUpload.source));
			} else {
				FabricClientNet.send(new PhonePayloads.UploadBegin(
					activeUpload.token, activeUpload.bytes.length, PhotoCodec.FORMAT_JPEG, activeUpload.source
				));
			}
			return;
		}
		PendingUpload upload = activeUpload;
		int from = upload.nextChunk * PhonePayloads.MAX_CHUNK;
		if (from < upload.bytes.length) {
			for (int n = 0; n < (upload.clip ? CLIP_CHUNKS_PER_TICK : 1) && from < upload.bytes.length; n++) {
				int to = Math.min(upload.bytes.length, from + PhonePayloads.MAX_CHUNK);
				FabricClientNet.send(new PhonePayloads.UploadChunk(upload.nextChunk++, Arrays.copyOfRange(upload.bytes, from, to)));
				from = upload.nextChunk * PhonePayloads.MAX_CHUNK;
			}
		} else if (!upload.endSent) {
			upload.endSent = true;
			FabricClientNet.send(new PhonePayloads.UploadEnd(upload.token));
		} else if (System.currentTimeMillis() - upload.startedAt > UPLOAD_RESULT_TIMEOUT_MS) {
			activeUpload = null;
			PhoneOS os = PhoneController.INSTANCE.os;
			synchronized (os) {
				if (upload.clip) {
					os.applyClipUploadResult(false);
				} else {
					os.applyUploadResult(false);
				}
				os.notify(Lang.t("handyphone.banner.photos"), Lang.t("handyphone.photo.upload_timeout"), -1);
			}
		}
	}

	private void onUploadResult(PhoneOS os, PhonePayloads.UploadResult result) {
		// Só o resultado do envio em andamento conta: uma resposta atrasada de um envio já desistido não pode descontar outro.
		if (activeUpload == null || activeUpload.token != result.token()) {
			return;
		}
		boolean clip = activeUpload.clip;
		activeUpload = null;
		synchronized (os) {
			if (clip) {
				os.applyClipUploadResult(result.ok());
			} else {
				os.applyUploadResult(result.ok());
			}
		}
	}

	/**
	 * Os pedidos saem do celular com a trava do PhoneOS presa (às vezes na thread
	 * de desenho), então o envio é repassado para a thread do jogo.
	 */
	private static final dev.migzu.handyphone.client.os.VideoAssembler VIDEO_PARTS = new dev.migzu.handyphone.client.os.VideoAssembler();
	private final java.util.concurrent.atomic.AtomicInteger videoSeq = new java.util.concurrent.atomic.AtomicInteger();

	private static void send(PhonePayloads.Payload payload) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.getConnection() != null && FabricClientNet.canSend(payload.type())) {
				FabricClientNet.send(payload);
			}
		});
	}

	@Override
	public void open(long conversation, int have) {
		send(new PhonePayloads.Open(conversation, have));
	}

	@Override
	public void openDirect(String number) {
		send(new PhonePayloads.OpenDirect(number));
	}

	@Override
	public void send(long conversation, String text) {
		send(new PhonePayloads.Send(conversation, text));
	}

	@Override
	public void markRead(long conversation, int seq) {
		send(new PhonePayloads.Read(conversation, seq));
	}

	@Override
	public void setContact(String number, String name) {
		send(new PhonePayloads.Contact(number, name));
	}

	@Override
	public void createGroup(String title, List<String> numbers) {
		send(new PhonePayloads.CreateGroup(title, numbers));
	}

	@Override
	public void block(String number, boolean on) {
		send(new PhonePayloads.Block(number, on));
	}

	@Override
	public void leaveGroup(long conversation) {
		send(new PhonePayloads.LeaveGroup(conversation));
	}

	@Override
	public void avatarSet(int kind, long target, long photo, int x, int y, int size) {
		send(new PhonePayloads.AvatarSet(kind, target, photo, x, y, size));
	}

	@Override
	public void avatarGet(int kind, String key) {
		send(new PhonePayloads.AvatarGet(kind, key));
	}

	@Override
	public void avatarEligible() {
		send(new PhonePayloads.AvatarEligibleGet());
	}

	@Override
	public void groupInvite(long conversation, List<String> numbers) {
		send(new PhonePayloads.GroupInvite(conversation, numbers));
	}

	@Override
	public void groupAnswer(long conversation, boolean accept) {
		send(new PhonePayloads.GroupAnswer(conversation, accept));
	}

	@Override
	public void groupRename(long conversation, String title) {
		send(new PhonePayloads.GroupRename(conversation, title));
	}

	@Override
	public void groupInfo(long conversation) {
		send(new PhonePayloads.GroupInfoGet(conversation));
	}

	@Override
	public void requestPhoto(long id, boolean thumb) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.getConnection() != null && FabricClientNet.canSend(PhonePayloads.PhotoGet.TYPE)) {
				requested.add(photoKey(id, thumb));
				FabricClientNet.send(new PhonePayloads.PhotoGet(id, thumb));
			}
		});
	}

	@Override
	public boolean uploadPhoto(byte[] jpeg, boolean fromComputer) {
		// Chamado fora da thread do jogo (a de imagens): a conferência real da conexão é feita dentro do mc.execute.
		Minecraft mc = Minecraft.getInstance();
		int source = fromComputer ? PhonePayloads.SOURCE_IMPORT : PhonePayloads.SOURCE_CAMERA;
		int session = generation;
		mc.execute(() -> {
			if (session == generation && mc.getConnection() != null && FabricClientNet.canSend(PhonePayloads.UploadBegin.TYPE)) {
				uploadQueue.add(new PendingUpload(nextToken++, jpeg, source));
			} else {
				PhoneOS os = PhoneController.INSTANCE.os;
				synchronized (os) {
					os.applyUploadResult(false);
				}
			}
		});
		return true;
	}

	@Override
	public boolean uploadClip(byte[] clip, boolean fromComputer) {
		// Chamado fora da thread do jogo (a que monta o clipe); como as fotos, a conexão é conferida dentro do mc.execute.
		Minecraft mc = Minecraft.getInstance();
		int source = fromComputer ? PhonePayloads.SOURCE_IMPORT : PhonePayloads.SOURCE_CAMERA;
		int session = generation;
		mc.execute(() -> {
			if (session == generation && mc.getConnection() != null && FabricClientNet.canSend(PhonePayloads.ClipUploadBegin.TYPE)) {
				uploadQueue.add(new PendingUpload(nextToken++, clip, source, true));
			} else {
				PhoneOS os = PhoneController.INSTANCE.os;
				synchronized (os) {
					os.applyClipUploadResult(false);
				}
			}
		});
		return true;
	}

	private static PhoneData.FeedPost feedPost(PhonePayloads.FeedPostEntry e) {
		return new PhoneData.FeedPost(e.id(), e.author(), e.name(), e.time(), e.caption(), e.photo(), e.likes(), e.liked(), e.comments(), e.mine());
	}

	/** Manda um pedido do scroll.in só se o servidor conhece o canal (servidor antigo: nada). */
	private static void sendFeed(PhonePayloads.Payload payload) {
		if (FabricClientNet.canSend(payload.type())) {
			send(payload);
		}
	}

	@Override
	public void feedGet(String author, long before) {
		sendFeed(new PhonePayloads.FeedGet(author, before));
	}

	@Override
	public void feedEligible() {
		sendFeed(new PhonePayloads.FeedEligibleGet());
	}

	@Override
	public void feedPublish(long photo, String caption) {
		sendFeed(new PhonePayloads.FeedPublish(photo, caption));
	}

	@Override
	public void feedLike(long post, boolean on) {
		sendFeed(new PhonePayloads.FeedLike(post, on));
	}

	@Override
	public void feedComments(long post) {
		sendFeed(new PhonePayloads.FeedCommentsGet(post));
	}

	@Override
	public void feedComment(long post, String text) {
		sendFeed(new PhonePayloads.FeedComment(post, text));
	}

	@Override
	public void feedCommentDelete(long post, long comment) {
		sendFeed(new PhonePayloads.FeedCommentDelete(post, comment));
	}

	@Override
	public void feedDelete(long post) {
		sendFeed(new PhonePayloads.FeedDelete(post));
	}

	@Override
	public void feedReport(long post) {
		sendFeed(new PhonePayloads.FeedReport(post));
	}

	@Override
	public void deletePhoto(long id) {
		send(new PhonePayloads.PhotoDelete(id));
	}

	@Override
	public void requestPhotoInfo(long id) {
		if (FabricClientNet.canSend(PhonePayloads.PhotoInfoGet.TYPE)) {
			send(new PhonePayloads.PhotoInfoGet(id));
		}
	}

	@Override
	public void deletePhotos(java.util.List<Long> ids) {
		if (!FabricClientNet.canSend(PhonePayloads.PhotoDeleteMany.TYPE)) {
			// Servidor de antes da 1.3: uma a uma, espalhadas (5 por segundo): todas de uma vez estourariam o orçamento de pacotes do
			// servidor (60 fichas) e, com centenas, a conexão cairia por excesso.
			slowDeletes.addAll(ids);
			return;
		}
		for (int from = 0; from < ids.size(); from += PhonePayloads.MAX_DELETE_MANY) {
			send(new PhonePayloads.PhotoDeleteMany(ids.subList(from, Math.min(ids.size(), from + PhonePayloads.MAX_DELETE_MANY))));
		}
	}

	@Override
	public void sendPhoto(long conversation, long photo) {
		send(new PhonePayloads.SendPhoto(conversation, photo));
	}

	@Override
	public void requestTile(int epoch, int zoom, int x, int z, long have) {
		Minecraft mc = Minecraft.getInstance();
		mc.execute(() -> {
			if (mc.getConnection() != null && FabricClientNet.canSend(PhonePayloads.TileGet.TYPE)) {
				requestedTiles.add(new TileKey(epoch, zoom, x, z));
				FabricClientNet.send(new PhonePayloads.TileGet(epoch, zoom, x, z, have));
			}
		});
	}

	@Override
	public void sendLocation(long conversation) {
		send(new PhonePayloads.SendLocation(conversation));
	}

	@Override
	public void sendPin(long conversation, int x, int z) {
		send(new PhonePayloads.SendPin(conversation, x, z));
	}

	@Override
	public void shareStart(int duration, long conversation, List<String> numbers) {
		send(new PhonePayloads.ShareStart(duration, conversation, numbers));
	}

	@Override
	public void shareStop() {
		send(new PhonePayloads.ShareStop());
	}

	@Override
	public void watch(boolean on) {
		send(new PhonePayloads.Watch(on));
	}

	@Override
	public void savePlace(String name, String dimension, int x, boolean hasY, int y, int z, int color) {
		send(new PhonePayloads.PlaceSave(name, dimension, x, hasY, y, z, color));
	}

	@Override
	public void editPlace(long id, String name, int color) {
		send(new PhonePayloads.PlaceEdit(id, name, color));
	}

	@Override
	public void sendPlace(long conversation, long place) {
		send(new PhonePayloads.SendPlace(conversation, place));
	}

	@Override
	public void deletePlace(long id) {
		send(new PhonePayloads.PlaceDelete(id));
	}

	@Override
	public void callStart(String number) {
		send(new PhonePayloads.CallStart(number));
	}

	@Override
	public void callGroup(long conversation) {
		send(new PhonePayloads.CallGroup(conversation));
	}

	@Override
	public void callAnswer(long id) {
		send(new PhonePayloads.CallAnswer(id));
	}

	@Override
	public void callDecline(long id) {
		send(new PhonePayloads.CallDecline(id));
	}

	@Override
	public void callMute(long id, boolean on) {
		send(new PhonePayloads.CallMute(id, on));
	}

	@Override
	public void callVideo(long id, byte[] jpeg) {
		// Split under the ~32 KB client packet limit; the receivers put the parts back together.
		int seq = videoSeq.incrementAndGet();
		byte[][] parts = dev.migzu.handyphone.client.os.VideoAssembler.split(jpeg);
		for (int i = 0; i < parts.length; i++) {
			send(new PhonePayloads.CallVideo(id, seq, i, parts.length, parts[i]));
		}
	}

	@Override
	public void musicAudio(byte[][] frames) {
		send(new PhonePayloads.MusicAudio(frames));
	}

	@Override
	public void callSounds(long id, List<PhonePayloads.CallSound> sounds) {
		send(new PhonePayloads.CallSounds(id, sounds));
	}

	@Override
	public void callRecord(long id, boolean on) {
		send(new PhonePayloads.CallRecord(id, on));
	}
}

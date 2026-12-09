package dev.migzu.handyphone.client.os;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * O que o celular sabe, espelhando o servidor: o próprio número, os contatos e as
 * conversas. O cliente nunca inventa esses dados; só guarda o que o servidor mandou.
 */
public final class PhoneData {
	/** Número do jogador, só dígitos; vazio enquanto o servidor não respondeu. */
	public String number = "";
	/** Contatos: número -> nome escolhido pelo jogador. */
	public final Map<String, String> contacts = new LinkedHashMap<>();
	/** Conversas, da mais recente para a mais antiga. */
	public final List<Conversation> conversations = new ArrayList<>();
	/** Números que o jogador bloqueou (o servidor esconde tudo o que vem deles; quem foi bloqueado não sabe). */
	public final List<String> blocked = new ArrayList<>();
	/** Fotos da galeria, da mais recente para a mais antiga. */
	public final List<GalleryPhoto> gallery = new ArrayList<>();
	/** Quanto da cota de fotos o jogador usa, e a cota total (em bytes); a cota 0 = o servidor ainda não disse. */
	public long photoUsedBytes, photoQuotaBytes;
	/** O servidor aceita fotos enviadas do computador (arrastar/colar)? */
	public boolean importAllowed = true;
	/** Clipes de vídeo (1.6): o servidor aceita? (falso também em servidor antigo, que nem manda as regras) */
	public boolean clipsEnabled;
	/** O servidor aceita GIF animado do computador como clipe ({@code allowComputerGifs}). */
	public boolean clipGifs;
	/** Duração máxima de um clipe neste servidor, em segundos. */
	public int clipMaxSeconds;
	/** Cota de clipes usada e total, em bytes. */
	public long clipUsedBytes, clipQuotaBytes;
	/** Clipes da galeria, do mais recente para o mais antigo. */
	public final List<GalleryClip> clips = new ArrayList<>();
	/** Clipes vistos em conversas e no scroll.in (o servidor avisa com {@code clip_meta}): id -> duração e som. Até 2000. */
	public final java.util.LinkedHashMap<Long, GalleryClip> clipMeta = new java.util.LinkedHashMap<>(64, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(java.util.Map.Entry<Long, GalleryClip> eldest) {
			return size() > 2000;
		}
	};

	/**
	 * Conversas cuja última mensagem é um clipe (o servidor avisa com {@code conv_last_clip}): id da conversa -> número da mensagem. Vale só
	 * enquanto for o {@code lastSeq} da entrada da lista.
	 */
	public final Map<Long, Integer> lastClips = new java.util.HashMap<>();

	/** O id (de uma foto numa mensagem ou publicação) é um clipe de vídeo? Devolve os dados dele, ou null. */
	public GalleryClip clip(long id) {
		if (id == 0) {
			return null;
		}
		for (GalleryClip c : clips) {
			if (c.id() == id) {
				return c;
			}
		}
		return clipMeta.get(id);
	}
	/** O que já foi baixado de fotos (com limite de memória). */
	public final PhotoCache photos = new PhotoCache();

	// ---- localização
	/** O que o servidor oferece de mapa e localização (vazio até ele responder). */
	public MapInfo map = new MapInfo();
	/** Locais salvos pelo jogador. */
	public final List<Place> places = new ArrayList<>();
	/** Quem compartilha a localização com o jogador agora. */
	public final List<Live> live = new ArrayList<>();
	/** O compartilhamento do próprio jogador. */
	public Share share = new Share();
	/** Onde o jogador está (vem do próprio jogo, só para desenhar). */
	public final SelfPos self = new SelfPos();
	/** Tiles do mapa já baixados. */
	final TileCache tiles = new TileCache();
	/** Rota ativa ("Ir até aqui"), ou null. */
	public Route route;

	// ---- ligações
	/** O servidor já disse se existem ligações aqui? Sem isso (servidor sem o mod) o app Telefone avisa "sem sinal". */
	public boolean callInfoReceived;
	/** Ligações existem neste servidor (ligadas na configuração e com o Simple Voice Chat no ar). */
	public boolean callsAvailable;
	/** FaceTime: the server relays video in calls. */
	public boolean videoAvailable;
	/** Music: the server relays what nearby players listen to. */
	/** Music: the server lets people nearby hear the phone's music (Simple Voice Chat running and allowed). */
	public boolean musicNearbyAllowed;
	/** FaceTime: the server relays the game sounds and voices around a caller whose camera is on. */
	public boolean callSoundsAllowed;
	/** FaceTime: the server lets callers record calls. */
	public boolean callRecordingAllowed;
	/** A voz atravessa dimensões neste servidor. */
	public boolean callsCrossDimension = true;
	/** A ligação do jogador agora (estado {@link #CALL_NONE} se não há). */
	public final Call call = new Call();
	/** O histórico de chamadas ("recentes"), da mais recente para a mais antiga. */
	public final List<CallLogEntry> callLog = new ArrayList<>();

	/** Prefixo do texto de uma mensagem de sistema ("saiu:123456"); igual ao {@code PhonePayloads.SYSTEM_LEFT}. */
	public static final String SYSTEM_LEFT = "saiu:";
	/** Entrou no grupo por convite (1.5); igual ao {@code PhonePayloads.SYSTEM_JOINED}. */
	public static final String SYSTEM_JOINED = "entrou:";
	/** O dono renomeou o grupo (1.5): "nome:&lt;número&gt;:&lt;nome novo&gt;"; igual ao {@code PhonePayloads.SYSTEM_RENAMED}. */
	public static final String SYSTEM_RENAMED = "nome:";
	/** Prefixo das mensagens de sistema de chamada ("chamada:fim:75"); igual ao {@code PhonePayloads.SYSTEM_CALL}. */
	public static final String SYSTEM_CALL = "chamada:";

	/** Uma linha dos recentes. {@code number}: ligação direta = o outro número; chamada em grupo = quem chamou. */
	public record CallLogEntry(long time, long conversation, String number, boolean group, boolean outgoing, boolean answered, int seconds) {
	}

	/** Conversas que o celular guarda na lista (o servidor honesto manda no máximo 400 no Sync). */
	public static final int MAX_CONVERSATIONS = 600;

	/** Mensagens guardadas no cliente por conversa (o servidor guarda 300 e manda 100 ao abrir). */
	public static final int MAX_MESSAGES_PER_CONVERSATION = 300;

	/** Estados de {@link Call#state}; iguais aos {@code CALL_*} do protocolo. */
	public static final int CALL_NONE = 0, CALL_OUTGOING = 1, CALL_INCOMING = 2, CALL_ACTIVE = 3, CALL_ENDED = 4;
	/** Motivos de {@link Call#reason}; iguais aos {@code END_*} do protocolo. */
	public static final int END_HANGUP = 0, END_NO_ANSWER = 1, END_DECLINED = 2, END_BUSY = 3, END_FAILED = 4, END_MISSED = 5;

	/** Estados de {@link Live#state()}; iguais aos {@code LIVE_*} do protocolo (o PhoneOS não importa classes do jogo). */
	public static final int LIVE_POSITION = 0, LIVE_OTHER_DIMENSION = 1, LIVE_PAUSED = 2, LIVE_IDLE = 3;

	/** Situação do mapa e das opções de localização no servidor. */
	public static final class MapInfo {
		public boolean received;
		public boolean installed;
		public boolean rendered;
		public int maxZoom = -1;
		public String dimension = "";
		public boolean liveEnabled = true;
		public boolean messagesEnabled = true;
		public int maxPlaces = 32;
		/** The server lets the phone draw its own explored map when it has no squaremap. */
		public boolean exploredAllowed;
	}

	/** Uma pessoa na ligação; a voz já vem resolvida pelo servidor. */
	public record CallPart(String number, boolean joined, boolean voice, boolean muted) {
	}

	/** O retrato da ligação do jogador, como o servidor mandou. O celular só desenha; não calcula estado de ligação. */
	public static final class Call {
		public long id;
		public int state = CALL_NONE;
		public int reason;
		public long conversation;
		public boolean muted;
		/** O próprio jogador tem a voz ligada. */
		public boolean voice = true;
		public List<CallPart> parts = List.of();
		/** Relógio local do instante em que a ligação foi atendida (só com {@link #CALL_ACTIVE}), para contar a duração. */
		public long answeredLocalMs;
		/** Duração, em segundos, de uma ligação encerrada. */
		public int endedSeconds;
		/** A tela da ligação foi minimizada (o jogador voltou ao celular); uma barra mostra que a ligação segue. */
		public boolean minimized;
		/** Instante (relógio local, ms) em que a tela de "encerrada" some sozinha. */
		public long endedUntilMs;
		/** FaceTime: this player's camera is on in the call. */
		public boolean video;
		/** FaceTime: front camera (the game view turns to face the player) instead of the back one. */
		public boolean selfie = true;
		/** FaceTime: the newest frame from each person (by number) and when it arrived (local ms). */
		public final Map<String, java.awt.image.BufferedImage> frames = new LinkedHashMap<>();
		public final Map<String, Long> frameAt = new LinkedHashMap<>();
		/** FaceTime: the others (by number) recording this call now. */
		public final java.util.Set<String> recorders = new java.util.LinkedHashSet<>();

		public void clear() {
			id = 0;
			state = CALL_NONE;
			reason = 0;
			conversation = 0;
			muted = false;
			voice = true;
			parts = List.of();
			answeredLocalMs = 0;
			endedSeconds = 0;
			minimized = false;
			endedUntilMs = 0;
			video = false;
			selfie = true;
			frames.clear();
			frameAt.clear();
			recorders.clear();
		}

		/** Os números das outras pessoas da ligação. */
		public String firstNumber() {
			return parts.isEmpty() ? "" : parts.get(0).number();
		}
	}

	/**
	 * O que o áudio e o HUD do jogo precisam saber da ligação, em um objeto imutável publicado sem trava
	 * ({@link PhoneOS#callView()}).
	 */
	public record CallView(long id, int state, int reason, boolean muted, int joined) {
		public static final CallView NONE = new CallView(0, CALL_NONE, 0, false, 0);
	}

	/**
	 * Contadores das bolinhas de notificação na tela do jogo (1.5), lidos pelo HUD sem a trava ({@link PhoneOS#badges()}): mensagens não
	 * lidas, chamadas perdidas ainda não vistas no Telefone, pessoas que começaram a compartilhar a localização e ainda não foram vistas no
	 * Mapa, curtidas e comentários (e denúncias, para administradores) no scroll.in desde a última vez no app.
	 */
	/** Um convite para um grupo (1.5): o grupo, o nome dele, quem convidou, quantos já estão e quando. */
	public record Invite(long conversation, String title, String inviter, int members, long time) {
	}

	/** Informações de um grupo (1.5): dono, membros (o mais antigo primeiro), convidados pendentes e se o jogador pode mudar o grupo. */
	public record GroupInfo(long conversation, String owner, List<String> members, List<String> pending, boolean manage) {
	}

	/** Convites pendentes (o mais novo primeiro). */
	public final List<Invite> invites = new ArrayList<>();
	/** O servidor sabe convidar, adicionar e renomear (mandou a lista de convites ao entrar; um servidor 1.4 nunca manda). */
	public boolean groupsV2;
	/** As últimas informações de grupo pedidas, ou null. */
	public GroupInfo groupInfo;

	/** Uma curtida, comentário ou denúncia (administradores) no scroll.in, para a aba Atividade (1.5; só na memória, desta sessão). */
	public record FeedActivity(int kind, String name, long post, long time) {
	}

	/** Atividade do scroll.in, a mais nova primeiro (até {@link #MAX_FEED_ACTIVITY}). */
	public final List<FeedActivity> feedActivity = new ArrayList<>();
	public static final int MAX_FEED_ACTIVITY = 50;

	public record Badges(int messages, int missed, int live, int feed, List<Integer> order) {
		/** Tipos, na ordem do {@link #order}. */
		public static final int MESSAGES = 0, MISSED = 1, LIVE = 2, FEED = 3;
		public static final Badges NONE = new Badges(0, 0, 0, 0, List.of());

		/** Quantas de um tipo. */
		public int count(int type) {
			return switch (type) {
				case MESSAGES -> messages;
				case MISSED -> missed;
				case LIVE -> live;
				default -> feed;
			};
		}

		public boolean any() {
			return messages > 0 || missed > 0 || live > 0 || feed > 0;
		}
	}

	/** Um local salvo; {@code color} é o índice na paleta de {@link Geo#placeColor}. */
	public record Place(long id, String name, String dimension, int x, boolean hasY, int y, int z, int color) {
	}

	/**
	 * Alguém compartilhando com o jogador.
	 *
	 * @param state um dos {@code PhonePayloads.LIVE_*}; as coordenadas só valem em LIVE_POSITION
	 * @param until instante (relógio local) em que o prazo acaba
	 */
	public record Live(String number, int state, String dimension, int x, int y, int z, long until) {
	}

	public static final class Share {
		public boolean active;
		public long until;
		public List<String> audience = List.of();
	}

	/**
	 * Onde o jogador está. Os campos são {@code volatile} porque quem escreve (o tick do jogo) não pega a trava
	 * do PhoneOS: a thread de desenho a segura durante cada quadro e o jogo não pode esperar por ela.
	 */
	public static final class SelfPos {
		/** Uma leitura consistente (dimensão, x, y, z e olhar do mesmo instante), ou null; use esta quando o conjunto importa. */
		public volatile Fix fix;
		public volatile boolean known;
		public volatile String dimension = "";
		public volatile double x, y, z;
		/** Direção do olhar em graus, como no jogo (0 = sul, 90 = oeste). */
		public volatile float yaw;
		/** Nome do bioma já traduzido para o idioma do jogo. */
		public volatile String biome = "";
	}

	/** Posição do mesmo instante, publicada de uma vez (os campos soltos de {@link SelfPos} podem se misturar entre dois ticks). */
	public record Fix(String dimension, double x, double y, double z, float yaw) {
	}

	/** O que o HUD do jogo precisa saber, em um objeto imutável publicado sem trava ({@link PhoneOS#hud()}). */
	public record HudView(boolean sharing, long shareUntil, boolean hasRoute, String routeLabel, String routeDimension, int routeX, int routeZ, boolean routeKnown) {
		public static final HudView NONE = new HudView(false, 0, false, "", "", 0, 0, false);
	}

	/**
	 * Destino da rota. Para um contato ({@code contact} != null) a posição acompanha o que o servidor manda;
	 * {@code known} é falso enquanto não há coordenadas utilizáveis (outra dimensão, sem sinal).
	 */
	public static final class Route {
		public String label = "";
		public String dimension = "";
		public int x, z;
		public boolean known = true;
		public String contact;
	}

	/** Um ponto do mundo anexado a uma mensagem. {@code stamped}: localização de quem enviou; senão, um ponto marcado. */
	public record Loc(boolean stamped, String dimension, int x, boolean hasY, int y, int z, String label) {
	}

	/**
	 * @param photo id da foto anexada, ou 0 se a mensagem é só texto
	 * @param loc   ponto do mundo anexado, ou null
	 */
	public record Message(int seq, String sender, long time, String text, long photo, Loc loc) {
		/** Mensagem de sistema (como "saiu do grupo"): o servidor a manda sem remetente. */
		public boolean system() {
			return sender.isEmpty();
		}

		/** Texto curto para avisos e listas: a própria mensagem, "Foto" ou "Localização". */
		public String preview() {
			return preview(false);
		}

		/** @param clip a foto da mensagem é um clipe de vídeo ("Clipe" em vez de "Foto") */
		public String preview(boolean clip) {
			if (loc != null) {
				return !loc.label().isEmpty() ? Lang.t("handyphone.preview.place", loc.label()) : Lang.t(loc.stamped() ? "handyphone.preview.location" : "handyphone.preview.pin");
			}
			return text.isEmpty() && photo != 0 ? Lang.t(clip ? "handyphone.preview.clip" : "handyphone.preview.photo") : text;
		}
	}

	/** Uma foto da galeria; os pixels vêm do {@link PhotoCache}. */
	/**
	 * Informações de uma foto vindas do servidor (1.3). {@code dimension} vazia = sem local (foto do computador, antiga, ou de outra
	 * pessoa: o servidor só conta o local ao dono).
	 */
	public record PhotoInfo(long id, long time, int width, int height, int size, boolean imported, String dimension, int x, int y, int z) {
		public boolean hasPlace() {
			return !dimension.isEmpty();
		}
	}

	/** Quantas fotos da pasta local a Galeria mostra no máximo (as mais novas). */
	public static final int MAX_GALLERY_LOCAL = 500;

	/** Informações já recebidas, por foto (pedidas ao abrir o painel "i"). */
	public final java.util.Map<Long, PhotoInfo> photoInfo = new java.util.HashMap<>();

	/** Um clipe de vídeo da galeria (1.6). */
	public record GalleryClip(long id, long time, int size, int durationMs, boolean audio) {
	}

	public record GalleryPhoto(long id, long time, int size) {
	}

	// ---- scroll.in (1.4: fotos públicas do servidor)
	/** O servidor já disse se o scroll.in existe aqui? Sem isso (servidor antigo ou sem o mod) o ícone não aparece. */
	public boolean feedInfoReceived;
	/** O scroll.in está ligado neste servidor. */
	public boolean feedAvailable;
	/** Tamanho máximo da legenda e do comentário que o servidor aceita. */
	public int feedMaxCaption = 256, feedMaxComment = 150;
	/** Só fotos da Câmera podem ser publicadas (o servidor confere; o celular só esconde as outras). */
	public boolean feedCameraOnly = true;
	/** O id de autor do próprio jogador e o nome com que ele aparece (para abrir o próprio perfil). */
	public String feedMe = "", feedMeName = "";
	/** O jogador é administrador do servidor (o menu da publicação mostra o id, para o comando de remover). */
	public boolean feedAdmin;
	/** Fotos da galeria que podem ser publicadas, ou null enquanto o servidor não respondeu. */
	public java.util.Set<Long> feedEligible;
	/** O feed de todos, do mais novo para o mais antigo (só as páginas já baixadas). */
	public final FeedList feed = new FeedList();
	/** Publicações de um perfil (quem foi tocado por último). */
	public final FeedList profile = new FeedList();
	/** Comentários já baixados, por publicação. */
	public final java.util.Map<Long, List<FeedComment>> feedComments = new java.util.HashMap<>();

	/**
	 * Uma publicação. {@code author} é um id opaco do autor (nunca o número); {@code name} é o que se mostra.
	 * {@code mine}: é do próprio jogador (pode apagar).
	 */
	public record FeedPost(long id, String author, String name, long time, String caption, long photo, int likes, boolean liked, int comments,
		boolean mine) {
	}

	/** Um comentário; {@code mine} = do próprio jogador (pode apagar). */
	public record FeedComment(long id, String author, String name, long time, String text, boolean mine) {
	}

	/** Uma lista paginada do feed (o de todos ou o de um perfil). */
	public static final class FeedList {
		/** Autor do perfil (vazio = o feed de todos). */
		public String author = "";
		public String name = "";
		public final List<FeedPost> posts = new ArrayList<>();
		/** O servidor tem mais páginas depois da última. */
		public boolean more;
		/** Já chegou ao menos uma página. */
		public boolean loaded;
		/** Uma página foi pedida e ainda não chegou. */
		public boolean loading;
		/** Quando o pedido saiu (relógio do PhoneOS): sem resposta em alguns segundos (pacote descartado), dá para pedir de novo. */
		public double loadingAt;

		public void clear() {
			posts.clear();
			more = false;
			loaded = false;
			loading = false;
		}

		/** Troca uma publicação já baixada pela versão nova (curtida, comentário). */
		public boolean replace(FeedPost post) {
			for (int i = 0; i < posts.size(); i++) {
				if (posts.get(i).id() == post.id()) {
					posts.set(i, post);
					return true;
				}
			}
			return false;
		}

		public FeedPost find(long id) {
			for (FeedPost p : posts) {
				if (p.id() == id) {
					return p;
				}
			}
			return null;
		}
	}

	/** Publicações guardadas por lista no cliente (o servidor manda páginas pequenas). */
	public static final int MAX_FEED_POSTS = 300;

	public static final class Conversation {
		public long id;
		public boolean group;
		public String title = "";
		/** Números dos participantes, incluindo o próprio jogador. */
		public List<String> members = List.of();
		public int unread;
		public int lastSeq;
		public String lastSender = "";
		public String lastText = "";
		public boolean lastPhoto;
		public boolean lastLocation;
		public long lastTime;
		/** O histórico completo já chegou (e não só mensagens soltas recebidas ao vivo)? Só então vale mandar o {@code have} ao abrir. */
		public boolean historyLoaded;
		/** Mensagens já recebidas do servidor, em ordem. */
		public final List<Message> messages = new ArrayList<>();
	}

	/** O contato (ou número) está compartilhando com o jogador? Retorna a entrada, ou null. */
	public Live liveOf(String number) {
		for (Live l : live) {
			if (l.number().equals(number)) {
				return l;
			}
		}
		return null;
	}

	public Conversation conversation(long id) {
		for (Conversation c : conversations) {
			if (c.id == id) {
				return c;
			}
		}
		return null;
	}

	public int unreadTotal() {
		int total = 0;
		for (Conversation c : conversations) {
			total += c.unread;
		}
		return total;
	}

	/** A frase de uma mensagem de sistema, com o nome que o jogador deu ao contato. */
	public String systemText(String raw) {
		if (raw.startsWith(SYSTEM_LEFT)) {
			return Lang.t("handyphone.system.left", displayName(raw.substring(SYSTEM_LEFT.length())));
		}
		if (raw.startsWith(SYSTEM_JOINED)) {
			return Lang.t("handyphone.system.joined", displayName(raw.substring(SYSTEM_JOINED.length())));
		}
		if (raw.startsWith(SYSTEM_RENAMED)) {
			String[] parts = raw.substring(SYSTEM_RENAMED.length()).split(":", 2);
			return Lang.t("handyphone.system.renamed", displayName(parts[0]), parts.length > 1 ? parts[1] : "");
		}
		if (raw.startsWith(SYSTEM_CALL)) {
			String[] parts = raw.substring(SYSTEM_CALL.length()).split(":", 2);
			String arg = parts.length > 1 ? parts[1] : "";
			switch (parts[0]) {
				case "fim" -> {
					long seconds = 0;
					try {
						seconds = Long.parseLong(arg);
					} catch (NumberFormatException ignored) {
						// texto estranho de um servidor hostil: mostra a duração zerada
					}
					return Lang.t("handyphone.system.call_duration", duration(seconds));
				}
				case "perdida" -> {
					return arg.equals(number) ? Lang.t("handyphone.system.call_unanswered") : Lang.t("handyphone.system.call_missed", displayName(arg));
				}
				case "inicio" -> {
					return Lang.t("handyphone.system.call_started", displayName(arg));
				}
				default -> {
					return "";
				}
			}
		}
		return "";
	}

	/** 75 vira "01:15", 3700 vira "1:01:40". */
	public static String duration(long seconds) {
		seconds = Math.max(0, seconds);
		long h = seconds / 3600, m = seconds / 60 % 60, s = seconds % 60;
		return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
	}

	/**
	 * A última mensagem da conversa é um clipe? Pelo aviso do servidor ({@link #lastClips}) ou, se a mensagem já está no celular (chegou
	 * ao vivo ou a conversa foi aberta), pelo id dela.
	 */
	boolean lastIsClip(Conversation c) {
		Integer seq = lastClips.get(c.id);
		if (seq != null && seq == c.lastSeq) {
			return true;
		}
		if (!c.messages.isEmpty()) {
			Message m = c.messages.get(c.messages.size() - 1);
			return m.seq() == c.lastSeq && clip(m.photo()) != null;
		}
		return false;
	}

	/** O texto que a lista mostra como última mensagem de uma conversa. */
	public String lastPreview(Conversation c) {
		if (c.lastSender.isEmpty() && (c.lastText.startsWith(SYSTEM_LEFT) || c.lastText.startsWith(SYSTEM_CALL))) {
			return systemText(c.lastText);
		}
		String text = c.lastLocation ? Lang.t("handyphone.preview.location")
			: c.lastText.isEmpty() && c.lastPhoto ? Lang.t(lastIsClip(c) ? "handyphone.preview.clip" : "handyphone.preview.photo") : c.lastText;
		if (text.isEmpty()) {
			return Lang.t("handyphone.preview.empty");
		}
		return c.lastSender.equals(number) ? Lang.t("handyphone.preview.you", text) : c.group ? Lang.t("handyphone.preview.sender", displayName(c.lastSender), text) : text;
	}

	/** O último número da mensagem mais recente que o celular tem de uma conversa (0 = nenhuma). */
	public int haveSeq(Conversation c) {
		return !c.historyLoaded || c.messages.isEmpty() ? 0 : c.messages.get(c.messages.size() - 1).seq();
	}

	/** O número está bloqueado? */
	public boolean isBlocked(String number) {
		return blocked.contains(number);
	}

	/** "123456" vira "123-456". */
	public static String formatNumber(String digits) {
		return digits.length() > 3 ? digits.substring(0, 3) + "-" + digits.substring(3) : digits;
	}

	/** Nome do contato, ou o número formatado se não estiver na agenda. */
	public String displayName(String number) {
		if (number.equals(this.number)) {
			return Lang.t("handyphone.you");
		}
		String name = contacts.get(number);
		return name != null ? name : formatNumber(number);
	}

	/** Título da conversa: nome do grupo, ou o outro participante. */
	public String titleOf(Conversation c) {
		if (c.group) {
			return c.title;
		}
		for (String member : c.members) {
			if (!member.equals(number)) {
				return displayName(member);
			}
		}
		return Lang.t("handyphone.chat.default_title");
	}

	/** Na conversa individual, o número da outra pessoa; null em grupos. */
	public String peerOf(Conversation c) {
		if (!c.group) {
			for (String member : c.members) {
				if (!member.equals(number)) {
					return member;
				}
			}
		}
		return null;
	}
}

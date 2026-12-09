package dev.migzu.handyphone.client.os;

import java.util.List;

/**
 * Pedidos que o celular faz ao servidor. O {@link PhoneOS} não conhece a rede do
 * jogo; quem implementa isto é a camada de rede do cliente. As respostas voltam
 * pelos métodos {@code apply...} do PhoneOS.
 */
public interface PhoneBackend extends TileSource {
	/**
	 * Pede o histórico de uma conversa e a marca como lida.
	 *
	 * @param have número da última mensagem que o celular já tem dela (0 = nenhuma): o servidor só manda o que vem depois
	 */
	void open(long conversation, int have);

	/** Abre (criando se preciso) a conversa individual com um número. */
	void openDirect(String number);

	void send(long conversation, String text);

	void markRead(long conversation, int seq);

	/** Salva ou renomeia um contato; nome vazio remove. */
	void setContact(String number, String name);

	void createGroup(String title, List<String> numbers);

	/** Bloqueia ({@code on}) ou desbloqueia um número: o servidor esconde tudo o que vier dele, sem avisá-lo. */
	void block(String number, boolean on);

	/** Sai de um grupo. */
	void leaveGroup(long conversation);

	/** Pede os bytes de uma foto (ou da miniatura dela); a resposta volta por {@link PhoneOS#applyPhoto}. */
	void requestPhoto(long id, boolean thumb);

	/**
	 * Envia uma foto já pronta (JPEG reduzido) para a galeria, em partes.
	 *
	 * @param fromComputer true se veio de um arquivo do computador (arrastado ou colado), false se da câmera
	 * @return false se não há servidor com o mod para receber
	 */
	boolean uploadPhoto(byte[] jpeg, boolean fromComputer);

	/**
	 * Envia um clipe de vídeo (1.6, arquivo HPCLIP) para a galeria; a resposta chega por {@link PhoneOS#applyClipUploadResult}. Falso se
	 * não dá para enviar agora (sem servidor ou servidor antigo).
	 */
	default boolean uploadClip(byte[] clip, boolean fromComputer) {
		return false;
	}

	/**
	 * Pede o arquivo de um clipe (1.6 C). A resposta chega por {@link PhoneOS#applyClipData} (inteiro, já conferido) ou
	 * {@link PhoneOS#applyClipUnavailable}.
	 */
	default void requestClip(long id) {
	}

	/** Apaga uma foto da galeria. */
	void deletePhoto(long id);

	/** Pede as informações de uma foto (1.3). Servidor antigo: nada (o celular mostra só o que já sabe). */
	default void requestPhotoInfo(long id) {
	}

	/** Apaga várias fotos da galeria (seleção). Sem suporte do servidor, uma a uma. */
	default void deletePhotos(List<Long> ids) {
		ids.forEach(this::deletePhoto);
	}

	// ---- scroll.in (1.4). Servidor antigo: nada (o ícone nem aparece sem o FeedInfo do servidor).

	/** Pede uma página do feed: {@code author} vazio = todos; senão as publicações daquele autor. {@code before} = id da última que o celular tem (0 = do começo). */
	default void feedGet(String author, long before) {
	}

	/** Pede os ids das fotos da galeria que podem ser publicadas. */
	default void feedEligible() {
	}

	/** Publica uma foto da galeria com uma legenda. */
	default void feedPublish(long photo, String caption) {
	}

	/** Curte ({@code on}) ou desfaz a curtida. Leva o estado, não um "alternar": repetir não muda nada. */
	default void feedLike(long post, boolean on) {
	}

	/** Pede os comentários de uma publicação. */
	default void feedComments(long post) {
	}

	default void feedComment(long post, String text) {
	}

	default void feedCommentDelete(long post, long comment) {
	}

	/** Apaga uma publicação própria (a foto continua na galeria). */
	default void feedDelete(long post) {
	}

	/** Denuncia uma publicação para os administradores (ela some do feed de quem denunciou). */
	default void feedReport(long post) {
	}

	/** Fotos de perfil (1.5): troca (photo 0 = tira) e pede a foto de uma chave. */
	default void avatarSet(int kind, long target, long photo, int x, int y, int size) {
	}

	default void avatarGet(int kind, String key) {
	}

	/** Pede os ids das fotos da galeria que podem virar foto de perfil (chega como a lista do scroll.in, {@code feedEligible}). */
	default void avatarEligible() {
	}

	/** Grupos (1.5): convidar números (só o dono). */
	default void groupInvite(long conversation, List<String> numbers) {
	}

	/** Aceita ou recusa um convite. */
	default void groupAnswer(long conversation, boolean accept) {
	}

	/** Renomeia o grupo (só o dono). */
	default void groupRename(long conversation, String title) {
	}

	/** Pede as informações do grupo (dono, membros, convidados). */
	default void groupInfo(long conversation) {
	}

	/** Manda, em uma conversa, uma foto da galeria. */
	void sendPhoto(long conversation, long photo);

	/** Pede um tile do mapa; a resposta volta por {@link PhoneOS#applyTile} ou {@link PhoneOS#applyTileFailed}; {@code have} é o carimbo da versão que o celular já tem (0 = nenhuma). */
	void requestTile(int epoch, int zoom, int x, int z, long have);

	/** Manda a localização atual em uma conversa (o servidor carimba a posição). */
	void sendLocation(long conversation);

	/** Manda um ponto escolhido no mapa em uma conversa. */
	void sendPin(long conversation, int x, int z);

	/** Começa a compartilhar a localização ao vivo (índice do prazo; grupo ou lista de contatos). */
	void shareStart(int duration, long conversation, List<String> numbers);

	void shareStop();

	/** Avisa que o jogador está (ou deixou de estar) olhando posições ao vivo. */
	void watch(boolean on);

	void savePlace(String name, String dimension, int x, boolean hasY, int y, int z, int color);

	/** Troca o nome e a cor de um local salvo. */
	void editPlace(long id, String name, int color);

	/** Encaminha um local salvo para uma conversa (direta ou grupo). */
	void sendPlace(long conversation, long place);

	void deletePlace(long id);

	/** Liga para um número (o servidor decide tudo e responde com o estado da ligação). */
	void callStart(String number);

	/** Chama um grupo de mensagens (ou entra na chamada que já existe nele). */
	void callGroup(long conversation);

	/** Atende a ligação que está tocando. */
	void callAnswer(long id);

	/** Recusa, cancela ou desliga, conforme o estado da ligação. */
	void callDecline(long id);

	/** Liga ou desliga o mudo (o servidor é quem para de repassar a voz). */
	void callMute(long id, boolean on);

	/** Music: the next quiet Opus frames of the MP3 this player plays for people nearby (called from the music thread). */
	default void musicAudio(byte[][] frames) {
	}

	/** FaceTime: game sounds around this player in call {@code id}, for the others. */
	default void callSounds(long id, java.util.List<dev.migzu.handyphone.net.PhonePayloads.CallSound> sounds) {
	}

	/** FaceTime: this player started or stopped recording call {@code id}. */
	default void callRecord(long id, boolean on) {
	}

	/** FaceTime: sends one camera frame (JPEG) in call {@code id}; an empty array turns the camera off for the others. Any thread. */
	default void callVideo(long id, byte[] jpeg) {
	}

	/** Usado quando não há servidor com o mod: nenhum pedido faz nada. */
	PhoneBackend OFFLINE = new PhoneBackend() {
		@Override
		public void open(long conversation, int have) {
		}

		@Override
		public void openDirect(String number) {
		}

		@Override
		public void send(long conversation, String text) {
		}

		@Override
		public void markRead(long conversation, int seq) {
		}

		@Override
		public void setContact(String number, String name) {
		}

		@Override
		public void createGroup(String title, List<String> numbers) {
		}

		@Override
		public void block(String number, boolean on) {
		}

		@Override
		public void leaveGroup(long conversation) {
		}

		@Override
		public void requestPhoto(long id, boolean thumb) {
		}

		@Override
		public boolean uploadPhoto(byte[] jpeg, boolean fromComputer) {
			return false;
		}

		@Override
		public void deletePhoto(long id) {
		}

		@Override
		public void sendPhoto(long conversation, long photo) {
		}

		@Override
		public void requestTile(int epoch, int zoom, int x, int z, long have) {
		}

		@Override
		public void sendLocation(long conversation) {
		}

		@Override
		public void sendPin(long conversation, int x, int z) {
		}

		@Override
		public void shareStart(int duration, long conversation, List<String> numbers) {
		}

		@Override
		public void shareStop() {
		}

		@Override
		public void watch(boolean on) {
		}

		@Override
		public void savePlace(String name, String dimension, int x, boolean hasY, int y, int z, int color) {
		}

		@Override
		public void editPlace(long id, String name, int color) {
		}

		@Override
		public void sendPlace(long conversation, long place) {
		}

		@Override
		public void deletePlace(long id) {
		}

		@Override
		public void callStart(String number) {
		}

		@Override
		public void callGroup(long conversation) {
		}

		@Override
		public void callAnswer(long id) {
		}

		@Override
		public void callDecline(long id) {
		}

		@Override
		public void callMute(long id, boolean on) {
		}
	};
}

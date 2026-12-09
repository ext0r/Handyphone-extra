package dev.migzu.handyphone.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.net.PhoneClientNet;
import dev.migzu.handyphone.client.phone.CallAudio;
import dev.migzu.handyphone.client.phone.KeyConflictNotice;
import dev.migzu.handyphone.client.phone.LocationTracker;
import dev.migzu.handyphone.client.phone.PhoneCameraSource;
import dev.migzu.handyphone.client.phone.PhoneLens;
import dev.migzu.handyphone.client.phone.PhoneWorldModel;
import dev.migzu.handyphone.client.phone.PhoneController;
import dev.migzu.handyphone.client.phone.PhoneLang;
import dev.migzu.handyphone.client.phone.PhoneSounds;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.Identifier;

/**
 * O cliente do celular no Minecraft 1.21.11, sem nada do carregador (o {@code HandyPhoneClient} do Fabric 1.21.11, dividido): o carregador chama
 * {@link #init} uma vez, registra {@link #EXPAND_KEY} e entrega os eventos ({@link #clientTick}, {@link #onJoin}, {@link #onDisconnect},
 * pacotes em {@link ClientNet#dispatch}, o HUD em {@code PhoneHintHud/CallHud/RouteHud.render}, o feixe da rota em {@code RouteBeam.collect}).
 */
public final class HandyPhoneMc {
	/** A tecla do celular (Z), na categoria do mod em Controles. */
	public static final KeyMapping.Category CATEGORY = new KeyMapping.Category(id("main"));
	public static final KeyMapping EXPAND_KEY = new KeyMapping("key.handyphone.expand", InputConstants.KEY_Z, CATEGORY);

	private static ClientPlatform platform;

	private HandyPhoneMc() {
	}

	public static Identifier id(String path) {
		return Identifier.fromNamespaceAndPath(HandyPhoneCore.MOD_ID, path);
	}

	public static ClientPlatform platform() {
		return platform;
	}

	private static boolean ready;

	/**
	 * Primeiro passo, o mais cedo possível (no construtor do mod): o jogo pode desenhar um quadro (e os mixins tocarem no celular) antes do
	 * setup do carregador terminar.
	 */
	public static void setPlatform(ClientPlatform loader) {
		platform = loader;
	}

	/** Segundo passo, no setup do cliente (thread principal): sons e pacotes. */
	public static void init() {
		PhoneSounds.register();
		PhoneClientNet.register();
		PhoneWorldModel.register();
		ready = true;
	}

	/** Entrou num mundo ou servidor. */
	public static void onJoin() {
		if (!ready) {
			return;
		}
		PhoneClientNet.onJoin();
		PhoneWorldModel.reset();
		// Tecla do celular presa a outro mapeamento (de outro mod, quase sempre): avisa no chat, uma vez por combinação.
		KeyConflictNotice.onJoin();
	}

	/** Saiu do mundo ou servidor. */
	public static void onDisconnect() {
		if (!ready) {
			return;
		}
		PhoneClientNet.onDisconnect();
		PhoneWorldModel.reset();
		dev.migzu.handyphone.client.phone.ExploredMapScanner.leave();
	}

	/** Fim de cada tick do cliente. */
	public static void clientTick(Minecraft mc) {
		if (!ready) {
			return;
		}
		PhoneLang.tick(mc);
		PhoneClientNet.tick(mc);
		PhoneCameraSource.INSTANCE.tick();
		LocationTracker.tick(mc);
		CallAudio.tick(mc);
		PhoneWorldModel.tick(mc);
		dev.migzu.handyphone.client.phone.ExploredMapScanner.tick(mc);
		dev.migzu.handyphone.client.phone.CallSounds.tick(mc);
		PhoneLens.tick(mc);
		KeyConflictNotice.tick(mc);
		// Sem tela aberta, a tecla puxa o celular para a mão (câmera livre, roda no destaque) ou, já na mão, o guarda.
		// Expandido, a tecla chega à tela de entrada (PhoneInputScreen), que volta o celular para a mão.
		PhoneController.INSTANCE.handTick(mc);
		while (EXPAND_KEY.consumeClick()) {
			if (PhoneController.INSTANCE.isInUse()) {
				PhoneController.INSTANCE.putAway();
			} else {
				PhoneController.INSTANCE.open(false);
			}
		}
	}
}

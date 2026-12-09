package dev.migzu.handyphone.fabric.client;

import dev.migzu.handyphone.HandyPhone;
import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.client.ClientNet;
import dev.migzu.handyphone.client.ClientPlatform;
import dev.migzu.handyphone.client.HandyPhoneMc;
import dev.migzu.handyphone.client.phone.CallHud;
import dev.migzu.handyphone.client.phone.PhoneHintHud;
import dev.migzu.handyphone.client.phone.RouteHud;
import dev.migzu.handyphone.fabric.FabricNet;
import dev.migzu.handyphone.net.PacketType;
import dev.migzu.handyphone.net.PhonePayloads;
import java.nio.file.Path;
import java.util.Locale;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;

/**
 * A cola do cliente com o Fabric 1.21.11: o celular em si ({@code versions/1.21.11/mc/}, {@link HandyPhoneMc}, o mesmo do NeoForge 1.21.11) não
 * conhece o carregador; aqui ficam a tecla, o HUD, os eventos de tick, entrada e saída, a rede ({@link ClientPlatform}) e o item na aba criativa.
 * O feixe da rota vem do {@code RouteBeamMixin} do próprio {@code mc}.
 */
public final class HandyPhoneFabricClient implements ClientModInitializer, ClientPlatform {
	@Override
	public void onInitializeClient() {
		dev.migzu.handyphone.update.Updater.startClient(
			net.fabricmc.loader.api.FabricLoader.getInstance().getModContainer(HandyPhoneCore.MOD_ID).flatMap(c -> c.getOrigin().getPaths().stream().findFirst()).orElse(null),
			net.fabricmc.loader.api.FabricLoader.getInstance().getConfigDir().resolve("hphone-ex-update.properties"), "-fabric-1.21.11.jar", "fabric.mod.json",
			HandyPhoneCore.LOGGER::info);
		HandyPhoneMc.setPlatform(this);
		// O item do celular só vai à aba criativa onde o servidor o conhece: partida local ou servidor Fabric (com o mod). No plugin Paper (marca
		// "Paper") ele cairia a conexão ao ser pego; marca desconhecida (proxy) = esconde, o que nunca faz mal (o item não serve para nada).
		HandyPhone.creativeTabVisible = () -> {
			Minecraft mc = Minecraft.getInstance();
			if (mc.getSingleplayerServer() != null) {
				return true;
			}
			var connection = mc.getConnection();
			String brand = connection == null ? null : connection.serverBrand();
			// A marca "fabric" sozinha não basta (servidor Fabric sem o HandyPhone): ele também tem de ter anunciado os canais do celular.
			return brand != null && brand.toLowerCase(Locale.ROOT).contains("fabric") && FabricClientNet.canSend(PhonePayloads.Sync.TYPE);
		};
		// Sons, pacotes e o celular dos outros, já aqui (o Fabric entrega tudo na thread do cliente, como antes da divisão em mc/).
		HandyPhoneMc.init();
		if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("mcef-modern")) {
			McefWeb.install(dev.migzu.handyphone.client.phone.PhoneController.INSTANCE.os);
		}
		// A categoria da tecla em Controles: o mc cria o mesmo record (igual pelo id); o jogo só a lista se for registrada.
		KeyMapping.Category.register(HandyPhoneMc.CATEGORY.id());
		KeyBindingHelper.registerKeyBinding(HandyPhoneMc.EXPAND_KEY);
		for (PacketType<?> type : PhonePayloads.TO_CLIENT) {
			ClientPlayNetworking.registerGlobalReceiver(FabricNet.type(type), (packet, ctx) -> ClientNet.dispatch(packet.payload()));
		}
		// O HUD fora do celular, com os mesmos ids de antes (a gravação das cenas e outros mods os acham por eles).
		HudElementRegistry.addLast(HandyPhoneMc.id("location_hud"), RouteHud::render);
		HudElementRegistry.addLast(HandyPhoneMc.id("call_hud"), CallHud::render);
		HudElementRegistry.addLast(HandyPhoneMc.id("phone_hint"), PhoneHintHud::render);
		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> HandyPhoneMc.onJoin());
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> HandyPhoneMc.onDisconnect());
		ClientTickEvents.END_CLIENT_TICK.register(HandyPhoneMc::clientTick);
	}

	@Override
	public Path configDir() {
		return FabricLoader.getInstance().getConfigDir();
	}

	@Override
	public String modVersion() {
		return FabricLoader.getInstance().getModContainer(HandyPhoneCore.MOD_ID).map(m -> m.getMetadata().getVersion().getFriendlyString()).orElse("");
	}

	@Override
	public boolean canSend(PacketType<?> type) {
		return FabricClientNet.canSend(type);
	}

	@Override
	public void send(PhonePayloads.Payload payload) {
		FabricClientNet.send(payload);
	}
}

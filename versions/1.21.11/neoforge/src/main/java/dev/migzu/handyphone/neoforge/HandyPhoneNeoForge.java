package dev.migzu.handyphone.neoforge;

import dev.migzu.handyphone.HandyPhoneCore;
import dev.migzu.handyphone.i18n.LangFile;
import dev.migzu.handyphone.server.NeoCommands;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.neoforge.common.NeoForge;

/** Port NeoForge 1.21.11 (docs/planos/neoforge-1.21.11.md; cópia do versions/1.21.1/neoforge): o mesmo serviço do {@code common}, ligado ao jogo pelas classes deste pacote. */
@Mod(HandyPhoneCore.MOD_ID)
public final class HandyPhoneNeoForge {
	public HandyPhoneNeoForge(IEventBus modBus) {
		// Os idiomas do jar, como o carregador os vê (o servidor junta os nomes reservados de todos).
		LangFile.setBundledLister(HandyPhoneNeoForge::bundledLanguages);
		modBus.addListener(NeoNet::register);
		NeoServer.register(NeoForge.EVENT_BUS);
		NeoForge.EVENT_BUS.addListener(NeoCommands::register);
		if (FMLEnvironment.getDist().isClient()) {
			dev.migzu.handyphone.update.Updater.startClient(ModList.get().getModFileById(HandyPhoneCore.MOD_ID).getFile().getFilePath(),
				net.neoforged.fml.loading.FMLPaths.CONFIGDIR.get().resolve("hphone-ex-update.properties"), "-neoforge-1.21.11.jar",
				"META-INF/neoforge.mods.toml", HandyPhoneCore.LOGGER::info);
			dev.migzu.handyphone.neoforge.client.HandyPhoneNeoClient.init(modBus, NeoForge.EVENT_BUS);
		}
		HandyPhoneCore.LOGGER.info("HandyPhone loaded (NeoForge)");
	}

	/** Os códigos dos {@code .json} de idioma do jar (FML 10: o {@code findResource} do 1.21.1 deu lugar ao {@code JarContents}). */
	private static List<String> bundledLanguages() {
		List<String> codes = new ArrayList<>();
		ModList.get().getModFileById(HandyPhoneCore.MOD_ID).getFile().getContents().visitContent("assets/handyphone/lang", (path, resource) -> {
			String name = path.substring(path.lastIndexOf('/') + 1);
			if (name.endsWith(".json")) {
				codes.add(name.substring(0, name.length() - 5));
			}
		});
		Collections.sort(codes);
		return codes;
	}
}

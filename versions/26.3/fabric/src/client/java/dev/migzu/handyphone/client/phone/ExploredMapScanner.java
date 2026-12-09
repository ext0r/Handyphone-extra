package dev.migzu.handyphone.client.phone;

import dev.migzu.handyphone.client.os.ExploredMap;
import dev.migzu.handyphone.client.os.PhoneOS;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.material.MapColor;

/**
 * Feeds the phone's {@link ExploredMap} from the chunks the server already sent (like a vanilla map item): the top block's map color
 * and height per column. Fair play: nothing below the surface, no entities, never the Nether (its roof), and only chunks the game has.
 * A few chunks per tick around the player, on the game thread.
 */
public final class ExploredMapScanner {
	private static final int CHUNKS_PER_TICK = 12;
	private static final int MAX_RADIUS = 16;
	/** Saves changed regions this often (and on leaving), so a crash loses little. */
	private static final int SAVE_TICKS = 20 * 60 * 5;

	private static ExploredMap map;
	private static String opened;
	private static int cursor, ticks;

	private ExploredMapScanner() {
	}

	public static void tick(Minecraft mc) {
		ClientLevel level = mc.level;
		if (level == null || mc.player == null) {
			return;
		}
		if (map == null) {
			int[] palette = new int[64];
			for (int i = 0; i < 64; i++) {
				palette[i] = MapColor.byId(i).col;
			}
			map = new ExploredMap(palette);
			PhoneOS os = PhoneController.INSTANCE.os;
			synchronized (os) {
				os.setExploredMap(map);
			}
		}
		String dimension = level.dimension().identifier().toString();
		String world = worldKey(mc);
		if (!(world + "|" + dimension).equals(opened)) {
			opened = world + "|" + dimension;
			map.open(mc.gameDirectory.toPath().resolve("handyphone").resolve("maps").resolve(world), dimension);
		}
		if (++ticks % SAVE_TICKS == 0) {
			map.save();
		}
		if (level.dimensionType().hasCeiling()) {
			return;
		}
		int r = Math.min(mc.options.getEffectiveRenderDistance(), MAX_RADIUS);
		int side = 2 * r + 1, total = side * side;
		int pcx = SectionPos.blockToSectionCoord(mc.player.getBlockX()), pcz = SectionPos.blockToSectionCoord(mc.player.getBlockZ());
		BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
		byte[] colors = new byte[256];
		short[] heights = new short[256];
		for (int n = 0; n < CHUNKS_PER_TICK; n++) {
			cursor = (cursor + 1) % total;
			int cx = pcx - r + cursor % side, cz = pcz - r + cursor / side;
			ChunkAccess chunk = level.getChunkSource().getChunk(cx, cz, ChunkStatus.FULL, false);
			if (chunk == null || chunk instanceof EmptyLevelChunk) {
				continue;
			}
			int minY = level.getMinY();
			for (int z = 0; z < 16; z++) {
				for (int x = 0; x < 16; x++) {
					int y = chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
					MapColor color = MapColor.NONE;
					// Like vanilla maps: blocks without a map color (glass, some plants) show what is under them, a few blocks down at most.
					for (int down = 0; down < 24 && y >= minY; down++, y--) {
						color = chunk.getBlockState(pos.set(cx * 16 + x, y, cz * 16 + z)).getMapColor(level, pos);
						if (color != MapColor.NONE) {
							break;
						}
					}
					colors[x + z * 16] = (byte) color.id;
					heights[x + z * 16] = (short) y;
				}
			}
			map.putChunk(cx, cz, colors, heights);
		}
	}

	/** Leaving a world: write what was explored. */
	public static void leave() {
		if (map != null) {
			map.save();
		}
		opened = null;
	}

	/** One folder per world or server, so maps never mix. */
	private static String worldKey(Minecraft mc) {
		String key;
		if (mc.getSingleplayerServer() != null) {
			// The save folder, not the display name: every default world is called "New World".
			Path save = mc.getSingleplayerServer().getWorldPath(net.minecraft.world.level.storage.LevelResource.ROOT).toAbsolutePath().normalize();
			key = "world_" + (save.getFileName() == null ? "world" : save.getFileName().toString());
		} else if (mc.getCurrentServer() != null) {
			key = "server_" + mc.getCurrentServer().ip;
		} else {
			key = "other";
		}
		return key.replaceAll("[^A-Za-z0-9_.-]", "_");
	}
}

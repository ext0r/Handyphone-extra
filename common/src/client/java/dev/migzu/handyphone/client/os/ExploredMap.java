package dev.migzu.handyphone.client.os;

import java.awt.image.BufferedImage;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * The phone's own map, for servers without squaremap: built from the chunks the game already received, like a vanilla map item. Fair
 * play: only the surface block color and height of each column, nothing under the surface, no entities, and only places the player's
 * game actually loaded. The game layer feeds chunks ({@link #putChunk}); the Map app asks for tiles in the squaremap layout (512 blocks
 * per tile at {@link #MAX_ZOOM}, each zoom level below doubles the area).
 *
 * <p>Regions (512x512 columns) stay in memory up to {@link #MAX_REGIONS}; older ones and everything at {@link #save} go to disk (one
 * small gzip file per region under the folder the game layer gives). Thread-safe: the game thread writes, the phone thread reads.
 */
public final class ExploredMap {
	public static final int MAX_ZOOM = 3;
	private static final int SIZE = 512;
	private static final int MAX_REGIONS = 48;
	private static final int FILE_VERSION = 1;

	/** Map color id (0 = nothing known) and surface height for each column. */
	private static final class Region {
		final byte[] color = new byte[SIZE * SIZE];
		final short[] height = new short[SIZE * SIZE];
		long revision;
		boolean dirty;
	}

	private final int[] palette;
	private final Map<String, Region> regions = new LinkedHashMap<>(16, 0.75f, true);
	private Path folder;
	private String dimension = "";

	/** @param palette RGB of each map color id (vanilla MapColor ids, up to 64) */
	public ExploredMap(int[] palette) {
		this.palette = Arrays.copyOf(palette, 64);
	}

	/** A new world or server (folder where its regions live; null = memory only) and the dimension the player is in. */
	public synchronized void open(Path folder, String dimension) {
		if (!java.util.Objects.equals(folder, this.folder)) {
			save();
			regions.clear();
			this.folder = folder;
		}
		this.dimension = dimension;
	}

	/**
	 * One loaded chunk: 16x16 columns, index x + z * 16. {@code colors} are map color ids (0 = skip), {@code heights} the surface block
	 * height. Only marks the region changed when something did.
	 */
	public synchronized void putChunk(int chunkX, int chunkZ, byte[] colors, short[] heights) {
		int rx = Math.floorDiv(chunkX, 32), rz = Math.floorDiv(chunkZ, 32);
		Region region = region(rx, rz, true);
		int ox = Math.floorMod(chunkX, 32) * 16, oz = Math.floorMod(chunkZ, 32) * 16;
		boolean changed = false;
		for (int z = 0; z < 16; z++) {
			for (int x = 0; x < 16; x++) {
				int i = x + z * 16;
				if (colors[i] == 0) {
					continue;
				}
				int at = ox + x + (oz + z) * SIZE;
				if (region.color[at] != colors[i] || region.height[at] != heights[i]) {
					region.color[at] = colors[i];
					region.height[at] = heights[i];
					changed = true;
				}
			}
		}
		if (changed) {
			region.revision++;
			region.dirty = true;
		}
	}

	/** Version of a tile: changes whenever any region under it changes (never 0, which the tile cache reads as "none"). */
	public synchronized long stamp(int zoom, int x, int z) {
		int span = 1 << (MAX_ZOOM - zoom);
		long sum = 1;
		for (int rz = z * span; rz < (z + 1) * span; rz++) {
			for (int rx = x * span; rx < (x + 1) * span; rx++) {
				Region r = region(rx, rz, false);
				if (r != null) {
					sum += r.revision + 1;
				}
			}
		}
		return sum;
	}

	/** The tile image (transparent where unexplored), or null if nothing under it was explored. */
	public synchronized BufferedImage tile(int zoom, int x, int z) {
		if (zoom < 0 || zoom > MAX_ZOOM) {
			return null;
		}
		int span = 1 << (MAX_ZOOM - zoom);
		int[] out = new int[SIZE * SIZE];
		boolean any = false;
		for (int sz = 0; sz < span; sz++) {
			for (int sx = 0; sx < span; sx++) {
				Region r = region(x * span + sx, z * span + sz, false);
				if (r == null) {
					continue;
				}
				any = true;
				int cell = SIZE / span;
				for (int pz = 0; pz < cell; pz++) {
					for (int px = 0; px < cell; px++) {
						int bx = px * span, bz = pz * span;
						int at = bx + bz * SIZE;
						int id = r.color[at] & 0xFF;
						if (id == 0) {
							continue;
						}
						// Vanilla map shading: brighter facing a drop to the north, darker below it.
						int north = bz >= span ? r.height[at - span * SIZE] : r.height[at];
						int dh = r.height[at] - north;
						float shade = dh > 0 ? 1f : dh < 0 ? 0.71f : 0.86f;
						out[sx * cell + px + (sz * cell + pz) * SIZE] = 0xFF000000 | shade(palette[id & 63], shade);
					}
				}
			}
		}
		if (!any) {
			return null;
		}
		BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
		image.setRGB(0, 0, SIZE, SIZE, out, 0, SIZE);
		return image;
	}

	/** Writes changed regions to disk (on leaving a world, and when a region is pushed out of memory). */
	public synchronized void save() {
		for (Map.Entry<String, Region> e : regions.entrySet()) {
			write(e.getKey(), e.getValue());
		}
	}

	private static int shade(int rgb, float f) {
		int r = (int) (((rgb >> 16) & 0xFF) * f), g = (int) (((rgb >> 8) & 0xFF) * f), b = (int) ((rgb & 0xFF) * f);
		return r << 16 | g << 8 | b;
	}

	private Region region(int rx, int rz, boolean create) {
		String key = dimension + "/" + rx + "_" + rz;
		Region r = regions.get(key);
		if (r == null) {
			r = read(key);
			if (r == null && create) {
				r = new Region();
			}
			if (r != null) {
				regions.put(key, r);
				trim();
			}
		}
		return r;
	}

	private void trim() {
		Iterator<Map.Entry<String, Region>> it = regions.entrySet().iterator();
		while (regions.size() > MAX_REGIONS && it.hasNext()) {
			Map.Entry<String, Region> eldest = it.next();
			write(eldest.getKey(), eldest.getValue());
			it.remove();
		}
	}

	private Path file(String key) {
		if (folder == null) {
			return null;
		}
		String safe = key.replaceAll("[^A-Za-z0-9_./-]", "_").replace("..", "_");
		return folder.resolve(safe + ".bin");
	}

	private void write(String key, Region r) {
		Path path = file(key);
		if (!r.dirty || path == null) {
			return;
		}
		try {
			Files.createDirectories(path.getParent());
			try (OutputStream raw = Files.newOutputStream(path); DataOutputStream out = new DataOutputStream(new GZIPOutputStream(raw))) {
				out.writeInt(FILE_VERSION);
				out.write(r.color);
				for (short h : r.height) {
					out.writeShort(h);
				}
			}
			r.dirty = false;
		} catch (IOException ignored) {
			// Losing a map region is harmless: it is drawn again the next time the player passes by.
		}
	}

	private Region read(String key) {
		Path path = file(key);
		if (path == null || !Files.isRegularFile(path)) {
			return null;
		}
		try (InputStream raw = Files.newInputStream(path); DataInputStream in = new DataInputStream(new GZIPInputStream(raw))) {
			if (in.readInt() != FILE_VERSION) {
				return null;
			}
			Region r = new Region();
			in.readFully(r.color);
			for (int i = 0; i < r.height.length; i++) {
				r.height[i] = in.readShort();
			}
			return r;
		} catch (IOException e) {
			return null;
		}
	}

	/** Self-check (run by hand). */
	public static void main(String[] args) throws IOException {
		int[] palette = new int[64];
		palette[1] = 0x7FB238;
		ExploredMap map = new ExploredMap(palette);
		Path dir = Files.createTempDirectory("explored");
		map.open(dir, "minecraft:overworld");
		check(map.tile(MAX_ZOOM, 0, 0) == null, "empty");
		byte[] c = new byte[256];
		short[] h = new short[256];
		Arrays.fill(c, (byte) 1);
		Arrays.fill(h, (short) 64);
		long before = map.stamp(MAX_ZOOM, -1, -1);
		map.putChunk(-1, -1, c, h);
		check(map.stamp(MAX_ZOOM, -1, -1) != before, "stamp changes");
		long same = map.stamp(MAX_ZOOM, -1, -1);
		map.putChunk(-1, -1, c, h);
		check(map.stamp(MAX_ZOOM, -1, -1) == same, "unchanged chunk keeps stamp");
		BufferedImage t = map.tile(MAX_ZOOM, -1, -1);
		check(t != null && (t.getRGB(500, 500) >>> 24) == 0xFF && (t.getRGB(0, 0) >>> 24) == 0, "chunk -1,-1 at the region's end");
		check(map.tile(0, -1, -1) != null, "zoomed out covers it");
		map.save();
		ExploredMap again = new ExploredMap(palette);
		again.open(dir, "minecraft:overworld");
		check(again.tile(MAX_ZOOM, -1, -1) != null, "saved and loaded");
		again.open(dir, "minecraft:the_end");
		check(again.tile(MAX_ZOOM, -1, -1) == null, "other dimension is separate");
		System.out.println("ExploredMap self-check ok");
	}

	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}
}

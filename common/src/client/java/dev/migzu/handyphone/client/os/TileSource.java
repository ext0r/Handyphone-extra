package dev.migzu.handyphone.client.os;

/** Where map tiles come from: the server (the {@link PhoneBackend}) or the phone's own {@link ExploredMap}. */
public interface TileSource {
	/** Asks for a tile; the answer comes back through {@link PhoneOS#applyTile} or {@link PhoneOS#applyTileFailed}. */
	void requestTile(int epoch, int zoom, int x, int z, long have);
}

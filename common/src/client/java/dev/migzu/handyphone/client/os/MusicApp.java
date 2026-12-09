package dev.migzu.handyphone.client.os;

import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.Rectangle2D;
import java.awt.geom.RoundRectangle2D;
import java.util.List;

/**
 * Music: an MP3 player for the files in the handyphone/music folder on this computer. With the switch on (and the server allowing it),
 * people nearby hear it quietly through Simple Voice Chat.
 */
final class MusicApp extends AppContent {
	private static final Color PINK = new Color(0xFA2D55), CARD = new Color(0xF2F2F7);
	private static final float ROW = 26;
	private float scroll;

	@Override
	void opened(PhoneOS os) {
		os.music.rescan();
	}

	@Override
	void scroll(PhoneOS os, float amount) {
		scroll = Math.max(0, scroll - amount * ROW);
		os.markDirty();
	}

	@Override
	void draw(Graphics2D g, PhoneOS os, float x, float y, float w, float h, Color accent) {
		MusicPlayer player = os.music;
		List<MusicPlayer.Song> songs = player.songs();
		int current = player.current();
		float m = 12, iw = w - 2 * m, lx = x + m, ty = y + 22;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 16f));
		Ui.text(g, Lang.t("handyphone.app.music"), lx, ty);
		button(g, "folder", Lang.t("handyphone.music.open_folder"), x + w - m - 66, ty - 12, 66, 16, PINK, os.openMusicFolder);

		// Now playing: cover tile, name, controls, volume.
		float cy = ty + 12, art = 46;
		g.setPaint(new GradientPaint(lx, cy, new Color(0xFF6E8A), lx + art, cy + art, PINK));
		g.fill(new RoundRectangle2D.Float(lx, cy, art, art, 11, 11));
		AffineTransform old = g.getTransform();
		g.translate(lx + 6, cy + 6);
		Ui.glyph(g, "music", Color.WHITE, PINK);
		g.setTransform(old);
		float tx = lx + art + 9, tw = iw - art - 9;
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 9.4f));
		String name = current >= 0 && current < songs.size() ? songs.get(current).name() : Lang.t("handyphone.music.nothing");
		Ui.text(g, fit(g, name, tw), tx, cy + 13);
		float by = cy + 33;
		control(g, "prev", tx + tw * 0.15f, by, player::previous, prev());
		control(g, "play", tx + tw * 0.5f, by, player::toggle, player.playing() ? pause() : play());
		control(g, "next", tx + tw * 0.85f, by, player::next, next());

		float vy = cy + art + 10;
		g.setColor(MUTED);
		g.setFont(Ui.font(Font.PLAIN, 7.6f));
		Ui.text(g, Lang.t("handyphone.music.volume"), lx, vy + 9);
		float bx = lx + 44, bw = iw - 44 - 40;
		g.setColor(LINE);
		g.fill(new RoundRectangle2D.Float(bx, vy + 5, bw, 4, 4, 4));
		g.setColor(PINK);
		g.fill(new RoundRectangle2D.Float(bx, vy + 5, bw * player.volume(), 4, 4, 4));
		step(g, "vol-", "−", lx + iw - 34, vy, () -> player.setVolume(player.volume() - 0.1f));
		step(g, "vol+", "+", lx + iw - 15, vy, () -> player.setVolume(player.volume() + 0.1f));

		float ry = vy + 20;
		if (os.data.musicNearbyAllowed) {
			boolean on = os.musicNearbyOn;
			hit("nearby", lx, ry, iw, 18, PhoneSound.BUTTON, () -> os.musicNearbyOn = !os.musicNearbyOn);
			g.setColor(INK);
			g.setFont(Ui.font(Font.PLAIN, 8f));
			Ui.text(g, fit(g, Lang.t("handyphone.music.nearby"), iw - 32), lx, ry + 12);
			g.setColor(on ? new Color(0x34C759) : LINE);
			g.fill(new RoundRectangle2D.Float(lx + iw - 26, ry + 2, 26, 15, 15, 15));
			g.setColor(Color.WHITE);
			g.fill(new Ellipse2D.Float(on ? lx + iw - 14 : lx + iw - 25, ry + 3, 13, 13));
			ry += 24;
		}

		// The songs (wheel scrolls), clipped to the rest of the screen.
		float listTop = ry, listH = y + h - listTop - 6;
		if (songs.isEmpty()) {
			g.setColor(MUTED);
			g.setFont(Ui.font(Font.PLAIN, 7.8f));
			Ui.centered(g, Lang.t("handyphone.music.empty"), x + w / 2f, listTop + 24);
			Ui.centered(g, "handyphone/music", x + w / 2f, listTop + 36);
			return;
		}
		scroll = Math.min(scroll, Math.max(0, songs.size() * ROW - listH));
		Shape clip = g.getClip();
		g.clip(new Rectangle2D.Float(x, listTop, w, listH));
		for (int i = 0; i < songs.size(); i++) {
			float rowY = listTop + i * ROW - scroll;
			if (rowY + ROW < listTop || rowY > listTop + listH) {
				continue;
			}
			int index = i;
			boolean down = rowY >= listTop && rowY + ROW <= listTop + listH
				&& hit("song:" + i, lx, rowY, iw, ROW - 3, PhoneSound.LIST_ITEM, () -> os.music.play(index));
			g.setColor(down ? PRESSED : CARD);
			g.fill(new RoundRectangle2D.Float(lx, rowY, iw, ROW - 3, 9, 9));
			g.setColor(i == current ? PINK : INK);
			g.setFont(Ui.font(i == current ? Font.BOLD : Font.PLAIN, 8f));
			Ui.text(g, fit(g, songs.get(i).name(), iw - 16), lx + 8, rowY + 14.5f);
		}
		g.setClip(clip);
	}

	private void step(Graphics2D g, String key, String label, float x, float y, Runnable action) {
		boolean down = hit(key, x, y, 15, 14, PhoneSound.BUTTON, action);
		g.setColor(down ? PRESSED : CARD);
		g.fill(new RoundRectangle2D.Float(x, y, 15, 14, 6, 6));
		g.setColor(INK);
		g.setFont(Ui.font(Font.BOLD, 9f));
		Ui.centered(g, label, x + 7.5f, y + 10.5f);
	}

	private void control(Graphics2D g, String key, float cx, float cy, Runnable action, Path2D icon) {
		boolean down = hit(key, cx - 13, cy - 13, 26, 26, PhoneSound.BUTTON, action);
		if (down) {
			g.setColor(PRESSED);
			g.fill(new Ellipse2D.Float(cx - 13, cy - 13, 26, 26));
		}
		g.setColor(INK);
		g.fill(AffineTransform.getTranslateInstance(cx, cy).createTransformedShape(icon));
	}

	private static Path2D play() {
		Path2D p = new Path2D.Float();
		p.moveTo(-3.5f, -6.5f);
		p.lineTo(6, 0);
		p.lineTo(-3.5f, 6.5f);
		p.closePath();
		return p;
	}

	private static Path2D pause() {
		Path2D p = new Path2D.Float();
		p.append(new Rectangle2D.Float(-4, -6, 2.8f, 12), false);
		p.append(new Rectangle2D.Float(1.2f, -6, 2.8f, 12), false);
		return p;
	}

	private static Path2D prev() {
		Path2D p = new Path2D.Float();
		p.moveTo(4, -5);
		p.lineTo(-3, 0);
		p.lineTo(4, 5);
		p.closePath();
		p.append(new Rectangle2D.Float(-5.5f, -5, 1.8f, 10), false);
		return p;
	}

	private static Path2D next() {
		Path2D p = new Path2D.Float();
		p.moveTo(-4, -5);
		p.lineTo(3, 0);
		p.lineTo(-4, 5);
		p.closePath();
		p.append(new Rectangle2D.Float(3.7f, -5, 1.8f, 10), false);
		return p;
	}
}

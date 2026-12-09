package dev.migzu.handyphone.client.os;

import dev.migzu.handyphone.net.PhonePayloads;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.Map;

/** FaceTime: puts received frame parts back together, per caller. A newer frame drops an unfinished older one. */
public final class VideoAssembler {
	private record Pending(int seq, byte[][] parts) {
	}

	private final Map<String, Pending> pending = new HashMap<>();

	/** The whole JPEG once every part arrived, an empty array for "camera off", or null while parts are missing (or the part is bad). */
	public synchronized byte[] add(String number, int seq, int part, int parts, byte[] data) {
		if (parts < 1 || parts > PhonePayloads.MAX_VIDEO_PARTS || part < 0 || part >= parts) {
			return null;
		}
		if (parts == 1) {
			pending.remove(number);
			return data;
		}
		Pending p = pending.get(number);
		if (p == null || p.seq() != seq || p.parts().length != parts) {
			p = new Pending(seq, new byte[parts][]);
			pending.put(number, p);
		}
		p.parts()[part] = data;
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		for (byte[] b : p.parts()) {
			if (b == null) {
				return null;
			}
			out.writeBytes(b);
		}
		pending.remove(number);
		return out.toByteArray();
	}

	/** Splits a frame into parts for sending (an empty frame stays one empty part). */
	public static byte[][] split(byte[] frame) {
		int parts = Math.max(1, (frame.length + PhonePayloads.VIDEO_CHUNK - 1) / PhonePayloads.VIDEO_CHUNK);
		byte[][] out = new byte[parts][];
		for (int i = 0; i < parts; i++) {
			int from = i * PhonePayloads.VIDEO_CHUNK;
			out[i] = java.util.Arrays.copyOfRange(frame, from, Math.min(frame.length, from + PhonePayloads.VIDEO_CHUNK));
		}
		return out;
	}

	/** Self-check (run by hand with the common classes on the class path). */
	public static void main(String[] args) {
		byte[] frame = new byte[PhonePayloads.VIDEO_CHUNK * 2 + 5];
		for (int i = 0; i < frame.length; i++) {
			frame[i] = (byte) i;
		}
		byte[][] parts = split(frame);
		check(parts.length == 3, "three parts");
		VideoAssembler a = new VideoAssembler();
		check(a.add("1", 7, 2, 3, parts[2]) == null && a.add("1", 7, 0, 3, parts[0]) == null, "waits for all parts");
		check(java.util.Arrays.equals(a.add("1", 7, 1, 3, parts[1]), frame), "reassembled in order");
		check(a.add("1", 8, 0, 3, parts[0]) == null && a.add("1", 9, 1, 3, parts[1]) == null && a.add("1", 9, 0, 3, parts[0]) == null, "newer frame replaces");
		check(a.add("1", 10, 0, 1, new byte[0]).length == 0, "camera off");
		check(split(new byte[0]).length == 1, "empty stays one part");
		check(a.add("1", 1, 5, 3, new byte[1]) == null, "bad part");
		System.out.println("VideoAssembler self-check ok");
	}

	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}
}

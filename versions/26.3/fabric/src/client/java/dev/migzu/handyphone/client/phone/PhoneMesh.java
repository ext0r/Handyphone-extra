package dev.migzu.handyphone.client.phone;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * 3D mesh of the phone, shaped like a modern smartphone: a thin body with round corners and softly rounded edges (smooth normals, so
 * the light slides over it instead of showing facets), a rounded-square camera bump with three lenses, flash and sensor, pill-shaped side
 * buttons, a charging port and speaker holes. Pure geometry, no Minecraft classes, built once.
 *
 * <p>Local space: the screen face lies on z = 0 facing +z, height 1 and width {@link PhoneHandRenderer#ASPECT}; the body goes back to
 * z = -{@link #THICKNESS}. Seen from the front, +x is right; seen from the back, +x is left.
 */
public final class PhoneMesh {
	/** Body thickness (height is 1): about 7.8 mm on a 147 mm phone. */
	public static final float THICKNESS = 0.056f;
	/** How far the body passes the screen face on each side; also the radius of the rounded front and back edges. */
	public static final float RIM = 0.008f;
	/** Segments per body corner: enough for a smooth curve at any distance the phone is seen from. */
	private static final int CORNER_SEGMENTS = 14;
	/** Segments of each rounded edge (front and back) across the thickness. */
	private static final int EDGE_SEGMENTS = 4;
	/** Floats per vertex: x, y, z, nx, ny, nz. */
	public static final int STRIDE = 6;

	private static final int FRAME = 0xA8A49B;
	private static final int BUTTON = 0x9C988F;
	private static final int PORT = 0x1A1A1C;
	private static final int BUMP = 0xBDB9AF;
	private static final int LENS_RING = 0x2B2B2E;
	private static final int LENS_GLASS = 0x0C1222;
	private static final int LENS_EYE = 0x26365E;
	private static final int FLASH = 0xE9E2CC;
	private static final int SENSOR = 0x121214;

	/** A group of quads (4 vertices each) of one color. */
	public record Part(int color, float[] quads) {
	}

	public final List<Part> parts = new ArrayList<>();

	/** @param faceCornerRadius corner radius of the screen face (the screen texture must use the same) */
	public PhoneMesh(float halfWidth, float faceCornerRadius) {
		float w = halfWidth + RIM, h = 0.5f + RIM, t = THICKNESS;
		body(w, h, faceCornerRadius + RIM);

		// Left side (seen from the front): action button and the two volume buttons. Right side: the side button.
		float zc = -t / 2f, bh = t * 0.26f, out = 0.0035f;
		sideButton(-1, w, 0.305f, 0.345f, zc, bh, out);
		sideButton(-1, w, 0.19f, 0.265f, zc, bh, out);
		sideButton(-1, w, 0.085f, 0.16f, zc, bh, out);
		sideButton(1, w, 0.14f, 0.29f, zc, bh, out);

		// Bottom: the charging port (a dark pill) and two rows of speaker holes.
		float[] down = {0, -1, 0}, ax = {1, 0, 0}, az = {0, 0, 1};
		prism(PORT, capsule(0.034f, t * 0.17f, 8), new float[] {0, -h, zc}, ax, az, down, 0.0012f);
		for (int i = 0; i < 5; i++) {
			float x = 0.075f + i * 0.019f;
			for (float side : new float[] {-1, 1}) {
				prism(PORT, circle(0.0042f, 10), new float[] {side * x, -h, zc}, ax, az, down, 0.0012f);
			}
		}

		// Back: rounded-square camera bump in the top corner on the left seen from the back (+x), three lenses in a triangle, flash and sensor.
		float size = 0.255f, edge = 0.026f, bumpDepth = 0.0075f;
		float bx1 = w - edge, bx0 = bx1 - size, by1 = h - edge, by0 = by1 - size;
		float[] back = {0, 0, -1}, x = {1, 0, 0}, y = {0, 1, 0};
		prism(BUMP, roundedRect(size / 2f, size / 2f, 0.062f, 10), new float[] {(bx0 + bx1) / 2f, (by0 + by1) / 2f, -t}, x, y, back, bumpDepth);
		float top = -t - bumpDepth, inset = 0.066f;
		float[][] lenses = {{bx1 - inset, by1 - inset}, {bx1 - inset, by0 + inset}, {bx0 + inset, (by0 + by1) / 2f}};
		for (float[] l : lenses) {
			prism(LENS_RING, circle(0.051f, 28), new float[] {l[0], l[1], top}, x, y, back, 0.009f);
			prism(LENS_GLASS, circle(0.037f, 28), new float[] {l[0], l[1], top}, x, y, back, 0.0094f);
			prism(LENS_EYE, circle(0.012f, 16), new float[] {l[0] - 0.006f, l[1] + 0.006f, top}, x, y, back, 0.0097f);
		}
		prism(FLASH, circle(0.016f, 16), new float[] {bx0 + inset, by1 - 0.038f, top}, x, y, back, 0.0012f);
		prism(SENSOR, circle(0.014f, 16), new float[] {bx0 + inset, by0 + 0.038f, top}, x, y, back, 0.0012f);
	}

	// ------------------------------------------------------------------ body

	/**
	 * Body: the outline with round corners, swept through a profile with rounded front and back edges. Every vertex carries the normal of
	 * the smooth surface it samples, so the shading is continuous around the corners and over the edges.
	 */
	private void body(float w, float h, float radius) {
		// Profile across the thickness: {inset from the outline, z, normal angle (90 = facing +z, 0 = sideways, -90 = facing -z)}.
		List<float[]> profile = new ArrayList<>();
		float e = RIM;
		for (int k = 0; k <= EDGE_SEGMENTS; k++) {
			double th = Math.PI / 2 * k / EDGE_SEGMENTS;
			profile.add(new float[] {e * (1 - (float) Math.sin(th)), -e * (1 - (float) Math.cos(th)), 90f - (float) Math.toDegrees(th)});
		}
		for (int k = 0; k <= EDGE_SEGMENTS; k++) {
			double th = Math.PI / 2 * k / EDGE_SEGMENTS;
			profile.add(new float[] {e * (1 - (float) Math.cos(th)), -THICKNESS + e * (1 - (float) Math.sin(th)), -(float) Math.toDegrees(th)});
		}

		int perCorner = CORNER_SEGMENTS + 1, ring = 4 * perCorner;
		float[][][] pos = new float[profile.size()][ring][];
		float[][][] nrm = new float[profile.size()][ring][];
		for (int p = 0; p < profile.size(); p++) {
			float[] pr = profile.get(p);
			float r = radius - pr[0];
			double phi = Math.toRadians(pr[2]);
			int n = 0;
			for (int corner = 0; corner < 4; corner++) {
				float cx = (corner == 0 || corner == 3 ? 1 : -1) * (w - radius);
				float cy = (corner < 2 ? 1 : -1) * (h - radius);
				for (int s = 0; s < perCorner; s++) {
					double a = Math.PI / 2 * (corner + (double) s / CORNER_SEGMENTS);
					float ca = (float) Math.cos(a), sa = (float) Math.sin(a);
					pos[p][n] = new float[] {cx + r * ca, cy + r * sa, pr[1]};
					nrm[p][n] = new float[] {ca * (float) Math.cos(phi), sa * (float) Math.cos(phi), (float) Math.sin(phi)};
					n++;
				}
			}
		}

		Quads q = new Quads();
		float[] front = {0f, 0f, 0f}, back = {0f, 0f, -THICKNESS}, up = {0, 0, 1}, downZ = {0, 0, -1};
		int last = profile.size() - 1;
		for (int i = 0; i < ring; i++) {
			int j = (i + 1) % ring;
			for (int p = 0; p < last; p++) {
				q.add(pos[p][i], pos[p + 1][i], pos[p + 1][j], pos[p][j], nrm[p][i], nrm[p + 1][i], nrm[p + 1][j], nrm[p][j]);
			}
			// Front and back caps: a fan of degenerate quads from the center.
			q.add(front, pos[0][i], pos[0][j], pos[0][j], up, up, up, up);
			q.add(back, pos[last][j], pos[last][i], pos[last][i], downZ, downZ, downZ, downZ);
		}
		parts.add(new Part(FRAME, q.toArray()));
	}

	/** A pill-shaped button on the left ({@code side} -1) or right (+1) edge, from {@code y0} to {@code y1}. */
	private void sideButton(int side, float w, float y0, float y1, float zc, float halfThick, float out) {
		float half = (y1 - y0) / 2f;
		float[][] outline = capsule(half, halfThick, 8);
		// Starts a little inside the frame so the rounded edge never leaves a gap under it.
		prism(BUTTON, outline, new float[] {side * (w - 0.001f), (y0 + y1) / 2f, zc}, new float[] {0, 1, 0}, new float[] {0, 0, 1},
			new float[] {side, 0, 0}, out + 0.001f);
	}

	// ------------------------------------------------------------------ shapes

	/** Points of a circle of radius {@code r} around the origin. */
	private static float[][] circle(float r, int segments) {
		float[][] pts = new float[segments][];
		for (int i = 0; i < segments; i++) {
			double a = 2 * Math.PI * i / segments;
			pts[i] = new float[] {r * (float) Math.cos(a), r * (float) Math.sin(a)};
		}
		return pts;
	}

	/** A rectangle with round corners, half sizes {@code hw} x {@code hh}, centered on the origin. */
	private static float[][] roundedRect(float hw, float hh, float r, int perCorner) {
		float[][] pts = new float[4 * (perCorner + 1)][];
		int n = 0;
		for (int corner = 0; corner < 4; corner++) {
			float cx = (corner == 0 || corner == 3 ? 1 : -1) * (hw - r), cy = (corner < 2 ? 1 : -1) * (hh - r);
			for (int s = 0; s <= perCorner; s++) {
				double a = Math.PI / 2 * (corner + (double) s / perCorner);
				pts[n++] = new float[] {cx + r * (float) Math.cos(a), cy + r * (float) Math.sin(a)};
			}
		}
		return pts;
	}

	/** A pill along the first axis: half length {@code hl} (ends included), half thickness {@code ht}. */
	private static float[][] capsule(float hl, float ht, int perEnd) {
		float r = Math.min(ht, hl);
		return roundedRect(hl, ht, r, perEnd);
	}

	/**
	 * Extrudes a closed outline (2D points in the plane spanned by {@code u} and {@code v} around {@code origin}) by {@code depth} along
	 * {@code d}, with smooth side normals and a flat cap at the far end. The base is left open (it sits on another surface).
	 */
	private void prism(int color, float[][] outline, float[] origin, float[] u, float[] v, float[] d, float depth) {
		int n = outline.length;
		float area = 0;
		for (int i = 0; i < n; i++) {
			float[] a = outline[i], b = outline[(i + 1) % n];
			area += a[0] * b[1] - b[0] * a[1];
		}
		float sign = area >= 0 ? 1 : -1;
		float[][] edgeN = new float[n][];
		for (int i = 0; i < n; i++) {
			float[] a = outline[i], b = outline[(i + 1) % n];
			float ex = b[0] - a[0], ey = b[1] - a[1];
			float len = (float) Math.sqrt(ex * ex + ey * ey);
			edgeN[i] = len == 0 ? new float[] {0, 0} : new float[] {sign * ey / len, -sign * ex / len};
		}
		float[][] base = new float[n][], tip = new float[n][], normal = new float[n][];
		float cu = 0, cv = 0;
		for (int i = 0; i < n; i++) {
			float[] p = outline[i];
			cu += p[0] / n;
			cv += p[1] / n;
			base[i] = map(origin, u, v, d, p[0], p[1], 0);
			tip[i] = map(origin, u, v, d, p[0], p[1], depth);
			float[] e0 = edgeN[(i + n - 1) % n], e1 = edgeN[i];
			float nu = e0[0] + e1[0], nv = e0[1] + e1[1];
			float len = (float) Math.sqrt(nu * nu + nv * nv);
			normal[i] = len == 0 ? new float[] {0, 0, 0} : dir(u, v, nu / len, nv / len);
		}
		float[] center = map(origin, u, v, d, cu, cv, depth);
		Quads q = new Quads();
		for (int i = 0; i < n; i++) {
			int j = (i + 1) % n;
			q.add(base[i], tip[i], tip[j], base[j], normal[i], normal[i], normal[j], normal[j]);
			q.add(center, tip[i], tip[j], tip[j], d, d, d, d);
		}
		parts.add(new Part(color, q.toArray()));
	}

	private static float[] map(float[] o, float[] u, float[] v, float[] d, float a, float b, float c) {
		return new float[] {o[0] + u[0] * a + v[0] * b + d[0] * c, o[1] + u[1] * a + v[1] * b + d[1] * c, o[2] + u[2] * a + v[2] * b + d[2] * c};
	}

	private static float[] dir(float[] u, float[] v, float a, float b) {
		return new float[] {u[0] * a + v[0] * b, u[1] * a + v[1] * b, u[2] * a + v[2] * b};
	}

	/**
	 * Growing list of quads with per-vertex normals. Each quad is wound so that it faces the way its normals point (counter-clockwise seen
	 * from outside), whatever order the corners came in.
	 */
	private static final class Quads {
		private float[] data = new float[1024];
		private int size;

		void add(float[] a, float[] b, float[] c, float[] e, float[] na, float[] nb, float[] nc, float[] ne) {
			float[] g = cross(sub(c, a), sub(e, b));
			if (len(g) < 1e-12f) {
				g = cross(sub(b, a), sub(c, a));
			}
			float sx = na[0] + nb[0] + nc[0] + ne[0], sy = na[1] + nb[1] + nc[1] + ne[1], sz = na[2] + nb[2] + nc[2] + ne[2];
			if (g[0] * sx + g[1] * sy + g[2] * sz < 0) {
				put(a, na);
				put(e, ne);
				put(c, nc);
				put(b, nb);
			} else {
				put(a, na);
				put(b, nb);
				put(c, nc);
				put(e, ne);
			}
		}

		private void put(float[] p, float[] n) {
			if (size + STRIDE > data.length) {
				data = Arrays.copyOf(data, data.length * 2);
			}
			data[size++] = p[0];
			data[size++] = p[1];
			data[size++] = p[2];
			data[size++] = n[0];
			data[size++] = n[1];
			data[size++] = n[2];
		}

		float[] toArray() {
			return Arrays.copyOf(data, size);
		}

		private static float[] sub(float[] a, float[] b) {
			return new float[] {a[0] - b[0], a[1] - b[1], a[2] - b[2]};
		}

		private static float[] cross(float[] a, float[] b) {
			return new float[] {a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0]};
		}

		private static float len(float[] a) {
			return (float) Math.sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]);
		}
	}

	/** Self-check (run with {@code java -ea}): the body stays inside its bounds and every normal is a unit vector or zero. */
	static void selfCheck() {
		PhoneMesh mesh = new PhoneMesh(0.2388f, 30f / 402f);
		for (Part part : mesh.parts) {
			float[] q = part.quads();
			assert q.length % (4 * STRIDE) == 0;
			for (int i = 0; i < q.length; i += STRIDE) {
				assert Math.abs(q[i]) < 0.26f && Math.abs(q[i + 1]) < 0.52f && q[i + 2] <= 1e-6f && q[i + 2] > -0.1f;
				float n = (float) Math.sqrt(q[i + 3] * q[i + 3] + q[i + 4] * q[i + 4] + q[i + 5] * q[i + 5]);
				assert n < 1e-6f || Math.abs(n - 1f) < 1e-3f;
			}
		}
	}
}

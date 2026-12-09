package dev.migzu.handyphone.update;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Properties;
import java.util.function.Consumer;
import java.util.zip.ZipFile;

/**
 * HPhone-EX auto update: once per start, on its own thread, asks GitHub for the newest release of the HPhone-EX repository. If its tag
 * ({@code v1.0.8}) is newer than {@link #VERSION} and it has a jar for this platform (the asset name ends with the given suffix, such as
 * {@code -fabric-1.21.11.jar}), the jar is downloaded, checked (a real jar with the expected file inside, and GitHub's SHA-256 when given)
 * and put in place for the next start. Only HTTPS to GitHub; off with {@code autoUpdate=false} in the settings file.
 */
public final class Updater {
	/** This build's HPhone-EX version: bump it together with the release tag. */
	public static final String VERSION = "1.0.7";
	public static final String REPO = "ext0r/Handyphone-extra";
	private static final String API = "https://api.github.com/repos/" + REPO + "/releases/latest";
	private static final long MAX_JAR_BYTES = 64L * 1024 * 1024;

	/** What happened (for the log and a chat line); the new version and where the jar went. */
	public record Result(String version, Path jar) {
	}

	private Updater() {
	}

	/**
	 * Starts the check in the background.
	 *
	 * @param settings     properties file ({@code autoUpdate}, and the last tag downloaded so one release is never fetched twice)
	 * @param assetSuffix  end of the asset name for this platform, e.g. {@code -fabric-1.21.11.jar}
	 * @param mustContain  a file a real jar for this platform has inside ({@code fabric.mod.json}, {@code plugin.yml}...)
	 * @param install      puts the downloaded jar in place (each platform does it its own way)
	 * @param log          one line for the log
	 */
	public static void checkAsync(Path settings, String assetSuffix, String mustContain, Installer install, Consumer<String> log) {
		Thread t = new Thread(() -> {
			try {
				check(settings, assetSuffix, mustContain, install, log);
			} catch (Exception e) {
				log.accept("HPhone-EX update check failed: " + e);
			}
		}, "HPhone-EX-Update");
		t.setDaemon(true);
		t.start();
	}

	/** Puts a verified jar (in a temporary file) in place; returns where it will be loaded from next start. */
	@FunctionalInterface
	public interface Installer {
		Path install(Path downloaded, String assetName, String version) throws IOException;
	}

	static void check(Path settings, String assetSuffix, String mustContain, Installer install, Consumer<String> log) throws Exception {
		Properties props = new Properties();
		if (Files.exists(settings)) {
			try (InputStream in = Files.newInputStream(settings)) {
				props.load(in);
			}
		} else {
			props.setProperty("autoUpdate", "true");
			save(settings, props);
		}
		if (!Boolean.parseBoolean(props.getProperty("autoUpdate", "true").trim())) {
			return;
		}
		HttpClient http = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NORMAL).connectTimeout(Duration.ofSeconds(10)).build();
		HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(API)).timeout(Duration.ofSeconds(15))
			.header("Accept", "application/vnd.github+json").header("User-Agent", "HPhone-EX-Updater").build(), HttpResponse.BodyHandlers.ofString());
		if (res.statusCode() != 200) {
			return;
		}
		JsonObject release = JsonParser.parseString(res.body()).getAsJsonObject();
		String tag = release.get("tag_name").getAsString();
		String version = tag.startsWith("v") || tag.startsWith("V") ? tag.substring(1) : tag;
		if (compare(version, VERSION) <= 0 || tag.equals(props.getProperty("downloadedTag"))
			|| (release.has("draft") && release.get("draft").getAsBoolean()) || (release.has("prerelease") && release.get("prerelease").getAsBoolean())) {
			return;
		}
		JsonObject asset = null;
		JsonArray assets = release.getAsJsonArray("assets");
		for (JsonElement e : assets) {
			String name = e.getAsJsonObject().get("name").getAsString();
			if (name.toLowerCase(Locale.ROOT).endsWith(assetSuffix.toLowerCase(Locale.ROOT))) {
				asset = e.getAsJsonObject();
				break;
			}
		}
		if (asset == null) {
			log.accept("HPhone-EX " + version + " is out, but has no jar ending in " + assetSuffix);
			return;
		}
		String name = asset.get("name").getAsString();
		String url = asset.get("browser_download_url").getAsString();
		if (!url.startsWith("https://github.com/" + REPO + "/releases/download/") || name.contains("/") || name.contains("\\")
			|| asset.get("size").getAsLong() > MAX_JAR_BYTES) {
			return;
		}
		Path tmp = Files.createTempFile("hphone-ex-", ".jar");
		try {
			HttpResponse<Path> got = http.send(HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(5))
				.header("User-Agent", "HPhone-EX-Updater").build(), HttpResponse.BodyHandlers.ofFile(tmp));
			if (got.statusCode() != 200 || Files.size(tmp) > MAX_JAR_BYTES) {
				return;
			}
			String digest = asset.has("digest") && !asset.get("digest").isJsonNull() ? asset.get("digest").getAsString() : "";
			if (digest.startsWith("sha256:") && !digest.substring(7).equalsIgnoreCase(sha256(tmp))) {
				log.accept("HPhone-EX update " + version + " didn't match GitHub's checksum; not installed");
				return;
			}
			try (ZipFile zip = new ZipFile(tmp.toFile())) {
				if (zip.getEntry(mustContain) == null) {
					log.accept("HPhone-EX update " + name + " isn't a jar for this platform; not installed");
					return;
				}
			}
			Path placed = install.install(tmp, name, version);
			props.setProperty("downloadedTag", tag);
			save(settings, props);
			log.accept("HPhone-EX " + version + " downloaded to " + placed + "; it is used after a restart");
			done = new Result(version, placed);
		} finally {
			Files.deleteIfExists(tmp);
		}
	}

	private static volatile Result done;

	/** The update downloaded this session, or null (for a chat line once the player is in a world). */
	public static Result downloaded() {
		return done;
	}

	/** Compares dotted versions number by number ({@code 1.0.10 > 1.0.9}); text parts count as 0. */
	static int compare(String a, String b) {
		String[] x = a.split("[.+-]"), y = b.split("[.+-]");
		for (int i = 0; i < Math.max(x.length, y.length); i++) {
			int p = i < x.length ? number(x[i]) : 0, q = i < y.length ? number(y[i]) : 0;
			if (p != q) {
				return Integer.compare(p, q);
			}
		}
		return 0;
	}

	private static int number(String s) {
		try {
			return Integer.parseInt(s.replaceAll("\\D", "").isEmpty() ? "0" : s.replaceAll("\\D", ""));
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static String sha256(Path file) throws Exception {
		MessageDigest md = MessageDigest.getInstance("SHA-256");
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buf = new byte[65536];
			for (int n; (n = in.read(buf)) > 0;) {
				md.update(buf, 0, n);
			}
		}
		return HexFormat.of().formatHex(md.digest());
	}

	private static void save(Path settings, Properties props) throws IOException {
		Files.createDirectories(settings.getParent());
		try (var out = Files.newBufferedWriter(settings, StandardCharsets.UTF_8)) {
			props.store(out, "HPhone-EX auto update (checks github.com/" + REPO + " releases). autoUpdate=false turns it off.");
		}
	}

	/**
	 * Client mods: the new jar waits next to the old one as {@code <name>.hpex-update} (the loader skips it). When the game closes, the old
	 * jar is removed and the new one takes its name; on Windows, where a running jar can't be removed, a small command does it a few seconds
	 * after the game has exited.
	 */
	public static Installer replaceOnExit(Path currentJar) {
		return (downloaded, assetName, version) -> {
			Path mods = currentJar.getParent();
			Path target = mods.resolve(assetName.equals(currentJar.getFileName().toString()) ? "hphone-ex-" + version + ".jar" : assetName);
			Path staged = mods.resolve(target.getFileName() + ".hpex-update");
			Files.copy(downloaded, staged, StandardCopyOption.REPLACE_EXISTING);
			Runtime.getRuntime().addShutdownHook(new Thread(() -> swap(currentJar, staged, target), "HPhone-EX-Update-Swap"));
			return target;
		};
	}

	/**
	 * Client mods, at start: an update that couldn't be swapped in last time (the old jar was still locked) is tried again when this game
	 * closes.
	 */
	public static void resumePending(Path currentJar) {
		try (var files = Files.list(currentJar.getParent())) {
			files.filter(p -> p.getFileName().toString().endsWith(".hpex-update")).findFirst().ifPresent(staged -> {
				String n = staged.getFileName().toString();
				Path target = staged.resolveSibling(n.substring(0, n.length() - ".hpex-update".length()));
				Runtime.getRuntime().addShutdownHook(new Thread(() -> swap(currentJar, staged, target), "HPhone-EX-Update-Swap"));
			});
		} catch (IOException ignored) {
		}
	}

	/** Client mods: everything at start (pending swap, then the check). Skipped when not running from a jar (development). */
	public static void startClient(Path currentJar, Path settings, String assetSuffix, String mustContain, Consumer<String> log) {
		if (currentJar == null || !Files.isRegularFile(currentJar) || !currentJar.toString().endsWith(".jar")) {
			return;
		}
		resumePending(currentJar);
		checkAsync(settings, assetSuffix, mustContain, replaceOnExit(currentJar), log);
	}

	private static void swap(Path old, Path staged, Path target) {
		try {
			Files.deleteIfExists(old);
			Files.move(staged, target, StandardCopyOption.REPLACE_EXISTING);
			return;
		} catch (IOException e) {
			// The running jar is still locked (Windows): finish after the game has exited.
		}
		if (!System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win")) {
			return;
		}
		// Tries for up to ~40 s (the game, and Chromium inside it, can take a while to let go of the jar), then swaps.
		String q = "\"" + old + "\"";
		String cmd = "for /l %i in (1,1,20) do @if exist " + q + " (ping -n 3 127.0.0.1 >nul & del /f /q " + q + " 2>nul)"
			+ " & if not exist " + q + " move /y \"" + staged + "\" \"" + target + "\" >nul";
		try {
			new ProcessBuilder("cmd", "/c", cmd).start();
		} catch (IOException ignored) {
		}
	}

	/** Self-check (run by hand): version order. */
	public static void main(String[] args) {
		if (compare("1.0.10", "1.0.9") <= 0 || compare("1.0.7", "1.0.7") != 0 || compare("1.1", "1.0.9") <= 0 || compare("Server/Mod", VERSION) >= 0) {
			throw new AssertionError("version order");
		}
		System.out.println("Updater self-check ok");
	}
}

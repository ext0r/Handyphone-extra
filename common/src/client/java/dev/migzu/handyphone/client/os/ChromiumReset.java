package dev.migzu.handyphone.client.os;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.function.Consumer;
import java.util.stream.Stream;

/**
 * Makes MCEF download Chromium again, once per {@link #ROUND}: bump it in a release to make every player start fresh. Runs before MCEF starts.
 * The folders are renamed first, so a locked file (a Chromium helper still running) leaves the old install whole instead of half-deleted.
 */
public final class ChromiumReset {
	public static final int ROUND = 1;

	private ChromiumReset() {
	}

	public static void run(Path mcefDir, Consumer<String> log) {
		Path marker = mcefDir.resolve("hphone-ex-reset-" + ROUND);
		if (Files.exists(marker)) {
			return;
		}
		try {
			for (String name : new String[] {"jcef", "cache"}) {
				Path dir = mcefDir.resolve(name);
				if (Files.exists(dir)) {
					Path old = mcefDir.resolve(name + "-old-" + System.nanoTime());
					Files.move(dir, old);
					deleteQuietly(old);
				}
			}
			Files.createDirectories(mcefDir);
			Files.writeString(marker, "HPhone-EX made the browser download again\n");
			log.accept("HPhone-EX: the browser will download again");
		} catch (IOException e) {
			// Something still holds the files: leave them and try again next start.
			log.accept("HPhone-EX: couldn't reset the browser this time (" + e + ")");
		}
	}

	private static void deleteQuietly(Path dir) {
		try (Stream<Path> all = Files.walk(dir)) {
			all.sorted(Comparator.reverseOrder()).forEach(p -> {
				try {
					Files.delete(p);
				} catch (IOException ignored) {
					// shortcut: a locked leftover stays on disk; it is only wasted space.
				}
			});
		} catch (IOException ignored) {
		}
	}

	public static void main(String[] args) throws IOException {
		Path dir = Files.createTempDirectory("mcef");
		Files.createDirectories(dir.resolve("jcef/sub"));
		Files.writeString(dir.resolve("jcef/sub/install.lock"), "x");
		run(dir, System.out::println);
		if (Files.exists(dir.resolve("jcef")) || !Files.exists(dir.resolve("hphone-ex-reset-" + ROUND))) {
			throw new AssertionError("not reset");
		}
		Files.createDirectories(dir.resolve("jcef"));
		run(dir, s -> {
			throw new AssertionError("ran twice");
		});
		if (!Files.exists(dir.resolve("jcef"))) {
			throw new AssertionError("second run deleted the new install");
		}
		System.out.println("ChromiumReset self-check ok");
	}
}

package dev.migzu.handyphone.client.os;

import io.github.jaredmdobson.concentus.OpusApplication;
import io.github.jaredmdobson.concentus.OpusEncoder;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.stream.Stream;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.SourceDataLine;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

/**
 * The Music app's MP3 player: the .mp3 files in one folder on this computer (handyphone/music), played on its own thread to the
 * computer's speakers. When the server allows it and the player turns it on, the same audio also goes out quietly as 20 ms Opus frames
 * (48 kHz mono, what Simple Voice Chat plays) so people nearby hear it; the server plays them at the player's position.
 */
public final class MusicPlayer {
	public record Song(String name, Path path) {
	}

	/** How loud nearby players hear it, before their own "Phone music" volume: well below the music's own level. */
	static final float NEARBY_GAIN = 0.3f;
	private static final int RATE = 48_000, FRAME = 960, BITRATE = 32_000, MAX_SONGS = 500;

	/** MP3 through JLayer; WAV, AIFF and AU through Java's own sound reader. */
	private static final java.util.regex.Pattern TYPES = java.util.regex.Pattern.compile(".+[.](mp3|wav|aiff?|au)");
	private final Runnable onChange;
	private volatile List<Song> songs = List.of();
	private volatile int current = -1;
	private volatile boolean playing;
	private volatile float volume = 0.8f;
	private volatile Consumer<byte[][]> nearby;
	private volatile int generation;
	/** Songs that failed in a row: past the whole list, stop instead of skipping forever. */
	private volatile int failures;
	private Path folder;
	private Thread thread;

	public MusicPlayer(Runnable onChange) {
		this.onChange = onChange;
	}

	public void setFolder(Path folder) {
		this.folder = folder;
		rescan();
	}

	public Path folder() {
		return folder;
	}

	/** Reads the folder again (the app does it when opened). */
	public void rescan() {
		Path dir = folder;
		if (dir == null) {
			return;
		}
		List<Song> list = new ArrayList<>();
		try {
			Files.createDirectories(dir);
			try (Stream<Path> files = Files.list(dir)) {
				files.filter(p -> TYPES.matcher(p.getFileName().toString().toLowerCase(Locale.ROOT)).matches() && Files.isRegularFile(p))
					.sorted().limit(MAX_SONGS)
					.forEach(p -> {
						String n = p.getFileName().toString();
						list.add(new Song(n.substring(0, n.lastIndexOf('.')), p));
					});
			}
		} catch (IOException ignored) {
		}
		songs = List.copyOf(list);
		onChange.run();
	}

	public List<Song> songs() {
		return songs;
	}

	public int current() {
		return current;
	}

	public boolean playing() {
		return playing;
	}

	public float volume() {
		return volume;
	}

	public void setVolume(float v) {
		volume = Math.max(0f, Math.min(1f, v));
		onChange.run();
	}

	/** Where nearby frames go (5 at a time), or null = only this computer hears it. Set by the phone each step. */
	public void setNearby(Consumer<byte[][]> sink) {
		nearby = sink;
	}

	public void play(int index) {
		if (index < 0 || index >= songs.size()) {
			return;
		}
		current = index;
		playing = true;
		start();
	}

	public void toggle() {
		if (current < 0) {
			play(0);
			return;
		}
		playing = !playing;
		onChange.run();
	}

	/** Pauses or resumes the current song (calls pause the music); nothing if no song is loaded. */
	public void setPlaying(boolean on) {
		if (current >= 0 && playing != on) {
			playing = on;
			onChange.run();
		}
	}

	public void next() {
		if (!songs.isEmpty()) {
			play((current + 1) % songs.size());
		}
	}

	public void previous() {
		if (!songs.isEmpty()) {
			play((current - 1 + songs.size()) % songs.size());
		}
	}

	/** Stops and forgets the song (leaving a world). */
	public void stop() {
		playing = false;
		current = -1;
		generation++;
		onChange.run();
	}

	private synchronized void start() {
		int gen = ++generation;
		Song song = songs.get(current);
		thread = new Thread(() -> run(gen, song), "HandyPhone-Music");
		thread.setDaemon(true);
		thread.start();
		onChange.run();
	}

	/** One song on its own thread; quits as soon as another starts (generation changes). */
	private void run(int gen, Song song) {
		SourceDataLine line = null;
		Bitstream bitstream = null;
		Nearby out = new Nearby();
		try (InputStream in = new BufferedInputStream(Files.newInputStream(song.path()))) {
			if (!song.path().getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".mp3")) {
				line = runPcm(gen, in, out);
			} else {
			bitstream = new Bitstream(in);
			Decoder decoder = new Decoder();
			AudioFormat format = null;
			for (Header h; gen == generation && (h = bitstream.readFrame()) != null;) {
				SampleBuffer buf = (SampleBuffer) decoder.decodeFrame(h, bitstream);
				bitstream.closeFrame();
				int channels = buf.getChannelCount(), rate = buf.getSampleFrequency();
				if (format == null || format.getChannels() != channels || (int) format.getSampleRate() != rate) {
					if (line != null) {
						line.drain();
						line.close();
					}
					format = new AudioFormat(rate, 16, channels, true, false);
					line = AudioSystem.getSourceDataLine(format);
					// About 0.2 s of buffer: pause and skip answer quickly.
					line.open(format, rate * channels * 2 / 5);
					line.start();
				}
				while (!playing && gen == generation) {
					Thread.sleep(50);
				}
				if (gen != generation) {
					break;
				}
				failures = 0;
				short[] pcm = buf.getBuffer();
				int n = buf.getBufferLength();
				byte[] bytes = new byte[n * 2];
				float v = volume;
				for (int i = 0; i < n; i++) {
					int s = Math.round(pcm[i] * v);
					bytes[2 * i] = (byte) s;
					bytes[2 * i + 1] = (byte) (s >> 8);
				}
				Consumer<byte[][]> sink = nearby;
				if (sink != null) {
					out.feed(pcm, n, channels, rate, sink);
				}
				line.write(bytes, 0, bytes.length);
			}
			if (line != null && gen == generation) {
				line.drain();
			}
			}
		} catch (Exception e) {
			// A broken or unsupported file: skip to the next one below.
			failures++;
		} finally {
			if (line != null) {
				line.close();
			}
			if (bitstream != null) {
				try {
					bitstream.close();
				} catch (Exception ignored) {
				}
			}
		}
		afterSong(gen);
	}

	private void afterSong(int gen) {
		if (gen == generation && playing && songs.size() > 1 && failures < songs.size()) {
			next();
		} else if (gen == generation) {
			playing = false;
			onChange.run();
		}
	}

	/** WAV, AIFF or AU: read by Java, turned into 16-bit PCM, played like the MP3 frames. Returns the line so the caller closes it. */
	private SourceDataLine runPcm(int gen, InputStream in, Nearby out) throws Exception {
		javax.sound.sampled.AudioInputStream raw = AudioSystem.getAudioInputStream(in);
		AudioFormat src = raw.getFormat();
		int channels = src.getChannels(), rate = (int) src.getSampleRate();
		AudioFormat format = new AudioFormat(rate, 16, channels, true, false);
		try (javax.sound.sampled.AudioInputStream pcmIn = AudioSystem.getAudioInputStream(format, raw)) {
			SourceDataLine line = AudioSystem.getSourceDataLine(format);
			line.open(format, rate * channels * 2 / 5);
			line.start();
			byte[] bytes = new byte[channels * 2 * 1152];
			short[] pcm = new short[bytes.length / 2];
			for (int got; gen == generation && (got = pcmIn.readNBytes(bytes, 0, bytes.length)) > 0;) {
				while (!playing && gen == generation) {
					Thread.sleep(50);
				}
				if (gen != generation) {
					break;
				}
				failures = 0;
				int n = got / 2 / channels * channels;
				float v = volume;
				for (int i = 0; i < n; i++) {
					pcm[i] = (short) ((bytes[2 * i] & 0xFF) | (bytes[2 * i + 1] << 8));
					int x = Math.round(pcm[i] * v);
					bytes[2 * i] = (byte) x;
					bytes[2 * i + 1] = (byte) (x >> 8);
				}
				Consumer<byte[][]> sink = nearby;
				if (sink != null) {
					out.feed(pcm, n, channels, rate, sink);
				}
				line.write(bytes, 0, n * 2);
			}
			if (gen == generation) {
				line.drain();
			}
			return line;
		}
	}

	/** Mono, 48 kHz, quiet, cut in 20 ms Opus frames, handed over 5 at a time. */
	private static final class Nearby {
		private final Resampler resampler = new Resampler();
		private final short[] frame = new short[FRAME];
		private final List<byte[]> batch = new ArrayList<>();
		private final byte[] packet = new byte[1275];
		private int filled;
		private OpusEncoder encoder;

		void feed(short[] pcm, int n, int channels, int rate, Consumer<byte[][]> sink) throws Exception {
			short[] mono = new short[n / channels];
			for (int i = 0; i < mono.length; i++) {
				int sum = 0;
				for (int c = 0; c < channels; c++) {
					sum += pcm[i * channels + c];
				}
				mono[i] = (short) Math.round(sum / (float) channels * NEARBY_GAIN);
			}
			short[] at48 = resampler.process(mono, mono.length, rate);
			for (short s : at48) {
				frame[filled++] = s;
				if (filled == FRAME) {
					filled = 0;
					if (encoder == null) {
						encoder = new OpusEncoder(RATE, 1, OpusApplication.OPUS_APPLICATION_AUDIO);
						encoder.setBitrate(BITRATE);
						encoder.setComplexity(5);
					}
					int len = encoder.encode(frame, 0, FRAME, packet, 0, packet.length);
					batch.add(Arrays.copyOf(packet, len));
					if (batch.size() == 5) {
						sink.accept(batch.toArray(new byte[0][]));
						batch.clear();
					}
				}
			}
		}
	}

	/** Streaming linear resampler to 48 kHz (keeps its place between chunks). */
	static final class Resampler {
		private double t = -1;
		private short prev;
		private boolean started;

		short[] process(short[] in, int n, int rate) {
			if (n == 0) {
				return new short[0];
			}
			if (!started) {
				started = true;
				prev = in[0];
			}
			double step = rate / (double) RATE;
			short[] out = new short[(int) ((n + 1) / step) + 2];
			int k = 0;
			while (t < n - 1) {
				int i = (int) Math.floor(t);
				double f = t - i;
				int a = i < 0 ? prev : in[i];
				int b = in[i + 1];
				out[k++] = (short) Math.round(a + (b - a) * f);
				t += step;
			}
			t -= n;
			prev = in[n - 1];
			return Arrays.copyOf(out, k);
		}
	}

	/** Self-check (run by hand). */
	public static void main(String[] args) {
		Resampler same = new Resampler();
		int total = 0;
		for (int c = 0; c < 10; c++) {
			total += same.process(new short[480], 480, 48_000).length;
		}
		check(Math.abs(total - 4800) <= 1, "48k stays 48k: " + total);
		Resampler up = new Resampler();
		total = 0;
		short[] ramp = new short[441];
		for (int i = 0; i < ramp.length; i++) {
			ramp[i] = (short) i;
		}
		for (int c = 0; c < 100; c++) {
			total += up.process(ramp, ramp.length, 44_100).length;
		}
		check(Math.abs(total - 48_000) <= 2, "1 s of 44.1k gives 1 s of 48k: " + total);
		short[] r = new Resampler().process(ramp, ramp.length, 44_100);
		for (int i = 1; i < r.length; i++) {
			check(r[i] >= r[i - 1], "ramp stays a ramp");
		}
		System.out.println("MusicPlayer self-check ok");
	}

	private static void check(boolean ok, String what) {
		if (!ok) {
			throw new AssertionError(what);
		}
	}
}

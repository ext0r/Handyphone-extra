package dev.migzu.handyphone.client.os;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.regex.Pattern;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

/**
 * Music: turns one song file into 16-bit PCM chunks. MP3 (JLayer), M4A/AAC (JCodec), OGG Vorbis (VorbisSPI), FLAC (jFLAC), and WAV,
 * AIFF and AU (Java's own reader). The decoder libraries are called directly, never through Java Sound's service lookup, which does not
 * see jars inside a mod.
 */
abstract class AudioDecoder implements AutoCloseable {
	/** File names the Music app lists. */
	static final Pattern TYPES = Pattern.compile(".+[.](mp3|m4a|aac|mp4|ogg|oga|flac|wav|aiff?|au)");

	/** Interleaved samples: {@code n} of them, {@code channels} per frame, at {@code rate} Hz. */
	record Chunk(short[] pcm, int n, int channels, int rate) {
	}

	/** The next chunk, or null at the end of the song. */
	abstract Chunk next() throws Exception;

	@Override
	public abstract void close();

	static AudioDecoder open(Path file) throws Exception {
		String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
		String ext = name.substring(name.lastIndexOf('.') + 1);
		return switch (ext) {
			case "mp3" -> new Mp3(file);
			case "m4a", "aac", "mp4" -> new Aac(file);
			// shortcut: VorbisSPI ends about 0.3 s early (seen with a libsndfile test file); decode with JOrbis directly if that bothers anyone.
			case "ogg", "oga" -> Sampled.of(file, new javazoom.spi.vorbis.sampled.file.VorbisAudioFileReader(),
				new javazoom.spi.vorbis.sampled.convert.VorbisFormatConversionProvider());
			case "flac" -> Sampled.of(file, new org.jflac.sound.spi.FlacAudioFileReader(), new org.jflac.sound.spi.FlacFormatConversionProvider());
			default -> Sampled.of(file, null, null);
		};
	}

	private static final class Mp3 extends AudioDecoder {
		private final InputStream in;
		private final Bitstream bitstream;
		private final Decoder decoder = new Decoder();

		Mp3(Path file) throws IOException {
			in = new BufferedInputStream(Files.newInputStream(file));
			bitstream = new Bitstream(in);
		}

		@Override
		Chunk next() throws Exception {
			Header h = bitstream.readFrame();
			if (h == null) {
				return null;
			}
			SampleBuffer buf = (SampleBuffer) decoder.decodeFrame(h, bitstream);
			bitstream.closeFrame();
			return new Chunk(buf.getBuffer(), buf.getBufferLength(), buf.getChannelCount(), buf.getSampleFrequency());
		}

		@Override
		public void close() {
			try {
				bitstream.close();
			} catch (Exception ignored) {
			}
			try {
				in.close();
			} catch (IOException ignored) {
			}
		}
	}

	/** AAC inside an MP4/M4A file: the first audio track. */
	private static final class Aac extends AudioDecoder {
		private final org.jcodec.common.io.SeekableByteChannel channel;
		private final org.jcodec.common.DemuxerTrack track;
		private final org.jcodec.codecs.aac.AACDecoder decoder;
		private ByteBuffer out = ByteBuffer.allocate(64 * 1024);

		Aac(Path file) throws Exception {
			channel = org.jcodec.common.io.NIOUtils.readableChannel(file.toFile());
			try {
				var demuxer = org.jcodec.containers.mp4.demuxer.MP4Demuxer.createMP4Demuxer(channel);
				if (demuxer.getAudioTracks().isEmpty()) {
					throw new IOException("no audio track");
				}
				track = demuxer.getAudioTracks().get(0);
				decoder = new org.jcodec.codecs.aac.AACDecoder(track.getMeta().getCodecPrivate());
			} catch (Exception e) {
				close();
				throw e;
			}
		}

		@Override
		Chunk next() throws Exception {
			org.jcodec.common.model.Packet packet = track.nextFrame();
			if (packet == null) {
				return null;
			}
			out.clear();
			org.jcodec.common.model.AudioBuffer buf = decoder.decodeFrame(packet.getData(), out);
			org.jcodec.common.AudioFormat f = buf.getFormat();
			if (f.getSampleSizeInBits() != 16) {
				throw new IOException("unsupported AAC output");
			}
			ByteBuffer data = buf.getData().order(f.isBigEndian() ? ByteOrder.BIG_ENDIAN : ByteOrder.LITTLE_ENDIAN);
			short[] pcm = new short[data.remaining() / 2];
			data.asShortBuffer().get(pcm);
			return new Chunk(pcm, pcm.length, f.getChannels(), f.getSampleRate());
		}

		@Override
		public void close() {
			try {
				channel.close();
			} catch (IOException ignored) {
			}
		}
	}

	/** Anything Java Sound reads, turned into 16-bit little-endian PCM by the given converter (or Java's own for WAV, AIFF, AU). */
	private static final class Sampled extends AudioDecoder {
		private final AudioInputStream pcm;
		private final int channels, rate;
		private final byte[] bytes;
		private final short[] samples;

		private Sampled(AudioInputStream pcm) {
			this.pcm = pcm;
			AudioFormat f = pcm.getFormat();
			channels = f.getChannels();
			rate = (int) f.getSampleRate();
			bytes = new byte[channels * 2 * 2048];
			samples = new short[bytes.length / 2];
		}

		static Sampled of(Path file, javax.sound.sampled.spi.AudioFileReader reader, javax.sound.sampled.spi.FormatConversionProvider converter)
			throws Exception {
			File f = file.toFile();
			AudioInputStream raw = reader != null ? reader.getAudioInputStream(f) : AudioSystem.getAudioInputStream(f);
			try {
				AudioFormat src = raw.getFormat();
				if (src.getChannels() < 1 || src.getChannels() > 8 || src.getSampleRate() < 4000 || src.getSampleRate() > 192_000) {
					throw new IOException("unsupported audio format");
				}
				AudioFormat target = new AudioFormat(src.getSampleRate(), 16, src.getChannels(), true, false);
				AudioInputStream pcm = converter != null ? converter.getAudioInputStream(target, raw) : AudioSystem.getAudioInputStream(target, raw);
				return new Sampled(pcm);
			} catch (Exception e) {
				raw.close();
				throw e;
			}
		}

		@Override
		Chunk next() throws IOException {
			int got = pcm.readNBytes(bytes, 0, bytes.length);
			int n = got / 2 / channels * channels;
			if (n == 0) {
				return null;
			}
			for (int i = 0; i < n; i++) {
				samples[i] = (short) ((bytes[2 * i] & 0xFF) | (bytes[2 * i + 1] << 8));
			}
			return new Chunk(samples, n, channels, rate);
		}

		@Override
		public void close() {
			try {
				pcm.close();
			} catch (IOException ignored) {
			}
		}
	}

	/** Self-check: decodes each file given and prints its length (a 2 s 440 Hz tone should give about 2 s and a loud signal). */
	public static void main(String[] args) throws Exception {
		for (String a : args) {
			try (AudioDecoder d = open(Path.of(a))) {
				long frames = 0;
				int rate = 0, peak = 0;
				for (Chunk c; (c = d.next()) != null;) {
					frames += c.n() / c.channels();
					rate = c.rate();
					for (int i = 0; i < c.n(); i++) {
						peak = Math.max(peak, Math.abs(c.pcm()[i]));
					}
				}
				double seconds = frames / (double) rate;
				if (seconds < 1.6 || seconds > 2.3 || peak < 10_000) {
					throw new AssertionError(a + ": " + seconds + " s, peak " + peak);
				}
				System.out.printf("%s: %.2f s at %d Hz, peak %d%n", Path.of(a).getFileName(), seconds, rate, peak);
			}
		}
		System.out.println("AudioDecoder self-check ok");
	}
}

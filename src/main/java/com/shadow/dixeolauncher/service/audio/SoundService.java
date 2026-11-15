package com.shadow.dixeolauncher.service.audio;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

// Servicio de audio UI con archivos WAV reales precargados en memoria para latencia cero
public final class SoundService {

	private record SoundBuffer(AudioFormat format, short[] samples) {
	}

	private static final SoundService INSTANCE = new SoundService();
	private static final float SYNTH_SAMPLE_RATE = 44100.0f;
	private static final AudioFormat SYNTH_FORMAT = new AudioFormat(SYNTH_SAMPLE_RATE, 16, 1, true, false);
	private static final long HOVER_COOLDOWN_MS = 45L;
	private static final long CLICK_COOLDOWN_MS = 80L;
	private static final long KEY_TYPE_COOLDOWN_MS = 25L;

	private static final ExecutorService AUDIO_EXECUTOR = Executors.newCachedThreadPool(r -> {
		Thread t = new Thread(r, "DixeoLauncher-UIAudio");
		t.setDaemon(true);
		return t;
	});

	private final SoundBuffer hoverBuffer;
	private final SoundBuffer clickBuffer;
	private final SoundBuffer typeBuffer;
	private final SoundBuffer launchBuffer;
	private final SoundBuffer modalOpenBuffer;
	private final SoundBuffer modalCloseBuffer;
	private final SoundBuffer errorBuffer;

	private volatile int uiVolume = 80;
	private volatile long lastHoverMs = 0L;
	private volatile long lastClickMs = 0L;
	private volatile long lastKeyTypeMs = 0L;

	private SoundService() {
		this.hoverBuffer = loadWavOrFallback("/sounds/hover.wav",
			synthesizeSweep(22, 680.0, 820.0, 0.16, 0.0));
		this.clickBuffer = loadWavOrFallback("/sounds/click.wav",
			synthesizeSweep(42, 540.0, 960.0, 0.30, 0.25));
		this.typeBuffer = loadWavOrFallback("/sounds/type.wav",
			synthesizeSweep(18, 980.0, 740.0, 0.18, 0.10));

		this.launchBuffer = new SoundBuffer(SYNTH_FORMAT, synthesizeLaunchChord());
		this.modalOpenBuffer = new SoundBuffer(SYNTH_FORMAT, synthesizeSweep(95, 420.0, 740.0, 0.26, 0.20));
		this.modalCloseBuffer = new SoundBuffer(SYNTH_FORMAT, synthesizeSweep(90, 680.0, 380.0, 0.24, 0.15));
		this.errorBuffer = new SoundBuffer(SYNTH_FORMAT, synthesizeDoublePulse());
	}

	public static SoundService getInstance() {
		return INSTANCE;
	}

	public void setUiVolume(int volumePercent) {
		this.uiVolume = Math.max(0, Math.min(100, volumePercent));
	}

	public int getUiVolume() {
		return uiVolume;
	}

	public void playHover() {
		long now = System.currentTimeMillis();
		if (now - lastHoverMs < HOVER_COOLDOWN_MS) {
			return;
		}
		lastHoverMs = now;
		playBufferAsync(hoverBuffer);
	}

	public void playClick() {
		long now = System.currentTimeMillis();
		if (now - lastClickMs < CLICK_COOLDOWN_MS) {
			return;
		}
		lastClickMs = now;
		playBufferAsync(clickBuffer);
	}

	public void playLaunch() {
		playBufferAsync(launchBuffer);
	}

	public void playModalOpen() {
		playBufferAsync(modalOpenBuffer);
	}

	public void playModalClose() {
		playBufferAsync(modalCloseBuffer);
	}

	public void playError() {
		playBufferAsync(errorBuffer);
	}

	public void playKeyType() {
		long now = System.currentTimeMillis();
		if (now - lastKeyTypeMs < KEY_TYPE_COOLDOWN_MS) {
			return;
		}
		lastKeyTypeMs = now;
		playBufferAsync(typeBuffer);
	}

	public void playKeyBackspace() {
		playBufferAsync(typeBuffer);
	}

	public void playKeyEnter() {
		playBufferAsync(clickBuffer);
	}

	private void playBufferAsync(SoundBuffer buffer) {
		int vol = uiVolume;
		if (vol <= 0 || buffer == null || buffer.samples().length == 0) {
			return;
		}
		double gain = vol / 100.0;
		AUDIO_EXECUTOR.submit(() -> writeToAudioLine(buffer, gain));
	}

	private void writeToAudioLine(SoundBuffer buffer, double gain) {
		short[] samples = buffer.samples();
		byte[] pcmBytes = new byte[samples.length * 2];

		for (int i = 0; i < samples.length; i++) {
			int scaled = (int) Math.round(samples[i] * gain);
			if (scaled > Short.MAX_VALUE) {
				scaled = Short.MAX_VALUE;
			} else if (scaled < Short.MIN_VALUE) {
				scaled = Short.MIN_VALUE;
			}
			pcmBytes[i * 2] = (byte) (scaled & 0xFF);
			pcmBytes[i * 2 + 1] = (byte) ((scaled >> 8) & 0xFF);
		}

		DataLine.Info info = new DataLine.Info(SourceDataLine.class, buffer.format());
		try (SourceDataLine line = (SourceDataLine) AudioSystem.getLine(info)) {
			line.open(buffer.format());
			line.start();
			line.write(pcmBytes, 0, pcmBytes.length);
			line.drain();
		} catch (Exception ignored) {
			// Falla silenciosamente si el sistema operativo no tiene dispositivo de salida activo
		}
	}

	private SoundBuffer loadWavOrFallback(String resourcePath, short[] fallbackSamples) {
		try (InputStream raw = getClass().getResourceAsStream(resourcePath)) {
			if (raw == null) {
				return new SoundBuffer(SYNTH_FORMAT, fallbackSamples);
			}
			try (BufferedInputStream buffered = new BufferedInputStream(raw);
				 AudioInputStream sourceStream = AudioSystem.getAudioInputStream(buffered)) {

				AudioFormat baseFormat = sourceStream.getFormat();
				AudioFormat decodedFormat = new AudioFormat(
					AudioFormat.Encoding.PCM_SIGNED,
					baseFormat.getSampleRate(),
					16,
					baseFormat.getChannels(),
					baseFormat.getChannels() * 2,
					baseFormat.getSampleRate(),
					false
				);

				try (AudioInputStream pcmStream = AudioSystem.getAudioInputStream(decodedFormat, sourceStream)) {
					byte[] allBytes = readAllStreamBytes(pcmStream);
					int sampleCount = allBytes.length / 2;
					short[] samples = new short[sampleCount];
					for (int i = 0; i < sampleCount; i++) {
						int low = allBytes[i * 2] & 0xFF;
						int high = allBytes[i * 2 + 1];
						samples[i] = (short) ((high << 8) | low);
					}
					return new SoundBuffer(decodedFormat, samples);
				}
			}
		} catch (Exception ex) {
			return new SoundBuffer(SYNTH_FORMAT, fallbackSamples);
		}
	}

	private static byte[] readAllStreamBytes(AudioInputStream stream) throws Exception {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		byte[] chunk = new byte[8192];
		int read;
		while ((read = stream.read(chunk)) != -1) {
			out.write(chunk, 0, read);
		}
		return out.toByteArray();
	}

	private static short[] synthesizeSweep(int durationMs, double startFreq, double endFreq, double amplitude, double harmonicMix) {
		int totalSamples = Math.max(1, (int) (SYNTH_SAMPLE_RATE * durationMs / 1000.0));
		short[] samples = new short[totalSamples];
		double phase = 0.0;
		double harmonicPhase = 0.0;

		for (int i = 0; i < totalSamples; i++) {
			double t = (double) i / totalSamples;
			double freq = startFreq + (endFreq - startFreq) * t;
			phase += (2.0 * Math.PI * freq) / SYNTH_SAMPLE_RATE;
			harmonicPhase += (4.0 * Math.PI * freq) / SYNTH_SAMPLE_RATE;

			double attack = Math.min(1.0, t * 8.0);
			double decay = Math.sin((1.0 - t) * (Math.PI * 0.5));
			double envelope = attack * decay * decay;

			double wave = Math.sin(phase) + harmonicMix * Math.sin(harmonicPhase);
			double norm = wave / (1.0 + harmonicMix);
			samples[i] = (short) Math.round(norm * amplitude * envelope * Short.MAX_VALUE);
		}
		return samples;
	}

	private static short[] synthesizeLaunchChord() {
		int durationMs = 210;
		int totalSamples = (int) (SYNTH_SAMPLE_RATE * durationMs / 1000.0);
		short[] samples = new short[totalSamples];
		double p1 = 0.0;
		double p2 = 0.0;
		double p3 = 0.0;

		for (int i = 0; i < totalSamples; i++) {
			double t = (double) i / totalSamples;
			double f1 = 440.0 + 40.0 * t;
			double f2 = 660.0 + 110.0 * t;
			double f3 = 880.0 + 180.0 * t;

			p1 += (2.0 * Math.PI * f1) / SYNTH_SAMPLE_RATE;
			p2 += (2.0 * Math.PI * f2) / SYNTH_SAMPLE_RATE;
			p3 += (2.0 * Math.PI * f3) / SYNTH_SAMPLE_RATE;

			double attack = Math.min(1.0, t * 10.0);
			double decay = Math.pow(1.0 - t, 1.5);
			double envelope = attack * decay;

			double subFade = Math.min(1.0, Math.max(0.0, (t - 0.15) * 3.0));
			double wave = 0.45 * Math.sin(p1) + 0.35 * Math.sin(p2) + 0.25 * subFade * Math.sin(p3);
			samples[i] = (short) Math.round(wave * 0.42 * envelope * Short.MAX_VALUE);
		}
		return samples;
	}

	private static short[] synthesizeDoublePulse() {
		int durationMs = 160;
		int totalSamples = (int) (SYNTH_SAMPLE_RATE * durationMs / 1000.0);
		short[] samples = new short[totalSamples];
		double phase = 0.0;

		for (int i = 0; i < totalSamples; i++) {
			double t = (double) i / totalSamples;
			boolean firstPulse = t < 0.42;
			boolean secondPulse = t >= 0.50;

			if (!firstPulse && !secondPulse) {
				samples[i] = 0;
				continue;
			}

			double localT = firstPulse ? (t / 0.42) : ((t - 0.50) / 0.50);
			double baseFreq = firstPulse ? 210.0 : 165.0;
			phase += (2.0 * Math.PI * baseFreq) / SYNTH_SAMPLE_RATE;

			double envelope = Math.sin(localT * Math.PI);
			double wave = 0.75 * Math.sin(phase) + 0.25 * Math.sin(phase * 1.5);
			samples[i] = (short) Math.round(wave * 0.38 * envelope * Short.MAX_VALUE);
		}
		return samples;
	}
}

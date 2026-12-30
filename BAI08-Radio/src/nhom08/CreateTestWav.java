package nhom08;

import javax.sound.sampled.*;
import java.io.ByteArrayInputStream;
import java.io.File;

public class CreateTestWav {
    public static void main(String[] args) throws Exception {
        int sampleRate = 16000;
        int seconds = 60;
        int numSamples = sampleRate * seconds;
        byte[] data = new byte[numSamples * 2];

        double[][] chords = {
            {261.63, 329.63, 392.00, 523.25}, // C
            {196.00, 246.94, 293.66, 392.00}, // G
            {220.00, 261.63, 329.63, 440.00}, // Am
            {174.61, 220.00, 261.63, 349.23}  // F
        };

        for (int i = 0; i < numSamples; i++) {
            double t = (double) i / sampleRate;
            int cIdx = (int) (t / 2.0) % chords.length;
            int nIdx = (int) ((t % 2.0) / 0.5) % 4;
            double localT = t % 0.5;
            double env = Math.exp(-3.0 * localT) * (1.0 - Math.exp(-60.0 * localT));
            double val = 0.55 * env * Math.sin(2.0 * Math.PI * chords[cIdx][nIdx] * t)
                       + 0.25 * Math.sin(2.0 * Math.PI * (chords[cIdx][0] / 2.0) * t);
            short sample = (short) Math.max(-32767, Math.min(32767, (int) (val * 24000)));
            data[2 * i] = (byte) (sample & 0xFF);
            data[2 * i + 1] = (byte) ((sample >> 8) & 0xFF);
        }

        File dir = new File("audio");
        if (!dir.exists()) dir.mkdirs();
        File outFile = new File(dir, "test.wav");

        AudioFormat format = new AudioFormat(sampleRate, 16, 1, true, false);
        try (AudioInputStream ais = new AudioInputStream(new ByteArrayInputStream(data), format, numSamples)) {
            AudioSystem.write(ais, AudioFileFormat.Type.WAVE, outFile);
        }
        System.out.println("Đã tạo thành công: " + outFile.getAbsolutePath());
    }
}
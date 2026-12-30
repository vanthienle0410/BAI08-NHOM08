/*
 * Click nbfs://nbhost/SystemFileSystem/Templates/Licenses/license-default.txt to change this license
 * Click nbfs://nbhost/SystemFileSystem/Templates/Classes/Class.java to edit this template
 */
package nhom08;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
/**
 *
 * @author ADMIN
 */
public class CsvLogger {
    private BufferedWriter writer;
    private String filePath;
    private int rowCounter = 0;

    public CsvLogger(String prefix) {
        try {
            File dir = new File("logs");
            if (!dir.exists()) {
                dir.mkdirs();
            }
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss").format(new Date());
            File f = new File(dir, prefix + "_" + ts + ".csv");
            this.filePath = f.getPath();
            this.writer = new BufferedWriter(
                    new OutputStreamWriter(new FileOutputStream(f), StandardCharsets.UTF_8));
            writer.write("seq,send_ms,recv_ms,jitter_ms,status");
            writer.newLine();
            writer.flush();
        } catch (IOException e) {
            System.err.println("Không thể tạo file log CSV: " + e.getMessage());
        }
    }

    public synchronized void logPacket(int seq, long sendMs, long recvMs, double jitterMs, String status) {
        if (writer == null) {
            return;
        }
        try {
            writer.write(String.format("%d,%d,%d,%.2f,%s", seq, sendMs, recvMs, jitterMs, status));
            writer.newLine();
            rowCounter++;
            if (rowCounter % 50 == 0) {
                writer.flush();
            }
        } catch (IOException ignored) {
        }
    }

    public synchronized void close() {
        if (writer != null) {
            try {
                writer.flush();
                writer.close();
            } catch (IOException ignored) {
            }
            writer = null;
        }
    }

    public String getFilePath() {
        return filePath;
    }
}

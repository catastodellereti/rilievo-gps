package it.videoispezioni.sonarmitebtx.log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import it.videoispezioni.sonarmitebtx.model.SurveyPoint;

/**
 * Logger CSV dedicato ai punti topografici. Scrive su thread singolo con
 * flush per riga. Salva sia le coordinate proiettate (Est/Nord/EPSG) sia
 * lat/lon/quota grezze.
 */
public class PointLogger {

    public interface ErrorListener { void onError(String message); }

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private BufferedWriter writer;
    private File file;
    private int seq = 0;
    private ErrorListener errorListener;

    private static final String HEADER =
            "id,nome,epsg,est,nord,quota_ellipsoid,lat,lon,fix_quality,satelliti,"
          + "sigma_h_m,sigma_v_m,epoche,sd_est_m,sd_nord_m,sd_quota_m,utc,iso_utc";

    public void setErrorListener(ErrorListener l) { this.errorListener = l; }
    public File getFile() { return file; }
    public int count() { return seq; }

    public synchronized File start(File dir) throws IOException {
        if (dir != null && !dir.exists()) //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
        String name = "punti_" + stamp("yyyyMMdd_HHmmss", System.currentTimeMillis()) + ".csv";
        file = new File(dir, name);
        writer = new BufferedWriter(new FileWriter(file, false));
        writer.write(HEADER);
        writer.newLine();
        writer.flush();
        seq = 0;
        return file;
    }

    public void save(final SurveyPoint p) {
        if (writer == null) return;
        io.execute(() -> {
            try {
                seq++;
                p.id = seq;
                writer.write(row(p));
                writer.newLine();
                writer.flush();
            } catch (IOException e) {
                if (errorListener != null) errorListener.onError(e.getMessage());
            }
        });
    }

    public synchronized void stop() {
        io.execute(() -> {
            try { if (writer != null) { writer.flush(); writer.close(); } }
            catch (IOException ignored) {}
            writer = null;
        });
    }

    private String row(SurveyPoint p) {
        StringBuilder b = new StringBuilder();
        b.append(p.id).append(',');
        b.append(csv(p.name)).append(',');
        b.append(p.epsg).append(',');
        b.append(f(p.easting, 3)).append(',');
        b.append(f(p.northing, 3)).append(',');
        b.append(p.elevation != null ? f(p.elevation, 3) : "").append(',');
        b.append(f(p.latitude, 8)).append(',');
        b.append(f(p.longitude, 8)).append(',');
        b.append(p.fixQuality != null ? p.fixQuality : "").append(',');
        b.append(p.satellites != null ? p.satellites : "").append(',');
        b.append(p.sigmaH != null ? f(p.sigmaH, 3) : "").append(',');
        b.append(p.sigmaV != null ? f(p.sigmaV, 3) : "").append(',');
        b.append(p.epochs).append(',');
        b.append(p.sdEasting != null ? f(p.sdEasting, 3) : "").append(',');
        b.append(p.sdNorthing != null ? f(p.sdNorthing, 3) : "").append(',');
        b.append(p.sdElevation != null ? f(p.sdElevation, 3) : "").append(',');
        b.append(csv(p.utc)).append(',');
        b.append(stamp("yyyy-MM-dd'T'HH:mm:ss'Z'", p.timestampMs));
        return b.toString();
    }

    private static String f(double v, int dec) {
        return String.format(Locale.US, "%." + dec + "f", v);
    }

    private static String csv(String s) {
        if (s == null) return "";
        if (s.contains(",") || s.contains("\"")) return "\"" + s.replace("\"", "\"\"") + "\"";
        return s;
    }

    private static String stamp(String pattern, long ms) {
        SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.US);
        if (pattern.endsWith("'Z'")) fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
        return fmt.format(new Date(ms));
    }
}

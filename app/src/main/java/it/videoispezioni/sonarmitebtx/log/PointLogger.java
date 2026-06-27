package it.videoispezioni.sonarmitebtx.log;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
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
            "id,nome,epsg,est_m,nord_m,quota_ellipsoid_m,lat_wgs84,lon_wgs84,"
          + "fix_quality,fix_testo,satelliti,hdop,"
          + "sigma_h_m,sigma_v_m,epoche,sd_est_m,sd_nord_m,sd_quota_m,"
          + "utc,iso_utc,raw_gga";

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

    /** Riscrive l'intero file riassegnando gli id — usato per rinomina/elimina. */
    public void rewriteAll(List<SurveyPoint> points) {
        if (file == null) return;
        final List<SurveyPoint> copy = new java.util.ArrayList<>(points);
        io.execute(() -> {
            try {
                if (writer != null) { writer.flush(); writer.close(); writer = null; }
                BufferedWriter w = new BufferedWriter(new FileWriter(file, false));
                w.write(HEADER); w.newLine();
                int id = 0;
                for (SurveyPoint p : copy) { p.id = ++id; w.write(row(p)); w.newLine(); }
                w.flush(); w.close();
                writer = new BufferedWriter(new FileWriter(file, true));
                seq = id;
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
        b.append(csv(fixText(p.fixQuality))).append(',');
        b.append(p.satellites != null ? p.satellites : "").append(',');
        b.append(p.hdop != null ? f(p.hdop, 2) : "").append(',');
        b.append(p.sigmaH != null ? f(p.sigmaH, 3) : "").append(',');
        b.append(p.sigmaV != null ? f(p.sigmaV, 3) : "").append(',');
        b.append(p.epochs).append(',');
        b.append(p.sdEasting != null ? f(p.sdEasting, 3) : "").append(',');
        b.append(p.sdNorthing != null ? f(p.sdNorthing, 3) : "").append(',');
        b.append(p.sdElevation != null ? f(p.sdElevation, 3) : "").append(',');
        b.append(csv(p.utc)).append(',');
        b.append(stamp("yyyy-MM-dd'T'HH:mm:ss'Z'", p.timestampMs)).append(',');
        b.append(csv(p.rawGga));
        return b.toString();
    }

    private static String fixText(Integer q) {
        if (q == null) return "";
        switch (q) {
            case 1: return "Autonomo";
            case 2: return "DGPS";
            case 4: return "RTK Fix";
            case 5: return "RTK Float";
            default: return "Q=" + q;
        }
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

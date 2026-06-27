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
import java.util.concurrent.atomic.AtomicInteger;

import it.videoispezioni.sonarmitebtx.model.GnssFix;
import it.videoispezioni.sonarmitebtx.model.SonarReading;
import it.videoispezioni.sonarmitebtx.util.Utm;

/**
 * Logger CSV del rilievo. Scrive su un singolo thread (non blocca l'acquisizione)
 * mantenendo un writer aperto e facendo flush a ogni riga, così un crash perde
 * al massimo l'ultimo record.
 *
 * Ogni "ping" sonar produce una riga (campionamento naturale della batimetria);
 * markEvent() aggiunge righe etichettate per punti notevoli (es. bar-check).
 */
public class SurveyLogger {

    public interface ErrorListener { void onError(String message); }

    private static final long FRESH_GGA_MS = 3000;

    private static final String HEADER =
            "seq,event,timestamp_ms,iso_utc,sonar_age_ms,gga_age_ms," +
            "sonar_depth_m,sonar_qa,sonar_battery_v," +
            "gps_utc,gps_date,latitude,longitude,epsg,easting_m,northing_m," +
            "height_ellipsoid_m," +
            "fix_quality,fix_text,satellites,hdop,gst_h_sigma_m,gst_alt_sigma_m," +
            "speed_knots,speed_kmh,course_deg," +
            "ntrip_rx_bytes,ntrip_fwd_bytes," +
            "antenna_to_transducer_m,bottom_ellipsoid_m,bottom_is_provisional,bottom_reason," +
            "raw_sonar,raw_gga,raw_gst,raw_rmc,raw_vtg\n";

    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final AtomicInteger seq = new AtomicInteger(0);
    private final SimpleDateFormat iso;

    private volatile File file;
    private volatile BufferedWriter writer;
    private ErrorListener errorListener;

    public SurveyLogger() {
        iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US);
        iso.setTimeZone(TimeZone.getTimeZone("UTC"));
    }

    public void setErrorListener(ErrorListener l) { this.errorListener = l; }

    public File getFile() { return file; }
    public int count() { return seq.get(); }

    public synchronized File start(File dir) throws IOException {
        if (!dir.exists()) dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
        file = new File(dir, "rilievo_" + stamp + ".csv");
        writer = new BufferedWriter(new FileWriter(file, true));
        writer.write(HEADER);
        writer.flush();
        seq.set(0);
        return file;
    }

    /** Riga ordinaria su ping sonar. */
    public void logRecord(SonarReading s, GnssFix g, Double offset) {
        writeRow("", s, g, offset, null, null);
    }

    /** Riga ordinaria su ping sonar, con diagnostica NTRIP. */
    public void logRecord(SonarReading s, GnssFix g, Double offset, Long ntripRxBytes, Long ntripFwdBytes) {
        writeRow("", s, g, offset, ntripRxBytes, ntripFwdBytes);
    }

    /** Riga etichettata per un punto/evento (es. PUNTO, BARCHECK). */
    public void markEvent(String label, SonarReading s, GnssFix g, Double offset) {
        writeRow(label == null ? "EVENT" : label, s, g, offset, null, null);
    }

    /** Riga etichettata per un punto/evento, con diagnostica NTRIP. */
    public void markEvent(String label, SonarReading s, GnssFix g, Double offset, Long ntripRxBytes, Long ntripFwdBytes) {
        writeRow(label == null ? "EVENT" : label, s, g, offset, ntripRxBytes, ntripFwdBytes);
    }

    private void writeRow(String event, SonarReading sRaw, GnssFix gRaw, Double offset,
                          Long ntripRxBytes, Long ntripFwdBytes) {
        final BufferedWriter target = writer;
        if (target == null) return;

        final SonarReading s = sRaw == null ? new SonarReading() : sRaw.copy();
        final GnssFix g = gRaw == null ? new GnssFix() : gRaw.copy();
        final int n = seq.incrementAndGet();
        final long ts = System.currentTimeMillis();
        final Long sonarAgeMs = s.timestampMs > 0 ? Math.max(0, ts - s.timestampMs) : null;
        final Long ggaAgeMs = g.ggaMs > 0 ? Math.max(0, ts - g.ggaMs) : null;
        final boolean freshGga = ggaAgeMs != null && ggaAgeMs <= FRESH_GGA_MS;
        final Utm.Result utm = (g.latitude != null && g.longitude != null) ? Utm.forwardZone(g.latitude, g.longitude, 32) : null;
        final Double hEll = g.ellipsoidHeight();
        final Double bottom = (freshGga && hEll != null && s.depthMeters != null && offset != null)
                ? hEll - offset - s.depthMeters : null;
        final String bottomReason = bottomReason(g, s, offset, freshGga, hEll, bottom);

        io.execute(() -> {
            StringBuilder sb = new StringBuilder(384);
            sb.append(n).append(',');
            sb.append(csv(event)).append(',');
            sb.append(ts).append(',');
            sb.append(csv(iso.format(new Date(ts)))).append(',');
            sb.append(l(sonarAgeMs)).append(',');
            sb.append(l(ggaAgeMs)).append(',');
            sb.append(d(s.depthMeters, 3)).append(',');
            sb.append(i(s.qa)).append(',');
            sb.append(d(s.batteryVolts, 2)).append(',');
            sb.append(csv(g.utcTime)).append(',');
            sb.append(csv(g.utcDate)).append(',');
            sb.append(d(g.latitude, 9)).append(',');
            sb.append(d(g.longitude, 9)).append(',');
            sb.append(utm != null ? "25832" : "").append(',');
            sb.append(d(utm != null ? utm.easting : null, 3)).append(',');
            sb.append(d(utm != null ? utm.northing : null, 3)).append(',');
            sb.append(d(hEll, 3)).append(',');
            sb.append(i(g.fixQuality)).append(',');
            sb.append(csv(GnssFix.fixText(g.fixQuality))).append(',');
            sb.append(i(g.satellites)).append(',');
            sb.append(d(g.hdop, 2)).append(',');
            sb.append(d(g.horizontalSigma(), 3)).append(',');
            sb.append(d(g.altSigma, 3)).append(',');
            sb.append(d(g.speedKnots, 3)).append(',');
            sb.append(d(g.speedKmh, 3)).append(',');
            sb.append(d(g.courseDegrees, 2)).append(',');
            sb.append(l(ntripRxBytes)).append(',');
            sb.append(l(ntripFwdBytes)).append(',');
            sb.append(d(offset, 3)).append(',');
            sb.append(d(bottom, 3)).append(',');
            sb.append(bottom != null ? "true" : "").append(',');
            sb.append(csv(bottomReason)).append(',');
            sb.append(csv(s.raw)).append(',');
            sb.append(csv(g.rawGga)).append(',');
            sb.append(csv(g.rawGst)).append(',');
            sb.append(csv(g.rawRmc)).append(',');
            sb.append(csv(g.rawVtg)).append('\n');
            try {
                target.write(sb.toString());
                target.flush();
            } catch (IOException e) {
                if (errorListener != null) errorListener.onError("Errore log: " + e.getMessage());
            }
        });
    }

    public synchronized void stop() {
        final BufferedWriter target = writer;
        writer = null;
        io.execute(() -> {
            try { if (target != null) { target.flush(); target.close(); } } catch (IOException ignored) {}
        });
    }

    private static String bottomReason(GnssFix g, SonarReading s, Double offset, boolean freshGga, Double hEll, Double bottom) {
        StringBuilder r = new StringBuilder();
        if (bottom == null) {
            if (s.depthMeters == null) appendReason(r, "profondita_mancante");
            if (hEll == null) appendReason(r, "quota_ellissoidica_mancante");
            if (offset == null) appendReason(r, "offset_mancante");
            if (!freshGga) appendReason(r, "gga_stale_o_assente");
        } else {
            appendReason(r, "quota_ellissoidica_rtk_da_gga");
        }
        if (!g.isRtk()) appendReason(r, "fix_non_rtk");
        return r.toString();
    }

    private static void appendReason(StringBuilder sb, String reason) {
        if (sb.length() > 0) sb.append('|');
        sb.append(reason);
    }

    // ---- formattazione CSV ----

    private static String csv(String s) {
        if (s == null) return "";
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }

    private static String d(Double v, int decimals) {
        if (v == null || v.isNaN() || v.isInfinite()) return "";
        return String.format(Locale.US, "%." + decimals + "f", v);
    }

    private static String i(Integer v) {
        return v == null ? "" : v.toString();
    }

    private static String l(Long v) {
        return v == null ? "" : v.toString();
    }
}

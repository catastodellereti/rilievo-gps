package it.videoispezioni.sonarmitebtx.ui;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.appbar.MaterialToolbar;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;

import it.videoispezioni.sonarmitebtx.R;
import it.videoispezioni.sonarmitebtx.core.RoverHub;
import it.videoispezioni.sonarmitebtx.log.PointLogger;
import it.videoispezioni.sonarmitebtx.model.GnssFix;
import it.videoispezioni.sonarmitebtx.model.SurveyPoint;
import it.videoispezioni.sonarmitebtx.util.Utm;

/**
 * Acquisizione di punti topografici dal rover GNSS, proiettati su EPSG:25832
 * (ETRS89 / UTM 32N). Mostra errore in piano (σH) e in quota (σV) dalla GST e
 * consente la media di N epoche. Usa la connessione condivisa in RoverHub.
 */
public class PointCaptureActivity extends AppCompatActivity {

    private static final int ZONE = 32;
    private static final int EPSG = 25832;
    private static final long STALE_MS = 3000;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final PointLogger logger = new PointLogger();
    private final Deque<String> recent = new ArrayDeque<>();

    private TextView eastingText, northingText, elevText, pcFixChip, pcSubText,
            sigmaHText, sigmaVText, pcAgeText, llText, captureProgress, pointsLog, fileText;
    private EditText nameEdit, epochsEdit;
    private CompoundButton onlyRtkSwitch;

    // Stato cattura
    private boolean capturing = false;
    private int target = 1;
    private long lastEpochMs = 0;
    private final List<double[]> samples = new ArrayList<>(); // [E, N, Z]
    private GnssFix lastSampleFix;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_point_capture);

        MaterialToolbar tb = findViewById(R.id.pcToolbar);
        setSupportActionBar(tb);
        tb.setNavigationOnClickListener(v -> finish());

        eastingText = findViewById(R.id.eastingText);
        northingText = findViewById(R.id.northingText);
        elevText = findViewById(R.id.elevText);
        pcFixChip = findViewById(R.id.pcFixChip);
        pcSubText = findViewById(R.id.pcSubText);
        sigmaHText = findViewById(R.id.sigmaHText);
        sigmaVText = findViewById(R.id.sigmaVText);
        pcAgeText = findViewById(R.id.pcAgeText);
        llText = findViewById(R.id.llText);
        captureProgress = findViewById(R.id.captureProgress);
        pointsLog = findViewById(R.id.pointsLog);
        fileText = findViewById(R.id.fileText);
        nameEdit = findViewById(R.id.nameEdit);
        epochsEdit = findViewById(R.id.epochsEdit);
        onlyRtkSwitch = findViewById(R.id.pcOnlyRtkSwitch);

        ((Button) findViewById(R.id.captureButton)).setOnClickListener(v -> startCapture());
        ((Button) findViewById(R.id.cancelButton)).setOnClickListener(v -> cancelCapture());
        ((Button) findViewById(R.id.shareButton)).setOnClickListener(v -> shareCsv());

        startLog();
        startTicker();
    }

    private void startLog() {
        File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        try {
            logger.setErrorListener(m -> ui.post(() -> toast("Log: " + m)));
            File f = logger.start(dir);
            fileText.setText(f.getName());
        } catch (Exception e) {
            fileText.setText("Errore file: " + e.getMessage());
        }
    }

    // ---------- Cattura ----------

    private void startCapture() {
        if (!RoverHub.get().isConnected()) { toast("Rover non connesso"); return; }
        GnssFix g = RoverHub.get().snapshot();
        long now = System.currentTimeMillis();
        if (g == null || !g.hasPosition()) { toast("Nessuna posizione"); return; }
        if (!hasFreshGga(g, now)) { toast("GGA vecchia o assente"); return; }
        if (onlyRtkSwitch.isChecked() && !g.isRtk()) { toast("Attendi RTK Float/Fixed"); return; }
        target = Math.max(1, parseInt(text(epochsEdit), 5));
        samples.clear();
        lastEpochMs = 0;
        capturing = true;
        captureProgress.setText("Raccolta 0/" + target + "...");
    }

    private void cancelCapture() {
        if (capturing) {
            capturing = false;
            captureProgress.setText("Annullato");
        }
    }

    private void collectEpoch(GnssFix g) {
        if (g == null || !g.hasPosition()) return;
        if (!hasFreshGga(g, System.currentTimeMillis())) return;
        if (g.ggaMs == lastEpochMs) return;             // stessa epoca, salta
        if (onlyRtkSwitch.isChecked() && !g.isRtk()) return; // attende RTK
        lastEpochMs = g.ggaMs;

        Utm.Result r = Utm.forwardZone(g.latitude, g.longitude, ZONE);
        Double h = g.ellipsoidHeight();
        double z = h != null ? h : Double.NaN;
        samples.add(new double[]{r.easting, r.northing, z});
        lastSampleFix = g;
        captureProgress.setText("Raccolta " + samples.size() + "/" + target + "...");

        if (samples.size() >= target) finalizePoint();
    }

    private void finalizePoint() {
        capturing = false;
        int n = samples.size();
        double sE = 0, sN = 0, sZ = 0;
        int nz = 0;
        for (double[] s : samples) {
            sE += s[0]; sN += s[1];
            if (!Double.isNaN(s[2])) { sZ += s[2]; nz++; }
        }
        double mE = sE / n, mN = sN / n;
        Double mZ = nz > 0 ? sZ / nz : null;

        SurveyPoint p = new SurveyPoint();
        p.name = text(nameEdit);
        p.epsg = EPSG;
        p.easting = mE;
        p.northing = mN;
        p.elevation = mZ;
        p.latitude = lastSampleFix.latitude;
        p.longitude = lastSampleFix.longitude;
        p.fixQuality = lastSampleFix.fixQuality;
        p.satellites = lastSampleFix.satellites;
        p.sigmaH = lastSampleFix.horizontalSigma();
        p.sigmaV = lastSampleFix.altSigma;
        p.epochs = n;
        p.sdEasting = sd(0, mE, n);
        p.sdNorthing = sd(1, mN, n);
        p.sdElevation = nz > 1 ? sd(2, mZ, nz) : null;
        p.utc = lastSampleFix.utcTime;
        p.timestampMs = System.currentTimeMillis();

        logger.save(p);

        String line = String.format(Locale.US, "%s  E %.3f  N %.3f  %s  n%d",
                p.name, p.easting, p.northing,
                p.elevation != null ? String.format(Locale.US, "h %.3f", p.elevation) : "h --",
                p.epochs);
        recent.addFirst(line);
        while (recent.size() > 20) recent.removeLast();
        renderRecent();

        captureProgress.setText("Acquisito " + p.name + " (n=" + n + ")");
        nameEdit.setText(nextName(p.name));
        toast("Punto " + p.name + " salvato");
    }

    /** Deviazione standard campionaria della colonna indicata. */
    private Double sd(int col, double mean, int n) {
        if (n < 2) return null;
        double acc = 0; int c = 0;
        for (double[] s : samples) {
            double v = s[col];
            if (Double.isNaN(v)) continue;
            acc += (v - mean) * (v - mean); c++;
        }
        if (c < 2) return null;
        return Math.sqrt(acc / (c - 1));
    }

    // ---------- Ticker UI ----------

    private void startTicker() {
        ui.post(new Runnable() {
            @Override public void run() {
                tick();
                ui.postDelayed(this, 200);
            }
        });
    }

    private void tick() {
        GnssFix g = RoverHub.get().snapshot();
        long now = System.currentTimeMillis();
        long ggaMs = RoverHub.get().lastGgaMs();
        boolean stale = ggaMs == 0 || (now - ggaMs) > STALE_MS;

        if (g != null && g.hasPosition()) {
            Utm.Result r = Utm.forwardZone(g.latitude, g.longitude, ZONE);
            eastingText.setText(String.format(Locale.US, "%.3f", r.easting));
            northingText.setText(String.format(Locale.US, "%.3f", r.northing));
            Double h = g.ellipsoidHeight();
            elevText.setText(h != null
                    ? String.format(Locale.US, "h ell. %.3f m", h) : "h ell. -- m");
            llText.setText(String.format(Locale.US, "%.8f, %.8f", g.latitude, g.longitude));
        } else {
            eastingText.setText("-- m");
            northingText.setText("-- m");
            elevText.setText("h ell. -- m");
            llText.setText("lat/lon --");
        }

        Integer q = g != null ? g.fixQuality : null;
        if (stale) {
            pcFixChip.setText(ggaMs == 0 ? "Fix --" : "GGA vecchia");
            pcFixChip.setBackgroundTintList(ContextCompat.getColorStateList(this, R.color.fix_none));
        } else {
            pcFixChip.setText(GnssFix.fixText(q));
            pcFixChip.setBackgroundTintList(ContextCompat.getColorStateList(this, fixColor(q)));
        }

        String sub = "";
        if (g != null && g.satellites != null) sub += g.satellites + " sat";
        if (stale) sub += (sub.isEmpty() ? "" : "   ") + "segnale vecchio";
        pcSubText.setText(sub.isEmpty() ? "in attesa GNSS" : sub);

        Double sh = g != null ? g.horizontalSigma() : null;
        Double sv = g != null ? g.altSigma : null;
        sigmaHText.setText(sh != null ? String.format(Locale.US, "%.3f m", sh) : "-- m");
        sigmaVText.setText(sv != null ? String.format(Locale.US, "%.3f m", sv) : "-- m");
        sigmaHText.setTextColor(ContextCompat.getColor(this, sigmaColor(sh, 0.03, 0.06)));
        sigmaVText.setTextColor(ContextCompat.getColor(this, sigmaColor(sv, 0.05, 0.10)));

        pcAgeText.setText("GGA " + (ggaMs == 0 ? "--" : (now - ggaMs < 1500 ? "ok" : ((now - ggaMs) / 1000) + "s")));

        if (capturing && !stale) collectEpoch(g);
    }

    private void renderRecent() {
        if (recent.isEmpty()) { pointsLog.setText("—"); return; }
        StringBuilder sb = new StringBuilder();
        for (String l : recent) sb.append(l).append('\n');
        pointsLog.setText(sb.toString().trim());
    }

    // ---------- Condivisione ----------

    private void shareCsv() {
        File f = logger.getFile();
        if (f == null || !f.exists()) { toast("Nessun file da condividere"); return; }
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/csv");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Condividi punti CSV"));
        } catch (Exception e) {
            toast("Errore condivisione: " + e.getMessage());
        }
    }

    // ---------- Util ----------

    private boolean hasFreshGga(GnssFix g, long now) {
        return g != null && g.ggaMs > 0 && (now - g.ggaMs) <= STALE_MS;
    }

    private int fixColor(Integer q) {
        if (q == null) return R.color.fix_none;
        switch (q) {
            case 4: return R.color.fix_fixed;
            case 5: return R.color.fix_float;
            case 2: return R.color.fix_dgps;
            case 1: return R.color.fix_auto;
            default: return R.color.fix_none;
        }
    }

    private int sigmaColor(Double v, double good, double warn) {
        if (v == null) return R.color.muted;
        if (v <= good) return R.color.fix_fixed;
        if (v <= warn) return R.color.fix_float;
        return R.color.bad;
    }

    private String nextName(String name) {
        if (name == null) return "P001";
        int i = name.length();
        while (i > 0 && Character.isDigit(name.charAt(i - 1))) i--;
        String prefix = name.substring(0, i);
        String digits = name.substring(i);
        if (digits.isEmpty()) return name + "1";
        int num = Integer.parseInt(digits) + 1;
        return prefix + String.format(Locale.US, "%0" + digits.length() + "d", num);
    }

    private String text(EditText e) {
        return e.getText() != null ? e.getText().toString().trim() : "";
    }

    private int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        logger.stop();
    }
}

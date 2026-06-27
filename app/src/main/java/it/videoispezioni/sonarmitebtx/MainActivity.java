package it.videoispezioni.sonarmitebtx;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import it.videoispezioni.sonarmitebtx.bt.BtSppLink;
import it.videoispezioni.sonarmitebtx.core.RoverHub;
import it.videoispezioni.sonarmitebtx.log.SurveyLogger;
import it.videoispezioni.sonarmitebtx.model.GnssFix;
import it.videoispezioni.sonarmitebtx.model.SonarReading;
import it.videoispezioni.sonarmitebtx.net.NtripClient;
import it.videoispezioni.sonarmitebtx.parser.SonarMiteParser;
import it.videoispezioni.sonarmitebtx.ui.DepthGraphView;
import it.videoispezioni.sonarmitebtx.ui.MapPlotView;
import it.videoispezioni.sonarmitebtx.ui.PointCaptureActivity;
import it.videoispezioni.sonarmitebtx.util.Prefs;
import it.videoispezioni.sonarmitebtx.util.Utm;

public class MainActivity extends AppCompatActivity {

    private static final int REQ_PERMS = 100;
    private static final long STALE_MS = 3000;
    private static final int RAW_LINES = 80;

    private Prefs prefs;
    private BluetoothAdapter btAdapter;

    // Moduli separati
    private final SonarMiteParser sonarParser = new SonarMiteParser();
    private final RoverHub rover = RoverHub.get();
    private final SurveyLogger logger = new SurveyLogger();

    private BtSppLink sonarLink;
    private NtripClient ntrip;

    // Stato condiviso (aggiornato dai thread BT, letto dal ticker UI)
    private volatile SonarReading lastSonar = null;
    private volatile long lastSonarMs = 0;

    private final Object rawLock = new Object();
    private final Deque<String> sonarRaw = new ArrayDeque<>();
    private final Deque<String> gpsRaw = new ArrayDeque<>();
    private volatile String lastLine = "";

    // Stato logging
    private volatile boolean logging = false;
    private volatile boolean onlyRtk = false;
    private volatile double offsetMeters = 0.0;

    // Punti mostrati sulle mappe offline EPSG:25832
    private int gpsPointSeq = 0;
    private int bathyPointSeq = 0;
    private long lastBathyMapMs = 0;
    private Double lastBathyE = null, lastBathyN = null;

    private final Handler ui = new Handler(Looper.getMainLooper());

    // --- Viste / pagine ---
    private View pageHome, pageGps, pageSonar, pageBathymetry, pageLog, pageExport;
    private BottomNavigationView bottomNav;
    private TextView chipBt, chipSonar, chipGps, chipRtk, chipLog;
    private TextView depthText, depthSubText, fixChip, gnssSubText, bottomText, posText, ageText;
    private TextView gpsMetricText, bathyMetricText, exportInfoText;
    private DepthGraphView depthGraph;
    private MapPlotView gpsMapView, bathyMapView;
    private Spinner sonarSpinner, gpsSpinner;
    private TextView sonarStatus, gpsStatus, ntripStatus, logInfo;
    private EditText ntripHost, ntripPort, ntripMount, ntripUser, ntripPass, offsetEdit;
    private CompoundButton sendGgaSwitch, onlyRtkSwitch, keepScreenSwitch;
    private Button logButton, markButton;
    private Button gpsMarkButton, gpsFitMapButton, gpsClearMapButton, bathyFitMapButton, bathyClearMapButton, bathyConnectAllButton;
    private Button exportShareButton, exportRefreshButton;
    private TextView sonarRawText, gpsRawText, lineText;

    private final List<BluetoothDevice> bonded = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        prefs = new Prefs(this);
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);

        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        btAdapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();

        bindViews();
        loadPrefsIntoUi();
        wireButtons();
        ensurePermissions();

        startTicker();
    }

    private void bindViews() {
        pageHome = findViewById(R.id.pageHome);
        pageGps = findViewById(R.id.pageGps);
        pageSonar = findViewById(R.id.pageSonar);
        pageBathymetry = findViewById(R.id.pageBathymetry);
        pageLog = findViewById(R.id.pageLog);
        pageExport = findViewById(R.id.pageExport);

        bottomNav = findViewById(R.id.bottomNav);

        chipBt = findViewById(R.id.chipBt);
        chipSonar = findViewById(R.id.chipSonar);
        chipGps = findViewById(R.id.chipGps);
        chipRtk = findViewById(R.id.chipRtk);
        chipLog = findViewById(R.id.chipLog);

        depthText = findViewById(R.id.depthText);
        depthSubText = findViewById(R.id.depthSubText);
        fixChip = findViewById(R.id.fixChip);
        gnssSubText = findViewById(R.id.gnssSubText);
        bottomText = findViewById(R.id.bottomText);
        posText = findViewById(R.id.posText);
        ageText = findViewById(R.id.ageText);
        gpsMetricText = findViewById(R.id.gpsMetricText);
        bathyMetricText = findViewById(R.id.bathyMetricText);
        exportInfoText = findViewById(R.id.exportInfoText);
        depthGraph = findViewById(R.id.depthGraph);
        gpsMapView = findViewById(R.id.gpsMapView);
        bathyMapView = findViewById(R.id.bathyMapView);

        sonarSpinner = findViewById(R.id.sonarDeviceSpinner);
        gpsSpinner = findViewById(R.id.gpsDeviceSpinner);
        sonarStatus = findViewById(R.id.sonarStatusText);
        gpsStatus = findViewById(R.id.gpsStatusText);
        ntripStatus = findViewById(R.id.ntripStatusText);
        logInfo = findViewById(R.id.logInfoText);

        ntripHost = findViewById(R.id.ntripHostEditText);
        ntripPort = findViewById(R.id.ntripPortEditText);
        ntripMount = findViewById(R.id.ntripMountEditText);
        ntripUser = findViewById(R.id.ntripUserEditText);
        ntripPass = findViewById(R.id.ntripPasswordEditText);
        offsetEdit = findViewById(R.id.offsetEditText);

        sendGgaSwitch = findViewById(R.id.sendGgaSwitch);
        onlyRtkSwitch = findViewById(R.id.onlyRtkSwitch);
        keepScreenSwitch = findViewById(R.id.keepScreenSwitch);

        logButton = findViewById(R.id.logButton);
        markButton = findViewById(R.id.markButton);
        gpsMarkButton = findViewById(R.id.gpsMarkButton);
        gpsFitMapButton = findViewById(R.id.gpsFitMapButton);
        gpsClearMapButton = findViewById(R.id.gpsClearMapButton);
        bathyFitMapButton = findViewById(R.id.bathyFitMapButton);
        bathyClearMapButton = findViewById(R.id.bathyClearMapButton);
        bathyConnectAllButton = findViewById(R.id.bathyConnectAllButton);
        exportShareButton = findViewById(R.id.exportShareButton);
        exportRefreshButton = findViewById(R.id.exportRefreshButton);

        sonarRawText = findViewById(R.id.sonarRawText);
        gpsRawText = findViewById(R.id.gpsRawText);
        lineText = findViewById(R.id.lineText);

        showPage("home");
    }

    private void loadPrefsIntoUi() {
        ntripHost.setText(prefs.get(Prefs.NTRIP_HOST, "192.168.1.20"));
        ntripPort.setText(prefs.get(Prefs.NTRIP_PORT, "2101"));
        ntripMount.setText(prefs.get(Prefs.NTRIP_MOUNT, "CMRx"));
        ntripUser.setText(prefs.get(Prefs.NTRIP_USER, ""));
        ntripPass.setText(prefs.get(Prefs.NTRIP_PASS, ""));
        offsetEdit.setText(prefs.get(Prefs.OFFSET, "0.000"));
        offsetMeters = parseDouble(text(offsetEdit), 0.0);
        sendGgaSwitch.setChecked(prefs.getBool(Prefs.SEND_GGA, false));
        onlyRtkSwitch.setChecked(prefs.getBool(Prefs.ONLY_RTK, false));
        keepScreenSwitch.setChecked(prefs.getBool(Prefs.KEEP_SCREEN, true));
        onlyRtk = onlyRtkSwitch.isChecked();
    }

    private void wireButtons() {
        // Navigazione stile schede: tutto resta nella stessa Activity, quindi le connessioni
        // Bluetooth/NTRIP non vengono chiuse quando si passa da GPS a Sonar/Batimetria/Log.
        findViewById(R.id.homeGpsButton).setOnClickListener(v -> showPage("gps"));
        findViewById(R.id.homeSonarButton).setOnClickListener(v -> showPage("sonar"));
        findViewById(R.id.homeBathyButton).setOnClickListener(v -> showPage("bathy"));
        findViewById(R.id.homeLogButton).setOnClickListener(v -> showPage("log"));
        findViewById(R.id.homeExportButton).setOnClickListener(v -> showPage("export"));
        bottomNav.setOnItemSelectedListener(item -> {
            int id = item.getItemId();
            if (id == R.id.nav_gps) showPage("gps");
            else if (id == R.id.nav_sonar) showPage("sonar");
            else if (id == R.id.nav_bathy) showPage("bathy");
            else if (id == R.id.nav_log) showPage("log");
            else if (id == R.id.nav_export) showPage("export");
            else return false;
            return true;
        });

        findViewById(R.id.refreshButton).setOnClickListener(v -> loadBondedDevices());

        findViewById(R.id.sonarConnectButton).setOnClickListener(v -> connectSonar());
        findViewById(R.id.sonarDisconnectButton).setOnClickListener(v -> {
            if (sonarLink != null) sonarLink.disconnect();
        });

        findViewById(R.id.gpsConnectButton).setOnClickListener(v -> connectRover());
        findViewById(R.id.gpsDisconnectButton).setOnClickListener(v -> rover.disconnect());

        findViewById(R.id.ntripConnectButton).setOnClickListener(v -> connectNtrip());
        findViewById(R.id.ntripDisconnectButton).setOnClickListener(v -> {
            if (ntrip != null) ntrip.stop();
        });

        logButton.setOnClickListener(v -> toggleLogging());
        markButton.setOnClickListener(v -> markPoint());
        gpsMarkButton.setOnClickListener(v -> markGpsPoint());
        gpsFitMapButton.setOnClickListener(v -> gpsMapView.fitToPoints());
        gpsClearMapButton.setOnClickListener(v -> { gpsMapView.clear(); gpsPointSeq = 0; });
        bathyFitMapButton.setOnClickListener(v -> bathyMapView.fitToPoints());
        bathyClearMapButton.setOnClickListener(v -> { bathyMapView.clear(); bathyPointSeq = 0; lastBathyE = null; lastBathyN = null; });
        bathyConnectAllButton.setOnClickListener(v -> {
            connectSonar();
            connectRover();
            connectNtrip();
        });
        exportShareButton.setOnClickListener(v -> shareLatestCsv());
        exportRefreshButton.setOnClickListener(v -> refreshExportInfo());

        findViewById(R.id.clearButton).setOnClickListener(v -> {
            synchronized (rawLock) { sonarRaw.clear(); gpsRaw.clear(); }
            depthGraph.clear();
        });

        onlyRtkSwitch.setOnCheckedChangeListener((b, c) -> onlyRtk = c);
        keepScreenSwitch.setOnCheckedChangeListener((b, c) -> applyKeepScreen());
        sendGgaSwitch.setOnCheckedChangeListener((b, c) -> {
            if (ntrip != null) ntrip.setSendGga(c);
        });
        offsetEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                offsetMeters = parseDouble(s != null ? s.toString() : "", 0.0);
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        // Comandi SonarMite (come v0.5)
        findViewById(R.id.formatButton).setOnClickListener(v -> sonarCmd(0x06));
        findViewById(R.id.svDownButton).setOnClickListener(v -> sonarCmd(0x04));
        findViewById(R.id.svUpButton).setOnClickListener(v -> sonarCmd(0x15));
        findViewById(R.id.versionButton).setOnClickListener(v -> sonarCmd(0x16));
        findViewById(R.id.resetButton).setOnClickListener(v -> {
            sonarCmd(0x16);
            ui.postDelayed(() -> sonarCmd(0x03), 200);
        });
    }

    private void showPage(String page) {
        pageHome.setVisibility("home".equals(page) ? View.VISIBLE : View.GONE);
        pageGps.setVisibility("gps".equals(page) ? View.VISIBLE : View.GONE);
        pageSonar.setVisibility("sonar".equals(page) ? View.VISIBLE : View.GONE);
        pageBathymetry.setVisibility("bathy".equals(page) ? View.VISIBLE : View.GONE);
        pageLog.setVisibility("log".equals(page) ? View.VISIBLE : View.GONE);
        pageExport.setVisibility("export".equals(page) ? View.VISIBLE : View.GONE);

        // La schermata iniziale resta una dashboard a griglia; nelle sezioni operative
        // compare una bottom navigation a 5 voci fisse, senza scroll orizzontale.
        if (bottomNav != null) {
            boolean onHome = "home".equals(page);
            bottomNav.setVisibility(onHome ? View.GONE : View.VISIBLE);
            int wanted = navIdForPage(page);
            if (wanted != 0 && bottomNav.getSelectedItemId() != wanted) {
                bottomNav.setSelectedItemId(wanted);
            }
        }

        if ("gps".equals(page)) setTitleSubtitle("Rilievo GPS", "Punti GPS · EPSG:25832 · quota ellissoidica");
        else if ("sonar".equals(page)) setTitleSubtitle("Rilievo Sonar", "SonarMite BTX · profondità/QA/batteria");
        else if ("bathy".equals(page)) setTitleSubtitle("Rilievo batimetrico", "GPS RTK + SonarMite · quota fondale provvisoria");
        else if ("log".equals(page)) setTitleSubtitle("LOG", "Console grezza strumenti e diagnostica");
        else if ("export".equals(page)) { setTitleSubtitle("Esporta", "CSV completo rilievo"); refreshExportInfo(); }
        else setTitleSubtitle("SonarMite BTX", "GPS · Sonar · Batimetria · Log · Export");
    }

    private int navIdForPage(String page) {
        if ("gps".equals(page)) return R.id.nav_gps;
        if ("sonar".equals(page)) return R.id.nav_sonar;
        if ("bathy".equals(page)) return R.id.nav_bathy;
        if ("log".equals(page)) return R.id.nav_log;
        if ("export".equals(page)) return R.id.nav_export;
        return 0;
    }

    private void setTitleSubtitle(String title, String subtitle) {
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setTitle(title);
        toolbar.setSubtitle(subtitle);
    }

    // ---------- Permessi ----------

    private void ensurePermissions() {
        List<String> need = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                    != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.BLUETOOTH_CONNECT);
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN)
                    != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.BLUETOOTH_SCAN);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (!need.isEmpty()) {
            ActivityCompat.requestPermissions(this, need.toArray(new String[0]), REQ_PERMS);
        } else {
            loadBondedDevices();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERMS) loadBondedDevices();
    }

    private boolean hasBtConnect() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
        return ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT)
                == PackageManager.PERMISSION_GRANTED;
    }

    // ---------- Dispositivi ----------

    private void loadBondedDevices() {
        bonded.clear();
        List<String> labels = new ArrayList<>();
        if (btAdapter == null) {
            toast("Bluetooth non disponibile");
            return;
        }
        if (!btAdapter.isEnabled()) {
            toast("Attiva il Bluetooth");
        }
        if (!hasBtConnect()) {
            toast("Permesso Bluetooth mancante");
            return;
        }
        try {
            Set<BluetoothDevice> set = btAdapter.getBondedDevices();
            if (set != null) {
                for (BluetoothDevice d : set) {
                    bonded.add(d);
                    String name = d.getName();
                    labels.add((name != null ? name : "?") + "  [" + d.getAddress() + "]");
                }
            }
        } catch (SecurityException e) {
            toast("Permesso Bluetooth negato");
            return;
        }
        ArrayAdapter<String> a = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sonarSpinner.setAdapter(a);
        ArrayAdapter<String> b = new ArrayAdapter<>(this,
                android.R.layout.simple_spinner_item, new ArrayList<>(labels));
        b.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        gpsSpinner.setAdapter(b);

        // Preseleziona dai MAC salvati
        preselect(sonarSpinner, prefs.get(Prefs.SONAR_MAC, null));
        preselect(gpsSpinner, prefs.get(Prefs.GPS_MAC, null));
    }

    private void preselect(Spinner spinner, String mac) {
        if (mac == null) return;
        for (int i = 0; i < bonded.size(); i++) {
            if (mac.equals(bonded.get(i).getAddress())) { spinner.setSelection(i); return; }
        }
    }

    private BluetoothDevice selected(Spinner spinner) {
        int pos = spinner.getSelectedItemPosition();
        if (pos < 0 || pos >= bonded.size()) return null;
        return bonded.get(pos);
    }

    // ---------- Connessioni ----------

    private void connectSonar() {
        BluetoothDevice d = selected(sonarSpinner);
        if (d == null) { toast("Seleziona il SonarMite"); return; }
        prefs.put(Prefs.SONAR_MAC, d.getAddress());
        if (sonarLink != null) sonarLink.disconnect();
        sonarLink = new BtSppLink("SONAR", d, btAdapter, new BtSppLink.Listener() {
            @Override public void onState(BtSppLink link, BtSppLink.State st, String msg) {
                ui.post(() -> sonarStatus.setText(stateLabel(st, msg)));
            }
            @Override public void onLine(BtSppLink link, String line) {
                handleSonarLine(line);
            }
        });
        sonarLink.connect();
        maybeStartService();
    }

    private void connectRover() {
        BluetoothDevice d = selected(gpsSpinner);
        if (d == null) { toast("Seleziona il rover GNSS"); return; }
        prefs.put(Prefs.GPS_MAC, d.getAddress());
        rover.connect(d, btAdapter);
        maybeStartService();
    }

    private void connectNtrip() {
        String host = text(ntripHost);
        int port = parseInt(text(ntripPort), 2101);
        String mount = text(ntripMount);
        String user = text(ntripUser);
        String pass = text(ntripPass);
        if (TextUtils.isEmpty(host) || TextUtils.isEmpty(mount)) {
            toast("Host e mountpoint richiesti");
            return;
        }
        savePrefs();
        if (ntrip != null) ntrip.stop();

        ntrip = new NtripClient(host, port, mount, user, pass,
                // ByteSink: inoltra le correzioni al rover SOLO se connesso
                (data, len) -> rover.write(data, len),
                // GgaProvider: ultima GGA grezza letta dal rover
                () -> rover.latestGga(),
                (st, msg, rx, fwd) -> ui.post(() ->
                        ntripStatus.setText(ntripLabel(st, msg, rx, fwd))));
        ntrip.setSendGga(sendGgaSwitch.isChecked());
        ntrip.start();
        maybeStartService();
    }

    // ---------- Gestione dati ----------

    private void handleSonarLine(String line) {
        SonarReading r = sonarParser.parse(line);
        long now = System.currentTimeMillis();
        if (r != null) {
            lastSonar = r;
            lastSonarMs = now;
            if (r.depthMeters != null) {
                final double dm = r.depthMeters;
                ui.post(() -> depthGraph.addDepth(dm));
            }
            // Logging legato al ping del sonar.
            // Se "solo RTK" è attivo, logga solo con GGA fresco: evita di associare
            // ping sonar a una posizione RTK ormai vecchia dopo una perdita BT/NMEA.
            GnssFix g = rover.snapshot();
            boolean freshGga = hasFreshGga(g, now);
            if (logging) {
                if (!onlyRtk || (freshGga && g != null && g.isRtk())) {
                    logger.logRecord(r, g, currentOffset(), ntripRxBytes(), ntripFwdBytes());
                }
            }
            maybeAddBathyMapPoint(r, g, freshGga, now);
        }
        pushRaw(sonarRaw, line);
        lastLine = line;
    }

    // Observer registrato in onResume: aggiorna stato e console del rover.
    private final RoverHub.Observer roverObserver = new RoverHub.Observer() {
        @Override public void onRoverState(BtSppLink.State st, String msg) {
            ui.post(() -> gpsStatus.setText(stateLabel(st, msg)));
        }
        @Override public void onRoverLine(String line) {
            pushRaw(gpsRaw, line);
            lastLine = line;
        }
    };

    private void pushRaw(Deque<String> buf, String line) {
        synchronized (rawLock) {
            buf.addLast(line);
            while (buf.size() > RAW_LINES) buf.removeFirst();
        }
    }

    private void markGpsPoint() {
        long now = System.currentTimeMillis();
        GnssFix g = rover.snapshot();
        if (!hasFreshGga(g, now) || g == null || !g.hasPosition()) {
            toast("Punto GPS non acquisito: serve GGA fresca");
            return;
        }
        if (onlyRtk && !g.isRtk()) {
            toast("Punto GPS non acquisito: serve RTK Float/Fixed");
            return;
        }
        if (ellipsoidHeight(g) == null) {
            toast("Punto GPS non acquisito: quota ellissoidica non disponibile");
            return;
        }
        MapPlotView.MapPoint p = mapPointFromFix(g, null, "GPS " + (++gpsPointSeq), MapPlotView.MODE_GPS);
        if (p == null) {
            toast("Coordinate non disponibili");
            return;
        }
        gpsMapView.addPoint(p);
        if (logging) logger.markEvent("GPS_POINT", null, g, currentOffset(), ntripRxBytes(), ntripFwdBytes());
        else toast("Punto sulla mappa. Avvia il log per salvarlo nel CSV.");
    }

    private void maybeAddBathyMapPoint(SonarReading s, GnssFix g, boolean freshGga, long now) {
        if (!freshGga || g == null || !g.hasPosition() || s == null || s.depthMeters == null) return;
        Double h = ellipsoidHeight(g);
        if (h == null) return;
        Utm.Result u = Utm.forwardZone(g.latitude, g.longitude, 32);
        if (lastBathyE != null && lastBathyN != null) {
            double dist = Math.hypot(u.easting - lastBathyE, u.northing - lastBathyN);
            if (dist < 0.50 && (now - lastBathyMapMs) < 1000) return;
        }
        lastBathyE = u.easting;
        lastBathyN = u.northing;
        lastBathyMapMs = now;
        Double bottom = h - currentOffset() - s.depthMeters;
        MapPlotView.MapPoint p = new MapPlotView.MapPoint(
                u.easting, u.northing, h, bottom, "B " + (++bathyPointSeq), MapPlotView.MODE_BATHY);
        ui.post(() -> bathyMapView.addPoint(p));
    }

    private MapPlotView.MapPoint mapPointFromFix(GnssFix g, Double bottom, String label, int mode) {
        if (g == null || g.latitude == null || g.longitude == null) return null;
        Utm.Result u = Utm.forwardZone(g.latitude, g.longitude, 32);
        return new MapPlotView.MapPoint(u.easting, u.northing, ellipsoidHeight(g), bottom, label, mode);
    }

    // ---------- Logging ----------

    private void toggleLogging() {
        if (logging) {
            logging = false;
            logger.stop();
            logButton.setText("Avvia registrazione");
            logInfo.setText("Registrazione fermata. File: "
                    + (logger.getFile() != null ? logger.getFile().getName() : "--"));
            refreshExportInfo();
        } else {
            File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
            try {
                logger.setErrorListener(m -> ui.post(() -> toast("Log: " + m)));
                File f = logger.start(dir);
                logging = true;
                logButton.setText("Ferma registrazione");
                logInfo.setText("Registrazione su " + f.getName());
                maybeStartService();
            } catch (Exception e) {
                toast("Errore avvio log: " + e.getMessage());
            }
        }
    }

    private void markPoint() {
        SonarReading s = lastSonar;
        GnssFix g = rover.snapshot();
        if (!logging) {
            toast("Avvia prima la registrazione");
            return;
        }
        long now = System.currentTimeMillis();
        if (onlyRtk && !(hasFreshGga(g, now) && g != null && g.isRtk())) {
            toast("Punto non marcato: serve RTK con GGA fresco");
            return;
        }
        logger.markEvent("PUNTO", s, g, currentOffset(), ntripRxBytes(), ntripFwdBytes());
        toast("Punto marcato (#" + logger.count() + ")");
    }

    // ---------- Comandi sonar ----------

    private void sonarCmd(int b) {
        BtSppLink s = sonarLink;
        if (s != null && s.isConnected()) s.writeByte(b);
        else toast("SonarMite non connesso");
    }

    // ---------- Ticker UI ----------

    private void startTicker() {
        ui.post(new Runnable() {
            @Override public void run() {
                refreshHud();
                ui.postDelayed(this, 250);
            }
        });
    }

    private void refreshHud() {
        long now = System.currentTimeMillis();
        SonarReading s = lastSonar;
        GnssFix g = rover.snapshot();
        long lastGgaMs = rover.lastGgaMs();

        boolean sonarStale = lastSonarMs == 0 || (now - lastSonarMs) > STALE_MS;
        boolean ggaStale = lastGgaMs == 0 || (now - lastGgaMs) > STALE_MS;

        // Profondità
        if (s != null && s.depthMeters != null) {
            depthText.setText(String.format(Locale.US, "%.2f m", s.depthMeters));
        } else {
            depthText.setText("-- m");
        }
        String sub = "";
        if (s != null) {
            if (s.qa != null) sub += "QA " + s.qa + "   ";
            if (s.batteryVolts != null) sub += String.format(Locale.US, "%.1f V", s.batteryVolts);
        }
        depthSubText.setText(sub.isEmpty() ? "in attesa sonar" : sub);
        depthGraph.setStale(sonarStale);

        // Fix GNSS: non mostrare come valido un fix basato su una GGA vecchia.
        Integer q = g != null ? g.fixQuality : null;
        if (ggaStale) {
            fixChip.setText(lastGgaMs == 0 ? "Fix --" : "GGA vecchia");
            tintChip(fixChip, R.color.fix_none);
        } else {
            fixChip.setText(GnssFix.fixText(q));
            tintChip(fixChip, fixColor(q));
        }

        String gnssSub = "";
        if (g != null) {
            if (g.satellites != null) gnssSub += g.satellites + " sat   ";
            if (g.hdop != null) gnssSub += String.format(Locale.US, "HDOP %.1f", g.hdop);
            Double hs = g.horizontalSigma();
            if (hs != null) gnssSub += String.format(Locale.US, "   ±%.3f m", hs);
        }
        gnssSubText.setText(gnssSub.isEmpty() ? "in attesa GNSS" : gnssSub);

        // Posizione metrica EPSG:25832 e quota ellissoidica
        String metric = metricStatus(g, !ggaStale);
        posText.setText(metric);
        gpsMetricText.setText(metric);

        // Quota fondale provvisoria: usa solo quota ellissoidica h.
        Double bottom = computeBottom(s, g, !ggaStale);
        if (bottom != null) {
            bottomText.setText(String.format(Locale.US, "Fondo h ell. %.3f m (provv.)", bottom));
            bathyMetricText.setText(metric + "\n" + String.format(Locale.US, "Fondo h ell. %.3f m  |  profondità %.2f m",
                    bottom, s.depthMeters));
        } else if (s != null && s.depthMeters != null && g != null && ellipsoidHeight(g) != null && ggaStale) {
            bottomText.setText("-- m (GGA vecchia)");
            bathyMetricText.setText(metric + "\nFondo -- (GGA vecchia)");
        } else {
            bottomText.setText("Fondo h ell. -- m");
            bathyMetricText.setText(metric + "\nFondo --");
        }

        // Età dato
        String age = "Sonar " + ageStr(lastSonarMs, now) + "   GGA " + ageStr(rover.lastGgaMs(), now);
        ageText.setText(age);

        // Chip di stato in alto
        tintChip(chipBt, (btAdapter != null && btAdapter.isEnabled()) ? R.color.fix_fixed : R.color.fix_none);
        tintChip(chipSonar, connColor(sonarLink, sonarStale));
        tintChip(chipGps, rover.isConnected()
                ? (ggaStale ? R.color.fix_auto : R.color.fix_fixed) : R.color.fix_none);
        tintChip(chipRtk, (!ggaStale && g != null && g.isRtkFixed()) ? R.color.fix_fixed
                : (!ggaStale && g != null && g.isRtk()) ? R.color.fix_float : R.color.fix_none);
        tintChip(chipLog, logging ? R.color.fix_fixed : R.color.fix_none);

        chipLog.setText(logging ? ("Log " + logger.count()) : "Log");

        // Console raw (renderizzata nel ticker per evitare jank)
        synchronized (rawLock) {
            sonarRawText.setText(joinTail(sonarRaw, 14));
            gpsRawText.setText(joinTail(gpsRaw, 14));
        }
        lineText.setText(lastLine);
    }

    private Double computeBottom(SonarReading s, GnssFix g, boolean freshGga) {
        if (!freshGga) return null;
        if (s == null || s.depthMeters == null) return null;
        Double h = ellipsoidHeight(g);
        if (h == null) return null;
        return h - currentOffset() - s.depthMeters;
    }

    private Double ellipsoidHeight(GnssFix g) {
        return g != null ? g.ellipsoidHeight() : null;
    }

    private String metricStatus(GnssFix g, boolean freshGga) {
        if (g == null || !g.hasPosition()) return "EPSG:25832 --   h ell. --";
        Utm.Result u = Utm.forwardZone(g.latitude, g.longitude, 32);
        Double h = ellipsoidHeight(g);
        String age = freshGga ? "GGA fresca" : "GGA vecchia";
        String hText = h != null ? String.format(Locale.US, "%.3f", h) : "--";
        String ll = String.format(Locale.US, "lat %.8f  lon %.8f", g.latitude, g.longitude);
        return String.format(Locale.US, "EPSG:25832  X %.3f  Y %.3f  h ell. %s m  |  %s\n%s",
                u.easting, u.northing, hText, age, ll);
    }

    private boolean hasFreshGga(GnssFix g, long now) {
        return g != null && g.ggaMs > 0 && (now - g.ggaMs) <= STALE_MS;
    }

    private long ntripRxBytes() {
        NtripClient n = ntrip;
        return n != null ? n.getBytesReceived() : 0;
    }

    private long ntripFwdBytes() {
        NtripClient n = ntrip;
        return n != null ? n.getBytesForwarded() : 0;
    }

    private void refreshExportInfo() {
        File f = latestCsv();
        if (f == null) {
            exportInfoText.setText("Nessun CSV trovato. Avvia un log e acquisisci dati.");
            return;
        }
        exportInfoText.setText(String.format(Locale.US,
                "Ultimo CSV: %s\nDimensione: %.1f kB\nPercorso app: Documents/",
                f.getName(), f.length() / 1024.0));
    }

    private File latestCsv() {
        File current = logger.getFile();
        if (current != null && current.exists()) return current;
        File dir = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        File[] files = dir != null ? dir.listFiles((d, name) -> name.toLowerCase(Locale.US).endsWith(".csv")) : null;
        if (files == null || files.length == 0) return null;
        File best = files[0];
        for (File f : files) if (f.lastModified() > best.lastModified()) best = f;
        return best;
    }

    private void shareLatestCsv() {
        if (logging) {
            toast("Ferma il log prima di esportare il CSV");
            return;
        }
        File f = latestCsv();
        if (f == null) {
            toast("Nessun CSV da esportare");
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/csv");
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, "Esporta CSV"));
    }

    // ---------- Helpers UI ----------

    private void tintChip(TextView chip, int colorRes) {
        chip.setBackgroundTintList(ContextCompat.getColorStateList(this, colorRes));
    }

    private int connColor(BtSppLink link, boolean stale) {
        if (link == null || !link.isConnected()) return R.color.fix_none;
        return stale ? R.color.fix_auto : R.color.fix_fixed;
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

    private String stateLabel(BtSppLink.State st, String msg) {
        String base;
        switch (st) {
            case CONNECTED: base = "Connesso"; break;
            case CONNECTING: base = "Connessione..."; break;
            case RECONNECTING: base = "Riconnessione..."; break;
            case DISCONNECTED: base = "Disconnesso"; break;
            case ERROR: base = "Errore"; break;
            default: base = "Inattivo";
        }
        return msg != null && !msg.isEmpty() ? base + " - " + msg : base;
    }

    private String ntripLabel(NtripClient.State st, String msg, long rx, long fwd) {
        String base;
        switch (st) {
            case CONNECTED: base = "Connesso"; break;
            case CONNECTING: base = "Connessione..."; break;
            case RECONNECTING: base = "Riconnessione..."; break;
            case ERROR: base = "Errore"; break;
            case DISCONNECTED: base = "Disconnesso"; break;
            default: base = "Inattivo";
        }
        String s = base + (msg != null && !msg.isEmpty() ? " - " + msg : "");
        return s + String.format(Locale.US, "\nRX %d B   →rover %d B", rx, fwd);
    }

    private String ageStr(long t, long now) {
        if (t == 0) return "--";
        long d = now - t;
        if (d < 1500) return "ok";
        return (d / 1000) + "s";
    }

    private String joinTail(Deque<String> buf, int n) {
        int skip = Math.max(0, buf.size() - n);
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String l : buf) {
            if (i++ < skip) continue;
            sb.append(l).append('\n');
        }
        return sb.toString();
    }

    // ---------- Servizio / schermo ----------

    private void maybeStartService() {
        boolean anyActive = (sonarLink != null && sonarLink.isConnected())
                || rover.isConnected()
                || (ntrip != null && ntrip.getState() != NtripClient.State.DISCONNECTED) || logging;
        if (anyActive) {
            SurveyForegroundService.start(this, "Rilievo batimetrico in corso");
        }
    }

    private void applyKeepScreen() {
        if (keepScreenSwitch.isChecked()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
    }

    // ---------- Util ----------

    private double currentOffset() {
        return offsetMeters;
    }

    private String text(EditText e) {
        return e.getText() != null ? e.getText().toString().trim() : "";
    }

    private int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    private double parseDouble(String s, double def) {
        try { return Double.parseDouble(s.trim().replace(',', '.')); } catch (Exception e) { return def; }
    }

    private void savePrefs() {
        prefs.put(Prefs.NTRIP_HOST, text(ntripHost));
        prefs.put(Prefs.NTRIP_PORT, text(ntripPort));
        prefs.put(Prefs.NTRIP_MOUNT, text(ntripMount));
        prefs.put(Prefs.NTRIP_USER, text(ntripUser));
        prefs.put(Prefs.NTRIP_PASS, text(ntripPass));
        offsetMeters = parseDouble(text(offsetEdit), 0.0);
        prefs.put(Prefs.OFFSET, text(offsetEdit));
        prefs.put(Prefs.SEND_GGA, sendGgaSwitch.isChecked());
        prefs.put(Prefs.ONLY_RTK, onlyRtkSwitch.isChecked());
        prefs.put(Prefs.KEEP_SCREEN, keepScreenSwitch.isChecked());
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_SHORT).show();
    }

    @Override
    public boolean onCreateOptionsMenu(android.view.Menu menu) {
        getMenuInflater().inflate(R.menu.main_menu, menu);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(@NonNull android.view.MenuItem item) {
        if (item.getItemId() == R.id.action_points) {
            startActivity(new android.content.Intent(this, PointCaptureActivity.class));
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyKeepScreen();
        rover.addObserver(roverObserver);
    }

    @Override
    protected void onPause() {
        super.onPause();
        savePrefs();
        rover.removeObserver(roverObserver);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (sonarLink != null) sonarLink.disconnect();
        rover.disconnect();
        if (ntrip != null) ntrip.stop();
        if (logging) { logger.stop(); logging = false; }
        SurveyForegroundService.stop(this);
    }
}

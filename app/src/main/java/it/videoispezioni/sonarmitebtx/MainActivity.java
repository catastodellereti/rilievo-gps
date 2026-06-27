package it.videoispezioni.sonarmitebtx;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.Spinner;
import android.widget.TextView;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import android.widget.Toast;
import android.content.Intent;
import android.net.Uri;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import com.google.android.material.appbar.MaterialToolbar;
import com.google.android.material.bottomnavigation.BottomNavigationView;

import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import it.videoispezioni.sonarmitebtx.bt.BtSppLink;
import it.videoispezioni.sonarmitebtx.core.RoverHub;
import it.videoispezioni.sonarmitebtx.log.PointLogger;
import it.videoispezioni.sonarmitebtx.log.SurveyLogger;
import it.videoispezioni.sonarmitebtx.model.GnssFix;
import it.videoispezioni.sonarmitebtx.model.SonarReading;
import it.videoispezioni.sonarmitebtx.model.SurveyPoint;
import it.videoispezioni.sonarmitebtx.net.NtripClient;
import it.videoispezioni.sonarmitebtx.parser.SonarMiteParser;
import it.videoispezioni.sonarmitebtx.ui.DepthGraphView;
import it.videoispezioni.sonarmitebtx.ui.PointCaptureActivity;

import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;
import it.videoispezioni.sonarmitebtx.util.Prefs;
import it.videoispezioni.sonarmitebtx.util.Utm;

public class MainActivity extends AppCompatActivity {

    private static final class BathyRecord {
        int seq;
        long timestampMs;
        double latitude, longitude;
        double easting, northing;
        double hAntenna;
        double hFondo;
        double depth;
        Integer fixQuality;
        Double sigmaH, sigmaV;
        Marker osmMarker;
    }

    private static final int REQ_PERMS = 100;
    private static final long STALE_MS = 3000;
    private static final int RAW_LINES = 80;

    public static final String EXTRA_WORK_DIR      = "work_dir";
    public static final String EXTRA_WORK_LABEL    = "work_label";
    public static final String EXTRA_PROJECT_NAME  = "project_name";
    public static final String EXTRA_ORDER_NAME    = "order_name";

    private File workDir = null;
    private String workLabel = "";
    private String workProjectName = "";
    private String workOrderName = "";

    private Prefs prefs;
    private BluetoothAdapter btAdapter;

    // Moduli separati
    private final SonarMiteParser sonarParser = new SonarMiteParser();
    private final RoverHub rover = RoverHub.get();
    private final SurveyLogger logger = new SurveyLogger();

    private BtSppLink sonarLink;
    private NtripClient ntrip;
    private PointLogger gpsLogger = null;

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
    private boolean navUpdating = false; // guard contro ricorsione showPage ↔ setSelectedItemId
    private boolean depthFrozen = false;
    private int currentSv = 1500;
    private int currentFormat = 1;
    private boolean sonarRecording = false;
    private PrintWriter sonarCsvWriter = null;
    private File sonarCsvFile = null;
    private int sonarRecordSeq = 0;
    private long sonarLastRecordMs = 0;
    private long sonarRecordIntervalMs = 1000;
    private double antennaHeight = 2.0;
    private int gpsPointSeq = 0;
    private int bathyPointSeq = 0;
    private long lastBathyMapMs = 0;
    private Double lastBathyE = null, lastBathyN = null;
    private boolean bathyTriggerByDist = true;
    private double bathyTriggerValue = 1.0;
    private PrintWriter bathyCsvWriter = null;
    private File bathyCsvFile = null;
    private final List<BathyRecord> bathyPoints = new ArrayList<>();

    private final Handler ui = new Handler(Looper.getMainLooper());

    // --- Viste / pagine ---
    private View pageHome, pageGps, pageSonar, pageBathymetry, pageLog, pageExport;
    private BottomNavigationView bottomNav;
    private TextView chipBt, chipSonar, chipGps, chipRtk, chipLog;
    private TextView depthText, fixChip, gnssSubText, bottomText, posText, ageText;
    private TextView sonarQaText, sonarBattText, sonarStatsText, sonarSvText;
    private TextView sonarDeviceInfoText, sonarRecordInfoText;
    private Button sonarRecordButton, sonarShareCsvButton;
    private EditText sonarRecordIntervalEdit;
    private TextView bathyPointCountText, bathyNoPointsHint;
    private LinearLayout bathyPointsTable;
    private Button bathyShareCsvButton;
    private RadioGroup bathyTriggerRadioGroup;
    private RadioButton bathyTriggerDistRadio, bathyTriggerTimeRadio;
    private EditText bathyTriggerEdit;
    private TextView bathyTriggerUnitText;
    // GPS page real-time display
    private TextView gpsPageFixChip, gpsSatHdopText, gpsWgs84Text, gpsUtmText;
    private TextView gpsHeightText, gpsHeightAntennaText, gpsSigmaHText, gpsSigmaVText, gpsGgaAgeText, gpsPointsInfoText;
    private Button gpsShareCsvButton;
    private DepthGraphView depthGraph;
    private MapView bathyOsmMap;
    private MapView gpsOsmMap;
    private Marker livePosMarker;
    private final List<Marker> gpsMarkers = new ArrayList<>();
    private final List<SurveyPoint> gpsPoints = new ArrayList<>();
    private Spinner sonarSpinner, gpsSpinner;
    private TextView sonarStatus, gpsStatus, ntripStatus, logInfo;
    private EditText ntripHost, ntripPort, ntripMount, ntripUser, ntripPass, offsetEdit, antennaHeightEdit;
    private CompoundButton sendGgaSwitch, onlyRtkSwitch, keepScreenSwitch;
    private Button logButton, markButton;
    private Button gpsMarkButton, gpsFitMapButton, gpsClearMapButton, bathyFitMapButton, bathyClearMapButton, bathyConnectAllButton;
    private Button sonarFreezeButton;
    private LinearLayout gpsPointsTable;
    private TextView gpsNoPointsHint;
    private Button exportShareAllButton, exportRefreshButton;
    private TextView exportSummaryText;
    private LinearLayout exportFileList;
    private TextView sonarRawText, gpsRawText, lineText;
    private TextView bathySigmaText, bathyLiveSonarText, bathyStatusText;
    private Polyline bathyTrackLine;
    private final List<GeoPoint> bathyTrackPts = new ArrayList<>();

    private final List<BluetoothDevice> bonded = new ArrayList<>();

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Configuration.getInstance().setUserAgentValue(getPackageName());
        setContentView(R.layout.activity_main);

        prefs = new Prefs(this);

        // Contesto ordine di lavoro (passato da WorkOrderListActivity)
        String wdPath = getIntent().getStringExtra(EXTRA_WORK_DIR);
        if (wdPath != null) {
            workDir = new File(wdPath);
            workDir.mkdirs();
        }
        workLabel = getIntent().getStringExtra(EXTRA_WORK_LABEL);
        if (workLabel == null) workLabel = "";
        workProjectName = getIntent().getStringExtra(EXTRA_PROJECT_NAME);
        if (workProjectName == null) workProjectName = "";
        workOrderName = getIntent().getStringExtra(EXTRA_ORDER_NAME);
        if (workOrderName == null) workOrderName = "";

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        setSupportActionBar(toolbar);
        if (workDir != null && getSupportActionBar() != null) {
            getSupportActionBar().setDisplayHomeAsUpEnabled(true);
            toolbar.setNavigationOnClickListener(v -> finish());
        }

        BluetoothManager bm = (BluetoothManager) getSystemService(Context.BLUETOOTH_SERVICE);
        btAdapter = bm != null ? bm.getAdapter() : BluetoothAdapter.getDefaultAdapter();

        bindViews();
        loadPrefsIntoUi();
        wireButtons();
        applyNavigationBarInsets();
        bindHomeWorkOrderRow();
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
        sonarQaText = findViewById(R.id.sonarQaText);
        sonarBattText = findViewById(R.id.sonarBattText);
        sonarStatsText = findViewById(R.id.sonarStatsText);
        sonarSvText = findViewById(R.id.sonarSvText);
        sonarDeviceInfoText = findViewById(R.id.sonarDeviceInfoText);
        sonarFreezeButton = findViewById(R.id.sonarFreezeButton);
        sonarRecordButton = findViewById(R.id.sonarRecordButton);
        sonarShareCsvButton = findViewById(R.id.sonarShareCsvButton);
        sonarRecordInfoText = findViewById(R.id.sonarRecordInfoText);
        sonarRecordIntervalEdit = ((com.google.android.material.textfield.TextInputEditText) findViewById(R.id.sonarRecordIntervalEdit));
        fixChip = findViewById(R.id.fixChip);
        gnssSubText = findViewById(R.id.gnssSubText);
        bottomText = findViewById(R.id.bottomText);
        posText = findViewById(R.id.posText);
        ageText = findViewById(R.id.ageText);
        bathyPointCountText = findViewById(R.id.bathyPointCountText);
        bathyNoPointsHint = findViewById(R.id.bathyNoPointsHint);
        bathyPointsTable = findViewById(R.id.bathyPointsTable);
        bathyShareCsvButton = findViewById(R.id.bathyShareCsvButton);
        bathySigmaText = findViewById(R.id.bathySigmaText);
        bathyLiveSonarText = findViewById(R.id.bathyLiveSonarText);
        bathyStatusText = findViewById(R.id.bathyStatusText);
        bathyTriggerRadioGroup = findViewById(R.id.bathyTriggerRadioGroup);
        bathyTriggerDistRadio = findViewById(R.id.bathyTriggerDistRadio);
        bathyTriggerTimeRadio = findViewById(R.id.bathyTriggerTimeRadio);
        bathyTriggerEdit = findViewById(R.id.bathyTriggerEdit);
        bathyTriggerUnitText = findViewById(R.id.bathyTriggerUnitText);
        gpsPageFixChip = findViewById(R.id.gpsPageFixChip);
        gpsSatHdopText = findViewById(R.id.gpsSatHdopText);
        gpsWgs84Text = findViewById(R.id.gpsWgs84Text);
        gpsUtmText = findViewById(R.id.gpsUtmText);
        gpsHeightText = findViewById(R.id.gpsHeightText);
        gpsHeightAntennaText = findViewById(R.id.gpsHeightAntennaText);
        gpsSigmaHText = findViewById(R.id.gpsSigmaHText);
        gpsSigmaVText = findViewById(R.id.gpsSigmaVText);
        gpsGgaAgeText = findViewById(R.id.gpsGgaAgeText);
        gpsPointsInfoText = findViewById(R.id.gpsPointsInfoText);
        gpsShareCsvButton = findViewById(R.id.gpsShareCsvButton);
        gpsPointsTable = findViewById(R.id.gpsPointsTable);
        gpsNoPointsHint = findViewById(R.id.gpsNoPointsHint);
        depthGraph = findViewById(R.id.depthGraph);
        gpsOsmMap = findViewById(R.id.gpsOsmMap);
        bathyOsmMap = findViewById(R.id.bathyOsmMap);
        initOsmMap();
        initBathyOsmMap();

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
        antennaHeightEdit = findViewById(R.id.antennaHeightEdit);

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
        exportShareAllButton = findViewById(R.id.exportShareAllButton);
        exportRefreshButton  = findViewById(R.id.exportRefreshButton);
        exportSummaryText    = findViewById(R.id.exportSummaryText);
        exportFileList       = findViewById(R.id.exportFileList);

        sonarRawText = findViewById(R.id.sonarRawText);
        gpsRawText = findViewById(R.id.gpsRawText);
        lineText = findViewById(R.id.lineText);

        showPage("home");
    }

    private void bindHomeWorkOrderRow() {
        View row = findViewById(R.id.homeWorkOrderRow);
        if (row == null) return;
        if (workProjectName.isEmpty() && workOrderName.isEmpty()) {
            row.setVisibility(View.GONE);
            return;
        }
        row.setVisibility(View.VISIBLE);
        TextView tvP = findViewById(R.id.homeProjectName);
        TextView tvO = findViewById(R.id.homeOrderName);
        if (tvP != null) tvP.setText(workProjectName);
        if (tvO != null) tvO.setText(workOrderName);
    }

    private void loadPrefsIntoUi() {
        ntripHost.setText(prefs.get(Prefs.NTRIP_HOST, "217.194.181.225"));
        ntripPort.setText(prefs.get(Prefs.NTRIP_PORT, "2101"));
        ntripMount.setText(prefs.get(Prefs.NTRIP_MOUNT, "CMRx"));
        ntripUser.setText(prefs.get(Prefs.NTRIP_USER, ""));
        ntripPass.setText(prefs.get(Prefs.NTRIP_PASS, ""));
        offsetEdit.setText(prefs.get(Prefs.OFFSET, "0.000"));
        offsetMeters = parseDouble(text(offsetEdit), 0.0);
        antennaHeightEdit.setText(prefs.get(Prefs.ANTENNA_HEIGHT, "2.000"));
        antennaHeight = parseDouble(prefs.get(Prefs.ANTENNA_HEIGHT, "2.000"), 2.0);
        bathyTriggerByDist = !"time".equals(prefs.get(Prefs.BATHY_TRIG_MODE, "dist"));
        bathyTriggerValue = parseDouble(prefs.get(Prefs.BATHY_TRIG_VAL, "1.0"), 1.0);
        bathyTriggerEdit.setText(prefs.get(Prefs.BATHY_TRIG_VAL, "1.0"));
        if (bathyTriggerByDist) { bathyTriggerDistRadio.setChecked(true); bathyTriggerUnitText.setText(" m"); }
        else { bathyTriggerTimeRadio.setChecked(true); bathyTriggerUnitText.setText(" s"); }
        String recIv = prefs.get(Prefs.SONAR_REC_INTERVAL, "1.0");
        sonarRecordIntervalEdit.setText(recIv);
        sonarRecordIntervalMs = (long)(parseDouble(recIv, 1.0) * 1000);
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
        findViewById(R.id.homeExportButton).setOnClickListener(v -> showPage("export"));
        bottomNav.setOnItemSelectedListener(item -> {
            if (navUpdating) return true; // setSelectedItemId in showPage() — ignora
            int id = item.getItemId();
            if (id == R.id.nav_gps) showPage("gps");
            else if (id == R.id.nav_sonar) showPage("sonar");
            else if (id == R.id.nav_bathy) showPage("bathy");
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
        gpsFitMapButton.setOnClickListener(v -> fitOsmMapToPoints());
        gpsClearMapButton.setOnClickListener(v -> {
            if (gpsPoints.isEmpty()) return;
            new MaterialAlertDialogBuilder(this)
                .setTitle("Cancella tutti i punti")
                .setMessage(gpsPoints.size() + " punti verranno eliminati. Continuare?")
                .setPositiveButton("Cancella tutti", (d, w) -> {
                    for (Marker m : gpsMarkers) gpsOsmMap.getOverlays().remove(m);
                    gpsMarkers.clear();
                    gpsPoints.clear();
                    gpsPointSeq = 0;
                    gpsOsmMap.invalidate();
                    rebuildPointsTable();
                    updateGpsPointsInfo();
                })
                .setNegativeButton("Annulla", null)
                .show();
        });

        // Fix colore testo bottom nav (Material3 usa state_selected per le label)
        android.content.res.ColorStateList navCsl = new android.content.res.ColorStateList(
            new int[][] { new int[]{android.R.attr.state_checked}, new int[]{} },
            new int[] {
                ContextCompat.getColor(this, R.color.accent),
                ContextCompat.getColor(this, R.color.muted)
            }
        );
        bottomNav.setItemIconTintList(navCsl);
        bottomNav.setItemTextColor(navCsl);
        gpsShareCsvButton.setOnClickListener(v -> shareGpsCsv());
        bathyFitMapButton.setOnClickListener(v -> fitBathyMapToPoints());
        bathyClearMapButton.setOnClickListener(v -> {
            if (bathyPoints.isEmpty()) return;
            new MaterialAlertDialogBuilder(this)
                .setTitle("Cancella tutti i punti")
                .setMessage(bathyPoints.size() + " punti batimetrici verranno eliminati. Continuare?")
                .setPositiveButton("Cancella tutti", (d, w) -> resetBathySession())
                .setNegativeButton("Annulla", null)
                .show();
        });
        bathyShareCsvButton.setOnClickListener(v -> shareBathyCsv());
        bathyTriggerRadioGroup.setOnCheckedChangeListener((rg, id) -> {
            bathyTriggerByDist = (id == R.id.bathyTriggerDistRadio);
            bathyTriggerUnitText.setText(bathyTriggerByDist ? " m" : " s");
            prefs.put(Prefs.BATHY_TRIG_MODE, bathyTriggerByDist ? "dist" : "time");
        });
        bathyTriggerEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                bathyTriggerValue = parseDouble(s != null ? s.toString() : "", 1.0);
                prefs.put(Prefs.BATHY_TRIG_VAL, s != null ? s.toString() : "1.0");
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        bathyConnectAllButton.setOnClickListener(v -> {
            connectSonar();
            connectRover();
            connectNtrip();
        });
        exportShareAllButton.setOnClickListener(v -> shareAllCsvs());
        exportRefreshButton.setOnClickListener(v -> refreshExportPage());

        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        toolbar.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == R.id.menu_log) { showPage("log"); return true; }
            return false;
        });

        findViewById(R.id.clearButton).setOnClickListener(v -> {
            synchronized (rawLock) { sonarRaw.clear(); gpsRaw.clear(); }
            depthGraph.clear();
            depthFrozen = false;
            sonarFreezeButton.setText("Congela");
            updateSonarStats();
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
        antennaHeightEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                double v = parseDouble(s != null ? s.toString() : "", 2.0);
                antennaHeight = v;
                prefs.put(Prefs.ANTENNA_HEIGHT, s != null ? s.toString() : "2.000");
            }
            @Override public void afterTextChanged(Editable s) {}
        });

        // Comandi SonarMite
        findViewById(R.id.formatButton).setOnClickListener(v -> {
            sonarCmd(0x06);
            currentFormat++;
            updateSvDisplay();
        });
        findViewById(R.id.svDownButton).setOnClickListener(v -> {
            sonarCmd(0x04);
            currentSv = Math.max(1400, currentSv - 1);
            updateSvDisplay();
        });
        findViewById(R.id.svUpButton).setOnClickListener(v -> {
            sonarCmd(0x15);
            currentSv = Math.min(1600, currentSv + 1);
            updateSvDisplay();
        });
        sonarFreezeButton.setOnClickListener(v -> {
            depthFrozen = !depthFrozen;
            depthGraph.setFrozen(depthFrozen);
            sonarFreezeButton.setText(depthFrozen ? "Riprendi" : "Congela");
        });
        findViewById(R.id.versionButton).setOnClickListener(v -> sonarCmd(0x16));
        findViewById(R.id.resetButton).setOnClickListener(v -> {
            sonarCmd(0x16);
            ui.postDelayed(() -> sonarCmd(0x03), 200);
        });

        sonarRecordIntervalEdit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            @Override public void afterTextChanged(Editable s) {}
            @Override public void onTextChanged(CharSequence s, int st, int b, int c) {
                double v = parseDouble(s != null ? s.toString() : "", 1.0);
                if (v < 0.1) v = 0.1;
                sonarRecordIntervalMs = (long)(v * 1000);
                prefs.put(Prefs.SONAR_REC_INTERVAL, s != null ? s.toString() : "1.0");
            }
        });

        sonarRecordButton.setOnClickListener(v -> {
            if (sonarRecording) {
                sonarRecording = false;
                closeSonarCsv();
                sonarRecordButton.setText("Avvia registrazione");
                sonarShareCsvButton.setEnabled(sonarCsvFile != null && sonarCsvFile.exists());
            } else {
                ensureSonarCsv();
                sonarRecording = true;
                sonarLastRecordMs = 0;
                sonarRecordButton.setText("Ferma registrazione");
                sonarShareCsvButton.setEnabled(false);
            }
        });

        sonarShareCsvButton.setOnClickListener(v -> shareSonarCsv());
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
                navUpdating = true;
                bottomNav.setSelectedItemId(wanted);
                navUpdating = false;
            }
        }

        if ("gps".equals(page)) {
            setTitleSubtitle("Rilievo GPS", "Punti GPS · EPSG:25832 · quota ellissoidica RTK");
            if (!gpsMarkers.isEmpty()) {
                fitOsmMapToPoints();
            } else {
                GnssFix gCur = rover.snapshot();
                if (gCur != null && gCur.hasPosition()) {
                    gpsOsmMap.getController().setCenter(new GeoPoint(gCur.latitude, gCur.longitude));
                    if (gpsOsmMap.getZoomLevelDouble() < 15.0) gpsOsmMap.getController().setZoom(17.0);
                }
            }
        } else if ("sonar".equals(page)) setTitleSubtitle("Rilievo Sonar", "SonarMite BTX · profondità/QA/batteria");
        else if ("bathy".equals(page)) setTitleSubtitle("Rilievo batimetrico", "GPS RTK + SonarMite · quota fondale provvisoria");
        else if ("log".equals(page)) setTitleSubtitle("LOG", "Console grezza strumenti e diagnostica");
        else if ("export".equals(page)) { setTitleSubtitle("Esporta", "File CSV dell'ordine di lavoro"); refreshExportPage(); }
        else if ("log".equals(page)) setTitleSubtitle("LOG", "Console grezza strumenti e diagnostica");
        else setTitleSubtitle("SonarMite BTX", "GPS · Sonar · Batimetria · Export");
    }

    private int navIdForPage(String page) {
        if ("gps".equals(page)) return R.id.nav_gps;
        if ("sonar".equals(page)) return R.id.nav_sonar;
        if ("bathy".equals(page)) return R.id.nav_bathy;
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
            GnssFix g = rover.snapshot();
            boolean freshGga = hasFreshGga(g, now);
            if (logging) {
                if (!onlyRtk || (freshGga && g != null && g.isRtk())) {
                    logger.logRecord(r, g, currentOffset(), ntripRxBytes(), ntripFwdBytes());
                }
                maybeAddBathyMapPoint(r, g, freshGga, now);
            }
            // Registrazione CSV sonar a campionamento periodico
            if (sonarRecording && r.depthMeters != null
                    && (sonarLastRecordMs == 0 || (now - sonarLastRecordMs) >= sonarRecordIntervalMs)) {
                sonarLastRecordMs = now;
                final SonarReading rc = r;
                final GnssFix gc = g;
                final long ts = now;
                ui.post(() -> appendSonarCsvLine(ts, rc, gc));
            }
        } else {
            // Linea non parsabile: probabilmente risposta Version o diagnostica firmware
            String trimmed = line.trim();
            if (trimmed.length() > 4) {
                ui.post(() -> {
                    sonarDeviceInfoText.setText(trimmed);
                    // Estrai SV e formato se presenti (es: "SonarMite-BTX v2.1 F=1 SV=1500")
                    java.util.regex.Matcher mSv = java.util.regex.Pattern
                            .compile("SV=(\\d+)").matcher(trimmed);
                    if (mSv.find()) {
                        try {
                            int sv = Integer.parseInt(mSv.group(1));
                            if (sv >= 1400 && sv <= 1600) {
                                currentSv = sv;
                                updateSvDisplay();
                            }
                        } catch (NumberFormatException ignored) {}
                    }
                    java.util.regex.Matcher mF = java.util.regex.Pattern
                            .compile("F=(\\d+)").matcher(trimmed);
                    if (mF.find()) {
                        try { currentFormat = Integer.parseInt(mF.group(1)); } catch (NumberFormatException ignored) {}
                        updateSvDisplay();
                    }
                });
            }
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
            toast("Punto non acquisito: GGA assente o vecchia (> 3 s)");
            return;
        }
        if (onlyRtk && !g.isRtk()) {
            toast("Punto non acquisito: attendi RTK Float/Fixed");
            return;
        }
        Double hAnt = ellipsoidHeight(g);
        if (hAnt == null) {
            toast("Punto non acquisito: quota ellissoidica mancante (sep. geoidica assente in GGA)");
            return;
        }
        double h = hAnt - antennaHeight; // quota terreno (correzione asta)

        Utm.Result u = Utm.forwardZone(g.latitude, g.longitude, 32);
        Double sigH = g.horizontalSigma();
        Double sigV = g.altSigma;
        boolean outOfTol = (sigH != null && sigH > 0.030) || (sigV != null && sigV > 0.050);

        if (outOfTol) {
            // Avvisa l'operatore e chiede conferma prima di procedere
            StringBuilder msg = new StringBuilder("Precisione attuale fuori tolleranza:\n\n");
            if (sigH != null) msg.append(String.format(Locale.US, "  σH = %.3f m   (limite 3 cm)\n", sigH));
            if (sigV != null) msg.append(String.format(Locale.US, "  σV = %.3f m   (limite 5 cm)\n", sigV));
            msg.append("\nVuoi prendere il punto comunque?");
            new MaterialAlertDialogBuilder(this)
                    .setTitle("Tolleranza non rispettata")
                    .setMessage(msg.toString())
                    .setPositiveButton("Prendi comunque", (d, w) -> showNameDialog(g, u, h, now))
                    .setNegativeButton("Annulla", null)
                    .show();
        } else {
            showNameDialog(g, u, h, now);
        }
    }

    private void showNameDialog(GnssFix g, Utm.Result u, double h, long now) {
        String defaultName = "GPS " + (gpsPointSeq + 1);
        EditText input = new EditText(this);
        input.setHint("es. Vertice A");
        input.setText(defaultName);
        input.selectAll();
        input.setSingleLine(true);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        int pad = dpToPx(20);
        input.setPadding(pad, dpToPx(10), pad, dpToPx(10));

        new MaterialAlertDialogBuilder(this)
                .setTitle("Nome del punto")
                .setView(input)
                .setPositiveButton("Salva", (d, w) -> {
                    String name = input.getText().toString().trim();
                    if (name.isEmpty()) name = defaultName;
                    saveGpsPoint(name, g, u, h, now);
                })
                .setNegativeButton("Annulla", null)
                .show();
        input.requestFocus();
    }

    private void saveGpsPoint(String name, GnssFix g, Utm.Result u, double h, long now) {
        ++gpsPointSeq;

        SurveyPoint sp = new SurveyPoint();
        sp.name = name;
        sp.epsg = 25832;
        sp.easting = u.easting;
        sp.northing = u.northing;
        sp.elevation = h;
        sp.latitude = g.latitude;
        sp.longitude = g.longitude;
        sp.fixQuality = g.fixQuality;
        sp.satellites = g.satellites;
        sp.hdop = g.hdop;
        sp.sigmaH = g.horizontalSigma();
        sp.sigmaV = g.altSigma;
        sp.epochs = 1;
        sp.utc = g.utcTime;
        sp.timestampMs = now;
        sp.rawGga = g.rawGga;

        gpsPoints.add(sp);
        addOsmGpsMarker(g.latitude, g.longitude, name, u.easting, u.northing, h);
        addPointRow(sp);

        ensureGpsLogger();
        if (gpsLogger != null) gpsLogger.save(sp);

        if (logging) logger.markEvent("GPS_POINT", null, g, currentOffset(), ntripRxBytes(), ntripFwdBytes());
        updateGpsPointsInfo();
        playPointSavedSound();
        toast(String.format(Locale.US, "%s · E %.3f  N %.3f  h %.3f m", name, u.easting, u.northing, h));
    }

    private void playPointSavedSound() {
        try {
            ToneGenerator tg = new ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90);
            tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 300); // doppio beep ascendente
            ui.postDelayed(tg::release, 600);
        } catch (RuntimeException ignored) {}
    }

    private void addPointRow(SurveyPoint sp) {
        if (gpsPointsTable.getChildCount() > 0) {
            View sep = new View(this);
            sep.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(1)));
            sep.setBackgroundColor(Color.argb(50, 200, 200, 200));
            gpsPointsTable.addView(sep);
        } else {
            gpsNoPointsHint.setVisibility(View.GONE);
            gpsPointsTable.setVisibility(View.VISIBLE);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dpToPx(2), dpToPx(6), dpToPx(2), dpToPx(6));

        LinearLayout data = new LinearLayout(this);
        data.setOrientation(LinearLayout.VERTICAL);
        data.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        String time = sp.timestampMs > 0
                ? new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(sp.timestampMs))
                : "--";
        TextView tvName = new TextView(this);
        tvName.setTextSize(12f);
        tvName.setTextColor(ContextCompat.getColor(this, R.color.text));
        tvName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tvName.setText(sp.name + "  " + time);
        data.addView(tvName);

        TextView tvCoords = new TextView(this);
        tvCoords.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvCoords.setTextSize(11f);
        tvCoords.setTextColor(ContextCompat.getColor(this, R.color.accent));
        tvCoords.setText(String.format(Locale.US, "E %.3f  N %.3f  h %.3f m",
                sp.easting, sp.northing, sp.elevation != null ? sp.elevation : 0.0));
        data.addView(tvCoords);

        String sigH = sp.sigmaH != null ? String.format(Locale.US, "%.3f m", sp.sigmaH) : "--";
        String sigV = sp.sigmaV != null ? String.format(Locale.US, "%.3f m", sp.sigmaV) : "--";
        TextView tvSigma = new TextView(this);
        tvSigma.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvSigma.setTextSize(11f);
        tvSigma.setTextColor(ContextCompat.getColor(this, R.color.muted));
        tvSigma.setText(String.format("σH %s  σV %s  %s", sigH, sigV, gpsFixLabel(sp.fixQuality)));
        data.addView(tvSigma);

        row.addView(data);

        // Pulsanti azione
        LinearLayout btnCol = new LinearLayout(this);
        btnCol.setOrientation(LinearLayout.VERTICAL);
        btnCol.setGravity(Gravity.CENTER);
        btnCol.setPadding(dpToPx(4), 0, 0, 0);

        TextView btnEdit = new TextView(this);
        btnEdit.setText("✎");
        btnEdit.setTextSize(18f);
        btnEdit.setTextColor(ContextCompat.getColor(this, R.color.accent));
        btnEdit.setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(4));
        btnEdit.setClickable(true);
        btnEdit.setFocusable(true);
        btnEdit.setOnClickListener(v -> showRenameDialog(sp));
        btnCol.addView(btnEdit);

        TextView btnDel = new TextView(this);
        btnDel.setText("✕");
        btnDel.setTextSize(18f);
        btnDel.setTextColor(ContextCompat.getColor(this, R.color.bad));
        btnDel.setPadding(dpToPx(8), dpToPx(4), dpToPx(8), dpToPx(4));
        btnDel.setClickable(true);
        btnDel.setFocusable(true);
        btnDel.setOnClickListener(v -> showDeleteDialog(sp));
        btnCol.addView(btnDel);

        row.addView(btnCol);
        gpsPointsTable.addView(row);
    }

    private void rebuildPointsTable() {
        gpsPointsTable.removeAllViews();
        if (gpsPoints.isEmpty()) {
            gpsPointsTable.setVisibility(View.GONE);
            gpsNoPointsHint.setVisibility(View.VISIBLE);
            return;
        }
        gpsNoPointsHint.setVisibility(View.GONE);
        gpsPointsTable.setVisibility(View.VISIBLE);
        for (SurveyPoint p : gpsPoints) addPointRow(p);
    }

    private void showRenameDialog(SurveyPoint sp) {
        EditText input = new EditText(this);
        input.setText(sp.name);
        input.post(() -> input.selectAll());
        new MaterialAlertDialogBuilder(this)
            .setTitle("Rinomina punto")
            .setView(input)
            .setPositiveButton("Salva", (d, w) -> {
                String newName = input.getText().toString().trim();
                if (newName.isEmpty()) return;
                sp.name = newName;
                int idx = gpsPoints.indexOf(sp);
                if (idx >= 0 && idx < gpsMarkers.size()) {
                    gpsMarkers.get(idx).setTitle(newName);
                    gpsMarkers.get(idx).setSnippet(String.format(Locale.US,
                            "E %.3f  N %.3f  h %.3f m",
                            sp.easting, sp.northing, sp.elevation != null ? sp.elevation : 0.0));
                    gpsOsmMap.invalidate();
                }
                rebuildPointsTable();
                if (gpsLogger != null) gpsLogger.rewriteAll(gpsPoints);
            })
            .setNegativeButton("Annulla", null)
            .show();
    }

    private void showDeleteDialog(SurveyPoint sp) {
        new MaterialAlertDialogBuilder(this)
            .setTitle("Elimina punto")
            .setMessage("Eliminare «" + sp.name + "»?")
            .setPositiveButton("Elimina", (d, w) -> {
                int idx = gpsPoints.indexOf(sp);
                if (idx >= 0 && idx < gpsMarkers.size()) {
                    gpsOsmMap.getOverlays().remove(gpsMarkers.get(idx));
                    gpsMarkers.remove(idx);
                    gpsOsmMap.invalidate();
                }
                gpsPoints.remove(sp);
                rebuildPointsTable();
                if (gpsLogger != null) gpsLogger.rewriteAll(gpsPoints);
                updateGpsPointsInfo();
            })
            .setNegativeButton("Annulla", null)
            .show();
    }

    private static String gpsFixLabel(Integer q) {
        if (q == null) return "fix --";
        switch (q) {
            case 1: return "Autonomo";
            case 2: return "DGPS";
            case 4: return "RTK Fix";
            case 5: return "RTK Float";
            default: return "Q=" + q;
        }
    }

    /** Directory di output: quella dell'ordine di lavoro se presente, altrimenti Documents. */
    private File dataDir() {
        if (workDir != null) return workDir;
        File d = getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS);
        return d != null ? d : getFilesDir();
    }

    private void ensureGpsLogger() {
        if (gpsLogger != null && gpsLogger.getFile() != null) return;
        File dir = dataDir();
        try {
            gpsLogger = new PointLogger();
            gpsLogger.setErrorListener(m -> ui.post(() -> toast("GPS log: " + m)));
            gpsLogger.start(dir);
        } catch (Exception e) {
            toast("Errore avvio GPS log: " + e.getMessage());
        }
    }

    private void updateGpsPointsInfo() {
        int n = gpsPoints.size();
        String info = n == 0 ? "Nessun punto marcato"
                : n + (n == 1 ? " punto marcato" : " punti marcati");
        if (gpsLogger != null && gpsLogger.getFile() != null) {
            info += "  ·  " + gpsLogger.getFile().getName();
        }
        gpsPointsInfoText.setText(info);
        gpsShareCsvButton.setText("Condividi CSV GPS (" + n + " punti)");
    }

    private void shareGpsCsv() {
        File f = gpsLogger != null ? gpsLogger.getFile() : null;
        if (f == null || !f.exists()) {
            toast("Nessun CSV GPS: marca almeno un punto con il pulsante GPS");
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/csv");
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, "Esporta punti GPS"));
    }

    private void maybeAddBathyMapPoint(SonarReading s, GnssFix g, boolean freshGga, long now) {
        if (!freshGga || g == null || !g.hasPosition() || s == null || s.depthMeters == null) return;
        Double h = ellipsoidHeight(g);
        if (h == null) return;
        Utm.Result u = Utm.forwardZone(g.latitude, g.longitude, 32);

        // Trigger configurabile: distanza o tempo
        boolean fire;
        if (bathyTriggerByDist) {
            fire = lastBathyE == null
                    || Math.hypot(u.easting - lastBathyE, u.northing - lastBathyN) >= bathyTriggerValue;
        } else {
            fire = lastBathyMapMs == 0 || (now - lastBathyMapMs) >= (long)(bathyTriggerValue * 1000);
        }
        if (!fire) return;

        lastBathyE = u.easting;
        lastBathyN = u.northing;
        lastBathyMapMs = now;

        double bottom = h - currentOffset() - s.depthMeters;
        int seq = ++bathyPointSeq;

        BathyRecord br = new BathyRecord();
        br.seq = seq;
        br.timestampMs = now;
        br.latitude = g.latitude;
        br.longitude = g.longitude;
        br.easting = u.easting;
        br.northing = u.northing;
        br.hAntenna = h;
        br.hFondo = bottom;
        br.depth = s.depthMeters;
        br.fixQuality = g.fixQuality;
        br.sigmaH = g.horizontalSigma();
        br.sigmaV = g.altSigma;

        appendBathyCsvLine(seq, now, g, u, h, bottom, s.depthMeters, br.sigmaH, br.sigmaV);

        ui.post(() -> {
            bathyPoints.add(br);
            addBathyOsmMarker(br);
            addBathyPointRow(br);
            int n = bathyPoints.size();
            String label = n + (n == 1 ? " punto" : " punti");
            if (bathyCsvFile != null) label += "  ·  " + bathyCsvFile.getName();
            bathyPointCountText.setText(label);
        });
    }

    // ---------- Logging ----------

    private void toggleLogging() {
        if (logging) {
            logging = false;
            logger.stop();
            logButton.setText("Avvia registrazione");
            logInfo.setText("Registrazione fermata. File: "
                    + (logger.getFile() != null ? logger.getFile().getName() : "--"));
            refreshExportPage();
        } else {
            File dir = dataDir();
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

        // Profondità, QA, batteria — non aggiornati quando congelati
        if (!depthFrozen) {
            if (s != null && s.depthMeters != null) {
                depthText.setText(String.format(Locale.US, "%.2f m", s.depthMeters));
            } else {
                depthText.setText("-- m");
            }
            if (s != null && s.qa != null) {
                sonarQaText.setText(qaLabel(s.qa));
                sonarQaText.setTextColor(ContextCompat.getColor(this, qaColor(s.qa)));
            } else {
                sonarQaText.setText("QA --");
                sonarQaText.setTextColor(ContextCompat.getColor(this, R.color.muted));
            }
            if (s != null && s.batteryVolts != null) {
                sonarBattText.setText(String.format(Locale.US, "%.1f V", s.batteryVolts));
                sonarBattText.setTextColor(ContextCompat.getColor(this, battColor(s.batteryVolts)));
            } else {
                sonarBattText.setText("-- V");
                sonarBattText.setTextColor(ContextCompat.getColor(this, R.color.muted));
            }
        }
        depthGraph.setStale(sonarStale);
        updateSonarStats();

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

        // Posizione metrica EPSG:25832 e quota ellissoidica (pannello batimetria)
        String metric = metricStatus(g, !ggaStale);
        posText.setText(metric);

        // Aggiorna pannello real-time nella schermata GPS
        refreshGpsPage(g, now, q, ggaStale, lastGgaMs);

        // Quota fondale provvisoria: usa solo quota ellissoidica h.
        Double bottom = computeBottom(s, g, !ggaStale);
        if (bottom != null) {
            bottomText.setText(String.format(Locale.US, "Fondo h ell. %.3f m (provv.)", bottom));
        } else if (s != null && s.depthMeters != null && g != null && ellipsoidHeight(g) != null && ggaStale) {
            bottomText.setText("-- m (GGA vecchia)");
        } else {
            bottomText.setText("Fondo h ell. -- m");
        }

        // Pannello bathy: sonar live + σH/σV + status
        if (s != null) {
            String qa = s.qa != null ? qaLabel(s.qa) : "--";
            String batt = s.batteryVolts != null ? String.format(Locale.US, "%.1fV", s.batteryVolts) : "--V";
            String depth = s.depthMeters != null ? String.format(Locale.US, "d=%.2f m", s.depthMeters) : "d=--";
            bathyLiveSonarText.setText(depth + "  " + qa + "  " + batt);
        } else {
            bathyLiveSonarText.setText("d -- m  QA --  -- V");
        }
        if (g != null && !ggaStale) {
            Double sigH = g.horizontalSigma();
            Double sigV = g.altSigma;
            String sh = sigH != null ? String.format(Locale.US, "%.3f m", sigH) : "--";
            String sv = sigV != null ? String.format(Locale.US, "%.3f m", sigV) : "--";
            bathySigmaText.setText("σH " + sh + "  σV " + sv);
        } else {
            bathySigmaText.setText("σH --  σV --");
        }
        if (logging) {
            int n = bathyPoints.size();
            bathyStatusText.setText(n == 0 ? "Registrazione in corso — in attesa del primo punto"
                    : "Registrazione in corso — " + n + (n == 1 ? " punto" : " punti"));
            bathyStatusText.setTextColor(ContextCompat.getColor(this, R.color.fix_fixed));
        } else {
            bathyStatusText.setText("In attesa — premi Avvia log per iniziare la registrazione");
            bathyStatusText.setTextColor(ContextCompat.getColor(this, R.color.muted));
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

    // ---------- Export page ----------

    private void refreshExportPage() {
        exportFileList.removeAllViews();
        File dir = dataDir();
        File[] all = dir.listFiles((d, n) -> n.toLowerCase(Locale.US).endsWith(".csv"));

        if (all == null || all.length == 0) {
            exportSummaryText.setText("Nessun file CSV trovato.\nAvvia una registrazione per generare dati.");
            exportShareAllButton.setEnabled(false);
            return;
        }

        Arrays.sort(all, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));

        long totalBytes = 0;
        for (File f : all) totalBytes += f.length();
        exportSummaryText.setText(all.length + " file CSV  ·  " + formatFileSize(totalBytes));
        exportShareAllButton.setEnabled(true);

        List<File> gpsList    = new ArrayList<>();
        List<File> bathyList  = new ArrayList<>();
        List<File> sonarList  = new ArrayList<>();
        List<File> otherList  = new ArrayList<>();
        for (File f : all) {
            String n = f.getName().toLowerCase(Locale.US);
            if      (n.startsWith("gps_"))   gpsList.add(f);
            else if (n.startsWith("bathy_")) bathyList.add(f);
            else if (n.startsWith("sonar_")) sonarList.add(f);
            else                             otherList.add(f);
        }

        if (!gpsList.isEmpty())   addExportGroup("Punti GPS",        R.color.fix_fixed, gpsList);
        if (!bathyList.isEmpty()) addExportGroup("Batimetria",        R.color.accent,    bathyList);
        if (!sonarList.isEmpty()) addExportGroup("Sonar continuo",    R.color.console_sonar, sonarList);
        if (!otherList.isEmpty()) addExportGroup("Altri",             R.color.muted,     otherList);
    }

    private void addExportGroup(String title, int accentColor, List<File> files) {
        TextView header = new TextView(this);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dpToPx(10);
        hlp.bottomMargin = dpToPx(4);
        header.setLayoutParams(hlp);
        header.setText(title.toUpperCase(Locale.ITALY));
        header.setTextColor(ContextCompat.getColor(this, accentColor));
        header.setTextSize(11f);
        android.graphics.Typeface tf = android.graphics.Typeface.DEFAULT_BOLD;
        header.setTypeface(tf);
        exportFileList.addView(header);

        for (File f : files) {
            exportFileList.addView(buildExportFileRow(f));
        }
    }

    private View buildExportFileRow(File f) {
        com.google.android.material.card.MaterialCardView card =
                new com.google.android.material.card.MaterialCardView(this);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dpToPx(6);
        card.setLayoutParams(clp);
        card.setCardBackgroundColor(ContextCompat.getColor(this, R.color.surface));
        card.setStrokeColor(ContextCompat.getColor(this, R.color.outline));
        card.setStrokeWidth(dpToPx(1));
        card.setRadius(dpToPx(10));
        card.setCardElevation(0);
        card.setContentPadding(dpToPx(12), dpToPx(10), dpToPx(8), dpToPx(10));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvName = new TextView(this);
        tvName.setText(f.getName());
        tvName.setTextColor(ContextCompat.getColor(this, R.color.text));
        tvName.setTextSize(13f);
        tvName.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvName.setMaxLines(1);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        col.addView(tvName);

        String date = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.ITALY)
                .format(new java.util.Date(f.lastModified()));
        TextView tvMeta = new TextView(this);
        tvMeta.setText(formatFileSize(f.length()) + "  ·  " + date);
        tvMeta.setTextColor(ContextCompat.getColor(this, R.color.muted));
        tvMeta.setTextSize(11f);
        tvMeta.setPadding(0, dpToPx(2), 0, 0);
        col.addView(tvMeta);

        row.addView(col);

        android.widget.ImageButton btnShare = new android.widget.ImageButton(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dpToPx(40), dpToPx(40));
        blp.setMarginStart(dpToPx(8));
        btnShare.setLayoutParams(blp);
        btnShare.setBackgroundResource(android.R.color.transparent);
        btnShare.setImageResource(R.drawable.ic_nav_export);
        btnShare.setColorFilter(ContextCompat.getColor(this, R.color.accent),
                android.graphics.PorterDuff.Mode.SRC_IN);
        btnShare.setContentDescription("Condividi " + f.getName());
        btnShare.setOnClickListener(v -> shareSingleCsv(f));

        row.addView(btnShare);
        card.addView(row);
        return card;
    }

    private void shareSingleCsv(File f) {
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/csv");
        i.putExtra(Intent.EXTRA_STREAM, uri);
        i.putExtra(Intent.EXTRA_SUBJECT, f.getName());
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Condividi " + f.getName()));
    }

    private void shareAllCsvs() {
        File dir = dataDir();
        File[] all = dir.listFiles((d, n) -> n.toLowerCase(Locale.US).endsWith(".csv"));
        if (all == null || all.length == 0) { toast("Nessun file CSV da condividere"); return; }

        ArrayList<Uri> uris = new ArrayList<>();
        for (File f : all) {
            uris.add(FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f));
        }
        Intent i = new Intent(Intent.ACTION_SEND_MULTIPLE);
        i.setType("text/csv");
        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(i, "Condividi " + all.length + " file CSV"));
    }

    private String formatFileSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.US, "%.1f kB", bytes / 1024.0);
        return String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024));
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

    // ---------- Pagina GPS: aggiornamento in tempo reale ----------

    private void refreshGpsPage(GnssFix g, long now, Integer q, boolean ggaStale, long lastGgaMs) {
        // Fix chip
        if (ggaStale) {
            gpsPageFixChip.setText(lastGgaMs == 0 ? "Fix --" : "GGA vecchia");
            tintChip(gpsPageFixChip, R.color.fix_none);
        } else {
            gpsPageFixChip.setText(GnssFix.fixText(q));
            tintChip(gpsPageFixChip, fixColor(q));
        }

        // Sat / HDOP
        StringBuilder satInfo = new StringBuilder();
        if (g != null && g.satellites != null) satInfo.append(g.satellites).append(" sat");
        if (g != null && g.hdop != null) {
            if (satInfo.length() > 0) satInfo.append("  ");
            satInfo.append(String.format(Locale.US, "HDOP %.1f", g.hdop));
        }
        gpsSatHdopText.setText(satInfo.length() > 0 ? satInfo.toString() : "in attesa GNSS");

        // WGS84
        if (g != null && g.hasPosition()) {
            gpsWgs84Text.setText(String.format(Locale.US,
                    "lat  %.8f°\nlon  %.8f°", g.latitude, g.longitude));
        } else {
            gpsWgs84Text.setText("lat  --\nlon  --");
        }

        // EPSG:25832
        if (g != null && g.hasPosition()) {
            Utm.Result u = Utm.forwardZone(g.latitude, g.longitude, 32);
            gpsUtmText.setText(String.format(Locale.US,
                    "E  %.3f m\nN  %.3f m", u.easting, u.northing));
        } else {
            gpsUtmText.setText("E  -- m\nN  -- m");
        }

        // Quota terreno = h_ellissoidica_antenna − altezza_asta
        Double hAnt = ellipsoidHeight(g);
        Double hTer = hAnt != null ? hAnt - antennaHeight : null;
        if (hTer != null && !ggaStale) {
            gpsHeightText.setText(String.format(Locale.US, "h = %.3f m", hTer));
            gpsHeightAntennaText.setText(String.format(Locale.US,
                    "h ant. %.3f m  |  asta %.3f m", hAnt, antennaHeight));
            gpsHeightAntennaText.setVisibility(View.VISIBLE);
        } else if (hTer != null) {
            gpsHeightText.setText(String.format(Locale.US, "h = %.3f m  (GGA vecchia)", hTer));
            gpsHeightAntennaText.setText(String.format(Locale.US,
                    "h ant. %.3f m  |  asta %.3f m", hAnt, antennaHeight));
            gpsHeightAntennaText.setVisibility(View.VISIBLE);
        } else if (g != null && g.altitudeMsl != null) {
            gpsHeightText.setText("h = -- m  (sep. geoidica assente in GGA)");
            gpsHeightAntennaText.setVisibility(View.GONE);
        } else {
            gpsHeightText.setText("h = -- m");
            gpsHeightAntennaText.setVisibility(View.GONE);
        }

        // Sigma
        Double sigH = g != null ? g.horizontalSigma() : null;
        Double sigV = g != null ? g.altSigma : null;
        gpsSigmaHText.setText(sigH != null ? String.format(Locale.US, "%.3f m", sigH) : "-- m");
        gpsSigmaVText.setText(sigV != null ? String.format(Locale.US, "%.3f m", sigV) : "-- m");
        gpsSigmaHText.setTextColor(ContextCompat.getColor(this, sigmaColor(sigH, 0.03, 0.06)));
        gpsSigmaVText.setTextColor(ContextCompat.getColor(this, sigmaColor(sigV, 0.05, 0.10)));

        // Età GGA
        gpsGgaAgeText.setText("GGA " + ageStr(lastGgaMs, now));

        // Pallino blu live rover
        if (g != null && g.hasPosition() && !ggaStale) {
            GeoPoint pos = new GeoPoint(g.latitude, g.longitude);
            livePosMarker.setPosition(pos);
            livePosMarker.setEnabled(true);
        } else {
            livePosMarker.setEnabled(false);
        }
        gpsOsmMap.invalidate();
    }

    // ---------- Sonar helpers ----------

    // ---------- Batimetria helpers ----------

    private void appendBathyCsvLine(int seq, long tsMs, GnssFix g, Utm.Result u,
                                     double hAnt, double hFondo, double depth,
                                     Double sigmaH, Double sigmaV) {
        ensureBathyCsv();
        if (bathyCsvWriter == null) return;
        String utc = g.utcTime != null ? g.utcTime : "--";
        bathyCsvWriter.printf(Locale.US,
                "%d,%s,%d,%.3f,%.3f,%.3f,%.3f,%.3f,%d,%d,%.2f,%s,%s%n",
                tsMs, utc, seq,
                u.easting, u.northing,
                hFondo, depth, hAnt,
                g.fixQuality != null ? g.fixQuality : 0,
                g.satellites  != null ? g.satellites  : 0,
                g.hdop        != null ? g.hdop         : 0.0,
                sigmaH != null ? String.format(Locale.US, "%.3f", sigmaH) : "",
                sigmaV != null ? String.format(Locale.US, "%.3f", sigmaV) : "");
        bathyCsvWriter.flush();
    }

    private void ensureBathyCsv() {
        if (bathyCsvWriter != null) return;
        try {
            File dir = dataDir();
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            bathyCsvFile = new File(dir, "bathy_" + ts + ".csv");
            bathyCsvWriter = new PrintWriter(new BufferedWriter(new FileWriter(bathyCsvFile, true)));
            bathyCsvWriter.println("timestamp_ms,ora_utc,seq,E_m,N_m,h_fondo_m,profondita_m,h_antenna_m,fix,sat,hdop,sigma_h_m,sigma_v_m");
            bathyCsvWriter.flush();
        } catch (Exception e) {
            toast("Errore apertura CSV bathy: " + e.getMessage());
            bathyCsvWriter = null;
        }
    }

    private void closeBathyCsv() {
        if (bathyCsvWriter != null) { bathyCsvWriter.close(); bathyCsvWriter = null; }
    }

    private void addBathyPointRow(BathyRecord br) {
        if (bathyPointsTable.getChildCount() > 0) {
            View sep = new View(this);
            sep.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, dpToPx(1)));
            sep.setBackgroundColor(Color.argb(50, 200, 200, 200));
            bathyPointsTable.addView(sep);
        } else {
            bathyNoPointsHint.setVisibility(View.GONE);
            bathyPointsTable.setVisibility(View.VISIBLE);
        }

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dpToPx(2), dpToPx(6), dpToPx(2), dpToPx(6));

        // Pallino colorato per profondità
        View dot = new View(this);
        int dotSize = dpToPx(14);
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dotSize, dotSize);
        dotParams.setMarginEnd(dpToPx(8));
        dot.setLayoutParams(dotParams);
        GradientDrawable dotDr = new GradientDrawable();
        dotDr.setShape(GradientDrawable.OVAL);
        dotDr.setColor(depthColor(br.depth));
        dot.setBackground(dotDr);
        row.addView(dot);

        LinearLayout data = new LinearLayout(this);
        data.setOrientation(LinearLayout.VERTICAL);
        data.setLayoutParams(new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        String time = br.timestampMs > 0
                ? new SimpleDateFormat("HH:mm:ss", Locale.US).format(new Date(br.timestampMs))
                : "--";
        TextView tvName = new TextView(this);
        tvName.setTextSize(12f);
        tvName.setTextColor(ContextCompat.getColor(this, R.color.text));
        tvName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tvName.setText("B" + br.seq + "  " + time);
        data.addView(tvName);

        TextView tvCoords = new TextView(this);
        tvCoords.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvCoords.setTextSize(11f);
        tvCoords.setTextColor(ContextCompat.getColor(this, R.color.accent));
        tvCoords.setText(String.format(Locale.US,
                "E %.3f  N %.3f  h fondo %.3f m", br.easting, br.northing, br.hFondo));
        data.addView(tvCoords);

        String sigH = br.sigmaH != null ? String.format(Locale.US, "%.3f m", br.sigmaH) : "--";
        String sigV = br.sigmaV != null ? String.format(Locale.US, "%.3f m", br.sigmaV) : "--";
        TextView tvSigma = new TextView(this);
        tvSigma.setTypeface(android.graphics.Typeface.MONOSPACE);
        tvSigma.setTextSize(11f);
        tvSigma.setTextColor(ContextCompat.getColor(this, R.color.muted));
        tvSigma.setText(String.format(Locale.US,
                "σH %s  σV %s  d %.2f m  %s", sigH, sigV, br.depth, gpsFixLabel(br.fixQuality)));
        data.addView(tvSigma);

        row.addView(data);
        bathyPointsTable.addView(row);
    }

    private void resetBathySession() {
        for (BathyRecord br : bathyPoints) {
            if (br.osmMarker != null) bathyOsmMap.getOverlays().remove(br.osmMarker);
        }
        bathyPoints.clear();
        bathyTrackPts.clear();
        bathyTrackLine.setPoints(new ArrayList<>());
        bathyOsmMap.invalidate();
        bathyPointSeq = 0;
        lastBathyE = null; lastBathyN = null; lastBathyMapMs = 0;
        bathyPointsTable.removeAllViews();
        bathyPointsTable.setVisibility(View.GONE);
        bathyPointCountText.setText("0 punti");
        bathyNoPointsHint.setVisibility(View.VISIBLE);
        closeBathyCsv();
    }

    private void shareBathyCsv() {
        if (bathyCsvFile == null || !bathyCsvFile.exists()) {
            toast("Nessun CSV batimetrico — acquisisci almeno un punto");
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", bathyCsvFile);
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/csv");
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, "Condividi CSV batimetria"));
    }

    private void ensureSonarCsv() {
        if (sonarCsvWriter != null) return;
        try {
            File dir = dataDir();
            String ts = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            sonarCsvFile = new File(dir, "sonar_" + ts + ".csv");
            sonarCsvWriter = new PrintWriter(new BufferedWriter(new FileWriter(sonarCsvFile, true)));
            sonarCsvWriter.println("seq,timestamp_ms,ora_locale,profondita_m,qa,batteria_v,sv_stimato,formato,lat,lon,fix_quality,fix_testo");
            sonarCsvWriter.flush();
            sonarRecordSeq = 0;
            updateSonarRecordInfo();
        } catch (Exception e) {
            toast("Errore apertura CSV sonar: " + e.getMessage());
            sonarCsvWriter = null;
        }
    }

    private void appendSonarCsvLine(long tsMs, SonarReading r, GnssFix g) {
        if (sonarCsvWriter == null) return;
        sonarRecordSeq++;
        String ora = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(tsMs));
        String depth = r.depthMeters != null ? String.format(Locale.US, "%.3f", r.depthMeters) : "";
        String qa = r.qa != null ? String.valueOf(r.qa) : "";
        String batt = r.batteryVolts != null ? String.format(Locale.US, "%.2f", r.batteryVolts) : "";
        String lat = (g != null && g.latitude != null) ? String.format(Locale.US, "%.8f", g.latitude) : "";
        String lon = (g != null && g.longitude != null) ? String.format(Locale.US, "%.8f", g.longitude) : "";
        String fix = (g != null && g.fixQuality != null) ? String.valueOf(g.fixQuality) : "";
        String fixTxt = (g != null) ? gpsFixLabel(g.fixQuality) : "";
        sonarCsvWriter.printf(Locale.US, "%d,%d,%s,%s,%s,%s,%d,%d,%s,%s,%s,%s%n",
                sonarRecordSeq, tsMs, ora, depth, qa, batt, currentSv, currentFormat, lat, lon, fix, fixTxt);
        sonarCsvWriter.flush();
        updateSonarRecordInfo();
    }

    private void closeSonarCsv() {
        if (sonarCsvWriter != null) { sonarCsvWriter.close(); sonarCsvWriter = null; }
    }

    private void updateSonarRecordInfo() {
        if (sonarCsvFile == null) {
            sonarRecordInfoText.setText("Nessuna registrazione attiva");
            return;
        }
        String info = sonarRecordSeq + (sonarRecordSeq == 1 ? " campione" : " campioni");
        info += "  ·  " + sonarCsvFile.getName();
        sonarRecordInfoText.setText(info);
    }

    private void shareSonarCsv() {
        if (sonarCsvFile == null || !sonarCsvFile.exists()) {
            toast("Nessun CSV sonar — avvia e ferma prima una registrazione");
            return;
        }
        Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", sonarCsvFile);
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/csv");
        share.putExtra(Intent.EXTRA_STREAM, uri);
        share.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(share, "Condividi CSV sonar"));
    }

    private void updateSvDisplay() {
        sonarSvText.setText(String.format(Locale.US,
                "SV: ~%d m/s (stima locale)  |  Formato: %d", currentSv, currentFormat));
    }

    private void updateSonarStats() {
        if (depthGraph.hasStats()) {
            sonarStatsText.setText(String.format(Locale.US,
                    "Min %.2f m  ·  Media %.2f m  ·  Max %.2f m",
                    depthGraph.getMinDepth(), depthGraph.getMeanDepth(), depthGraph.getMaxDepth()));
        } else {
            sonarStatsText.setText("Min --  ·  Media --  ·  Max --");
        }
    }

    private static String qaLabel(int qa) {
        if (qa == 0) return "Nessun eco";
        if (qa < 50) return String.format(Locale.US, "Segnale debole  (QA %d)", qa);
        return String.format(Locale.US, "Eco OK  (QA %d)", qa);
    }

    private int qaColor(int qa) {
        if (qa == 0)  return R.color.bad;
        if (qa < 50)  return R.color.fix_float;
        return R.color.fix_fixed;
    }

    private int battColor(double v) {
        if (v >= 12.4) return R.color.fix_fixed;
        if (v >= 11.8) return R.color.fix_float;
        return R.color.bad;
    }

    private int sigmaColor(Double v, double good, double warn) {
        if (v == null) return R.color.muted;
        if (v <= good) return R.color.fix_fixed;
        if (v <= warn) return R.color.fix_float;
        return R.color.bad;
    }

    // ---------- Mappa OSM batimetria ----------

    private void initBathyOsmMap() {
        bathyOsmMap.setTileSource(TileSourceFactory.MAPNIK);
        bathyOsmMap.setMultiTouchControls(true);
        bathyOsmMap.getController().setZoom(6.0);
        bathyOsmMap.getController().setCenter(new GeoPoint(44.0, 11.5));

        bathyTrackLine = new Polyline(bathyOsmMap);
        bathyTrackLine.getOutlinePaint().setColor(Color.argb(200, 255, 255, 255));
        bathyTrackLine.getOutlinePaint().setStrokeWidth(3.5f);
        bathyOsmMap.getOverlays().add(0, bathyTrackLine); // sotto i marker
    }

    private int depthColor(double depth) {
        // Azzurro chiaro (basso) → quasi nero (profondo)
        float maxD = 30f;
        float t = (float) Math.min(Math.max(depth, 0) / maxD, 1.0);
        int r = Math.round(135 * (1 - t) + 2  * t);
        int g = Math.round(206 * (1 - t) + 15 * t);
        int b = Math.round(235 * (1 - t) + 26 * t);
        return Color.rgb(r, g, b);
    }

    private BitmapDrawable depthMarkerIcon(int color) {
        int size = dpToPx(20);
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(size / 2f, size / 2f, size / 2f - 1, p);
        p.setColor(Color.WHITE);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.5f);
        c.drawCircle(size / 2f, size / 2f, size / 2f - 2, p);
        return new BitmapDrawable(getResources(), bmp);
    }

    private void addBathyOsmMarker(BathyRecord br) {
        int color = depthColor(br.depth);
        Marker m = new Marker(bathyOsmMap);
        m.setPosition(new GeoPoint(br.latitude, br.longitude));
        m.setIcon(depthMarkerIcon(color));
        m.setAnchor(0.5f, 0.5f);
        m.setTitle(String.format(Locale.US,
                "B%d  h %.3f m  d %.2f m", br.seq, br.hFondo, br.depth));
        m.setInfoWindow(null);
        bathyOsmMap.getOverlays().add(m);
        br.osmMarker = m;
        bathyTrackPts.add(new GeoPoint(br.latitude, br.longitude));
        bathyTrackLine.setPoints(new ArrayList<>(bathyTrackPts));
        if (bathyPoints.size() == 1) {
            bathyOsmMap.getController().animateTo(new GeoPoint(br.latitude, br.longitude));
            bathyOsmMap.getController().setZoom(18.0);
        } else {
            fitBathyMapToPoints();
        }
        bathyOsmMap.invalidate();
    }

    private void fitBathyMapToPoints() {
        if (bathyPoints.isEmpty()) return;
        if (bathyPoints.size() == 1) {
            BathyRecord br = bathyPoints.get(0);
            bathyOsmMap.getController().setZoom(18.0);
            bathyOsmMap.getController().animateTo(new GeoPoint(br.latitude, br.longitude));
            return;
        }
        List<GeoPoint> pts = new ArrayList<>();
        for (BathyRecord br : bathyPoints) pts.add(new GeoPoint(br.latitude, br.longitude));
        BoundingBox box = BoundingBox.fromGeoPointsSafe(pts);
        bathyOsmMap.post(() -> bathyOsmMap.zoomToBoundingBox(box, true, 80));
    }

    // ---------- Mappa OSM (GPS page) ----------

    private void initOsmMap() {
        gpsOsmMap.setTileSource(TileSourceFactory.MAPNIK);
        gpsOsmMap.setMultiTouchControls(true);
        gpsOsmMap.getController().setZoom(6.0);
        gpsOsmMap.getController().setCenter(new GeoPoint(44.0, 11.5)); // centro Italia default

        livePosMarker = new Marker(gpsOsmMap);
        livePosMarker.setIcon(ContextCompat.getDrawable(this, R.drawable.ic_live_pos));
        livePosMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        livePosMarker.setTitle("Posizione rover");
        livePosMarker.setInfoWindow(null); // nessun popup al tap
        livePosMarker.setEnabled(false);
        gpsOsmMap.getOverlays().add(livePosMarker);
    }

    private void addOsmGpsMarker(double lat, double lon, String label,
                                  double easting, double northing, double h) {
        Marker m = new Marker(gpsOsmMap);
        m.setPosition(new GeoPoint(lat, lon));
        m.setIcon(ContextCompat.getDrawable(this, R.drawable.ic_gps_point));
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        m.setTitle(label);
        m.setSnippet(String.format(Locale.US, "E %.3f  N %.3f  h %.3f m", easting, northing, h));
        gpsOsmMap.getOverlays().add(m);
        gpsMarkers.add(m);
        if (gpsMarkers.size() == 1) {
            gpsOsmMap.getController().animateTo(new GeoPoint(lat, lon));
            gpsOsmMap.getController().setZoom(18.0);
        } else {
            fitOsmMapToPoints();
        }
        gpsOsmMap.invalidate();
    }

    private void fitOsmMapToPoints() {
        if (gpsMarkers.isEmpty()) {
            if (livePosMarker != null && livePosMarker.isEnabled()) {
                gpsOsmMap.getController().animateTo(livePosMarker.getPosition());
                gpsOsmMap.getController().setZoom(17.0);
            }
            return;
        }
        if (gpsMarkers.size() == 1) {
            gpsOsmMap.getController().setZoom(18.0);
            gpsOsmMap.getController().animateTo(gpsMarkers.get(0).getPosition());
            return;
        }
        List<GeoPoint> pts = new ArrayList<>();
        for (Marker m : gpsMarkers) pts.add(m.getPosition());
        BoundingBox box = BoundingBox.fromGeoPointsSafe(pts);
        gpsOsmMap.post(() -> gpsOsmMap.zoomToBoundingBox(box, true, 80));
    }

    // ---------- Fix navigazione Samsung con gesture navigation ----------

    private void applyNavigationBarInsets() {
        // Android 15+ impone la modalità edge-to-edge: l'app disegna sotto la status bar (alto)
        // e sotto la navigation bar (basso). Compensiamo entrambe con WindowInsetsCompat.

        // Top — evita che la toolbar finisca sotto la status bar
        MaterialToolbar toolbar = findViewById(R.id.toolbar);
        ViewCompat.setOnApplyWindowInsetsListener(toolbar, (v, insets) -> {
            int sysTop = insets.getInsets(WindowInsetsCompat.Type.systemBars()).top;
            v.setPadding(v.getPaddingLeft(), sysTop, v.getPaddingRight(), v.getPaddingBottom());
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            lp.height = dpToPx(56) + sysTop;
            v.setLayoutParams(lp);
            return insets;
        });

        // Bottom — evita che la BottomNavigationView sia coperta dalla barra gesture/bottoni
        ViewCompat.setOnApplyWindowInsetsListener(bottomNav, (v, insets) -> {
            int sysBottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom;
            v.setPadding(v.getPaddingLeft(), v.getPaddingTop(), v.getPaddingRight(), sysBottom);
            ViewGroup.LayoutParams lp = v.getLayoutParams();
            lp.height = dpToPx(72) + sysBottom;
            v.setLayoutParams(lp);
            return insets;
        });
    }

    private int dpToPx(int dp) {
        return Math.round(dp * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyKeepScreen();
        rover.addObserver(roverObserver);
        gpsOsmMap.onResume();
        bathyOsmMap.onResume();
    }

    @Override
    protected void onPause() {
        super.onPause();
        savePrefs();
        rover.removeObserver(roverObserver);
        gpsOsmMap.onPause();
        bathyOsmMap.onPause();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        if (sonarLink != null) sonarLink.disconnect();
        rover.disconnect();
        if (ntrip != null) ntrip.stop();
        if (logging) { logger.stop(); logging = false; }
        if (gpsLogger != null) { gpsLogger.stop(); gpsLogger = null; }
        closeBathyCsv();
        closeSonarCsv();
        SurveyForegroundService.stop(this);
    }
}

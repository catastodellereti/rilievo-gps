package it.videoispezioni.sonarmitebtx.util;

import android.content.Context;
import android.content.SharedPreferences;

/** Persistenza semplice di host/porta/mountpoint/offset/dispositivi/opzioni. */
public class Prefs {
    private final SharedPreferences sp;

    public Prefs(Context ctx) {
        sp = ctx.getSharedPreferences("survey", Context.MODE_PRIVATE);
    }

    public String get(String k, String def) { return sp.getString(k, def); }
    public boolean getBool(String k, boolean def) { return sp.getBoolean(k, def); }

    public void put(String k, String v) { sp.edit().putString(k, v).apply(); }
    public void put(String k, boolean v) { sp.edit().putBoolean(k, v).apply(); }

    // chiavi
    public static final String NTRIP_HOST = "ntrip_host";
    public static final String NTRIP_PORT = "ntrip_port";
    public static final String NTRIP_MOUNT = "ntrip_mount";
    public static final String NTRIP_USER = "ntrip_user";
    public static final String NTRIP_PASS = "ntrip_pass";
    public static final String SEND_GGA = "ntrip_send_gga";
    public static final String OFFSET = "offset_m";
    public static final String ONLY_RTK = "log_only_rtk";
    public static final String KEEP_SCREEN = "keep_screen_on";
    public static final String SONAR_MAC = "sonar_mac";
    public static final String GPS_MAC = "gps_mac";
    public static final String ANTENNA_HEIGHT     = "antenna_height";
    public static final String BATHY_TRIG_MODE   = "bathy_trig_mode"; // "dist" | "time"
    public static final String BATHY_TRIG_VAL    = "bathy_trig_val";
    public static final String SONAR_REC_INTERVAL = "sonar_rec_interval";
}

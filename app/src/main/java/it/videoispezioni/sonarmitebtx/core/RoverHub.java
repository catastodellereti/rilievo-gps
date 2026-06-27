package it.videoispezioni.sonarmitebtx.core;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;

import java.util.concurrent.CopyOnWriteArraySet;

import it.videoispezioni.sonarmitebtx.bt.BtSppLink;
import it.videoispezioni.sonarmitebtx.model.GnssFix;
import it.videoispezioni.sonarmitebtx.parser.NmeaParser;

/**
 * Stato condiviso del rover GNSS: una sola connessione Bluetooth e un solo
 * parser NMEA, accessibili da piu' schermate (HUD batimetria e acquisizione
 * punti). Necessario perche' su SPP esiste un solo socket per dispositivo.
 */
public final class RoverHub {

    private static final RoverHub INSTANCE = new RoverHub();
    public static RoverHub get() { return INSTANCE; }

    public interface Observer {
        void onRoverState(BtSppLink.State state, String message);
        void onRoverLine(String line);
    }

    private final NmeaParser nmea = new NmeaParser();
    private final CopyOnWriteArraySet<Observer> observers = new CopyOnWriteArraySet<>();
    private volatile BtSppLink link;
    private volatile long lastGgaMs = 0;

    private RoverHub() {}

    public void addObserver(Observer o) { if (o != null) observers.add(o); }
    public void removeObserver(Observer o) { observers.remove(o); }

    public synchronized void connect(BluetoothDevice device, BluetoothAdapter adapter) {
        if (link != null) link.disconnect();
        resetFixState();
        link = new BtSppLink("ROVER", device, adapter, new BtSppLink.Listener() {
            @Override public void onState(BtSppLink l, BtSppLink.State st, String msg) {
                for (Observer o : observers) o.onRoverState(st, msg);
            }
            @Override public void onLine(BtSppLink l, String line) {
                GnssFix g = nmea.update(line);
                if (g != null && g.ggaMs > 0) lastGgaMs = g.ggaMs;
                for (Observer o : observers) o.onRoverLine(line);
            }
        });
        link.connect();
    }

    public synchronized void disconnect() {
        resetFixState();
        if (link != null) link.disconnect();
    }

    public boolean isConnected() { return link != null && link.isConnected(); }

    public BtSppLink.State state() {
        return link != null ? link.getState() : BtSppLink.State.IDLE;
    }

    /** Inoltro correzioni NTRIP al rover. */
    public boolean write(byte[] data, int len) {
        BtSppLink l = link;
        return l != null && l.isConnected() && l.write(data, len);
    }

    public GnssFix snapshot() { return nmea.snapshot(); }
    public String latestGga() { return nmea.latestGga(); }
    public long lastGgaMs() { return lastGgaMs; }

    private void resetFixState() {
        nmea.reset();
        lastGgaMs = 0;
    }
}

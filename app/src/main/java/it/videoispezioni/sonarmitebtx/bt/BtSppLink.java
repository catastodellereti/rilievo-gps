package it.videoispezioni.sonarmitebtx.bt;

import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/**
 * Connessione Bluetooth Classic / SPP robusta e a riconnessione automatica.
 *
 * Punti chiave per l'uso sul campo:
 *  - Catena di apertura socket: secure -> insecure -> reflection(canale 1).
 *    Molti moduli SPP industriali (sonar, ricevitori) falliscono il socket
 *    "secure": senza questi fallback l'app sembra non connettersi mai.
 *  - Lettura a righe in un thread dedicato.
 *  - Scrittura raw thread-safe (usata anche dal bridge NTRIP -> rover).
 *  - Riconnessione automatica con backoff finché non si chiama disconnect().
 */
public class BtSppLink {

    public enum State { IDLE, CONNECTING, CONNECTED, RECONNECTING, DISCONNECTED, ERROR }

    public interface Listener {
        /** Chiamato sul thread del link: marshalla tu verso la UI. */
        void onState(BtSppLink link, State state, String message);
        void onLine(BtSppLink link, String line);
    }

    private static final UUID SPP_UUID =
            UUID.fromString("00001101-0000-1000-8000-00805F9B34FB");

    private final String tag;
    private final BluetoothDevice device;
    private final BluetoothAdapter adapter;
    private final Listener listener;

    private volatile boolean want = false;
    private volatile boolean autoReconnect = true;
    private volatile State state = State.IDLE;

    private Thread thread;
    private volatile BluetoothSocket socket;
    private volatile OutputStream out;

    public BtSppLink(String tag, BluetoothDevice device, BluetoothAdapter adapter, Listener listener) {
        this.tag = tag;
        this.device = device;
        this.adapter = adapter;
        this.listener = listener;
    }

    public void setAutoReconnect(boolean v) { this.autoReconnect = v; }

    public State getState() { return state; }

    public boolean isConnected() { return state == State.CONNECTED; }

    public String deviceName() {
        try {
            String n = device.getName();
            return n == null ? device.getAddress() : n;
        } catch (SecurityException e) {
            return "dispositivo BT";
        }
    }

    public synchronized void connect() {
        if (thread != null && thread.isAlive()) return;
        want = true;
        thread = new Thread(this::loop, "bt-" + tag);
        thread.start();
    }

    public void disconnect() {
        want = false;
        closeSocketQuietly();
        Thread t = thread;
        if (t != null) t.interrupt();
        setState(State.DISCONNECTED, "disconnesso");
    }

    /** Scrittura raw verso il dispositivo (es. correzioni RTK al rover). */
    public synchronized boolean write(byte[] data, int len) {
        OutputStream o = out;
        if (o == null) return false;
        try {
            o.write(data, 0, len);
            o.flush();
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    public boolean writeAscii(String s) {
        byte[] b = s.getBytes(StandardCharsets.US_ASCII);
        return write(b, b.length);
    }

    public boolean writeByte(int value) {
        return write(new byte[]{(byte) value}, 1);
    }

    // ---- loop interno ----

    private void loop() {
        int backoff = 1000;
        while (want) {
            try {
                setState(State.CONNECTING, "connessione a " + deviceName() + "...");
                BluetoothSocket s = openSocket();
                socket = s;
                out = s.getOutputStream();
                setState(State.CONNECTED, "connesso a " + deviceName());
                backoff = 1000;

                BufferedReader reader = new BufferedReader(
                        new InputStreamReader(s.getInputStream(), StandardCharsets.US_ASCII));
                String line;
                while (want && (line = reader.readLine()) != null) {
                    listener.onLine(this, line);
                }
            } catch (SecurityException e) {
                setState(State.ERROR, "permesso Bluetooth mancante");
                return;
            } catch (IOException e) {
                if (!want) break;
                setState(State.RECONNECTING,
                        "connessione persa, riprovo... (" + safeMsg(e) + ")");
            } finally {
                closeSocketQuietly();
            }

            if (!want) break;
            if (!autoReconnect) {
                setState(State.DISCONNECTED, "disconnesso");
                break;
            }
            sleep(backoff);
            backoff = Math.min(backoff * 2, 8000);
        }
        setState(State.DISCONNECTED, "fermo");
    }

    /** secure -> insecure -> reflection(channel 1). */
    private BluetoothSocket openSocket() throws IOException, SecurityException {
        try {
            if (adapter != null) adapter.cancelDiscovery();
        } catch (SecurityException ignored) {
            // serve BLUETOOTH_SCAN: se manca, proseguiamo comunque
        }

        IOException last = null;

        // 1) Secure RFCOMM via SDP
        BluetoothSocket s = null;
        try {
            s = device.createRfcommSocketToServiceRecord(SPP_UUID);
            s.connect();
            return s;
        } catch (IOException e) {
            closeBtSocket(s);
            last = e;
        }

        // 2) Insecure RFCOMM via SDP
        s = null;
        try {
            s = device.createInsecureRfcommSocketToServiceRecord(SPP_UUID);
            s.connect();
            return s;
        } catch (IOException e) {
            closeBtSocket(s);
            last = e;
        }

        // 3) Reflection: createRfcommSocket(int) sul canale 1 (moduli SPP "ostici")
        s = null;
        try {
            Method m = device.getClass().getMethod("createRfcommSocket", int.class);
            s = (BluetoothSocket) m.invoke(device, 1);
            if (s != null) {
                s.connect();
                return s;
            }
        } catch (Exception e) {
            closeBtSocket(s);
            if (last == null) last = new IOException(safeMsg(e));
        }

        throw last != null ? last : new IOException("connessione fallita");
    }

    private void closeSocketQuietly() {
        BluetoothSocket s = socket;
        closeBtSocket(s);
        socket = null;
        out = null;
    }

    private static void closeBtSocket(BluetoothSocket s) {
        try { if (s != null) s.close(); } catch (IOException ignored) {}
    }

    private void setState(State newState, String msg) {
        state = newState;
        if (listener != null) listener.onState(this, newState, msg);
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException ie) {
            Thread.currentThread().interrupt();
        }
    }

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null ? t.getClass().getSimpleName() : m;
    }
}

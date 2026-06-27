package it.videoispezioni.sonarmitebtx.net;

import android.util.Base64;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.PushbackInputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * Client NTRIP v1 (HTTP/1.0) compatibile con caster Trimble "vecchi"
 * (es. NTRIP Caster 1 su SPS852).
 *
 * Flusso:
 *   - apre socket TCP host:porta
 *   - invia GET /<mountpoint> HTTP/1.0 con eventuale Authorization Basic
 *   - accetta "ICY 200 OK" oppure "HTTP/1.x 200 OK"
 *   - se riceve "SOURCETABLE 200 OK" segnala mountpoint probabilmente errato
 *   - legge byte binari CMRx/RTCM e li passa al sink (bridge -> rover BT)
 *   - opzionale: reinvia periodicamente la GGA del rover verso il caster
 *     (necessario per VRS / molti caster pubblici; per single-base CMRx è inutile)
 *   - riconnessione automatica con backoff
 */
public class NtripClient {

    public enum State { IDLE, CONNECTING, CONNECTED, RECONNECTING, ERROR, DISCONNECTED }

    public interface ByteSink {
        /** Inoltra le correzioni; ritorna true se realmente consegnate al rover. */
        boolean onCorrectionBytes(byte[] data, int len);
    }

    public interface GgaProvider {
        /** GGA grezza corrente del rover, o null se non disponibile. */
        String currentGga();
    }

    public interface Listener {
        void onStatus(State state, String message, long bytesReceived, long bytesForwarded);
    }

    private final String host;
    private final int port;
    private final String mountpoint;
    private final String user;
    private final String password;

    private final ByteSink sink;
    private final GgaProvider ggaProvider;
    private final Listener listener;

    private volatile boolean sendGga;
    private volatile long ggaIntervalMs = 10_000;

    private volatile boolean want = false;
    private volatile State state = State.IDLE;
    private volatile long bytesReceived = 0;
    private volatile long bytesForwarded = 0;

    private Thread thread;
    private volatile Socket socket;

    public NtripClient(String host, int port, String mountpoint, String user, String password,
                       ByteSink sink, GgaProvider ggaProvider, Listener listener) {
        this.host = host;
        this.port = port;
        this.mountpoint = mountpoint;
        this.user = user;
        this.password = password;
        this.sink = sink;
        this.ggaProvider = ggaProvider;
        this.listener = listener;
    }

    public void setSendGga(boolean v) { this.sendGga = v; }
    public void setGgaIntervalMs(long ms) { if (ms > 1000) this.ggaIntervalMs = ms; }

    public State getState() { return state; }
    public long getBytesReceived() { return bytesReceived; }
    public long getBytesForwarded() { return bytesForwarded; }

    public synchronized void start() {
        if (thread != null && thread.isAlive()) return;
        want = true;
        bytesReceived = 0;
        bytesForwarded = 0;
        thread = new Thread(this::loop, "ntrip");
        thread.start();
    }

    public void stop() {
        want = false;
        closeQuietly();
        Thread t = thread;
        if (t != null) t.interrupt();
        status(State.DISCONNECTED, "NTRIP disconnesso");
    }

    private void loop() {
        int backoff = 2000;
        while (want) {
            try {
                status(State.CONNECTING, "connessione " + host + ":" + port + "/" + mountpoint + "...");
                Socket s = new Socket();
                socket = s;
                s.connect(new InetSocketAddress(host, port), 10_000);
                s.setSoTimeout(8_000);

                OutputStream o = s.getOutputStream();
                PushbackInputStream in = new PushbackInputStream(s.getInputStream(), 16);
                o.write(buildRequest());
                o.flush();

                String header = readHeader(in);
                String low = header.toLowerCase(Locale.US);

                if (low.contains("sourcetable 200 ok")) {
                    // Non ritentare in loop: il mountpoint è quasi certamente sbagliato.
                    status(State.ERROR, "SOURCETABLE ricevuta: mountpoint '" + mountpoint
                            + "' probabilmente errato (usa CMRx)");
                    want = false;
                    break;
                }
                if (!(low.contains("icy 200 ok") || low.contains(" 200 ok") || low.contains("http/1.1 200")
                        || low.contains("http/1.0 200"))) {
                    status(State.ERROR, "NTRIP non OK: " + firstLine(header));
                    // ritenta: potrebbe essere un caster lento
                    throw new IOException("risposta non valida");
                }

                status(State.CONNECTED, "NTRIP connesso, stream attivo");
                backoff = 2000;

                byte[] buf = new byte[4096];
                long lastGga = 0;
                long lastStatus = 0;

                while (want) {
                    if (sendGga && ggaProvider != null) {
                        long now = System.currentTimeMillis();
                        if (now - lastGga > ggaIntervalMs) {
                            String g = ggaProvider.currentGga();
                            if (g != null && !g.isEmpty()) {
                                try {
                                    o.write((g + "\r\n").getBytes(StandardCharsets.US_ASCII));
                                    o.flush();
                                } catch (IOException ignored) { }
                            }
                            lastGga = now;
                        }
                    }

                    int n;
                    try {
                        n = in.read(buf);
                    } catch (SocketTimeoutException te) {
                        continue; // nessun dato: torna su per eventuale invio GGA / keepalive
                    }
                    if (n < 0) break;
                    if (n == 0) continue;

                    bytesReceived += n;
                    if (sink != null && sink.onCorrectionBytes(buf, n)) {
                        bytesForwarded += n;
                    }

                    long now = System.currentTimeMillis();
                    if (now - lastStatus > 1000) {
                        lastStatus = now;
                        status(State.CONNECTED, "RTK stream OK");
                    }
                }
            } catch (IOException e) {
                if (!want) break;
                status(State.RECONNECTING, "NTRIP: " + safeMsg(e) + ", riprovo...");
            } finally {
                closeQuietly();
            }

            if (!want) break;
            sleep(backoff);
            backoff = Math.min(backoff * 2, 10_000);
        }
        status(State.DISCONNECTED, "NTRIP fermo");
    }

    private byte[] buildRequest() {
        String m = mountpoint == null ? "" : mountpoint.trim();
        while (m.startsWith("/")) m = m.substring(1);
        StringBuilder sb = new StringBuilder();
        sb.append("GET /").append(m).append(" HTTP/1.0\r\n");
        sb.append("User-Agent: NTRIP SonarMiteBTXAndroid/0.6.2\r\n");
        sb.append("Accept: */*\r\n");
        if (user != null && !user.isEmpty() && password != null) {
            String token = Base64.encodeToString(
                    (user + ":" + password).getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
            sb.append("Authorization: Basic ").append(token).append("\r\n");
        }
        sb.append("\r\n");
        return sb.toString().getBytes(StandardCharsets.US_ASCII);
    }

    private String readHeader(PushbackInputStream in) throws IOException {
        String first = readAsciiLine(in, 1024);
        if (first == null) return "";

        StringBuilder sb = new StringBuilder();
        sb.append(first).append("\r\n");

        String lowFirst = first.toLowerCase(Locale.US);

        // Alcuni caster NTRIP v1 vecchi rispondono solo con "ICY 200 OK\r\n"
        // e subito dopo iniziano lo stream binario. Non aspettiamo "\r\n\r\n"
        // altrimenti rischiamo di scartare i primi byte CMRx/RTCM. Se è già
        // presente una riga vuota nel buffer, la consumiamo; se non c'è,
        // lasciamo intatti i byte successivi usando PushbackInputStream.
        if (lowFirst.startsWith("icy 200 ok")) {
            consumeOptionalBlankLine(in, sb);
            return sb.toString();
        }

        // Anche in caso di sourcetable basta la prima riga per dare un errore utile.
        if (lowFirst.startsWith("sourcetable 200 ok")) {
            return sb.toString();
        }

        int max = 8192;
        while (sb.length() < max) {
            String line = readAsciiLine(in, Math.max(1, max - sb.length()));
            if (line == null) break;
            sb.append(line).append("\r\n");
            if (line.isEmpty()) break;
        }
        return sb.toString();
    }

    private static String readAsciiLine(InputStream in, int maxChars) throws IOException {
        StringBuilder sb = new StringBuilder();
        while (sb.length() < maxChars) {
            int b = in.read();
            if (b < 0) return sb.length() == 0 ? null : sb.toString();
            if (b == '\n') break;
            if (b != '\r') sb.append((char) (b & 0xff));
        }
        return sb.toString();
    }

    private static void consumeOptionalBlankLine(PushbackInputStream in, StringBuilder sb) throws IOException {
        if (in.available() <= 0) return;
        int b1 = in.read();
        if (b1 < 0) return;

        if (b1 == '\n') {
            sb.append("\r\n");
            return;
        }

        if (b1 == '\r') {
            if (in.available() > 0) {
                int b2 = in.read();
                if (b2 == '\n') {
                    sb.append("\r\n");
                    return;
                }
                if (b2 >= 0) in.unread(b2);
            }
            in.unread(b1);
            return;
        }

        in.unread(b1);
    }

    private static String firstLine(String header) {
        if (header == null || header.isEmpty()) return "nessuna risposta";
        int i = header.indexOf('\n');
        String line = i >= 0 ? header.substring(0, i) : header;
        return line.replace("\r", "").trim();
    }

    private void status(State st, String msg) {
        state = st;
        if (listener != null) listener.onStatus(st, msg, bytesReceived, bytesForwarded);
    }

    private void closeQuietly() {
        Socket s = socket;
        try { if (s != null) s.close(); } catch (IOException ignored) {}
        socket = null;
    }

    private void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException ie) { Thread.currentThread().interrupt(); }
    }

    private static String safeMsg(Throwable t) {
        String m = t.getMessage();
        return m == null ? t.getClass().getSimpleName() : m;
    }
}

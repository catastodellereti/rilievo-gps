package it.videoispezioni.sonarmitebtx.parser;

import java.util.Locale;

import it.videoispezioni.sonarmitebtx.model.GnssFix;

/**
 * Parser NMEA stateful. Accumula GGA/GST/RMC/VTG in un GnssFix interno
 * e restituisce snapshot copia, sicuri da passare ad altri thread.
 * Non applica trasformazioni di datum/geoide: salva i valori grezzi.
 */
public final class NmeaParser {

    private final GnssFix fix = new GnssFix();

    /** Aggiorna lo stato con una riga NMEA e ritorna uno snapshot copia. */
    public synchronized GnssFix update(String line) {
        if (line == null) return fix.copy();
        line = line.trim();
        if (!line.startsWith("$")) return fix.copy();

        // Valida checksum se presente; se errato, scarta la riga.
        if (!checksumOkOrAbsent(line)) return fix.copy();

        String body = line;
        int star = body.indexOf('*');
        if (star >= 0) body = body.substring(0, star);
        String[] p = body.split(",", -1);
        if (p.length == 0) return fix.copy();
        String type = p[0].toUpperCase(Locale.US);

        long now = System.currentTimeMillis();
        fix.anyMs = now;

        if (type.endsWith("GGA")) {
            fix.rawGga = line;
            fix.ggaMs = now;
            if (p.length > 1) fix.utcTime = emptyToNull(p[1]);
            if (p.length > 5) {
                Double lat = coordinate(p[2], p[3], true);
                Double lon = coordinate(p[4], p[5], false);
                if (lat != null) fix.latitude = lat;
                if (lon != null) fix.longitude = lon;
            }
            if (p.length > 6) fix.fixQuality = parseInt(p[6]);
            if (p.length > 7) fix.satellites = parseInt(p[7]);
            if (p.length > 8) fix.hdop = parseDouble(p[8]);
            if (p.length > 9) fix.altitudeMsl = parseDouble(p[9]);
            if (p.length > 11) fix.geoidSeparation = parseDouble(p[11]);
        } else if (type.endsWith("GST")) {
            fix.rawGst = line;
            if (p.length > 6) fix.latSigma = parseDouble(p[6]);
            if (p.length > 7) fix.lonSigma = parseDouble(p[7]);
            if (p.length > 8) fix.altSigma = parseDouble(p[8]);
        } else if (type.endsWith("RMC")) {
            fix.rawRmc = line;
            if (p.length > 1) fix.utcTime = emptyToNull(p[1]);
            if (p.length > 7) fix.speedKnots = parseDouble(p[7]);
            if (p.length > 8) fix.courseDegrees = parseDouble(p[8]);
            if (p.length > 9) fix.utcDate = emptyToNull(p[9]);
        } else if (type.endsWith("VTG")) {
            fix.rawVtg = line;
            if (p.length > 1) fix.courseDegrees = parseDouble(p[1]);
            if (p.length > 7) fix.speedKmh = parseDouble(p[7]);
        }
        return fix.copy();
    }

    public synchronized GnssFix snapshot() {
        return fix.copy();
    }

    public synchronized String latestGga() {
        return fix.rawGga;
    }

    public synchronized void reset() {
        // Azzeramento completo dello stato.
        GnssFix empty = new GnssFix();
        copyInto(empty, fix);
    }

    // ---- helper ----

    private static void copyInto(GnssFix src, GnssFix dst) {
        dst.latitude = src.latitude;
        dst.longitude = src.longitude;
        dst.altitudeMsl = src.altitudeMsl;
        dst.geoidSeparation = src.geoidSeparation;
        dst.hdop = src.hdop;
        dst.fixQuality = src.fixQuality;
        dst.satellites = src.satellites;
        dst.latSigma = src.latSigma;
        dst.lonSigma = src.lonSigma;
        dst.altSigma = src.altSigma;
        dst.speedKnots = src.speedKnots;
        dst.speedKmh = src.speedKmh;
        dst.courseDegrees = src.courseDegrees;
        dst.utcTime = src.utcTime;
        dst.utcDate = src.utcDate;
        dst.rawGga = src.rawGga;
        dst.rawGst = src.rawGst;
        dst.rawRmc = src.rawRmc;
        dst.rawVtg = src.rawVtg;
        dst.ggaMs = src.ggaMs;
        dst.anyMs = src.anyMs;
    }

    /**
     * true se la checksum è valida o se non c'è '*' (alcuni stream la omettono).
     * Se invece '*' c'è ma la checksum è malformata o errata, la riga viene scartata:
     * per un rilievo è meglio perdere una sentenza corrotta che salvare una posizione falsa.
     */
    private static boolean checksumOkOrAbsent(String line) {
        int star = line.indexOf('*');
        if (star < 0) return true;
        if (star + 2 >= line.length()) return false;
        int begin = line.startsWith("$") ? 1 : 0;
        int calc = 0;
        for (int i = begin; i < star; i++) calc ^= line.charAt(i);
        try {
            int given = Integer.parseInt(line.substring(star + 1, star + 3), 16);
            return calc == given;
        } catch (Exception e) {
            return false;
        }
    }

    private static Double coordinate(String value, String hemi, boolean latitude) {
        if (value == null || value.isEmpty()) return null;
        try {
            int degDigits = latitude ? 2 : 3;
            if (value.length() <= degDigits) return null;
            double deg = Double.parseDouble(value.substring(0, degDigits));
            double min = Double.parseDouble(value.substring(degDigits));
            double dec = deg + min / 60.0;
            if ("S".equalsIgnoreCase(hemi) || "W".equalsIgnoreCase(hemi)) dec = -dec;
            return dec;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static String emptyToNull(String s) {
        return (s == null || s.isEmpty()) ? null : s;
    }

    private static Double parseDouble(String s) {
        try {
            if (s == null || s.trim().isEmpty()) return null;
            return Double.parseDouble(s.trim().replace(',', '.'));
        } catch (Exception ignored) {
            return null;
        }
    }

    private static Integer parseInt(String s) {
        try {
            if (s == null) return null;
            String c = s.trim();
            if (!c.matches("[-+]?\\d+")) return null;
            return Integer.parseInt(c);
        } catch (Exception ignored) {
            return null;
        }
    }
}

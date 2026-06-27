package it.videoispezioni.sonarmitebtx.parser;

import it.videoispezioni.sonarmitebtx.model.SonarReading;

/**
 * Parser delle righe del SonarMite BTX (formato "Old SonarMite").
 *
 * Formato osservato (esempio):  1 2.35 0 0 0 8.9 117 0
 *   campo[0] = canale
 *   campo[1] = profondità (m)
 *   campo[5] = batteria/alimentazione (V)
 *   campo[6] = QA / qualità misura
 *   campo[7] = stato
 *
 * Il parser è tollerante: se il formato a 8 campi non c'è, prova dei fallback
 * ragionevoli senza inventare valori.
 */
public final class SonarMiteParser {

    private static final double MAX_PLAUSIBLE_DEPTH = 300.0;

    public SonarReading parse(String rawLine) {
        SonarReading r = new SonarReading();
        r.timestampMs = System.currentTimeMillis();
        String clean = clean(rawLine);
        r.raw = clean;
        if (clean.isEmpty()) return r;

        String[] p = clean.split("\\s+");

        // Formato Old SonarMite standard a 8 campi.
        if (p.length >= 8) {
            r.depthMeters = parseDouble(p[1]);
            r.batteryVolts = parseDouble(p[5]);
            r.qa = parseInt(p[6]);
            return r;
        }

        // Fallback: secondo campo come profondità (come nell'APK originale).
        if (p.length >= 2) r.depthMeters = parseDouble(p[1]);

        // Fallback robusto: primo valore plausibile come profondità.
        if (r.depthMeters == null) {
            for (String s : p) {
                Double v = parseDouble(s);
                if (v != null && v >= 0.0 && v <= MAX_PLAUSIBLE_DEPTH) {
                    r.depthMeters = v;
                    break;
                }
            }
        }

        // QA: ultimo intero plausibile (evita di catturare la profondità decimale).
        for (int i = p.length - 1; i >= 0; i--) {
            Integer q = parseInt(p[i]);
            if (q != null && q >= 0 && q <= 999) {
                r.qa = q;
                break;
            }
        }
        return r;
    }

    /** Tiene solo caratteri ASCII stampabili, elimina rumore di linea. */
    private static String clean(String line) {
        if (line == null) return "";
        StringBuilder sb = new StringBuilder(line.length());
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if ((c >= 32 && c < 127) || c == '\t') sb.append(c);
        }
        return sb.toString().trim();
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

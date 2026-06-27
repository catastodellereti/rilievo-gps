package it.videoispezioni.sonarmitebtx.model;

/**
 * Stato GNSS accumulato dalle sentenze NMEA (GGA/GST/RMC/VTG).
 * La quota usata dall'app è esclusivamente ellissoidica.
 *
 * Nota NMEA: nella GGA standard il campo 9 è la quota MSL/ortometrica H
 * e il campo 11 è la separazione geoidica N. Per ottenere la quota
 * ellissoidica h l'app usa sempre h = H + N. Il campo 9 non viene mai
 * mostrato o esportato come quota valida a meno che sia presente anche N.
 */
public class GnssFix {
    public Double latitude;
    public Double longitude;
    public Double altitudeMsl;
    public Double geoidSeparation;
    public Double hdop;
    public Integer fixQuality;
    public Integer satellites;

    public Double latSigma;
    public Double lonSigma;
    public Double altSigma;

    public Double speedKnots;
    public Double speedKmh;
    public Double courseDegrees;

    public String utcTime;
    public String utcDate;

    public String rawGga;
    public String rawGst;
    public String rawRmc;
    public String rawVtg;

    /** Millisecondi dell'ultima GGA ricevuta (per età/staleness). */
    public long ggaMs;
    /** Millisecondi dell'ultima sentenza NMEA qualsiasi. */
    public long anyMs;

    public boolean hasPosition() {
        return latitude != null && longitude != null;
    }

    /**
     * Quota ellissoidica h ricavata dalla GGA: h = H + N, dove H e' la quota
     * del campo 9 e N la separazione geoidica del campo 11.
     */
    public Double ellipsoidHeight() {
        if (altitudeMsl == null || geoidSeparation == null) return null;
        return altitudeMsl + geoidSeparation;
    }

    /** Nessun fallback alla quota GGA grezza: l'app lavora solo in quota ellissoidica. */
    public Double preferredHeight() {
        return ellipsoidHeight();
    }

    public boolean isRtk() {
        return fixQuality != null && (fixQuality == 4 || fixQuality == 5);
    }

    public boolean isRtkFixed() {
        return fixQuality != null && fixQuality == 4;
    }

    public Double horizontalSigma() {
        if (latSigma == null && lonSigma == null) return null;
        if (latSigma == null) return lonSigma;
        if (lonSigma == null) return latSigma;
        return Math.sqrt(latSigma * latSigma + lonSigma * lonSigma);
    }

    public static String fixText(Integer q) {
        if (q == null) return "Fix --";
        switch (q) {
            case 0: return "No fix";
            case 1: return "Autonomo";
            case 2: return "DGPS";
            case 3: return "PPS";
            case 4: return "RTK Fix";
            case 5: return "RTK Float";
            case 6: return "Stima";
            default: return "Q=" + q;
        }
    }

    public GnssFix copy() {
        GnssFix g = new GnssFix();
        g.latitude = latitude;
        g.longitude = longitude;
        g.altitudeMsl = altitudeMsl;
        g.geoidSeparation = geoidSeparation;
        g.hdop = hdop;
        g.fixQuality = fixQuality;
        g.satellites = satellites;
        g.latSigma = latSigma;
        g.lonSigma = lonSigma;
        g.altSigma = altSigma;
        g.speedKnots = speedKnots;
        g.speedKmh = speedKmh;
        g.courseDegrees = courseDegrees;
        g.utcTime = utcTime;
        g.utcDate = utcDate;
        g.rawGga = rawGga;
        g.rawGst = rawGst;
        g.rawRmc = rawRmc;
        g.rawVtg = rawVtg;
        g.ggaMs = ggaMs;
        g.anyMs = anyMs;
        return g;
    }
}

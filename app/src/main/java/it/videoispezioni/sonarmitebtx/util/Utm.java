package it.videoispezioni.sonarmitebtx.util;

/**
 * Proiezione geografica -> UTM (forward), serie di Snyder/Redfearn.
 *
 * NESSUNA trasformazione di datum: le coordinate geografiche in ingresso
 * (lat/lon dalla GGA) vengono solo proiettate sul grigliato UTM. Il datum del
 * risultato e' quello con cui la base e' inizializzata (es. ETRF2000/RDN2008
 * per l'Italia). Se la base e' su ETRF2000 il risultato e' coerente con
 * EPSG:25832; se fosse su WGS84/ITRF la differenza in Italia e' ~0.5-0.8 m.
 *
 * Ellissoide GRS80 (identico a WGS84 ai fini pratici, scarto < 0.1 mm).
 */
public final class Utm {

    // GRS80
    private static final double A = 6378137.0;
    private static final double F = 1.0 / 298.257222101;
    private static final double K0 = 0.9996;

    public static final class Result {
        public final int zone;
        public final boolean north;
        public final double easting;
        public final double northing;
        public Result(int zone, boolean north, double easting, double northing) {
            this.zone = zone;
            this.north = north;
            this.easting = easting;
            this.northing = northing;
        }
    }

    private Utm() {}

    /** Proietta su una zona fissa (per EPSG:25832 usare zone=32). */
    public static Result forwardZone(double latDeg, double lonDeg, int zone) {
        double lon0 = Math.toRadians((zone - 1) * 6 - 180 + 3); // meridiano centrale
        return compute(latDeg, lonDeg, zone, lon0);
    }

    /** Proietta sulla zona naturale della longitudine. */
    public static Result forwardAuto(double latDeg, double lonDeg) {
        int zone = (int) Math.floor((lonDeg + 180) / 6) + 1;
        double lon0 = Math.toRadians((zone - 1) * 6 - 180 + 3);
        return compute(latDeg, lonDeg, zone, lon0);
    }

    private static Result compute(double latDeg, double lonDeg, int zone, double lon0) {
        double phi = Math.toRadians(latDeg);
        double lam = Math.toRadians(lonDeg);

        double e2 = F * (2 - F);
        double ep2 = e2 / (1 - e2);

        double sinPhi = Math.sin(phi);
        double cosPhi = Math.cos(phi);
        double tanPhi = Math.tan(phi);

        double N = A / Math.sqrt(1 - e2 * sinPhi * sinPhi);
        double T = tanPhi * tanPhi;
        double C = ep2 * cosPhi * cosPhi;
        double Aa = (lam - lon0) * cosPhi;

        double M = A * (
                (1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2 * e2 * e2 / 256) * phi
              - (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * e2 * e2 * e2 / 1024) * Math.sin(2 * phi)
              + (15 * e2 * e2 / 256 + 45 * e2 * e2 * e2 / 1024) * Math.sin(4 * phi)
              - (35 * e2 * e2 * e2 / 3072) * Math.sin(6 * phi));

        double easting = K0 * N * (
                Aa
              + (1 - T + C) * Math.pow(Aa, 3) / 6
              + (5 - 18 * T + T * T + 72 * C - 58 * ep2) * Math.pow(Aa, 5) / 120)
              + 500000.0;

        double northing = K0 * (
                M + N * tanPhi * (
                    Aa * Aa / 2
                  + (5 - T + 9 * C + 4 * C * C) * Math.pow(Aa, 4) / 24
                  + (61 - 58 * T + T * T + 600 * C - 330 * ep2) * Math.pow(Aa, 6) / 720));

        boolean north = latDeg >= 0;
        if (!north) northing += 10000000.0;

        return new Result(zone, north, easting, northing);
    }
}

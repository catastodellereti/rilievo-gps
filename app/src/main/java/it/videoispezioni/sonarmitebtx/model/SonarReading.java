package it.videoispezioni.sonarmitebtx.model;

/**
 * Singola lettura del SonarMite BTX.
 * I campi sono nullable: se un valore non è interpretabile resta null
 * e l'app lo mostra come "--" senza inventare numeri.
 */
public class SonarReading {
    public Double depthMeters;
    public Double batteryVolts;
    public Integer qa;
    public String raw;
    public long timestampMs;

    public SonarReading copy() {
        SonarReading r = new SonarReading();
        r.depthMeters = depthMeters;
        r.batteryVolts = batteryVolts;
        r.qa = qa;
        r.raw = raw;
        r.timestampMs = timestampMs;
        return r;
    }
}

package it.videoispezioni.sonarmitebtx.model;

/** Punto topografico acquisito dal rover, con coordinate proiettate. */
public class SurveyPoint {
    public int id;
    public String name;
    public int epsg = 25832;

    public double easting;
    public double northing;
    public Double elevation;      // quota ellissoidica h = H + N, se disponibile

    public double latitude;       // grezza
    public double longitude;      // grezza

    public Integer fixQuality;
    public Integer satellites;
    public Double sigmaH;         // errore orizzontale (GST)
    public Double sigmaV;         // errore in quota (GST)

    public int epochs;            // epoche mediate
    public Double sdEasting;      // dispersione campioni (1 sigma)
    public Double sdNorthing;
    public Double sdElevation;

    public String utc;
    public long timestampMs;
}

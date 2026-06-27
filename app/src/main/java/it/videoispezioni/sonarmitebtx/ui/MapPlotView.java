package it.videoispezioni.sonarmitebtx.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewParent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Mappa provvisoria senza basemap: disegna punti in coordinate metriche EPSG:25832.
 * Serve come controllo di campo anche offline. Non applica trasformazioni di datum.
 *
 * v0.7.2:
 * - auto-fit sui punti finché l'utente non interagisce;
 * - pinch-to-zoom con due dita;
 * - pan con un dito;
 * - metodo fitToPoints() per tornare alla vista completa.
 */
public class MapPlotView extends View {

    public static final int MODE_GPS = 1;
    public static final int MODE_BATHY = 2;
    private static final int MAX_POINTS = 1500;
    private static final double MIN_VIEW_SPAN_M = 0.05;
    private static final double MAX_VIEW_SPAN_M = 100000.0;

    public static final class MapPoint {
        public final double easting;
        public final double northing;
        public final Double heightEllipsoid;
        public final Double bottomEllipsoid;
        public final String label;
        public final int mode;

        public MapPoint(double easting, double northing, Double heightEllipsoid,
                        Double bottomEllipsoid, String label, int mode) {
            this.easting = easting;
            this.northing = northing;
            this.heightEllipsoid = heightEllipsoid;
            this.bottomEllipsoid = bottomEllipsoid;
            this.label = label;
            this.mode = mode;
        }
    }

    private final List<MapPoint> points = new ArrayList<>();

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint axisPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pointPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint lastPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint smallTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    private ScaleGestureDetector scaleDetector;
    private boolean manualViewport = false;
    private double viewMinE, viewMaxE, viewMinN, viewMaxN;
    private float lastTouchX, lastTouchY;
    private boolean dragging = false;

    public MapPlotView(Context c) { super(c); init(c); }
    public MapPlotView(Context c, AttributeSet a) { super(c, a); init(c); }
    public MapPlotView(Context c, AttributeSet a, int s) { super(c, a, s); init(c); }

    private void init(Context context) {
        setClickable(true);
        setFocusable(true);

        bgPaint.setColor(Color.rgb(248, 250, 252));
        bgPaint.setStyle(Paint.Style.FILL);

        gridPaint.setColor(Color.rgb(216, 226, 237));
        gridPaint.setStrokeWidth(1f);

        axisPaint.setColor(Color.rgb(96, 116, 138));
        axisPaint.setStrokeWidth(2f);

        pointPaint.setColor(Color.rgb(14, 116, 144));
        pointPaint.setStyle(Paint.Style.FILL);

        lastPaint.setColor(Color.rgb(220, 38, 38));
        lastPaint.setStyle(Paint.Style.FILL);

        textPaint.setColor(Color.rgb(20, 30, 45));
        textPaint.setTextSize(26f);
        textPaint.setFakeBoldText(true);

        smallTextPaint.setColor(Color.rgb(40, 52, 68));
        smallTextPaint.setTextSize(22f);

        labelBgPaint.setColor(Color.argb(220, 255, 255, 255));
        labelBgPaint.setStyle(Paint.Style.FILL);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector detector) {
                ensureManualViewport();
                disallowParentIntercept(true);
                return true;
            }

            @Override public boolean onScale(ScaleGestureDetector detector) {
                ensureManualViewport();
                zoomAt(detector.getScaleFactor(), detector.getFocusX(), detector.getFocusY());
                invalidate();
                return true;
            }
        });
    }

    public synchronized void addPoint(MapPoint p) {
        if (p == null) return;
        points.add(p);
        while (points.size() > MAX_POINTS) points.remove(0);
        invalidate();
    }

    public synchronized void clear() {
        points.clear();
        manualViewport = false;
        invalidate();
    }

    /** Torna alla vista completa su tutti i punti acquisiti. */
    public synchronized void fitToPoints() {
        manualViewport = false;
        invalidate();
    }

    /** True quando l'utente ha fatto pan/zoom manuale e l'auto-fit è sospeso. */
    public synchronized boolean isManualViewport() {
        return manualViewport;
    }

    public synchronized int count() { return points.size(); }

    @Override
    public synchronized boolean onTouchEvent(MotionEvent event) {
        if (points.isEmpty()) return true;

        disallowParentIntercept(true);
        scaleDetector.onTouchEvent(event);

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                ensureManualViewport();
                lastTouchX = event.getX();
                lastTouchY = event.getY();
                dragging = true;
                return true;

            case MotionEvent.ACTION_POINTER_DOWN:
                ensureManualViewport();
                dragging = false;
                return true;

            case MotionEvent.ACTION_MOVE:
                if (!scaleDetector.isInProgress() && event.getPointerCount() == 1 && dragging) {
                    float x = event.getX();
                    float y = event.getY();
                    panByPixels(x - lastTouchX, y - lastTouchY);
                    lastTouchX = x;
                    lastTouchY = y;
                    invalidate();
                }
                return true;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                disallowParentIntercept(false);
                return true;
        }
        return true;
    }

    @Override
    protected synchronized void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        canvas.drawRect(0, 0, w, h, bgPaint);
        int left = 54, top = 28, right = w - 22, bottom = h - 44;
        int plotW = Math.max(1, right - left);
        int plotH = Math.max(1, bottom - top);

        drawEmptyGrid(canvas, left, top, right, bottom, plotW, plotH);
        if (points.isEmpty()) {
            canvas.drawText("Mappa locale EPSG:25832", left + 12, top + 38, textPaint);
            canvas.drawText("Nessun punto acquisito", left + 12, top + 72, smallTextPaint);
            canvas.drawText("Pinch zoom e pan saranno attivi dopo il primo punto.", left + 12, top + 106, smallTextPaint);
            return;
        }

        Bounds b = currentBounds();
        double spanE = Math.max(MIN_VIEW_SPAN_M, b.maxE - b.minE);
        double spanN = Math.max(MIN_VIEW_SPAN_M, b.maxN - b.minN);

        for (int i = 0; i < points.size(); i++) {
            MapPoint p = points.get(i);
            float x = left + (float) ((p.easting - b.minE) / spanE * plotW);
            float y = bottom - (float) ((p.northing - b.minN) / spanN * plotH);
            if (x < left - 20 || x > right + 20 || y < top - 20 || y > bottom + 20) continue;
            canvas.drawCircle(x, y, i == points.size() - 1 ? 7f : 4.5f,
                    i == points.size() - 1 ? lastPaint : pointPaint);
        }

        MapPoint last = points.get(points.size() - 1);
        float lx = left + (float) ((last.easting - b.minE) / spanE * plotW);
        float ly = bottom - (float) ((last.northing - b.minN) / spanN * plotH);
        if (lx >= left - 40 && lx <= right + 40 && ly >= top - 40 && ly <= bottom + 40) {
            drawLastLabel(canvas, last, lx, ly, left, right, top, bottom);
        }

        canvas.drawText(String.format(Locale.US, "EPSG:25832  %d punti", points.size()), left + 10, top + 28, smallTextPaint);
        canvas.drawText(String.format(Locale.US, "%s  ampiezza E %s  N %s",
                manualViewport ? "Manuale" : "Auto-fit", formatSpan(spanE), formatSpan(spanN)),
                left + 10, top + 56, smallTextPaint);
        canvas.drawText(String.format(Locale.US, "E %.3f  N %.3f", last.easting, last.northing), left + 10, bottom + 30, smallTextPaint);
    }

    private void drawEmptyGrid(Canvas canvas, int left, int top, int right, int bottom, int plotW, int plotH) {
        for (int i = 0; i <= 6; i++) {
            float x = left + plotW * i / 6f;
            canvas.drawLine(x, top, x, bottom, gridPaint);
        }
        for (int i = 0; i <= 5; i++) {
            float y = top + plotH * i / 5f;
            canvas.drawLine(left, y, right, y, gridPaint);
        }
        canvas.drawRect(left, top, right, bottom, axisPaint);
        canvas.drawText("N", 16, top + 32, textPaint);
        canvas.drawText("E", right - 26, bottom + 28, textPaint);
    }

    private void drawLastLabel(Canvas canvas, MapPoint p, float x, float y, int left, int right, int top, int bottom) {
        String l1 = p.label == null ? "Ultimo" : p.label;
        String l2 = String.format(Locale.US, "E %.3f  N %.3f", p.easting, p.northing);
        String l3;
        if (p.mode == MODE_BATHY) {
            l3 = String.format(Locale.US, "h ell. %.3f  fondo %.3f", n(p.heightEllipsoid), n(p.bottomEllipsoid));
        } else {
            l3 = String.format(Locale.US, "h ell. %.3f", n(p.heightEllipsoid));
        }
        float tx = Math.min(Math.max(x + 12, left + 8), right - 260);
        float ty = Math.min(Math.max(y - 58, top + 70), bottom - 20);
        rect.set(tx - 8, ty - 36, tx + 285, ty + 44);
        canvas.drawRoundRect(rect, 10, 10, labelBgPaint);
        canvas.drawText(l1, tx, ty - 12, smallTextPaint);
        canvas.drawText(l2, tx, ty + 10, smallTextPaint);
        canvas.drawText(l3, tx, ty + 32, smallTextPaint);
    }

    private void ensureManualViewport() {
        if (manualViewport) return;
        Bounds b = currentBounds();
        viewMinE = b.minE;
        viewMaxE = b.maxE;
        viewMinN = b.minN;
        viewMaxN = b.maxN;
        manualViewport = true;
    }

    private Bounds currentBounds() {
        if (manualViewport) {
            Bounds b = new Bounds();
            b.minE = viewMinE;
            b.maxE = viewMaxE;
            b.minN = viewMinN;
            b.maxN = viewMaxN;
            normalizeBounds(b);
            return b;
        }
        return autoBounds();
    }

    private Bounds autoBounds() {
        Bounds b = rawPointBounds();
        // Span minimo 5 m: punti RTK molto vicini restano distinguibili allo zoom di default;
        // l'utente può fare pinch-to-zoom per vederli separati.
        double spanE = Math.max(5.0, b.maxE - b.minE);
        double spanN = Math.max(5.0, b.maxN - b.minN);
        double padE = Math.max(1.0, spanE * 0.15);
        double padN = Math.max(1.0, spanN * 0.15);
        b.minE -= padE;
        b.maxE += padE;
        b.minN -= padN;
        b.maxN += padN;
        normalizeBounds(b);
        return b;
    }

    private Bounds rawPointBounds() {
        Bounds b = new Bounds();
        if (points.isEmpty()) {
            b.minE = 0.0;
            b.maxE = 1.0;
            b.minN = 0.0;
            b.maxN = 1.0;
            return b;
        }
        b.minE = b.maxE = points.get(0).easting;
        b.minN = b.maxN = points.get(0).northing;
        for (MapPoint p : points) {
            b.minE = Math.min(b.minE, p.easting);
            b.maxE = Math.max(b.maxE, p.easting);
            b.minN = Math.min(b.minN, p.northing);
            b.maxN = Math.max(b.maxN, p.northing);
        }
        return b;
    }

    private void panByPixels(float dx, float dy) {
        int left = 54, right = getWidth() - 22, top = 28, bottom = getHeight() - 44;
        int plotW = Math.max(1, right - left);
        int plotH = Math.max(1, bottom - top);
        double spanE = Math.max(MIN_VIEW_SPAN_M, viewMaxE - viewMinE);
        double spanN = Math.max(MIN_VIEW_SPAN_M, viewMaxN - viewMinN);

        double dE = -dx / plotW * spanE;
        double dN = dy / plotH * spanN;
        viewMinE += dE;
        viewMaxE += dE;
        viewMinN += dN;
        viewMaxN += dN;
    }

    private void zoomAt(float scaleFactor, float focusX, float focusY) {
        if (scaleFactor <= 0.0f || Float.isNaN(scaleFactor) || Float.isInfinite(scaleFactor)) return;
        int left = 54, right = getWidth() - 22, top = 28, bottom = getHeight() - 44;
        int plotW = Math.max(1, right - left);
        int plotH = Math.max(1, bottom - top);

        double oldSpanE = Math.max(MIN_VIEW_SPAN_M, viewMaxE - viewMinE);
        double oldSpanN = Math.max(MIN_VIEW_SPAN_M, viewMaxN - viewMinN);
        double fracE = clamp((focusX - left) / (double) plotW, 0.0, 1.0);
        double fracN = clamp((bottom - focusY) / (double) plotH, 0.0, 1.0);
        double focusE = viewMinE + fracE * oldSpanE;
        double focusN = viewMinN + fracN * oldSpanN;

        double newSpanE = clamp(oldSpanE / scaleFactor, MIN_VIEW_SPAN_M, MAX_VIEW_SPAN_M);
        double newSpanN = clamp(oldSpanN / scaleFactor, MIN_VIEW_SPAN_M, MAX_VIEW_SPAN_M);

        viewMinE = focusE - fracE * newSpanE;
        viewMaxE = viewMinE + newSpanE;
        viewMinN = focusN - fracN * newSpanN;
        viewMaxN = viewMinN + newSpanN;
    }

    private void normalizeBounds(Bounds b) {
        if (b.maxE - b.minE < MIN_VIEW_SPAN_M) {
            double c = (b.minE + b.maxE) * 0.5;
            b.minE = c - MIN_VIEW_SPAN_M * 0.5;
            b.maxE = c + MIN_VIEW_SPAN_M * 0.5;
        }
        if (b.maxN - b.minN < MIN_VIEW_SPAN_M) {
            double c = (b.minN + b.maxN) * 0.5;
            b.minN = c - MIN_VIEW_SPAN_M * 0.5;
            b.maxN = c + MIN_VIEW_SPAN_M * 0.5;
        }
    }

    private void disallowParentIntercept(boolean disallow) {
        ViewParent p = getParent();
        if (p != null) p.requestDisallowInterceptTouchEvent(disallow);
    }

    private static double n(Double v) { return v == null ? Double.NaN : v; }

    private static double clamp(double v, double min, double max) {
        return Math.max(min, Math.min(max, v));
    }

    private static String formatSpan(double meters) {
        if (Double.isNaN(meters) || Double.isInfinite(meters)) return "--";
        if (meters >= 1000.0) return String.format(Locale.US, "%.2f km", meters / 1000.0);
        if (meters >= 10.0) return String.format(Locale.US, "%.0f m", meters);
        return String.format(Locale.US, "%.1f m", meters);
    }

    private static final class Bounds {
        double minE, maxE, minN, maxN;
    }
}

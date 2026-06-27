package it.videoispezioni.sonarmitebtx.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Vista "ecoscandaglio": bande colorate di profondità + traccia scorrevole.
 * Auto-range: la scala cresce automaticamente fino alla profondità osservata.
 */
public class DepthGraphView extends View {

    private static final int MAX_POINTS = 240;
    private final List<Float> points = new ArrayList<>();
    private Float currentDepth = null;
    private float maxDepthMeters = 5.0f;
    private boolean stale = false;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint gridPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tracePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dimPaint = new Paint();

    public DepthGraphView(Context c) { super(c); init(); }
    public DepthGraphView(Context c, AttributeSet a) { super(c, a); init(); }
    public DepthGraphView(Context c, AttributeSet a, int s) { super(c, a, s); init(); }

    private void init() {
        gridPaint.setColor(Color.argb(90, 255, 255, 255));
        gridPaint.setStrokeWidth(1f);

        textPaint.setColor(Color.WHITE);
        textPaint.setTextSize(24f);
        textPaint.setTextAlign(Paint.Align.LEFT);

        tracePaint.setColor(Color.rgb(20, 24, 30));
        tracePaint.setStrokeWidth(4f);
        tracePaint.setStyle(Paint.Style.STROKE);

        markerPaint.setColor(Color.rgb(10, 12, 16));
        markerPaint.setStrokeWidth(3f);
        markerPaint.setStyle(Paint.Style.STROKE);

        dimPaint.setColor(Color.argb(150, 13, 17, 23));
    }

    public void setStale(boolean s) {
        if (s != stale) { stale = s; invalidate(); }
    }

    public void addDepth(double depthMeters) {
        float v = (float) depthMeters;
        if (Float.isNaN(v) || Float.isInfinite(v) || v < 0) return;
        currentDepth = v;
        points.add(v);
        if (points.size() > MAX_POINTS) points.remove(0);
        // auto-range: scala a un valore "tondo" sopra il massimo osservato
        if (v > maxDepthMeters * 0.92f) {
            maxDepthMeters = niceCeil(v * 1.15f);
        }
        invalidate();
    }

    public void clear() {
        points.clear();
        currentDepth = null;
        maxDepthMeters = 5.0f;
        invalidate();
    }

    private static float niceCeil(float v) {
        if (v <= 5) return 5;
        if (v <= 10) return 10;
        if (v <= 20) return 20;
        if (v <= 50) return 50;
        if (v <= 100) return 100;
        return (float) (Math.ceil(v / 50.0) * 50.0);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        int labelW = 46;
        int left = labelW, right = w - labelW, top = 8, bottom = h - 8;
        int chartW = Math.max(1, right - left);
        int chartH = Math.max(1, bottom - top);

        drawBands(canvas, left, top, chartW, chartH);
        drawGrid(canvas, left, right, top, bottom, chartH);
        drawTrace(canvas, left, top, chartW, chartH);
        drawMarker(canvas, left, right, top, chartH);

        if (stale) canvas.drawRect(0, 0, w, h, dimPaint);
    }

    private void drawBands(Canvas canvas, int left, int top, int chartW, int chartH) {
        int[] colors = {
                Color.rgb(102, 255, 255), Color.rgb(85, 230, 255),
                Color.rgb(255, 255, 0), Color.rgb(255, 210, 0),
                Color.rgb(255, 173, 64), Color.rgb(255, 148, 148),
                Color.rgb(255, 104, 184), Color.rgb(255, 0, 204),
                Color.rgb(255, 0, 95), Color.rgb(235, 0, 40)
        };
        int bands = colors.length;
        for (int i = 0; i < bands; i++) {
            float y1 = top + (chartH * i / (float) bands);
            float y2 = top + (chartH * (i + 1) / (float) bands);
            fillPaint.setColor(colors[i]);
            fillPaint.setStyle(Paint.Style.FILL);
            canvas.drawRect(left, y1, left + chartW, y2, fillPaint);
        }
    }

    private void drawGrid(Canvas canvas, int left, int right, int top, int bottom, int chartH) {
        int step = (int) Math.max(1, Math.round(maxDepthMeters / 5f));
        for (int m = 0; m <= Math.round(maxDepthMeters); m += step) {
            float y = top + (m / maxDepthMeters) * chartH;
            canvas.drawLine(left, y, right, y, gridPaint);
            String label = String.format(Locale.US, "%d", m);
            canvas.drawText(label, 4, y + 8, textPaint);
            canvas.drawText(label, right + 6, y + 8, textPaint);
        }
        for (int i = 0; i <= 4; i++) {
            float x = left + (right - left) * i / 4f;
            canvas.drawLine(x, top, x, bottom, gridPaint);
        }
    }

    private void drawTrace(Canvas canvas, int left, int top, int chartW, int chartH) {
        if (points.size() < 2) return;
        Path path = new Path();
        for (int i = 0; i < points.size(); i++) {
            float x = left + (chartW * i / (float) (MAX_POINTS - 1));
            float clamped = Math.max(0f, Math.min(maxDepthMeters, points.get(i)));
            float y = top + (clamped / maxDepthMeters) * chartH;
            if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
        }
        canvas.drawPath(path, tracePaint);
    }

    private void drawMarker(Canvas canvas, int left, int right, int top, int chartH) {
        if (currentDepth == null) return;
        float clamped = Math.max(0f, Math.min(maxDepthMeters, currentDepth));
        float y = top + (clamped / maxDepthMeters) * chartH;
        float x = right - 60f;
        canvas.drawLine(x, y, right, y, markerPaint);
        canvas.drawLine(x, y - 48f, x, y, markerPaint);
    }
}

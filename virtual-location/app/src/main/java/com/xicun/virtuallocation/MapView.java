package com.xicun.virtuallocation;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** OpenStreetMap tile map: drag to pan, tap to set pin, +/- zoom. No Google API key bundled. */
public class MapView extends View {
    public interface Listener { void onPin(double lat, double lon); }

    public double centerLat = 39.9042, centerLon = 116.4074;
    public double pinLat = 39.9042, pinLon = 116.4074;
    public int zoom = 11;
    public double zoomF = 11;
    private ScaleGestureDetector scaleDetector;
    private boolean scaling;
    public Listener listener;
    public boolean dark = false;

    private final Map<String, Bitmap> cache = new HashMap<>();
    private final Set<String> loading = new HashSet<>();
    private final ExecutorService pool = Executors.newFixedThreadPool(4);
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float downX, downY, lastX, lastY;
    private long downTime;
    private boolean moved;

    public MapView(Context c) { super(c); setBackgroundColor(Color.rgb(232, 238, 232));
        scaleDetector = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override public boolean onScaleBegin(ScaleGestureDetector d) { scaling = true; moved = true; return true; }
            @Override public boolean onScale(ScaleGestureDetector d) {
                // keep the geo point under the pinch focus fixed
                double fx = d.getFocusX(), fy = d.getFocusY();
                double cx0 = lonToX(centerLon) + (fx - getWidth() / 2.0);
                double cy0 = latToY(centerLat) + (fy - getHeight() / 2.0);
                double lon0 = xToLon(cx0), lat0 = yToLat(cy0);
                zoomF = Math.max(2, Math.min(18, zoomF + Math.log(d.getScaleFactor()) / Math.log(2)));
                zoom = (int) Math.round(zoomF);
                double cx1 = lonToX(lon0) - (fx - getWidth() / 2.0);
                double cy1 = latToY(lat0) - (fy - getHeight() / 2.0);
                centerLon = xToLon(cx1);
                centerLat = Math.max(-85, Math.min(85, yToLat(cy1)));
                if (centerLon > 180) centerLon -= 360;
                if (centerLon < -180) centerLon += 360;
                invalidate();
                return true;
            }
            @Override public void onScaleEnd(ScaleGestureDetector d) { scaling = false; }
        });
    }

    public void setCenter(double lat, double lon, int z) {
        centerLat = lat; centerLon = lon; pinLat = lat; pinLon = lon;
        if (z > 0) { zoom = Math.max(2, Math.min(18, z)); zoomF = zoom; }
        invalidate();
    }
    public void zoomIn() { if (zoomF < 18) { zoomF = Math.min(18, Math.floor(zoomF) + 1); zoom = (int) Math.round(zoomF); invalidate(); } }
    public void zoomOut() { if (zoomF > 2) { zoomF = Math.max(2, Math.ceil(zoomF) - 1); zoom = (int) Math.round(zoomF); invalidate(); } }

    private double worldSize() { return 256.0 * Math.pow(2, zoomF); }
    private int tileZoom() { return Math.max(2, Math.min(18, (int) Math.round(zoomF))); }
    private double tileScale() { return Math.pow(2, zoomF - tileZoom()); }
    private double lonToX(double lon) { return (lon + 180.0) / 360.0 * worldSize(); }
    private double latToY(double lat) {
        double s = Math.sin(Math.toRadians(Math.max(-85.05, Math.min(85.05, lat))));
        return (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * worldSize();
    }
    private double xToLon(double x) { return x / worldSize() * 360.0 - 180.0; }
    private double yToLat(double y) {
        double n = Math.PI - 2 * Math.PI * y / worldSize();
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth(), h = getHeight();
        if (w == 0) return;
        double cx = lonToX(centerLon), cy = latToY(centerLat);
        double left = cx - w / 2.0, top = cy - h / 2.0;
        double ts = 256 * tileScale();
        int tz = tileZoom();
        int tx0 = (int) Math.floor(left / ts), tx1 = (int) Math.floor((left + w) / ts);
        int ty0 = (int) Math.floor(top / ts), ty1 = (int) Math.floor((top + h) / ts);
        int maxTile = (int) Math.pow(2, tz);
        paint.setColor(dark ? Color.rgb(35, 41, 54) : Color.rgb(232, 238, 232));
        canvas.drawRect(0, 0, w, h, paint);
        for (int tx = tx0; tx <= tx1; tx++) {
            for (int ty = ty0; ty <= ty1; ty++) {
                if (ty < 0 || ty >= maxTile) continue;
                int wrapTx = ((tx % maxTile) + maxTile) % maxTile;
                String key = tz + "/" + wrapTx + "/" + ty;
                Bitmap bmp = cache.get(key);
                float dx = (float) (tx * ts - left), dy = (float) (ty * ts - top);
                if (bmp != null) {
                    canvas.drawBitmap(bmp, null, new android.graphics.RectF(dx, dy, (float)(dx+ts), (float)(dy+ts)), null);
                } else {
                    paint.setColor(dark ? Color.rgb(46, 53, 71) : Color.rgb(220, 228, 220));
                    canvas.drawRect(dx, dy, (float)(dx + ts), (float)(dy + ts), paint);
                    loadTile(key, wrapTx, ty);
                }
            }
        }
        if (dark) { paint.setColor(Color.argb(70, 20, 26, 40)); canvas.drawRect(0, 0, w, h, paint); }
        // pin
        float px = (float) (lonToX(pinLon) - left), py = (float) (latToY(pinLat) - top);
        paint.setColor(Color.argb(60, 0, 0, 0));
        canvas.drawOval(px - 14, py - 5, px + 14, py + 5, paint);
        Path path = new Path();
        path.moveTo(px - 16, py - 34); path.lineTo(px + 16, py - 34); path.lineTo(px, py);
        path.close();
        paint.setColor(Color.rgb(255, 59, 48));
        canvas.drawPath(path, paint);
        canvas.drawCircle(px, py - 40, 20, paint);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(px, py - 40, 8, paint);
        // attribution
        paint.setColor(Color.argb(170, 255, 255, 255));
        canvas.drawRect(0, h - 22, 250, h, paint);
        paint.setColor(Color.DKGRAY); paint.setTextSize(15);
        canvas.drawText("© OpenStreetMap contributors", 6, h - 6, paint);
    }

    private void loadTile(String key, int tx, int ty) {
        synchronized (loading) { if (!loading.add(key)) return; }
        final int z = tileZoom();
        pool.execute(() -> {
            try {
                URL url = new URL("https://tile.openstreetmap.org/" + z + "/" + tx + "/" + ty + ".png");
                HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                conn.setRequestProperty("User-Agent", "VirtualLocation/1.1 (Android)");
                conn.setConnectTimeout(8000); conn.setReadTimeout(8000);
                try (InputStream in = conn.getInputStream()) {
                    Bitmap bmp = BitmapFactory.decodeStream(in);
                    if (bmp != null) {
                        synchronized (cache) {
                            if (cache.size() > 220) cache.clear();
                            cache.put(key, bmp);
                        }
                        postInvalidate();
                    }
                }
            } catch (Exception ignored) {
            } finally {
                synchronized (loading) { loading.remove(key); }
            }
        });
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        scaleDetector.onTouchEvent(e);
        if (e.getPointerCount() > 1 || scaling) { moved = true; lastX = e.getX(); lastY = e.getY(); return true; }
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX(); downY = lastY = e.getY();
                downTime = System.currentTimeMillis(); moved = false;
                return true;
            case MotionEvent.ACTION_MOVE: {
                float dx = e.getX() - lastX, dy = e.getY() - lastY;
                if (Math.abs(e.getX() - downX) + Math.abs(e.getY() - downY) > 14) moved = true;
                if (moved) {
                    double cx = lonToX(centerLon) - dx, cy = latToY(centerLat) - dy;
                    centerLon = xToLon(cx);
                    centerLat = Math.max(-85, Math.min(85, yToLat(cy)));
                    if (centerLon > 180) centerLon -= 360;
                    if (centerLon < -180) centerLon += 360;
                    invalidate();
                }
                lastX = e.getX(); lastY = e.getY();
                return true;
            }
            case MotionEvent.ACTION_UP:
                if (!moved && System.currentTimeMillis() - downTime < 400) {
                    double cx = lonToX(centerLon) + (e.getX() - getWidth() / 2.0);
                    double cy = latToY(centerLat) + (e.getY() - getHeight() / 2.0);
                    pinLon = xToLon(cx); pinLat = yToLat(cy);
                    if (pinLon > 180) pinLon -= 360;
                    if (pinLon < -180) pinLon += 360;
                    invalidate();
                    if (listener != null) listener.onPin(pinLat, pinLon);
                }
                performClick();
                return true;
        }
        return super.onTouchEvent(e);
    }
    @Override public boolean performClick() { super.performClick(); return true; }
}

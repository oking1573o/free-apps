package com.xicun.virtuallocation;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.location.Location;
import android.location.LocationManager;
import android.location.provider.ProviderProperties;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;

import androidx.core.app.NotificationCompat;

public class MockService extends Service {
    public static final String ACTION_START = "start";
    public static final String ACTION_STOP = "stop";
    public static volatile boolean running = false;
    public static volatile String lastError = "";
    private final Handler handler = new Handler(Looper.getMainLooper());
    private double lat, lon;
    private String placeName = "";
    private LocationManager lm;

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            pushLocation();
            handler.postDelayed(this, 1000);
        }
    };

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopMock();
            stopSelf();
            return START_NOT_STICKY;
        }
        if (intent != null) {
            lat = intent.getDoubleExtra("lat", lat);
            lon = intent.getDoubleExtra("lon", lon);
            placeName = intent.getStringExtra("name");
            if (placeName == null) placeName = "";
        }
        lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        startForeground(1, buildNotification());
        String err = setupProviders();
        if (err != null) {
            lastError = err;
            running = false;
            saveState(false);
            stopForeground(true);
            stopSelf();
            return START_NOT_STICKY;
        }
        lastError = "";
        running = true;
        saveState(true);
        handler.removeCallbacks(ticker);
        handler.post(ticker);
        return START_STICKY;
    }

    private void saveState(boolean on) {
        SharedPreferences sp = getSharedPreferences("vl", MODE_PRIVATE);
        sp.edit().putBoolean("running", on).putString("run_name", placeName)
                .putLong("run_lat", Double.doubleToLongBits(lat))
                .putLong("run_lon", Double.doubleToLongBits(lon)).apply();
    }

    private String setupProviders() {
        String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
        for (String p : providers) {
            try {
                try { lm.removeTestProvider(p); } catch (Exception ignored) {}
                if (Build.VERSION.SDK_INT >= 31) {
                    lm.addTestProvider(p, new ProviderProperties.Builder()
                            .setHasAltitudeSupport(true).setHasSpeedSupport(true)
                            .setHasBearingSupport(true).setPowerUsage(ProviderProperties.POWER_USAGE_LOW)
                            .setAccuracy(ProviderProperties.ACCURACY_FINE).build());
                } else {
                    lm.addTestProvider(p, false, false, false, false, true, true, true, 0, 5);
                }
                lm.setTestProviderEnabled(p, true);
            } catch (SecurityException e) {
                return "还没有把本应用选为模拟定位应用。请到 设置→开发者选项→选择模拟位置信息应用，选「虚拟定位」。";
            } catch (Exception e) {
                return "启动失败：" + e.getMessage();
            }
        }
        return null;
    }

    private void pushLocation() {
        if (lm == null) return;
        String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
        for (String p : providers) {
            try {
                Location loc = new Location(p);
                loc.setLatitude(lat);
                loc.setLongitude(lon);
                loc.setAltitude(10);
                loc.setAccuracy(5f);
                loc.setSpeed(0f);
                loc.setBearing(0f);
                loc.setTime(System.currentTimeMillis());
                loc.setElapsedRealtimeNanos(SystemClock.elapsedRealtimeNanos());
                lm.setTestProviderLocation(p, loc);
            } catch (Exception e) {
                lastError = "推送定位失败：" + e.getMessage();
            }
        }
    }

    private void stopMock() {
        handler.removeCallbacks(ticker);
        running = false;
        saveState(false);
        if (lm == null) lm = (LocationManager) getSystemService(Context.LOCATION_SERVICE);
        String[] providers = {LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER};
        for (String p : providers) {
            try { lm.setTestProviderEnabled(p, false); } catch (Exception ignored) {}
            try { lm.removeTestProvider(p); } catch (Exception ignored) {}
        }
        stopForeground(true);
    }

    @Override public void onDestroy() {
        // Swipe-away keeps service; only explicit stop ends mock. onDestroy from system: clean providers.
        handler.removeCallbacks(ticker);
        super.onDestroy();
    }

    private Notification buildNotification() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel("mock", "虚拟定位", NotificationManager.IMPORTANCE_LOW));
        }
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Intent stop = new Intent(this, MockService.class).setAction(ACTION_STOP);
        PendingIntent ps = PendingIntent.getService(this, 1, stop, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        String title = "虚拟定位中" + (placeName.isEmpty() ? "" : "：" + placeName);
        return new NotificationCompat.Builder(this, "mock")
                .setSmallIcon(android.R.drawable.ic_dialog_map)
                .setContentTitle(title)
                .setContentText(String.format(java.util.Locale.US, "%.6f, %.6f", lat, lon))
                .setContentIntent(pi).setOngoing(true)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", ps)
                .build();
    }
}

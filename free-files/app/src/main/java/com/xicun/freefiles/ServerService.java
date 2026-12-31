package com.xicun.freefiles;

import android.app.*;
import android.content.Intent;
import android.os.*;
import java.io.File;

/** Holds FTP / HTTP servers; stops everything when app is swiped away. */
public class ServerService extends Service {
    public static FtpServer ftp;
    public static HttpServer http;
    public static final int FTP_PORT = 2121;
    public static final int HTTP_PORT = 8080;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        File root = android.os.Environment.getExternalStorageDirectory();
        try {
            if ("START_FTP".equals(action)) {
                if (ftp == null || !ftp.isRunning()) { ftp = new FtpServer(FTP_PORT, root); ftp.start(); }
            } else if ("STOP_FTP".equals(action)) {
                if (ftp != null) ftp.stop(); ftp = null;
            } else if ("START_HTTP".equals(action)) {
                if (http == null || !http.isRunning()) { http = new HttpServer(HTTP_PORT, root); http.start(); }
            } else if ("STOP_HTTP".equals(action)) {
                if (http != null) http.stop(); http = null;
            }
        } catch (Exception e) {
            // surfaced in UI by checking isRunning
        }
        if ((ftp != null && ftp.isRunning()) || (http != null && http.isRunning())) {
            try { startForeground(1, buildNotification()); }
            catch (Throwable ignored) { /* server still runs; notification may be suppressed */ }
        } else {
            stopForeground(true); stopSelf();
        }
        return START_NOT_STICKY;
    }

    private Notification buildNotification() {
        String ch = "freefiles_server";
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            if (nm != null) nm.createNotificationChannel(
                new NotificationChannel(ch, "Free Files 共享服务", NotificationManager.IMPORTANCE_LOW));
        }
        String text = (ftp != null && ftp.isRunning() ? "FTP 运行中 " : "")
                    + (http != null && http.isRunning() ? "快传 HTTP 运行中" : "");
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder nb = Build.VERSION.SDK_INT >= 26
            ? new Notification.Builder(this, ch) : new Notification.Builder(this);
        return nb.setContentTitle("Free Files").setContentText(text.trim())
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentIntent(pi).setOngoing(true).build();
    }

    @Override public void onTaskRemoved(Intent rootIntent) {
        // Swipe-away truly closes: stop servers and service.
        if (ftp != null) ftp.stop(); ftp = null;
        if (http != null) http.stop(); http = null;
        stopForeground(true); stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override public void onDestroy() {
        if (ftp != null) ftp.stop(); ftp = null;
        if (http != null) http.stop(); http = null;
        super.onDestroy();
    }
}

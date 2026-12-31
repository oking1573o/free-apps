package com.xicun.freeconvert;

import android.app.*;
import android.content.*;
import android.os.*;
import androidx.core.app.NotificationCompat;

public class ConvertService extends Service {
    static final String CH = "convert";

    @Override public void onCreate() {
        super.onCreate();
        Engine.init(this);
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        if (Build.VERSION.SDK_INT >= 26) {
            nm.createNotificationChannel(new NotificationChannel(CH, "格式转换", NotificationManager.IMPORTANCE_LOW));
        }
        startForeground(1, build(this, "Free Convert 转换中"));
    }

    static Notification build(Context c, String text) {
        Intent i = new Intent(c, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(c, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(c, CH)
                .setContentTitle("Free Convert")
                .setContentText(text)
                .setSmallIcon(android.R.drawable.stat_sys_download)
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    public static void updateNotification(Context c) {
        if (c == null) return;
        int running = 0; String cur = null;
        synchronized (Engine.tasks) {
            for (Engine.Task t : Engine.tasks) {
                if ("转换中".equals(t.status) || "排队中".equals(t.status)
                        || (t.progress > 0 && t.progress < 100 && t.error == null && !"完成".equals(t.status) && !"已取消".equals(t.status))) {
                    running++; cur = t.title() + " " + t.progress + "%";
                }
            }
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(NOTIFICATION_SERVICE);
        if (running == 0) {
            nm.cancel(1);
            try { c.stopService(new Intent(c, ConvertService.class)); } catch (Exception ignored) {}
        } else {
            nm.notify(1, build(c, cur == null ? "转换中" : cur));
        }
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        updateNotification(this);
        return START_NOT_STICKY;
    }

    /** 滑掉关闭: 取消全部任务, 停服务 */
    @Override public void onTaskRemoved(Intent rootIntent) {
        Engine.cancelAll();
        stopForeground(true);
        stopSelf();
        super.onTaskRemoved(rootIntent);
    }

    @Override public IBinder onBind(Intent intent) { return null; }
}

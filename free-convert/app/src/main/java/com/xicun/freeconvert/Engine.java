package com.xicun.freeconvert;

import android.content.*;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;

import com.antonkarpenko.ffmpegkit.*;

import java.io.*;
import java.util.*;
import java.util.concurrent.*;

/** 转换任务引擎: 单队列顺序执行, 状态静态保存供界面刷新 */
public class Engine {
    public static final int CAT_DOC = 0, CAT_AUDIO = 1, CAT_VIDEO = 2;

    public static class Task {
        public long id = System.currentTimeMillis() + new Random().nextInt(1000);
        public int category;
        public File input;            // 缓存副本
        public String inputName;
        public String outFormat;      // txt/epub/docx/pdf/mp3/...
        public int audioKbps = 192;
        public int videoHeight = 0;   // 0 原画
        public int crf = 23;
        public int targetMB = 0;      // >0 按目标大小
        public volatile String status = "排队中";
        public volatile int progress = 0;
        public volatile String error = null;
        public volatile Uri outputUri = null;
        public volatile String outputName = null;
        public volatile long sessionId = -1;
        public volatile boolean cancelled = false;
        public String title() { return inputName + "  →  " + outFormat.toUpperCase(Locale.ROOT); }
    }

    public interface Listener { void onChanged(); }
    public static final List<Task> tasks = Collections.synchronizedList(new ArrayList<>());
    private static final ExecutorService exec = Executors.newSingleThreadExecutor();
    public static volatile Listener listener;
    private static Context appCtx;

    public static void init(Context c) { appCtx = c.getApplicationContext(); }
    private static volatile long lastNotif = 0;
    static void notifyChanged() {
        Listener l = listener; if (l != null) l.onChanged();
        long now = System.currentTimeMillis();
        if (appCtx != null && now - lastNotif > 2000) {
            lastNotif = now;
            try { ConvertService.updateNotification(appCtx); } catch (Exception ignored) {}
        }
    }

    public static void submit(Task t) {
        tasks.add(0, t);
        notifyChanged();
        try {
            Intent i = new Intent(appCtx, ConvertService.class);
            if (Build.VERSION.SDK_INT >= 26) appCtx.startForegroundService(i);
            else appCtx.startService(i);
        } catch (Exception ignored) {}
        exec.execute(() -> run(t));
    }

    public static void cancel(Task t) {
        t.cancelled = true;
        if (t.sessionId > 0) { try { FFmpegKit.cancel(t.sessionId); } catch (Exception ignored) {} }
        if ("排队中".equals(t.status)) { t.status = "已取消"; }
        notifyChanged();
    }

    public static void cancelAll() {
        synchronized (tasks) { for (Task t : tasks) cancel(t); }
        try { FFmpegKit.cancel(); } catch (Exception ignored) {}
    }

    private static void run(Task t) {
        if (t.cancelled) { t.status = "已取消"; notifyChanged(); return; }
        t.status = "转换中"; t.progress = 1; notifyChanged();
        File tmpOut = null;
        try {
            String base = t.inputName;
            int dot = base.lastIndexOf('.');
            if (dot > 0) base = base.substring(0, dot);
            t.outputName = base + "_converted." + t.outFormat;
            File dir = new File(appCtx.getCacheDir(), "out");
            dir.mkdirs();
            tmpOut = new File(dir, t.id + "_" + t.outputName);
            if (t.category == CAT_DOC) {
                String inExt = DocConvert.extOf(t.inputName);
                String text = DocConvert.readText(appCtx, t.input, inExt, (pct, msg) -> {
                    if (t.cancelled) throw new java.util.concurrent.CancellationException("已取消");
                    t.progress = Math.min(85, pct); t.status = msg; notifyChanged();
                });
                if (t.cancelled) throw new InterruptedException("已取消");
                DocConvert.writeText(appCtx, text, base, tmpOut, t.outFormat, (pct, msg) -> {
                    if (t.cancelled) throw new java.util.concurrent.CancellationException("已取消");
                    t.progress = Math.min(95, pct); t.status = msg; notifyChanged();
                });
            } else {
                runFfmpeg(t, tmpOut);
            }
            if (t.cancelled) throw new InterruptedException("已取消");
            if (!tmpOut.exists() || tmpOut.length() == 0) throw new IOException("转换没有生成文件");
            t.progress = 97; t.status = "保存到 Download/FreeConvert"; notifyChanged();
            t.outputUri = saveToDownloads(tmpOut, t.outputName, mimeOf(t.outFormat));
            t.progress = 100; t.status = "完成";
            saveHistory(t);
        } catch (InterruptedException e) {
            t.status = "已取消";
        } catch (Exception e) {
            if (t.cancelled) t.status = "已取消";
            else { t.status = "失败"; t.error = friendly(e); }
        } finally {
            if (tmpOut != null) tmpOut.delete();
            notifyChanged();
            ConvertService.updateNotification(appCtx);
        }
    }

    private static void runFfmpeg(Task t, File tmpOut) throws Exception {
        long durMs = durationMs(t.input);
        List<String> args = new ArrayList<>();
        args.add("-y"); args.add("-i"); args.add(t.input.getAbsolutePath());
        if (t.category == CAT_AUDIO) {
            args.addAll(Arrays.asList("-map", "0:a:0", "-vn"));
            switch (t.outFormat) {
                case "mp3": args.addAll(Arrays.asList("-c:a", "libmp3lame", "-b:a", t.audioKbps + "k")); break;
                case "flac": args.addAll(Arrays.asList("-c:a", "flac")); break;
                case "wav": args.addAll(Arrays.asList("-c:a", "pcm_s16le")); break;
                case "aac": case "m4a": args.addAll(Arrays.asList("-c:a", "aac", "-b:a", t.audioKbps + "k")); break;
                case "ogg": args.addAll(Arrays.asList("-c:a", "libvorbis", "-b:a", t.audioKbps + "k")); break;
                default: throw new IOException("不支持的音乐格式: " + t.outFormat);
            }
        } else {
            args.addAll(Arrays.asList("-map", "0:v:0", "-map", "0:a?"));
            if (t.videoHeight > 0) {
                args.add("-vf"); args.add("scale=-2:min(ih\\," + t.videoHeight + ")");
            } else {
                args.add("-vf"); args.add("scale=trunc(iw/2)*2:trunc(ih/2)*2");
            }
            boolean webm = t.outFormat.equals("webm");
            boolean avi = t.outFormat.equals("avi");
            if (webm) args.addAll(Arrays.asList("-c:v", "libvpx-vp9", "-deadline", "realtime", "-cpu-used", "5", "-c:a", "libopus", "-b:a", "128k"));
            else if (avi) args.addAll(Arrays.asList("-c:v", "mpeg4", "-c:a", "libmp3lame", "-b:a", "192k"));
            else args.addAll(Arrays.asList("-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "160k"));
            if (t.targetMB > 0 && durMs > 0) {
                long totalKbps = (long) (t.targetMB * 8.0 * 1024 / (durMs / 1000.0));
                long vKbps = Math.max(100, totalKbps - 160);
                args.addAll(Arrays.asList("-b:v", vKbps + "k", "-maxrate", vKbps + "k", "-bufsize", (vKbps * 2) + "k"));
                if (webm) args.addAll(Arrays.asList("-crf", "32"));
            } else if (webm) {
                args.addAll(Arrays.asList("-b:v", "0", "-crf", String.valueOf(Math.min(45, t.crf + 8))));
            } else if (avi) {
                args.addAll(Arrays.asList("-q:v", String.valueOf(Math.max(2, t.crf / 4))));
            } else {
                args.addAll(Arrays.asList("-crf", String.valueOf(t.crf)));
            }
            if (t.outFormat.equals("mp4") || t.outFormat.equals("mov")) {
                args.addAll(Arrays.asList("-movflags", "+faststart"));
            }
        }
        args.add(tmpOut.getAbsolutePath());

        CountDownLatch latch = new CountDownLatch(1);
        final String[] failLog = {null};
        FFmpegSession session = FFmpegKit.executeWithArgumentsAsync(
            args.toArray(new String[0]),
            s -> {
                ReturnCode rc = s.getReturnCode();
                if (ReturnCode.isCancel(rc)) t.cancelled = true;
                else if (!ReturnCode.isSuccess(rc)) {
                    String logs = s.getAllLogsAsString();
                    failLog[0] = tail(logs, 600);
                }
                latch.countDown();
            },
            log -> {},
            stats -> {
                if (durMs > 0) {
                    int pct = (int) Math.min(95, stats.getTime() * 100 / durMs);
                    if (pct > t.progress) { t.progress = pct; notifyChanged(); }
                }
            });
        t.sessionId = session.getSessionId();
        if (t.cancelled) FFmpegKit.cancel(t.sessionId);
        latch.await();
        t.sessionId = -1;
        if (t.cancelled) throw new InterruptedException("已取消");
        if (failLog[0] != null) throw new IOException("FFmpeg 转换失败，文件可能损坏或格式不支持。\n" + failLog[0]);
    }

    static long durationMs(File f) {
        MediaMetadataRetriever r = new MediaMetadataRetriever();
        try {
            r.setDataSource(f.getAbsolutePath());
            String d = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            return d == null ? 0 : Long.parseLong(d);
        } catch (Exception e) { return 0; }
        finally { try { r.release(); } catch (Exception ignored) {} }
    }

    static Uri saveToDownloads(File src, String name, String mime) throws Exception {
        if (Build.VERSION.SDK_INT >= 29) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, "Download/FreeConvert");
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri uri = appCtx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) throw new IOException("无法写入 Download 文件夹");
            try (InputStream is = new FileInputStream(src);
                 OutputStream os = appCtx.getContentResolver().openOutputStream(uri)) {
                copy(is, os);
            } catch (Exception e) {
                try { appCtx.getContentResolver().delete(uri, null, null); } catch (Exception ignored) {}
                throw e;
            }
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            appCtx.getContentResolver().update(uri, done, null, null);
            return uri;
        } else {
            File dir = new File(android.os.Environment.getExternalStoragePublicDirectory(
                    android.os.Environment.DIRECTORY_DOWNLOADS), "FreeConvert");
            dir.mkdirs();
            File dst = new File(dir, name);
            try (InputStream is = new FileInputStream(src); OutputStream os = new FileOutputStream(dst)) { copy(is, os); }
            return Uri.fromFile(dst);
        }
    }

    public static void copy(InputStream is, OutputStream os) throws Exception {
        byte[] buf = new byte[65536]; int n;
        while ((n = is.read(buf)) > 0) os.write(buf, 0, n);
    }

    public static String mimeOf(String ext) {
        switch (ext) {
            case "txt": return "text/plain";
            case "pdf": return "application/pdf";
            case "epub": return "application/epub+zip";
            case "docx": return "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "mp3": return "audio/mpeg";
            case "flac": return "audio/flac";
            case "wav": return "audio/wav";
            case "aac": return "audio/aac";
            case "m4a": return "audio/mp4";
            case "ogg": return "audio/ogg";
            case "mp4": return "video/mp4";
            case "mkv": return "video/x-matroska";
            case "mov": return "video/quicktime";
            case "webm": return "video/webm";
            case "avi": return "video/x-msvideo";
            default: return "application/octet-stream";
        }
    }

    static String tail(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(s.length() - n);
    }
    static String friendly(Exception e) {
        String m = e.getMessage();
        return m == null || m.isEmpty() ? e.getClass().getSimpleName() : m;
    }

    // ---------- 历史 ----------
    static void saveHistory(Task t) {
        SharedPreferences sp = appCtx.getSharedPreferences("history", Context.MODE_PRIVATE);
        String old = sp.getString("list", "");
        String line = t.outputName + "\t" + (t.outputUri == null ? "" : t.outputUri.toString())
                + "\t" + System.currentTimeMillis();
        String[] lines = old.isEmpty() ? new String[0] : old.split("\n");
        StringBuilder sb = new StringBuilder(line);
        for (int i = 0; i < Math.min(49, lines.length); i++) sb.append("\n").append(lines[i]);
        sp.edit().putString("list", sb.toString()).apply();
    }
    public static List<String[]> history(Context c) {
        String s = c.getSharedPreferences("history", Context.MODE_PRIVATE).getString("list", "");
        List<String[]> out = new ArrayList<>();
        if (!s.isEmpty()) for (String line : s.split("\n")) out.add(line.split("\t", -1));
        return out;
    }
    public static void clearHistory(Context c) {
        c.getSharedPreferences("history", Context.MODE_PRIVATE).edit().clear().apply();
    }
}

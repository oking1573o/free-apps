package com.xicun.freeconvert;

import android.app.AlertDialog;
import android.content.*;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.content.FileProvider;


import java.io.*;
import java.text.SimpleDateFormat;
import java.util.*;

public class MainActivity extends AppCompatActivity {
    static final int REQ_PICK = 42;
    LinearLayout root;
    ScrollView scrollView;
    boolean night;
    int bg, card, text, sub, accent = 0xFF8C3CE6, green = 0xFF34C759;

    int category = Engine.CAT_DOC;
    File pickedFile; String pickedName;
    String outFormat;
    int audioKbps = 192, videoHeight = 0, crf = 23, targetMB = 0;
    String screen = "home";
    long lastRefresh = 0;

    static final String[][] FORMATS = {
        {"txt", "epub", "docx", "pdf"},
        {"mp3", "flac", "wav", "aac", "m4a", "ogg"},
        {"mp4", "mkv", "mov", "webm", "avi"},
    };
    static final String[] CAT_NAMES = {"电子书 / 文档", "音乐", "视频"};
    static final String[] CAT_DESC = {
        "PDF · TXT · Word(docx) · EPUB 互转",
        "MP3 · FLAC · WAV · AAC · M4A · OGG 互转",
        "MP4 · MKV · MOV · WEBM · AVI 互转 + 压缩",
    };
    static final String[] CAT_BADGE = {"书", "乐", "影"};
    static final int[] CAT_COLOR = {0xFFFF7A1A, 0xFF34C759, 0xFF8C3CE6};

    @Override protected void onCreate(Bundle s) {
        applyThemePref();
        super.onCreate(s);
        Engine.init(this);
        night = (getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK)
                == Configuration.UI_MODE_NIGHT_YES;
        bg = night ? 0xFF232936 : 0xFFFFFFFF;
        card = night ? 0xFF2E3547 : 0xFFF2F2F7;
        text = night ? 0xFFFFFFFF : 0xFF111111;
        sub = night ? 0xFFA7B0C2 : 0xFF6E6E73;
        ScrollView sv = new ScrollView(this);
        scrollView = sv;
        sv.setBackgroundColor(bg);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(16), dp(16), dp(16), dp(32));
        sv.addView(root);
        setContentView(sv);
        Engine.listener = () -> runOnUiThread(() -> {
            long now = System.currentTimeMillis();
            if (now - lastRefresh < 700) return;
            lastRefresh = now;
            if (!isFinishing()) show(screen);
        });
        if (s != null) restoreState(s);
        show(screen);
    }

    @Override protected void onDestroy() { Engine.listener = null; super.onDestroy(); }

    void applyThemePref() {
        int m = getSharedPreferences("ui", MODE_PRIVATE).getInt("theme", 0); //0系统1白天2夜晚
        AppCompatDelegate.setDefaultNightMode(m == 1 ? AppCompatDelegate.MODE_NIGHT_NO
                : m == 2 ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density); }

    // ---------- 通用控件 ----------
    TextView tv(String s, float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    FrameLayout cardView() {
        FrameLayout c = new FrameLayout(this);
        GradientDrawable gd = new GradientDrawable();
        gd.setColor(card); gd.setCornerRadius(dp(16));
        c.setBackground(gd);
        c.setElevation(dp(1));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        c.setLayoutParams(lp);
        return c;
    }
    LinearLayout vbox(int pad) {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        return l;
    }
    Button btn(String s, boolean primary) {
        Button b = new Button(this);
        b.setText(s);
        b.setMinHeight(dp(48));
        b.setAllCaps(false);
        GradientDrawable gd = new GradientDrawable();
        gd.setCornerRadius(dp(12));
        gd.setColor(primary ? accent : (night ? 0xFF3A4258 : 0xFFE9E9EE));
        b.setBackground(gd);
        b.setElevation(0);
        b.setStateListAnimator(null);
        b.setTextColor(primary ? Color.WHITE : text);
        return b;
    }
    Button chip(String s, boolean selected) {
        Button b = btn(s, selected);
        b.setMinWidth(dp(72));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(48));
        lp.rightMargin = dp(8); lp.bottomMargin = dp(8);
        b.setLayoutParams(lp);
        return b;
    }
    LinearLayout chipRow() {
        // 简单流式: 用横向滚动避免挤压
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.HORIZONTAL);
        return l;
    }
    View chipScroll(LinearLayout row) {
        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.addView(row);
        return hs;
    }
    void header(String title, boolean back) {
        LinearLayout h = new LinearLayout(this);
        h.setOrientation(LinearLayout.HORIZONTAL);
        h.setGravity(Gravity.CENTER_VERTICAL);
        if (back) {
            Button b = btn("‹ 返回", false);
            b.setOnClickListener(v -> show("home"));
            h.addView(b);
        }
        TextView t = tv(title, 26, text, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
        lp.leftMargin = dp(8);
        t.setLayoutParams(lp);
        h.addView(t);
        Button gear = btn("设置", false);
        gear.setContentDescription("设置");
        gear.setMinWidth(dp(48));
        gear.setOnClickListener(v -> show("settings"));
        h.addView(gear);
        root.addView(h);
    }

    void show(String s) {
        boolean same = s.equals(screen);
        final int scrollY = (same && scrollView != null) ? scrollView.getScrollY() : 0;
        screen = s;
        root.removeAllViews();
        switch (s) {
            case "convert": showConvert(); break;
            case "settings": showSettings(); break;
            case "about": showAbout(); break;
            default: showHome();
        }
        if (scrollY > 0 && scrollView != null)
            scrollView.post(() -> scrollView.scrollTo(0, scrollY));
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("screen", screen);
        out.putInt("category", category);
        out.putString("outFormat", outFormat);
        out.putString("pickedName", pickedName);
        out.putString("pickedPath", pickedFile == null ? null : pickedFile.getAbsolutePath());
        out.putInt("audioKbps", audioKbps);
        out.putInt("videoHeight", videoHeight);
        out.putInt("crf", crf);
        out.putInt("targetMB", targetMB);
    }
    void restoreState(Bundle s) {
        screen = s.getString("screen", "home");
        category = s.getInt("category", Engine.CAT_DOC);
        outFormat = s.getString("outFormat", FORMATS[category][0]);
        pickedName = s.getString("pickedName");
        String pp = s.getString("pickedPath");
        if (pp != null && new File(pp).exists()) pickedFile = new File(pp); else pickedName = null;
        audioKbps = s.getInt("audioKbps", 192);
        videoHeight = s.getInt("videoHeight", 0);
        crf = s.getInt("crf", 23);
        targetMB = s.getInt("targetMB", 0);
    }

    // ---------- 首页 ----------
    void showHome() {
        header("Free Convert", false);
        root.addView(tv("格式转换 · 本地完成，不上传文件", 14, sub, false));
        for (int i = 0; i < 3; i++) {
            final int cat = i;
            FrameLayout c = cardView();
            LinearLayout l = vbox(16);
            LinearLayout titleRow = new LinearLayout(this);
            titleRow.setOrientation(LinearLayout.HORIZONTAL);
            titleRow.setGravity(Gravity.CENTER_VERTICAL);
            TextView badge = tv(CAT_BADGE[i], 17, Color.WHITE, true);
            badge.setGravity(Gravity.CENTER);
            GradientDrawable bgd = new GradientDrawable();
            bgd.setColor(CAT_COLOR[i]); bgd.setCornerRadius(dp(10));
            badge.setBackground(bgd);
            badge.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
            titleRow.addView(badge);
            TextView ct = tv(CAT_NAMES[i], 19, text, true);
            LinearLayout.LayoutParams ctlp = new LinearLayout.LayoutParams(-2, -2);
            ctlp.leftMargin = dp(12);
            ct.setLayoutParams(ctlp);
            titleRow.addView(ct);
            l.addView(titleRow);
            TextView d = tv(CAT_DESC[i], 14, sub, false);
            d.setPadding(0, dp(4), 0, dp(10));
            l.addView(d);
            Button b = btn("开始转换", true);
            b.setOnClickListener(v -> {
                category = cat; pickedFile = null; pickedName = null;
                outFormat = FORMATS[cat][0];
                show("convert");
            });
            l.addView(b);
            c.addView(l);
            root.addView(c);
        }
        addTaskList();
        addHistory();
    }

    // ---------- 转换页 ----------
    void showConvert() {
        header(CAT_NAMES[category], true);
        FrameLayout c1 = cardView();
        LinearLayout l1 = vbox(16);
        l1.addView(tv("1. 选择文件", 17, text, true));
        TextView sel = tv(pickedName == null ? "还没选文件" : pickedName
                + (pickedFile != null ? "（" + sizeStr(pickedFile.length()) + "）" : ""), 14, sub, false);
        sel.setPadding(0, dp(6), 0, dp(10));
        l1.addView(sel);
        Button pick = btn(pickedName == null ? "选择文件" : "重新选择", true);
        pick.setOnClickListener(v -> pickFile());
        l1.addView(pick);
        c1.addView(l1); root.addView(c1);

        FrameLayout c2 = cardView();
        LinearLayout l2 = vbox(16);
        l2.addView(tv("2. 转成什么格式", 17, text, true));
        LinearLayout row = chipRow();
        for (String f : FORMATS[category]) {
            Button ch = chip(f.toUpperCase(Locale.ROOT), f.equals(outFormat));
            ch.setOnClickListener(v -> { outFormat = f; show("convert"); });
            row.addView(ch);
        }
        l2.addView(chipScroll(row));
        if (category == Engine.CAT_DOC) {
            l2.addView(tv("说明：PDF 转出是提取文字（扫描图片版 PDF 无文字层，转不了）；转成 PDF/EPUB/DOCX 是按文字重新排版，原图片和复杂版式不保留。旧版 .doc 不支持，请先另存为 .docx。", 13, sub, false));
        }
        c2.addView(l2); root.addView(c2);

        if (category == Engine.CAT_AUDIO) {
            FrameLayout c = cardView(); LinearLayout l = vbox(16);
            l.addView(tv("3. 音质（码率）", 17, text, true));
            LinearLayout r = chipRow();
            for (int kb : new int[]{128, 192, 256, 320}) {
                Button ch = chip(kb + " kbps", audioKbps == kb);
                ch.setOnClickListener(v -> { audioKbps = kb; show("convert"); });
                r.addView(ch);
            }
            l.addView(chipScroll(r));
            l.addView(tv("FLAC / WAV 是无损格式，不受码率影响。", 13, sub, false));
            c.addView(l); root.addView(c);
        }
        if (category == Engine.CAT_VIDEO) {
            FrameLayout c = cardView(); LinearLayout l = vbox(16);
            l.addView(tv("3. 清晰度", 17, text, true));
            LinearLayout r = chipRow();
            String[] names = {"原画", "1080p", "720p", "480p", "360p"};
            int[] hs = {0, 1080, 720, 480, 360};
            for (int i = 0; i < names.length; i++) {
                final int h = hs[i];
                Button ch = chip(names[i], videoHeight == h);
                ch.setOnClickListener(v -> { videoHeight = h; show("convert"); });
                r.addView(ch);
            }
            l.addView(chipScroll(r));
            l.addView(tv("压缩质量", 15, text, true));
            LinearLayout r2 = chipRow();
            String[] qn = {"高清", "均衡", "压缩", "极小"};
            int[] qv = {18, 23, 28, 32};
            for (int i = 0; i < qn.length; i++) {
                final int q = qv[i];
                Button ch = chip(qn[i], crf == q && targetMB == 0);
                ch.setOnClickListener(v -> { crf = q; targetMB = 0; show("convert"); });
                r2.addView(ch);
            }
            l.addView(chipScroll(r2));
            l.addView(tv("或压到指定大小（选了就按大小压）", 15, text, true));
            LinearLayout r3 = chipRow();
            for (int mb : new int[]{0, 10, 25, 50, 100}) {
                Button ch = chip(mb == 0 ? "不限大小" : mb + " MB", targetMB == mb);
                ch.setOnClickListener(v -> { targetMB = mb; show("convert"); });
                r3.addView(ch);
            }
            l.addView(chipScroll(r3));
            l.addView(tv("WEBM 编码较慢；压到指定大小是估算，成品大小接近但不完全相等。只保留画面和声音，字幕轨不保留。同格式也可以选，用来压缩。", 13, sub, false));
            c.addView(l); root.addView(c);
        }

        Button start = btn("开始转换", true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(56));
        lp.topMargin = dp(16);
        start.setLayoutParams(lp);
        start.setOnClickListener(v -> startConvert());
        root.addView(start);
        addTaskList();
    }

    void pickFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        String[] mimes;
        if (category == Engine.CAT_DOC) mimes = new String[]{"application/pdf", "text/plain", "text/markdown",
                "application/epub+zip", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/octet-stream"};
        else if (category == Engine.CAT_AUDIO) mimes = new String[]{"audio/*", "application/octet-stream"};
        else mimes = new String[]{"video/*", "application/octet-stream", "application/x-matroska"};
        i.putExtra(Intent.EXTRA_MIME_TYPES, mimes);
        try { startActivityForResult(i, REQ_PICK); }
        catch (Exception e) { toast("打不开文件选择器"); }
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != REQ_PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        String name = queryName(uri);
        toast("正在读取文件…");
        new Thread(() -> {
            try {
                File dir = new File(getCacheDir(), "in"); dir.mkdirs();
                File dst = new File(dir, System.currentTimeMillis() + "_" + sanitize(name));
                try (InputStream is = getContentResolver().openInputStream(uri);
                     OutputStream os = new FileOutputStream(dst)) {
                    if (is == null) throw new IOException("读不到这个文件");
                    Engine.copy(is, os);
                }
                runOnUiThread(() -> { pickedFile = dst; pickedName = name; show("convert"); });
            } catch (Exception e) {
                runOnUiThread(() -> toast("读取失败：" + e.getMessage()));
            }
        }).start();
    }

    void startConvert() {
        if (pickedFile == null) { toast("先选文件"); return; }
        String inExt = DocConvert.extOf(pickedName);
        if (pickedFile.length() == 0) { toast("这个文件是空的"); return; }
        if (category == Engine.CAT_DOC) {
            if (inExt.equals(outFormat)) { toast("源格式和目标格式一样，不用转"); return; }
            if (!Arrays.asList("txt","epub","docx","pdf","md").contains(inExt)) {
                toast("电子书只支持 txt / epub / docx / pdf 源文件"); return;
            }
        } else if (category == Engine.CAT_AUDIO
                && !Arrays.asList("mp3","flac","wav","aac","m4a","ogg","opus","wma","amr","m4b").contains(inExt)) {
            toast("音乐只支持 mp3 / flac / wav / aac / m4a / ogg 源文件"); return;
        } else if (category == Engine.CAT_VIDEO
                && !Arrays.asList("mp4","mkv","mov","webm","avi","3gp","ts","flv","wmv","m4v","mpg","mpeg").contains(inExt)) {
            toast("视频只支持 mp4 / mkv / mov / webm / avi 等源文件"); return;
        }
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 7);
        } else if (Build.VERSION.SDK_INT < 29) {
            requestPermissions(new String[]{"android.permission.WRITE_EXTERNAL_STORAGE"}, 8);
        }
        Engine.Task t = new Engine.Task();
        t.category = category; t.input = pickedFile; t.inputName = pickedName;
        t.outFormat = outFormat; t.audioKbps = audioKbps;
        t.videoHeight = videoHeight; t.crf = crf; t.targetMB = targetMB;
        Engine.submit(t);
        toast("已加入转换，完成后在 Download/FreeConvert");
        show("convert");
    }

    // ---------- 任务 / 历史 ----------
    void addTaskList() {
        List<Engine.Task> list;
        synchronized (Engine.tasks) { list = new ArrayList<>(Engine.tasks); }
        if (list.isEmpty()) return;
        TextView h = tv("转换任务", 18, text, true);
        h.setPadding(0, dp(20), 0, 0);
        root.addView(h);
        for (Engine.Task t : list) {
            FrameLayout c = cardView();
            LinearLayout l = vbox(14);
            l.addView(tv(t.title(), 15, text, true));
            String st = t.status + ("完成".equals(t.status) ? " · 已存 Download/FreeConvert" : "")
                    + (t.error != null ? "\n" + t.error : "");
            l.addView(tv(st, 13, "失败".equals(t.status) ? 0xFFFF3B30 : sub, false));
            ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            pb.setMax(100); pb.setProgress(t.progress);
            l.addView(pb);
            LinearLayout row = new LinearLayout(this);
            boolean running = t.progress < 100 && t.error == null
                    && !"完成".equals(t.status) && !"已取消".equals(t.status) && !"失败".equals(t.status);
            if (running) {
                Button cancel = btn("取消", false);
                cancel.setOnClickListener(v -> { Engine.cancel(t); show(screen); });
                row.addView(cancel);
            }
            if ("完成".equals(t.status) && t.outputUri != null) {
                Button open = btn("打开", true);
                open.setOnClickListener(v -> openUri(t.outputUri, Engine.mimeOf(t.outFormat)));
                row.addView(open);
                Button share = btn("分享", false);
                share.setOnClickListener(v -> shareUri(t.outputUri, Engine.mimeOf(t.outFormat)));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                lp.leftMargin = dp(8); share.setLayoutParams(lp);
                row.addView(share);
            }
            if (row.getChildCount() > 0) l.addView(row);
            c.addView(l); root.addView(c);
        }
    }

    void addHistory() {
        List<String[]> hist = Engine.history(this);
        if (hist.isEmpty()) return;
        TextView h = tv("历史记录", 18, text, true);
        h.setPadding(0, dp(20), 0, 0);
        root.addView(h);
        FrameLayout c = cardView();
        LinearLayout l = vbox(8);
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        for (String[] row : hist) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPadding(dp(8), dp(8), dp(8), dp(8));
            TextView name = tv(row[0] + "\n" + (row.length > 2 ? fmt.format(new Date(parseLong(row[2]))) : ""), 14, text, false);
            name.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            r.addView(name);
            Button open = btn("打开", false);
            open.setOnClickListener(v -> {
                if (row.length > 1 && !row[1].isEmpty())
                    openUri(Uri.parse(row[1]), Engine.mimeOf(DocConvert.extOf(row[0])));
            });
            r.addView(open);
            l.addView(r);
        }
        c.addView(l); root.addView(c);
    }

    // ---------- 设置 / 关于 ----------
    void showSettings() {
        header("设置", true);
        FrameLayout c = cardView(); LinearLayout l = vbox(16);
        l.addView(tv("外观", 17, text, true));
        int cur = getSharedPreferences("ui", MODE_PRIVATE).getInt("theme", 0);
        String[] names = {"跟随系统", "白天", "夜晚"};
        LinearLayout row = chipRow();
        for (int i = 0; i < 3; i++) {
            final int m = i;
            Button ch = chip(names[i], cur == i);
            ch.setOnClickListener(v -> {
                getSharedPreferences("ui", MODE_PRIVATE).edit().putInt("theme", m).apply();
                applyThemePref(); recreate();
            });
            row.addView(ch);
        }
        l.addView(chipScroll(row));
        l.addView(tv("输出位置：Download/FreeConvert 文件夹", 14, sub, false));
        Button clear = btn("清空历史记录", false);
        clear.setOnClickListener(v -> { Engine.clearHistory(this); toast("已清空"); show("settings"); });
        l.addView(clear);
        Button about = btn("关于 Free Convert", false);
        about.setOnClickListener(v -> show("about"));
        l.addView(about);
        Button exit = btn("退出应用", false);
        exit.setOnClickListener(v -> { Engine.cancelAll(); finishAndRemoveTask(); });
        l.addView(exit);
        c.addView(l); root.addView(c);
    }

    void showAbout() {
        header("关于", true);
        FrameLayout c = cardView(); LinearLayout l = vbox(16);
        l.addView(tv("Free Convert 1.1", 20, text, true));
        l.addView(tv("本地格式转换工具，文件不上传、不收集信息、无广告。\n\n"
                + "电子书/文档：PDF、TXT、Word(docx)、EPUB 互转。PDF 转出为文字提取（扫描版无文字层转不了）；"
                + "转成 PDF/EPUB/DOCX 按文字重新排版，不保留原图片与复杂版式；旧版 .doc 不支持。\n\n"
                + "音乐：MP3、FLAC、WAV、AAC、M4A、OGG 互转（FFmpeg）。\n\n"
                + "视频：MP4、MKV、MOV、WEBM、AVI 互转，可选清晰度、压缩质量或目标大小（FFmpeg，WEBM 较慢）。\n\n"
                + "成品保存在 Download/FreeConvert。滑掉应用会取消正在进行的转换并完全关闭。", 14, sub, false));
        c.addView(l); root.addView(c);
    }

    // ---------- helpers ----------
    void openUri(Uri uri, String mime) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(i);
        } catch (Exception e) { toast("没有能打开这个文件的应用"); }
    }
    void shareUri(Uri uri, String mime) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享文件"));
        } catch (Exception e) { toast("分享失败"); }
    }
    String queryName(Uri uri) {
        try (Cursor cur = getContentResolver().query(uri, null, null, null, null)) {
            if (cur != null && cur.moveToFirst()) {
                int idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0 && cur.getString(idx) != null) return cur.getString(idx);
            }
        } catch (Exception ignored) {}
        String s = uri.getLastPathSegment();
        return s == null ? "file" : s;
    }
    static String sanitize(String n) { return n.replaceAll("[\\\\/:*?\"<>|]", "_"); }
    static long parseLong(String s) { try { return Long.parseLong(s); } catch (Exception e) { return 0; } }
    static String sizeStr(long b) {
        if (b < 1024) return b + " B";
        if (b < 1024 * 1024) return String.format(Locale.ROOT, "%.1f KB", b / 1024.0);
        return String.format(Locale.ROOT, "%.1f MB", b / 1024.0 / 1024);
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override public void onBackPressed() {
        if (!"home".equals(screen)) show("home");
        else super.onBackPressed();
    }
}

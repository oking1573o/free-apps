package com.xicun.freefiles;

import android.Manifest;
import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.*;
import android.net.Uri;
import android.os.*;
import android.provider.*;
import android.text.*;
import android.view.*;
import android.webkit.MimeTypeMap;
import androidx.appcompat.app.AppCompatActivity;
import android.widget.*;
import java.io.*;
import java.net.*;
import java.text.SimpleDateFormat;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;

public class MainActivity extends AppCompatActivity {
    SharedPreferences prefs;
    boolean night, gridMode, multiMode, clipCut;
    File currentDir;
    List<File> shownFiles = new ArrayList<>();
    List<File> clipboard = new ArrayList<>();
    Set<String> selected = new HashSet<>();
    String screen = "home"; // home, browser, virtual, apps, trash, cleanup, server, settings
    String virtualTitle = "";
    FileAdapter adapter;
    AbsListView recycler;
    TextView multiBar;
    final Map<String,Integer> countCache = new HashMap<>();
    final SimpleDateFormat dateFmt = new SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA);
    final ExecutorService bg = Executors.newSingleThreadExecutor();
    final Handler ui = new Handler(Looper.getMainLooper());

    // colors
    int cBg() { return night ? 0xFF232936 : 0xFFF2F2F7; }
    int cCard() { return night ? 0xFF2E3547 : 0xFFFFFFFF; }
    int cText() { return night ? 0xFFFFFFFF : 0xFF111111; }
    int cSub() { return night ? 0xFFA8B0C2 : 0xFF6E6E73; }
    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    File rootDir() { return Environment.getExternalStorageDirectory(); }

    @Override protected void onCreate(Bundle b) {
        installCrashLog();
        super.onCreate(b);
        try {
            prefs = getSharedPreferences("freefiles", MODE_PRIVATE);
            night = prefs.getBoolean("night", false);
            gridMode = prefs.getBoolean("grid", false);
        } catch (Throwable ignored) {}
        try { currentDir = rootDir(); } catch (Throwable t) { currentDir = getFilesDir(); }
        try { showHome(); } catch (Throwable t) { writeCrash(t); showFallbackHome(t); }
        try { requestMediaPerms(); } catch (Throwable ignored) {}
        try {
            if (!hasAllFiles() && prefs != null && !prefs.getBoolean("hintShown", false)) {
                prefs.edit().putBoolean("hintShown", true).apply();
                ui.postDelayed(() -> toast("点主页上方提示可开启全部文件访问，管理更完整"), 800);
            }
        } catch (Throwable ignored) {}
    }
    void installCrashLog() {
        final Thread.UncaughtExceptionHandler prev = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((th, e) -> {
            writeCrash(e);
            if (prev != null) prev.uncaughtException(th, e);
        });
    }
    void writeCrash(Throwable e) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append(new java.util.Date()).append("\n");
            java.io.StringWriter sw = new java.io.StringWriter();
            e.printStackTrace(new java.io.PrintWriter(sw));
            sb.append(sw);
            File[] dirs = { new File(Environment.getExternalStorageDirectory(), "Download"),
                            getExternalFilesDir(null), getFilesDir() };
            for (File d : dirs) {
                if (d == null) continue;
                try { d.mkdirs();
                    try (FileWriter w = new FileWriter(new File(d, "FreeFiles-crash.txt"), true)) {
                        w.write(sb.toString()); w.write("\n---\n");
                    }
                } catch (Throwable ignored) {}
            }
        } catch (Throwable ignored) {}
    }
    void showFallbackHome(Throwable t) {
        try {
            LinearLayout root = new LinearLayout(this);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setPadding(dp(24), dp(48), dp(24), dp(24));
            root.setBackgroundColor(cBg());
            root.addView(tv("Free Files", 30, cText(), true));
            root.addView(tv("主页加载遇到问题，已记录到 Download/FreeFiles-crash.txt\n" + t, 15, cSub(), false));
            Button retry = pillBtn("重新打开主页", 0xFF0A84FF, 0xFFFFFFFF);
            retry.setOnClickListener(v -> { try { showHome(); } catch (Throwable e2) { writeCrash(e2); } });
            root.addView(retry);
            setContentView(root);
        } catch (Throwable ignored) {}
    }

    @Override protected void onResume() {
        super.onResume();
        try {
            if (screen.equals("browser") || screen.equals("virtual")) refreshList();
        } catch (Throwable t) { writeCrash(t); }
    }

    // ---------- permissions ----------
    boolean hasAllFiles() {
        if (Build.VERSION.SDK_INT >= 30) return Environment.isExternalStorageManager();
        return checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE)
                == PackageManager.PERMISSION_GRANTED;
    }
    void requestMediaPerms() {
        List<String> ps = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            ps.add(Manifest.permission.READ_MEDIA_IMAGES);
            ps.add(Manifest.permission.READ_MEDIA_VIDEO);
            ps.add(Manifest.permission.READ_MEDIA_AUDIO);
        } else {
            ps.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            if (Build.VERSION.SDK_INT <= 29) ps.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
        }
        ps.removeIf(p -> checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED);
        if (!ps.isEmpty()) requestPermissions(ps.toArray(new String[0]), 1);
    }
    void requestNotifPerm() {
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                   != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
    }
    void requestAllFiles() {
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                try { startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)); }
                catch (Exception ignored) { toast("请在系统设置里开启全部文件访问"); }
            }
        } else requestMediaPerms();
    }

    // ---------- UI helpers ----------
    TextView tv(String s, int sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(sp); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    GradientDrawable round(int color, int radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radiusDp));
        return g;
    }
    LinearLayout card() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackground(round(cCard(), 20));
        l.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(14), dp(6), dp(14), dp(6));
        l.setLayoutParams(lp);
        return l;
    }
    /** Hand-drawn icon view (folder/image/file/search) - no emoji glyphs. */
    class GlyphView extends TextView {
        final String kind;
        GlyphView(String kind) { super(MainActivity.this); this.kind = kind; }
        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            p.setColor(getCurrentTextColor());
            float u = Math.min(w, h);
            if (kind.equals("@folder")) {
                float l = w/2-u*0.30f, r = w/2+u*0.30f, t = h/2-u*0.20f, b = h/2+u*0.24f;
                Path path = new Path();
                path.moveTo(l, b); path.lineTo(l, t); path.lineTo(l+u*0.22f, t);
                path.lineTo(l+u*0.30f, t+u*0.09f); path.lineTo(r, t+u*0.09f);
                path.lineTo(r, b); path.close();
                canvas.drawPath(path, p);
            } else if (kind.equals("@image")) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(u*0.055f);
                RectF rect = new RectF(w/2-u*0.28f, h/2-u*0.24f, w/2+u*0.28f, h/2+u*0.24f);
                canvas.drawRoundRect(rect, u*0.05f, u*0.05f, p);
                p.setStyle(Paint.Style.FILL);
                canvas.drawCircle(w/2-u*0.13f, h/2-u*0.09f, u*0.055f, p);
                Path m = new Path();
                m.moveTo(w/2-u*0.28f, h/2+u*0.24f); m.lineTo(w/2-u*0.05f, h/2-u*0.02f);
                m.lineTo(w/2+u*0.08f, h/2+u*0.10f); m.lineTo(w/2+u*0.17f, h/2+u*0.02f);
                m.lineTo(w/2+u*0.28f, h/2+u*0.24f); m.close();
                canvas.drawPath(m, p);
            } else if (kind.equals("@file")) {
                float l = w/2-u*0.19f, r = w/2+u*0.19f, t = h/2-u*0.27f, b = h/2+u*0.27f;
                Path path = new Path();
                path.moveTo(l, t); path.lineTo(r-u*0.13f, t); path.lineTo(r, t+u*0.13f);
                path.lineTo(r, b); path.lineTo(l, b); path.close();
                canvas.drawPath(path, p);
            } else if (kind.equals("@search")) {
                p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(u*0.07f);
                p.setStrokeCap(Paint.Cap.ROUND);
                canvas.drawCircle(w/2-u*0.06f, h/2-u*0.06f, u*0.19f, p);
                canvas.drawLine(w/2+u*0.08f, h/2+u*0.08f, w/2+u*0.24f, h/2+u*0.24f, p);
            }
        }
    }
    /** iOS-style rounded-square icon tile with white symbol. */
    TextView tile(String symbol, int color, int sizeDp) {
        TextView t = symbol.startsWith("@") ? new GlyphView(symbol) : new TextView(this);
        t.setText(symbol.startsWith("@") ? "" : symbol); t.setTextColor(0xFFFFFFFF);
        t.setTextSize(sizeDp * 0.42f); t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        GradientDrawable g = new GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            new int[]{lighten(color), color});
        g.setCornerRadius(dp((int)(sizeDp * 0.28)));
        t.setBackground(g);
        t.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return t;
    }
    int lighten(int c) {
        int r = Math.min(255, Color.red(c) + 45), g = Math.min(255, Color.green(c) + 45),
            b = Math.min(255, Color.blue(c) + 45);
        return Color.rgb(r, g, b);
    }
    Button pillBtn(String s, int bg, int fg) {
        Button btn = new Button(this);
        btn.setText(s); btn.setTextColor(fg); btn.setTextSize(15);
        btn.setAllCaps(false); btn.setBackground(round(bg, 14));
        btn.setMinHeight(dp(48)); btn.setPadding(dp(16), dp(8), dp(16), dp(8));
        return btn;
    }
    TextView roundBtn(String symbol) {
        TextView t = symbol.startsWith("@") ? new GlyphView(symbol) : new TextView(this);
        t.setText(symbol.startsWith("@") ? "" : symbol); t.setTextSize(19); t.setGravity(Gravity.CENTER);
        t.setTextColor(cText());
        t.setBackground(round(night ? 0xFF3A4258 : 0xFFE9E9EE, 24));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(48), dp(48));
        lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    LinearLayout topBar(String title, boolean showBack) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(10), dp(10), dp(10), dp(6));
        if (showBack) {
            TextView back = roundBtn("‹"); back.setTextSize(28);
            back.setOnClickListener(v -> onBackPressed());
            bar.addView(back);
        }
        TextView t = tv(title, 24, cText(), true);
        t.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        t.setPadding(dp(6), 0, 0, 0);
        bar.addView(t);
        TextView moon = roundBtn(night ? "☀" : "☾");
        moon.setOnClickListener(v -> toggleNight());
        TextView search = roundBtn("@search"); 
        search.setOnClickListener(v -> searchDialog());
        TextView grid = roundBtn(gridMode ? "☰" : "▦");
        grid.setOnClickListener(v -> { gridMode = !gridMode;
            prefs.edit().putBoolean("grid", gridMode).apply(); reopen(); });
        TextView menu = roundBtn("⋯"); menu.setTextSize(24);
        menu.setOnClickListener(v -> mainMenu());
        bar.addView(moon); bar.addView(search); bar.addView(grid); bar.addView(menu);
        return bar;
    }
    void applyBars() {
        try {
            boolean home = screen.equals("home");
            int bar = home ? 0xFF2B5EA7 : cBg();
            getWindow().setStatusBarColor(bar);
            getWindow().setNavigationBarColor(cBg());
            if (Build.VERSION.SDK_INT >= 23) {
                int flags = getWindow().getDecorView().getSystemUiVisibility();
                if (!home && !night) flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    if (!night) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                    else flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                getWindow().getDecorView().setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }
    void toggleNight() {
        night = !night;
        prefs.edit().putBoolean("night", night).apply();
        reopen();
    }
    void reopen() {
        switch (screen) {
            case "browser": showBrowser(currentDir); break;
            case "virtual": showVirtual(virtualTitle, shownFiles); break;
            case "apps": showApps(); break;
            case "trash": showTrash(); break;
            case "cleanup": showCleanup(); break;
            case "server": showServer(); break;
            case "settings": showSettings(); break;
            default: showHome();
        }
    }
    void mainMenu() {
        String[] items = {"设置", "关于 Free Files", "新建文件夹", "开启全部文件访问",
                night ? "☀ 白天模式" : "☾ 夜晚模式", "退出"};
        new AlertDialog.Builder(this).setTitle("Free Files")
            .setItems(items, (d, w) -> {
                switch (w) {
                    case 0: showSettings(); break;
                    case 1: aboutDialog(); break;
                    case 2: newFolderDialog(); break;
                    case 3: requestAllFiles(); break;
                    case 4: toggleNight(); break;
                    case 5: stopServers(); finishAndRemoveTask(); break;
                }
            }).show();
    }
    void stopServers() {
        Intent i = new Intent(this, ServerService.class);
        i.setAction("STOP_FTP"); startService(i);
        Intent j = new Intent(this, ServerService.class);
        j.setAction("STOP_HTTP"); startService(j);
    }
    void aboutDialog() {
        new AlertDialog.Builder(this).setTitle("关于 Free Files")
            .setMessage("Free Files 1.4\n\n干净无广告 · 无升级弹窗 · 无会员\n\n"
                + "iOS 风格文件管理器：本地与 U 盘浏览、分类、搜索、多选复制/剪切/压缩、"
                + "回收站、应用管理、清理、局域网快传（HTTP）与 FTP 共享。\n\n"
                + "所有文件操作都在本机完成，不收集任何信息。")
            .setPositiveButton("好", null).show();
    }

    // ---------- HOME ----------
    void showHome() {
        screen = "home"; multiMode = false; selected.clear();
        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(cBg());
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        sv.addView(root);

        // Banner edge-to-edge (左右到顶贴边)
        FrameLayout banner = new FrameLayout(this);
        banner.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(190)));
        banner.addView(new BannerView(this), new FrameLayout.LayoutParams(-1, -1));
        LinearLayout bTop = new LinearLayout(this);
        bTop.setOrientation(LinearLayout.HORIZONTAL);
        bTop.setGravity(Gravity.CENTER_VERTICAL);
        bTop.setPadding(dp(16), dp(14), dp(12), 0);
        LinearLayout titles = new LinearLayout(this);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        titles.addView(tv("Free Files", 30, 0xFFFFFFFF, true));
        titles.addView(tv("让文件管理更简单", 14, 0xE6FFFFFF, false));
        bTop.addView(titles);
        TextView moon = roundBtn(night ? "☀" : "☾");
        moon.setBackground(round(0x66FFFFFF, 24)); moon.setTextColor(0xFFFFFFFF);
        moon.setOnClickListener(v -> toggleNight());
        TextView search = roundBtn("@search"); 
        search.setBackground(round(0x66FFFFFF, 24));
        search.setOnClickListener(v -> searchDialog());
        TextView grid = roundBtn(gridMode ? "☰" : "▦");
        grid.setBackground(round(0x66FFFFFF, 24)); grid.setTextColor(0xFFFFFFFF);
        grid.setOnClickListener(v -> { gridMode = !gridMode;
            prefs.edit().putBoolean("grid", gridMode).apply(); showHome(); });
        TextView menu = roundBtn("⋯"); menu.setTextSize(24);
        menu.setBackground(round(0x66FFFFFF, 24)); menu.setTextColor(0xFFFFFFFF);
        menu.setOnClickListener(v -> mainMenu());
        bTop.addView(moon); bTop.addView(search); bTop.addView(grid); bTop.addView(menu);
        banner.addView(bTop, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));
        root.addView(banner);

        if (!hasAllFiles()) {
            LinearLayout warn = card();
            warn.setBackground(round(night ? 0xFF4A3A1F : 0xFFFFF3D6, 20));
            warn.addView(tv("还没开启全部文件访问", 16, cText(), true));
            warn.addView(tv("开启后才能完整管理内部存储与 U 盘文件。点这里去开启。", 13, cSub(), false));
            warn.setOnClickListener(v -> requestAllFiles());
            root.addView(warn);
        }

        // path row
        LinearLayout pathRow = new LinearLayout(this);
        pathRow.setOrientation(LinearLayout.HORIZONTAL);
        pathRow.setGravity(Gravity.CENTER_VERTICAL);
        pathRow.setPadding(dp(14), dp(10), dp(14), dp(2));
        Button homeBtn = pillBtn("⌂ 主页", 0xFF0E7A4D, 0xFFFFFFFF);
        homeBtn.setOnClickListener(v -> showHome());
        pathRow.addView(homeBtn);
        TextView path = tv("  路径  " + rootDir().getAbsolutePath(), 13, cSub(), false);
        path.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        path.setSingleLine(true); path.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        pathRow.addView(path);
        Button input = pillBtn("输入", 0xFF0E7A4D, 0xFFFFFFFF);
        input.setOnClickListener(v -> inputPathDialog());
        pathRow.addView(input);
        root.addView(pathRow);

        // storage card
        LinearLayout storage = card();
        long[] st = storageStats(rootDir());
        LinearLayout sRow = new LinearLayout(this);
        sRow.setOrientation(LinearLayout.HORIZONTAL); sRow.setGravity(Gravity.CENTER_VERTICAL);
        sRow.addView(tile("▣", 0xFF34C759, 52));
        LinearLayout sTxt = new LinearLayout(this);
        sTxt.setOrientation(LinearLayout.VERTICAL);
        sTxt.setPadding(dp(12), 0, 0, 0);
        sTxt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        sTxt.addView(tv("内部存储", 18, cText(), true));
        sTxt.addView(tv("已用 " + fmtSize(st[1]) + " / 共 " + fmtSize(st[0])
                + "，可用 " + fmtSize(st[2]), 13, cSub(), false));
        sRow.addView(sTxt);
        storage.addView(sRow);
        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setMax(1000);
        pb.setProgress(st[0] > 0 ? (int) (st[1] * 1000 / st[0]) : 0);
        LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(-1, dp(8));
        pblp.setMargins(0, dp(12), 0, dp(2));
        pb.setLayoutParams(pblp);
        storage.addView(pb);
        storage.setOnClickListener(v -> showBrowser(rootDir()));
        root.addView(storage);

        // USB card
        LinearLayout usb = card();
        List<File> vols = removableVolumes();
        LinearLayout uRow = new LinearLayout(this);
        uRow.setOrientation(LinearLayout.HORIZONTAL); uRow.setGravity(Gravity.CENTER_VERTICAL);
        uRow.addView(tile("⇪", 0xFF0A84FF, 52));
        LinearLayout uTxt = new LinearLayout(this);
        uTxt.setOrientation(LinearLayout.VERTICAL);
        uTxt.setPadding(dp(12), 0, 0, 0);
        uTxt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        uTxt.addView(tv("U 盘 / 外部存储", 18, cText(), true));
        uTxt.addView(tv(vols.isEmpty() ? "未检测到，插上 U 盘后自动显示 · 点这里刷新"
                : "已检测到 " + vols.size() + " 个外部存储，点开浏览", 13, cSub(), false));
        uRow.addView(uTxt);
        uRow.addView(tv("›", 22, cSub(), false));
        usb.addView(uRow);
        usb.setOnClickListener(v -> {
            List<File> v2 = removableVolumes();
            if (v2.isEmpty()) { toast("未检测到 U 盘，已刷新"); showHome(); }
            else if (v2.size() == 1) showBrowser(v2.get(0));
            else {
                String[] names = new String[v2.size()];
                for (int i = 0; i < v2.size(); i++) names[i] = v2.get(i).getAbsolutePath();
                new AlertDialog.Builder(this).setTitle("外部存储")
                    .setItems(names, (d, w) -> showBrowser(v2.get(w))).show();
            }
        });
        root.addView(usb);

        // categories
        LinearLayout cat = card();
        cat.addView(tv("分类", 18, cText(), true));
        String[][] cats = {
            {"@image", "图片", "34C759"}, {"▶", "视频", "FF3B5C"},
            {"♪", "音频", "AF52DE"}, {"▤", "文档", "0A84FF"},
            {"▦", "压缩包", "FF9500"}, {"⬢", "安装包", "30B0C7"},
            {"⬇", "下载", "0A84FF"}, {"◷", "最近", "8E8E93"}};
        for (int r = 0; r < 2; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setPadding(0, dp(10), 0, 0);
            for (int c = 0; c < 4; c++) {
                String[] item = cats[r * 4 + c];
                LinearLayout cell = new LinearLayout(this);
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER);
                cell.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                cell.setPadding(0, dp(4), 0, dp(4));
                cell.addView(tile(item[0], (int) Long.parseLong("FF" + item[2], 16), 54));
                TextView label = tv(item[1], 14, cText(), false);
                label.setPadding(0, dp(6), 0, 0);
                cell.addView(label);
                final String name = item[1];
                cell.setOnClickListener(v -> openCategory(name));
                row.addView(cell);
            }
            cat.addView(row);
        }
        root.addView(cat);

        // common locations
        LinearLayout common = card();
        common.addView(tv("常用位置", 18, cText(), true));
        addLocRow(common, "▣", 0xFF34C759, "内部存储根目录", rootDir());
        addLocRow(common, "⬇", 0xFF0A84FF, "Download 下载文件夹",
                new File(rootDir(), "Download"));
        File museDir = new File(rootDir(), "Download/muse");
        if (museDir.exists()) addLocRow(common, "★", 0xFFFF9500, "Download/muse", museDir);
        addLocRow(common, "◎", 0xFFFF3B5C, "DCIM 相机", new File(rootDir(), "DCIM"));
        root.addView(common);

        // toolbox
        LinearLayout tools = card();
        tools.addView(tv("工具箱", 18, cText(), true));
        String[][] toolItems = {
            {"➤", "快传", "34C759"}, {"▦", "应用管理", "0A84FF"},
            {"✦", "清理", "FF9500"}, {"♻", "回收站", "AF52DE"},
            {"⇅", "FTP共享", "30B0C7"}};
        LinearLayout tRow = new LinearLayout(this);
        tRow.setOrientation(LinearLayout.HORIZONTAL);
        tRow.setPadding(0, dp(10), 0, 0);
        for (String[] item : toolItems) {
            LinearLayout cell = new LinearLayout(this);
            cell.setOrientation(LinearLayout.VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            cell.setPadding(0, dp(4), 0, dp(4));
            cell.addView(tile(item[0], (int) Long.parseLong("FF" + item[2], 16), 50));
            TextView label = tv(item[1], 13, cText(), false);
            label.setPadding(0, dp(6), 0, 0);
            cell.addView(label);
            final String name = item[1];
            cell.setOnClickListener(v -> openTool(name));
            tRow.addView(cell);
        }
        tools.addView(tRow);
        root.addView(tools);

        TextView footer = tv("干净无广告 · 无升级弹窗 · 无会员", 12, cSub(), false);
        footer.setGravity(Gravity.CENTER);
        footer.setPadding(0, dp(14), 0, dp(4));
        root.addView(footer);
        TextView hint = tv("长按文件直接出菜单：复制/剪切/重命名/删除 · 无广告无弹窗", 12, cSub(), false);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(dp(16), 0, dp(16), dp(24));
        root.addView(hint);

        setContentView(sv);
        applyBars();
    }

    void addLocRow(LinearLayout parent, String sym, int color, String name, File dir) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, dp(2));
        row.setMinimumHeight(dp(56));
        row.addView(tile(sym, color, 46));
        LinearLayout txt = new LinearLayout(this);
        txt.setOrientation(LinearLayout.VERTICAL);
        txt.setPadding(dp(12), 0, 0, 0);
        txt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        txt.addView(tv(name, 16, cText(), false));
        txt.addView(tv(dir.getAbsolutePath(), 12, cSub(), false));
        row.addView(txt);
        row.addView(tv("›", 22, cSub(), false));
        row.setOnClickListener(v -> {
            if (dir.exists()) showBrowser(dir);
            else toast("这个位置还不存在：" + dir.getAbsolutePath());
        });
        parent.addView(row);
    }

    void openTool(String name) {
        switch (name) {
            case "快传": showServer(); break;
            case "FTP共享": showServer(); break;
            case "应用管理": showApps(); break;
            case "清理": showCleanup(); break;
            case "回收站": showTrash(); break;
        }
    }

    long[] storageStats(File f) {
        try {
            StatFs sf = new StatFs(f.getAbsolutePath());
            long total = sf.getTotalBytes(), free = sf.getAvailableBytes();
            return new long[]{total, total - free, free};
        } catch (Exception e) { return new long[]{0, 0, 0}; }
    }
    List<File> removableVolumes() {
        List<File> out = new ArrayList<>();
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                android.os.storage.StorageManager sm =
                    (android.os.storage.StorageManager) getSystemService(STORAGE_SERVICE);
                if (sm != null) {
                    for (android.os.storage.StorageVolume v : sm.getStorageVolumes()) {
                        if (v.isRemovable() && v.getDirectory() != null
                                && Environment.MEDIA_MOUNTED.equals(v.getState())) {
                            out.add(v.getDirectory());
                        }
                    }
                }
            } else {
                File[] dirs = getExternalFilesDirs(null);
                if (dirs != null) for (int i = 1; i < dirs.length; i++) {
                    if (dirs[i] == null) continue;
                    // .../Android/data/<pkg>/files -> volume root
                    File root = dirs[i];
                    for (int k = 0; k < 4 && root != null; k++) root = root.getParentFile();
                    if (root != null && root.isDirectory()) out.add(root);
                }
            }
        } catch (Throwable ignored) {}
        return out;
    }

    // ---------- BROWSER ----------
    void showBrowser(File dir) {
        screen = "browser"; currentDir = dir;
        multiMode = false; selected.clear();
        buildListScreen(dir.getName().isEmpty() ? "内部存储" : dir.getName());
        loadDir(dir);
    }
    void showVirtual(String title, List<File> files) {
        screen = "virtual"; virtualTitle = title;
        multiMode = false; selected.clear();
        buildListScreen(title);
        shownFiles = new ArrayList<>(files);
        sortFiles(shownFiles);
        adapter.notifyDataSetChanged();
        updateMultiBar();
    }
    void buildListScreen(String title) {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg());
        root.addView(topBar(title, true));
        // breadcrumb + path
        LinearLayout crumb = new LinearLayout(this);
        crumb.setOrientation(LinearLayout.HORIZONTAL);
        crumb.setGravity(Gravity.CENTER_VERTICAL);
        crumb.setPadding(dp(14), dp(2), dp(14), dp(2));
        Button homeBtn = pillBtn("⌂ 主页", 0xFF0E7A4D, 0xFFFFFFFF);
        homeBtn.setOnClickListener(v -> showHome());
        crumb.addView(homeBtn);
        String crumbText = screen.equals("browser") ? breadcrumb(currentDir) : "  › " + title;
        TextView ct = tv(crumbText, 14, 0xFF0E7A4D, true);
        ct.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        ct.setSingleLine(true); ct.setEllipsize(TextUtils.TruncateAt.START);
        ct.setPadding(dp(8), 0, dp(4), 0);
        crumb.addView(ct);
        Button input = pillBtn("输入", 0xFF0E7A4D, 0xFFFFFFFF);
        input.setOnClickListener(v -> inputPathDialog());
        crumb.addView(input);
        root.addView(crumb);
        TextView path = tv("路径  " + (screen.equals("browser")
                ? currentDir.getAbsolutePath() : title), 12, cSub(), false);
        path.setPadding(dp(16), dp(4), dp(16), dp(4));
        path.setSingleLine(true); path.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        root.addView(path);

        if (!clipboard.isEmpty()) {
            LinearLayout pasteBar = new LinearLayout(this);
            pasteBar.setOrientation(LinearLayout.HORIZONTAL);
            pasteBar.setGravity(Gravity.CENTER_VERTICAL);
            pasteBar.setPadding(dp(14), dp(4), dp(14), dp(4));
            TextView info = tv("已" + (clipCut ? "剪切" : "复制") + " " + clipboard.size() + " 项", 14, cText(), false);
            info.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
            pasteBar.addView(info);
            Button paste = pillBtn("粘贴到这里", 0xFF0A84FF, 0xFFFFFFFF);
            paste.setOnClickListener(v -> doPaste());
            pasteBar.addView(paste);
            Button cancel = pillBtn("取消", night ? 0xFF3A4258 : 0xFFE9E9EE, cText());
            cancel.setOnClickListener(v -> { clipboard.clear(); reopen(); });
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-2, -2);
            clp.setMargins(dp(8), 0, 0, 0); cancel.setLayoutParams(clp);
            pasteBar.addView(cancel);
            root.addView(pasteBar);
        }

        if (gridMode) { GridView gv = new GridView(this); gv.setNumColumns(4);
            gv.setVerticalSpacing(dp(6)); gv.setHorizontalSpacing(dp(4)); recycler = gv; }
        else { ListView lv = new ListView(this);
            lv.setDivider(new ColorDrawable(Color.TRANSPARENT)); lv.setDividerHeight(dp(8)); recycler = lv; }
        recycler.setPadding(dp(8), dp(4), dp(8), dp(80));
        recycler.setClipToPadding(false);
        adapter = new FileAdapter();
        recycler.setAdapter(adapter);
        recycler.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(recycler);

        multiBar = tv("", 14, cText(), false);
        multiBar.setBackgroundColor(cCard());
        multiBar.setPadding(dp(16), dp(12), dp(16), dp(12));
        multiBar.setMinHeight(dp(52)); multiBar.setGravity(Gravity.CENTER_VERTICAL);
        multiBar.setVisibility(View.GONE);
        multiBar.setOnClickListener(v -> multiMenu());
        root.addView(multiBar);
        setContentView(root);
        applyBars();
    }
    String breadcrumb(File dir) {
        String p = dir.getAbsolutePath();
        String rp = rootDir().getAbsolutePath();
        if (p.equals(rp)) return "  › 内部存储";
        if (p.startsWith(rp + "/")) return "  › 内部存储 › " + p.substring(rp.length() + 1).replace("/", " › ");
        return "  › " + p;
    }
    void loadDir(File dir) {
        bg.execute(() -> {
            File[] arr = dir.listFiles();
            List<File> list = arr == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(arr));
            sortFiles(list);
            Map<String,Integer> counts = new HashMap<>();
            for (File f : list) if (f.isDirectory()) counts.put(f.getAbsolutePath(), countItems(f));
            ui.post(() -> {
                countCache.clear(); countCache.putAll(counts);
                shownFiles = list;
                if (adapter != null) adapter.notifyDataSetChanged();
                updateMultiBar();
                if (list.isEmpty()) toast("这个文件夹是空的");
            });
        });
    }
    void refreshList() {
        if (screen.equals("browser")) loadDir(currentDir);
        else if (adapter != null) adapter.notifyDataSetChanged();
    }
    void sortFiles(List<File> list) {
        Collections.sort(list, (a, b) -> {
            if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
            return a.getName().compareToIgnoreCase(b.getName());
        });
    }
    void updateMultiBar() {
        if (multiBar == null) return;
        if (multiMode) {
            multiBar.setVisibility(View.VISIBLE);
            multiBar.setText("已选 " + selected.size() + " 项 · 点这里出批量菜单（复制/剪切/删除/压缩）");
        } else multiBar.setVisibility(View.GONE);
    }

    class FileAdapter extends BaseAdapter {
        @Override public int getCount() { return shownFiles.size(); }
        @Override public Object getItem(int pos) { return shownFiles.get(pos); }
        @Override public long getItemId(int pos) { return pos; }
        @Override public View getView(int pos, View convertView, ViewGroup parent) {
            LinearLayout cell = new LinearLayout(MainActivity.this);
            if (gridMode) {
                cell.setOrientation(LinearLayout.VERTICAL);
                cell.setGravity(Gravity.CENTER_HORIZONTAL);
                cell.setPadding(dp(6), dp(10), dp(6), dp(10));
            } else {
                cell.setOrientation(LinearLayout.HORIZONTAL);
                cell.setGravity(Gravity.CENTER_VERTICAL);
                cell.setBackground(round(cCard(), 18));
                cell.setPadding(dp(12), dp(10), dp(12), dp(10));
                AbsListView.LayoutParams lp = new AbsListView.LayoutParams(-1, -2);
                cell.setLayoutParams(lp);
                cell.setMinimumHeight(dp(68));
            }
            File f = shownFiles.get(pos);
            String[] icon = iconFor(f);
            if (multiMode) {
                CheckBox cb = new CheckBox(MainActivity.this);
                cb.setChecked(selected.contains(f.getAbsolutePath()));
                cb.setClickable(false);
                cell.addView(cb);
            }
            cell.addView(tile(icon[0], Integer.parseInt(icon[1]), gridMode ? 56 : 48));
            LinearLayout txt = new LinearLayout(MainActivity.this);
            txt.setOrientation(LinearLayout.VERTICAL);
            if (gridMode) { txt.setGravity(Gravity.CENTER_HORIZONTAL); txt.setPadding(0, dp(6), 0, 0); }
            else { txt.setPadding(dp(12), 0, 0, 0);
                   txt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1)); }
            TextView name = tv(f.getName(), gridMode ? 12 : 16, cText(), false);
            name.setMaxLines(gridMode ? 2 : 1);
            name.setEllipsize(TextUtils.TruncateAt.END);
            if (gridMode) name.setGravity(Gravity.CENTER);
            txt.addView(name);
            if (!gridMode) {
                Integer cnt = countCache.get(f.getAbsolutePath());
                String meta = f.isDirectory() ? (cnt == null ? "文件夹" : cnt + " 项")
                        : fmtSize(f.length());
                meta += " · " + dateFmt.format(new Date(f.lastModified()));
                txt.addView(tv(meta, 12, cSub(), false));
            }
            cell.addView(txt);
            if (!gridMode && f.isDirectory()) cell.addView(tv("›", 22, cSub(), false));
            cell.setOnClickListener(v -> onFileTap(f));
            cell.setOnLongClickListener(v -> { onFileLongPress(f); return true; });
            return cell;
        }
    }
    int countItems(File dir) {
        String[] s = dir.list();
        return s == null ? 0 : s.length;
    }
    String[] iconFor(File f) {
        if (f.isDirectory()) return new String[]{"@folder", String.valueOf(0xFFFF9500)};
        String n = f.getName().toLowerCase(Locale.US);
        if (n.matches(".*\\.(jpg|jpeg|png|gif|webp|bmp|heic)$")) return new String[]{"@image", String.valueOf(0xFF34C759)};
        if (n.matches(".*\\.(mp4|mkv|avi|mov|webm|3gp)$")) return new String[]{"▶", String.valueOf(0xFFFF3B5C)};
        if (n.matches(".*\\.(mp3|flac|wav|aac|ogg|m4a)$")) return new String[]{"♪", String.valueOf(0xFFAF52DE)};
        if (n.matches(".*\\.(pdf)$")) return new String[]{"▤", String.valueOf(0xFFFF3B30)};
        if (n.matches(".*\\.(doc|docx|txt|md|rtf)$")) return new String[]{"▤", String.valueOf(0xFF0A84FF)};
        if (n.matches(".*\\.(xls|xlsx|csv)$")) return new String[]{"▦", String.valueOf(0xFF34C759)};
        if (n.matches(".*\\.(zip|rar|7z|tar|gz)$")) return new String[]{"▦", String.valueOf(0xFFFF9500)};
        if (n.matches(".*\\.apk$")) return new String[]{"⬢", String.valueOf(0xFF30B0C7)};
        return new String[]{"@file", String.valueOf(0xFF8E8E93)};
    }
    void onFileTap(File f) {
        if (multiMode) {
            String p = f.getAbsolutePath();
            if (selected.contains(p)) selected.remove(p); else selected.add(p);
            adapter.notifyDataSetChanged(); updateMultiBar();
            return;
        }
        if (f.isDirectory()) showBrowser(f);
        else openFile(f);
    }
    void onFileLongPress(File f) {
        if (!multiMode) {
            List<String> items = new ArrayList<>(Arrays.asList(
                "多选", "打开", "复制", "剪切", "重命名",
                "删除（到回收站）", "压缩", "快传发送/分享",
                "属性详情", "修改时间"));
            if (f.getName().toLowerCase(Locale.US).endsWith(".zip")) items.add(7, "解压到这里");
            new AlertDialog.Builder(this)
                .setTitle(f.getName())
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    String it = items.get(w);
                    if (it.contains("多选")) { multiMode = true; selected.add(f.getAbsolutePath());
                        adapter.notifyDataSetChanged(); updateMultiBar(); }
                    else if (it.contains("打开")) onFileTap(f);
                    else if (it.contains("复制")) { clipboard = new ArrayList<>(Collections.singletonList(f)); clipCut = false; reopen(); toast("已复制，打开目标文件夹点粘贴"); }
                    else if (it.contains("剪切")) { clipboard = new ArrayList<>(Collections.singletonList(f)); clipCut = true; reopen(); toast("已剪切，打开目标文件夹点粘贴"); }
                    else if (it.contains("重命名")) renameDialog(f);
                    else if (it.contains("删除")) confirmDelete(Collections.singletonList(f));
                    else if (it.contains("解压")) unzip(f);
                    else if (it.contains("压缩")) zipFiles(Collections.singletonList(f));
                    else if (it.contains("快传")) shareFiles(Collections.singletonList(f));
                    else if (it.contains("属性")) propertiesDialog(f);
                    else if (it.contains("修改时间")) modifyTimeDialog(f);
                }).show();
        } else {
            onFileTap(f);
        }
    }
    void multiMenu() {
        List<File> sel = selectedFiles();
        if (sel.isEmpty()) { multiMode = false; adapter.notifyDataSetChanged(); updateMultiBar(); return; }
        String[] items = {"复制", "剪切", "删除（到回收站）", "压缩成 zip",
                "快传发送/分享", "全选", "取消多选"};
        new AlertDialog.Builder(this).setTitle("已选 " + sel.size() + " 项")
            .setItems(items, (d, w) -> {
                switch (w) {
                    case 0: clipboard = sel; clipCut = false; multiMode = false; selected.clear(); reopen(); toast("已复制"); break;
                    case 1: clipboard = sel; clipCut = true; multiMode = false; selected.clear(); reopen(); toast("已剪切"); break;
                    case 2: confirmDelete(sel); break;
                    case 3: zipFiles(sel); break;
                    case 4: shareFiles(sel); break;
                    case 5: for (File f : shownFiles) selected.add(f.getAbsolutePath());
                            adapter.notifyDataSetChanged(); updateMultiBar(); break;
                    case 6: multiMode = false; selected.clear();
                            adapter.notifyDataSetChanged(); updateMultiBar(); break;
                }
            }).show();
    }
    List<File> selectedFiles() {
        List<File> out = new ArrayList<>();
        for (String p : selected) out.add(new File(p));
        return out;
    }

    // ---------- file ops ----------
    void runOp(String title, Runnable work, Runnable done) {
        ProgressDialog pd = ProgressDialog.show(this, title, "处理中…", true, false);
        bg.execute(() -> {
            String err = null;
            try { work.run(); } catch (Exception e) { err = e.getMessage(); }
            final String fe = err;
            ui.post(() -> { pd.dismiss();
                if (fe != null) toast("失败：" + fe);
                if (done != null) done.run();
                refreshList(); });
        });
    }
    void doPaste() {
        File dest = screen.equals("browser") ? currentDir : rootDir();
        List<File> src = new ArrayList<>(clipboard);
        boolean cut = clipCut;
        runOp(cut ? "移动中" : "复制中", () -> {
            for (File f : src) {
                try {
                    String fp = f.getCanonicalPath(), dp2 = dest.getCanonicalPath();
                    if (dp2.equals(fp) || dp2.startsWith(fp + File.separator))
                        throw new RuntimeException("不能粘贴到它自己里面：" + f.getName());
                } catch (IOException ignored) {}
                File target = uniqueFile(new File(dest, f.getName()));
                try { if (cut) moveFile(f, target); else copyFile(f, target); }
                catch (IOException e) { throw new RuntimeException(e); }
            }
        }, () -> { if (cut) clipboard.clear(); toast("粘贴完成"); reopen(); });
    }
    File uniqueFile(File f) {
        if (!f.exists()) return f;
        String name = f.getName();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        for (int i = 1; ; i++) {
            File cand = new File(f.getParentFile(), base + " (" + i + ")" + ext);
            if (!cand.exists()) return cand;
        }
    }
    void copyFile(File src, File dest) throws IOException {
        if (src.isDirectory()) {
            if (!dest.mkdirs() && !dest.exists()) throw new IOException("无法创建 " + dest.getName());
            File[] kids = src.listFiles();
            if (kids != null) for (File k : kids) copyFile(k, new File(dest, k.getName()));
        } else {
            try (InputStream in = new FileInputStream(src);
                 OutputStream out = new FileOutputStream(dest)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            dest.setLastModified(src.lastModified());
        }
    }
    void moveFile(File src, File dest) throws IOException {
        if (src.renameTo(dest)) return;
        copyFile(src, dest);
        deleteRec(src);
    }
    void deleteRec(File f) {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids != null) for (File k : kids) deleteRec(k);
        }
        f.delete();
    }
    File trashDir() {
        File d = new File(getExternalFilesDir(null), "回收站");
        if (!d.exists()) d.mkdirs();
        return d;
    }
    void confirmDelete(List<File> files) {
        new AlertDialog.Builder(this).setTitle("删除 " + files.size() + " 项？")
            .setMessage("会移到回收站，可以恢复。")
            .setPositiveButton("删除", (d, w) -> runOp("删除中", () -> {
                for (File f : files) {
                    File target = uniqueFile(new File(trashDir(), f.getName()));
                    try (FileWriter fw = new FileWriter(new File(trashDir(), target.getName() + ".origpath"))) {
                        fw.write(f.getAbsolutePath());
                    } catch (IOException ignored) {}
                    try { moveFile(f, target); } catch (IOException e) { throw new RuntimeException(e); }
                }
            }, () -> { multiMode = false; selected.clear(); toast("已移到回收站"); reopen(); }))
            .setNegativeButton("取消", null).show();
    }
    void renameDialog(File f) {
        EditText et = new EditText(this);
        et.setText(f.getName()); et.setSelection(f.getName().length());
        new AlertDialog.Builder(this).setTitle("重命名").setView(et)
            .setPositiveButton("确定", (d, w) -> {
                String name = et.getText().toString().trim();
                if (name.isEmpty() || name.contains("/")) { toast("名字不合法"); return; }
                File target = new File(f.getParentFile(), name);
                if (target.exists()) { toast("已有同名文件"); return; }
                toast(f.renameTo(target) ? "已重命名" : "重命名失败（可能没权限）");
                refreshList();
            }).setNegativeButton("取消", null).show();
    }
    void newFolderDialog() {
        EditText et = new EditText(this);
        et.setHint("文件夹名字");
        new AlertDialog.Builder(this).setTitle("新建文件夹").setView(et)
            .setPositiveButton("创建", (d, w) -> {
                String name = et.getText().toString().trim();
                if (name.isEmpty()) return;
                File dir = screen.equals("browser") ? currentDir : rootDir();
                File target = new File(dir, name);
                toast(target.mkdirs() ? "已创建" : "创建失败");
                refreshList();
            }).setNegativeButton("取消", null).show();
    }
    void inputPathDialog() {
        EditText et = new EditText(this);
        et.setText(rootDir().getAbsolutePath());
        et.setSelection(et.getText().length());
        new AlertDialog.Builder(this).setTitle("输入路径").setView(et)
            .setPositiveButton("前往", (d, w) -> {
                File f = new File(et.getText().toString().trim());
                if (f.isDirectory()) showBrowser(f);
                else if (f.isFile()) openFile(f);
                else toast("路径不存在");
            }).setNegativeButton("取消", null).show();
    }
    void propertiesDialog(File f) {
        bg.execute(() -> {
            long size = f.isDirectory() ? dirSize(f) : f.length();
            ui.post(() -> new AlertDialog.Builder(this).setTitle("属性详情")
                .setMessage("名称：" + f.getName()
                    + "\n路径：" + f.getAbsolutePath()
                    + "\n类型：" + (f.isDirectory() ? "文件夹" : mimeOf(f))
                    + "\n大小：" + fmtSize(size)
                    + "\n修改时间：" + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
                        .format(new Date(f.lastModified()))
                    + "\n可读：" + f.canRead() + "  可写：" + f.canWrite())
                .setPositiveButton("好", null).show());
        });
    }
    long dirSize(File f) {
        long s = 0;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) s += k.isDirectory() ? dirSize(k) : k.length();
        return s;
    }
    void modifyTimeDialog(File f) {
        Calendar cal = Calendar.getInstance();
        cal.setTimeInMillis(f.lastModified());
        new DatePickerDialog(this, (view, y, m, day) -> {
            new TimePickerDialog(this, (v2, hh, mm) -> {
                Calendar c2 = Calendar.getInstance();
                c2.set(y, m, day, hh, mm, 0);
                boolean ok = f.setLastModified(c2.getTimeInMillis());
                toast(ok ? "修改时间已更新" : "修改失败（系统可能不允许）");
                refreshList();
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), true).show();
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show();
    }
    void zipFiles(List<File> files) {
        File destDir = screen.equals("browser") ? currentDir : rootDir();
        String base = files.size() == 1 ? stripExt(files.get(0).getName()) : "压缩包";
        File zip = uniqueFile(new File(destDir, base + ".zip"));
        runOp("压缩中", () -> {
            try (ZipOutputStream zos = new ZipOutputStream(new FileOutputStream(zip))) {
                for (File f : files) addToZip(zos, f, f.getName());
            } catch (IOException e) { throw new RuntimeException(e); }
        }, () -> { multiMode = false; selected.clear(); toast("已压缩：" + zip.getName()); reopen(); });
    }
    void addToZip(ZipOutputStream zos, File f, String entry) throws IOException {
        if (f.isDirectory()) {
            File[] kids = f.listFiles();
            if (kids == null || kids.length == 0) {
                zos.putNextEntry(new ZipEntry(entry + "/")); zos.closeEntry();
            } else for (File k : kids) addToZip(zos, k, entry + "/" + k.getName());
        } else {
            zos.putNextEntry(new ZipEntry(entry));
            try (InputStream in = new FileInputStream(f)) {
                byte[] buf = new byte[65536]; int n;
                while ((n = in.read(buf)) > 0) zos.write(buf, 0, n);
            }
            zos.closeEntry();
        }
    }
    void unzip(File zip) {
        File destDir = zip.getParentFile() == null ? rootDir() : zip.getParentFile();
        runOp("解压中", () -> {
            try (ZipInputStream zis = new ZipInputStream(new FileInputStream(zip))) {
                ZipEntry e;
                String destPath = destDir.getCanonicalPath();
                while ((e = zis.getNextEntry()) != null) {
                    File out = new File(destDir, e.getName());
                    if (!out.getCanonicalPath().startsWith(destPath + File.separator)) continue;
                    if (e.isDirectory()) out.mkdirs();
                    else {
                        if (out.getParentFile() != null) out.getParentFile().mkdirs();
                        try (OutputStream os = new FileOutputStream(out)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = zis.read(buf)) > 0) os.write(buf, 0, n);
                        }
                    }
                    zis.closeEntry();
                }
            } catch (IOException ex) { throw new RuntimeException(ex); }
        }, () -> toast("解压完成"));
    }
    String stripExt(String n) {
        int d = n.lastIndexOf('.');
        return d > 0 ? n.substring(0, d) : n;
    }
    String mimeOf(File f) {
        String ext = MimeTypeMap.getFileExtensionFromUrl(f.getName()).toLowerCase(Locale.US);
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m == null ? "*/*" : m;
    }
    Uri uriForFile(File f) {
        return new Uri.Builder().scheme("content")
            .authority("com.xicun.freefiles.fileprovider")
            .appendPath("file").appendPath(f.getAbsolutePath()).build();
    }
    void openFile(File f) {
        try {
            Uri uri = uriForFile(f);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, mimeOf(f));
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            toast("没有应用能打开这种文件");
        } catch (Exception e) {
            toast("打开失败：" + e.getMessage());
        }
    }
    void shareFiles(List<File> files) {
        try {
            ArrayList<Uri> uris = new ArrayList<>();
            for (File f : files) if (f.isFile())
                uris.add(uriForFile(f));
            if (uris.isEmpty()) { toast("文件夹请先压缩再发送"); return; }
            Intent i;
            if (uris.size() == 1) {
                i = new Intent(Intent.ACTION_SEND);
                i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                i.setType(mimeOf(files.get(0)));
            } else {
                i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                i.setType("*/*");
            }
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "快传发送/分享"));
        } catch (Exception e) { toast("分享失败：" + e.getMessage()); }
    }

    // ---------- categories & search ----------
    void openCategory(String name) {
        if (name.equals("下载")) {
            File d = new File(rootDir(), "Download");
            if (d.exists()) showBrowser(d); else toast("下载文件夹不存在");
            return;
        }
        ProgressDialog pd = ProgressDialog.show(this, name, "查找中…", true, false);
        bg.execute(() -> {
            List<File> result = queryCategory(name);
            ui.post(() -> { pd.dismiss(); showVirtual(name, result);
                if (result.isEmpty()) toast("没找到" + name + "（可能需要开启全部文件访问）"); });
        });
    }
    List<File> queryCategory(String name) {
        List<File> out = new ArrayList<>();
        Uri uri; String[] exts = null;
        switch (name) {
            case "图片": uri = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                exts = new String[]{"jpg","jpeg","png","gif","webp","bmp","heic"}; break;
            case "视频": uri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI;
                exts = new String[]{"mp4","mkv","avi","mov","webm","3gp"}; break;
            case "音频": uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
                exts = new String[]{"mp3","flac","wav","aac","ogg","m4a"}; break;
            case "文档": uri = MediaStore.Files.getContentUri("external");
                exts = new String[]{"pdf","doc","docx","xls","xlsx","ppt","pptx","txt","md"}; break;
            case "压缩包": uri = MediaStore.Files.getContentUri("external");
                exts = new String[]{"zip","rar","7z","tar","gz"}; break;
            case "安装包": uri = MediaStore.Files.getContentUri("external");
                exts = new String[]{"apk"}; break;
            case "最近": uri = MediaStore.Files.getContentUri("external"); break;
            default: return out;
        }
        String sel = null; String[] args = null;
        boolean typed = name.equals("图片") || name.equals("视频") || name.equals("音频");
        if (exts != null && !typed) {
            StringBuilder sb = new StringBuilder();
            args = new String[exts.length];
            for (int i = 0; i < exts.length; i++) {
                if (i > 0) sb.append(" OR ");
                sb.append(MediaStore.MediaColumns.DATA).append(" LIKE ?");
                args[i] = "%." + exts[i];
            }
            sel = sb.toString();
        }
        if (name.equals("最近")) {
            sel = MediaStore.MediaColumns.DATA + " NOT LIKE '%/.%'";
        }
        try (Cursor c = getContentResolver().query(uri,
                new String[]{MediaStore.MediaColumns.DATA}, sel, args,
                MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
            if (c != null) {
                int idx = c.getColumnIndex(MediaStore.MediaColumns.DATA);
                while (c.moveToNext() && out.size() < 500) {
                    String p = idx >= 0 ? c.getString(idx) : null;
                    if (p != null) { File f = new File(p); if (f.exists()) out.add(f); }
                }
            }
        } catch (Throwable ignored) {}
        if (out.isEmpty() && exts != null) {
            // fallback walk common dirs (MediaStore empty / permission denied)
            for (String d : new String[]{"Download", "Documents", "DCIM", "Pictures", "Movies", "Music"}) {
                walkCollect(new File(rootDir(), d), exts, out, 0);
                if (out.size() >= 500) break;
            }
        }
        return out;
    }
    void walkCollect(File dir, String[] exts, List<File> out, int depth) {
        if (depth > 4 || out.size() >= 500 || !dir.isDirectory()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) walkCollect(k, exts, out, depth + 1);
            else {
                String n = k.getName().toLowerCase(Locale.US);
                for (String e : exts) if (n.endsWith("." + e)) { out.add(k); break; }
            }
        }
    }
    void searchDialog() {
        EditText et = new EditText(this);
        et.setHint("输入文件名关键词");
        new AlertDialog.Builder(this).setTitle("搜索文件").setView(et)
            .setPositiveButton("搜索", (d, w) -> {
                String q = et.getText().toString().trim().toLowerCase(Locale.US);
                if (q.isEmpty()) return;
                ProgressDialog pd = ProgressDialog.show(this, "搜索", "查找中…", true, false);
                bg.execute(() -> {
                    List<File> result = new ArrayList<>();
                    try (Cursor c = getContentResolver().query(
                            MediaStore.Files.getContentUri("external"),
                            new String[]{MediaStore.MediaColumns.DATA},
                            MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?",
                            new String[]{"%" + q + "%"},
                            MediaStore.MediaColumns.DATE_MODIFIED + " DESC")) {
                        if (c != null) {
                            int idx = c.getColumnIndex(MediaStore.MediaColumns.DATA);
                            while (c.moveToNext() && result.size() < 300) {
                                String p = idx >= 0 ? c.getString(idx) : null;
                                if (p != null) { File f = new File(p); if (f.exists()) result.add(f); }
                            }
                        }
                    } catch (Exception ignored) {}
                    if (result.isEmpty()) walkSearch(rootDir(), q, result, 0);
                    ui.post(() -> { pd.dismiss(); showVirtual("搜索：" + q, result);
                        if (result.isEmpty()) toast("没搜到"); });
                });
            }).setNegativeButton("取消", null).show();
    }
    void walkSearch(File dir, String q, List<File> out, int depth) {
        if (depth > 5 || out.size() >= 300 || !dir.isDirectory()) return;
        if (dir.getName().startsWith(".")) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.getName().toLowerCase(Locale.US).contains(q)) out.add(k);
            if (k.isDirectory()) walkSearch(k, q, out, depth + 1);
        }
    }

    // ---------- apps ----------
    void showApps() {
        screen = "apps";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg());
        root.addView(topBar("应用管理", true));
        TextView loading = tv("正在读取已安装应用…", 15, cSub(), false);
        loading.setPadding(dp(16), dp(12), dp(16), dp(12));
        root.addView(loading);
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(24));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(sv);
        setContentView(root); applyBars();
        bg.execute(() -> {
            PackageManager pm = getPackageManager();
            List<ApplicationInfo> apps = pm.getInstalledApplications(0);
            // preload label/icon/size off the UI thread
            class AppRow { ApplicationInfo info; String label; Drawable icon; long size; String ver; }
            List<AppRow> rows = new ArrayList<>();
            for (ApplicationInfo a : apps) {
                if ((a.flags & ApplicationInfo.FLAG_SYSTEM) != 0
                        && pm.getLaunchIntentForPackage(a.packageName) == null) continue;
                AppRow r = new AppRow(); r.info = a;
                r.label = pm.getApplicationLabel(a).toString();
                try { r.icon = pm.getApplicationIcon(a); } catch (Throwable ignored) {}
                try { r.ver = pm.getPackageInfo(a.packageName, 0).versionName; } catch (Throwable ignored) {}
                r.size = a.sourceDir == null ? 0 : new File(a.sourceDir).length();
                rows.add(r);
            }
            Collections.sort(rows, (a, b) -> a.label.compareToIgnoreCase(b.label));
            ui.post(() -> {
                if (!screen.equals("apps")) return;
                loading.setText("共 " + rows.size() + " 个应用 · 点开打开，长按卸载/详情");
                for (AppRow r : rows) {
                    ApplicationInfo a = r.info;
                    LinearLayout row = new LinearLayout(this);
                    row.setOrientation(LinearLayout.HORIZONTAL);
                    row.setGravity(Gravity.CENTER_VERTICAL);
                    row.setBackground(round(cCard(), 18));
                    row.setPadding(dp(12), dp(10), dp(12), dp(10));
                    row.setMinimumHeight(dp(64));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.setMargins(0, dp(4), 0, dp(4));
                    row.setLayoutParams(lp);
                    ImageView iv = new ImageView(this);
                    if (r.icon != null) iv.setImageDrawable(r.icon);
                    iv.setLayoutParams(new LinearLayout.LayoutParams(dp(46), dp(46)));
                    row.addView(iv);
                    LinearLayout txt = new LinearLayout(this);
                    txt.setOrientation(LinearLayout.VERTICAL);
                    txt.setPadding(dp(12), 0, 0, 0);
                    txt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                    txt.addView(tv(r.label, 16, cText(), false));
                    txt.addView(tv(a.packageName + (r.ver == null ? "" : " · v" + r.ver)
                            + " · " + fmtSize(r.size), 12, cSub(), false));
                    row.addView(txt);
                    row.setOnClickListener(v -> {
                        Intent i = pm.getLaunchIntentForPackage(a.packageName);
                        if (i != null) startActivity(i); else toast("这个应用不能直接打开");
                    });
                    row.setOnLongClickListener(v -> {
                        new AlertDialog.Builder(this)
                            .setTitle(r.label)
                            .setItems(new String[]{"打开", "卸载", "应用详情"}, (d, w) -> {
                                if (w == 0) {
                                    Intent i = pm.getLaunchIntentForPackage(a.packageName);
                                    if (i != null) startActivity(i);
                                } else if (w == 1) {
                                    startActivity(new Intent(Intent.ACTION_DELETE,
                                            Uri.parse("package:" + a.packageName)));
                                } else {
                                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                            Uri.parse("package:" + a.packageName)));
                                }
                            }).show();
                        return true;
                    });
                    list.addView(row);
                }
            });
        });
    }

    // ---------- trash ----------
    void showTrash() {
        screen = "trash";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg());
        root.addView(topBar("回收站", true));
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(24));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(sv);
        File[] arr = trashDir().listFiles((d, n) -> !n.endsWith(".origpath"));
        List<File> items = arr == null ? new ArrayList<>() : new ArrayList<>(Arrays.asList(arr));
        if (items.isEmpty()) {
            list.addView(tv("回收站是空的。删除的文件会先到这里，可以恢复。", 15, cSub(), false));
        } else {
            Button empty = pillBtn("清空回收站（彻底删除）", 0xFFFF3B30, 0xFFFFFFFF);
            empty.setOnClickListener(v -> new AlertDialog.Builder(this)
                .setTitle("清空回收站？").setMessage("里面的文件会彻底删除，不能恢复。")
                .setPositiveButton("清空", (d, w) -> runOp("清空中", () -> {
                    File[] all = trashDir().listFiles();
                    if (all != null) for (File f : all) deleteRec(f);
                }, () -> { toast("已清空"); showTrash(); }))
                .setNegativeButton("取消", null).show());
            list.addView(empty);
            for (File f : items) {
                LinearLayout row = new LinearLayout(this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setBackground(round(cCard(), 18));
                row.setPadding(dp(12), dp(10), dp(12), dp(10));
                row.setMinimumHeight(dp(64));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                lp.setMargins(0, dp(4), 0, dp(4));
                row.setLayoutParams(lp);
                String[] icon = iconFor(f);
                row.addView(tile(icon[0], Integer.parseInt(icon[1]), 46));
                LinearLayout txt = new LinearLayout(this);
                txt.setOrientation(LinearLayout.VERTICAL);
                txt.setPadding(dp(12), 0, 0, 0);
                txt.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
                txt.addView(tv(f.getName(), 16, cText(), false));
                txt.addView(tv("原位置：" + origPathOf(f), 12, cSub(), false));
                row.addView(txt);
                row.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setTitle(f.getName())
                    .setItems(new String[]{"恢复到原位置", "彻底删除"}, (d, w) -> {
                        if (w == 0) runOp("恢复中", () -> {
                            File dest = new File(origPathOf(f));
                            if (dest.getParentFile() != null) dest.getParentFile().mkdirs();
                            try { moveFile(f, uniqueFile(dest)); }
                            catch (IOException e) { throw new RuntimeException(e); }
                            new File(trashDir(), f.getName() + ".origpath").delete();
                        }, () -> { toast("已恢复"); showTrash(); });
                        else runOp("删除中", () -> {
                            deleteRec(f);
                            new File(trashDir(), f.getName() + ".origpath").delete();
                        }, () -> { toast("已彻底删除"); showTrash(); });
                    }).show());
                list.addView(row);
            }
        }
        setContentView(root); applyBars();
    }
    String origPathOf(File trashFile) {
        File meta = new File(trashDir(), trashFile.getName() + ".origpath");
        if (meta.exists()) {
            try (BufferedReader br = new BufferedReader(new FileReader(meta))) {
                String s = br.readLine();
                if (s != null && !s.isEmpty()) return s;
            } catch (IOException ignored) {}
        }
        return new File(rootDir(), trashFile.getName()).getAbsolutePath();
    }

    // ---------- cleanup ----------
    void showCleanup() {
        screen = "cleanup";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg());
        root.addView(topBar("清理", true));
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(24));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(sv);
        TextView status = tv("正在扫描垃圾文件…", 15, cSub(), false);
        list.addView(status);
        setContentView(root); applyBars();
        bg.execute(() -> {
            List<File> junk = new ArrayList<>();
            // own cache + external cache
            collectAll(getCacheDir(), junk);
            if (getExternalCacheDir() != null) collectAll(getExternalCacheDir(), junk);
            // temp/log/cache files in Download and root top levels
            for (String d : new String[]{"Download", "Documents"}) {
                File dir = new File(rootDir(), d);
                File[] kids = dir.listFiles();
                if (kids != null) for (File k : kids) {
                    String n = k.getName().toLowerCase(Locale.US);
                    if (k.isFile() && (n.endsWith(".tmp") || n.endsWith(".log")
                            || n.endsWith(".cache") || n.endsWith(".bak"))) junk.add(k);
                }
            }
            // thumbnail cache
            collectAll(new File(rootDir(), "DCIM/.thumbnails"), junk);
            // empty folders in root (one level)
            List<File> emptyDirs = new ArrayList<>();
            File[] rootKids = rootDir().listFiles();
            if (rootKids != null) for (File k : rootKids) {
                if (k.isDirectory() && !k.getName().startsWith(".")) {
                    String[] c = k.list();
                    if (c != null && c.length == 0) emptyDirs.add(k);
                }
            }
            long total = 0;
            for (File f : junk) total += f.length();
            final long ft = total;
            ui.post(() -> {
                if (!screen.equals("cleanup")) return;
                status.setText("可清理 " + junk.size() + " 个缓存/临时文件，共 " + fmtSize(ft)
                        + "\n空文件夹 " + emptyDirs.size() + " 个\n（只清本应用缓存、下载里的临时文件和缩略图缓存，不动你的照片文档）");
                if (!junk.isEmpty() || !emptyDirs.isEmpty()) {
                    Button clean = pillBtn("立即清理", 0xFFFF9500, 0xFFFFFFFF);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
                    lp.setMargins(0, dp(14), 0, dp(8));
                    clean.setLayoutParams(lp);
                    clean.setOnClickListener(v -> new AlertDialog.Builder(this)
                        .setTitle("清理 " + fmtSize(ft) + "？")
                        .setPositiveButton("清理", (d, w) -> runOp("清理中", () -> {
                            for (File f : junk) deleteRec(f);
                            for (File f : emptyDirs) f.delete();
                        }, () -> { toast("清理完成"); showCleanup(); }))
                        .setNegativeButton("取消", null).show());
                    list.addView(clean);
                }
                for (File f : junk.subList(0, Math.min(50, junk.size()))) {
                    TextView t = tv("• " + f.getName() + "  " + fmtSize(f.length()), 13, cSub(), false);
                    t.setPadding(0, dp(3), 0, dp(3));
                    list.addView(t);
                }
            });
        });
    }
    void collectAll(File dir, List<File> out) {
        if (dir == null || !dir.exists()) return;
        File[] kids = dir.listFiles();
        if (kids == null) return;
        for (File k : kids) {
            if (k.isDirectory()) collectAll(k, out);
            else out.add(k);
        }
    }

    // ---------- server (快传 + FTP) ----------
    String localIp() {
        try {
            Enumeration<NetworkInterface> nis = NetworkInterface.getNetworkInterfaces();
            while (nis.hasMoreElements()) {
                NetworkInterface ni = nis.nextElement();
                if (!ni.isUp() || ni.isLoopback()) continue;
                Enumeration<InetAddress> addrs = ni.getInetAddresses();
                while (addrs.hasMoreElements()) {
                    InetAddress a = addrs.nextElement();
                    if (a instanceof Inet4Address && !a.isLoopbackAddress())
                        return a.getHostAddress();
                }
            }
        } catch (Exception ignored) {}
        return "未连 WiFi";
    }
    void showServer() {
        screen = "server";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg());
        root.addView(topBar("快传 / FTP共享", true));
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(24));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(sv);

        String ip = localIp();
        boolean httpOn = ServerService.http != null && ServerService.http.isRunning();
        boolean ftpOn = ServerService.ftp != null && ServerService.ftp.isRunning();

        LinearLayout httpCard = card();
        httpCard.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        httpCard.addView(tv("➤ 快传（局域网 HTTP）", 18, cText(), true));
        httpCard.addView(tv(httpOn
            ? "运行中：同一 WiFi 下电脑/手机浏览器打开\nhttp://" + ip + ":" + ServerService.HTTP_PORT
              + "\n可以浏览、下载、上传文件。"
            : "开启后，同一 WiFi 下用浏览器打开地址就能传文件，不用装软件。", 14, cSub(), false));
        Button httpBtn = pillBtn(httpOn ? "关闭快传" : "开启快传",
                httpOn ? 0xFFFF3B30 : 0xFF34C759, 0xFFFFFFFF);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-1, -2);
        blp.setMargins(0, dp(12), 0, 0);
        httpBtn.setLayoutParams(blp);
        httpBtn.setOnClickListener(v -> {
            if (!httpOn) requestNotifPerm();
            Intent i = new Intent(this, ServerService.class);
            i.setAction(httpOn ? "STOP_HTTP" : "START_HTTP");
            startService(i);
            ui.postDelayed(this::showServer, 600);
        });
        httpCard.addView(httpBtn);
        list.addView(httpCard);

        LinearLayout ftpCard = card();
        ftpCard.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        ftpCard.addView(tv("⇅ FTP 共享", 18, cText(), true));
        ftpCard.addView(tv(ftpOn
            ? "运行中：ftp://" + ip + ":" + ServerService.FTP_PORT
              + "\n匿名登录（不用账号密码），支持下载、上传、删除、重命名。"
            : "开启后用 FTP 软件或电脑资源管理器连接，匿名登录。", 14, cSub(), false));
        Button ftpBtn = pillBtn(ftpOn ? "关闭 FTP" : "开启 FTP",
                ftpOn ? 0xFFFF3B30 : 0xFF0A84FF, 0xFFFFFFFF);
        ftpBtn.setLayoutParams(blp);
        ftpBtn.setOnClickListener(v -> {
            if (!ftpOn) requestNotifPerm();
            Intent i = new Intent(this, ServerService.class);
            i.setAction(ftpOn ? "STOP_FTP" : "START_FTP");
            startService(i);
            ui.postDelayed(this::showServer, 600);
        });
        ftpCard.addView(ftpBtn);
        list.addView(ftpCard);

        LinearLayout shareCard = card();
        shareCard.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        shareCard.addView(tv("系统分享", 18, cText(), true));
        shareCard.addView(tv("长按任意文件选「快传发送/分享」，可以用微信、蓝牙等发出去。", 14, cSub(), false));
        list.addView(shareCard);

        TextView note = tv("滑掉应用会自动关闭快传和 FTP，不会偷偷在后台运行。", 12, cSub(), false);
        note.setGravity(Gravity.CENTER);
        note.setPadding(dp(16), dp(14), dp(16), 0);
        list.addView(note);
        setContentView(root); applyBars();
    }

    // ---------- settings ----------
    void showSettings() {
        screen = "settings";
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(cBg());
        root.addView(topBar("设置", true));
        ScrollView sv = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(14), dp(4), dp(14), dp(24));
        sv.addView(list);
        sv.setLayoutParams(new LinearLayout.LayoutParams(-1, 0, 1));
        root.addView(sv);

        LinearLayout c1 = card(); c1.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        c1.addView(tv("外观", 18, cText(), true));
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(10), 0, 0); row.setMinimumHeight(dp(52));
        TextView label = tv(night ? "夜晚模式（柔和深灰蓝）" : "白天模式", 16, cText(), false);
        label.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(label);
        Switch sw = new Switch(this);
        sw.setChecked(night);
        sw.setOnCheckedChangeListener((v, checked) -> { if (checked != night) toggleNight(); });
        row.addView(sw);
        c1.addView(row);
        LinearLayout row2 = new LinearLayout(this);
        row2.setOrientation(LinearLayout.HORIZONTAL);
        row2.setGravity(Gravity.CENTER_VERTICAL);
        row2.setPadding(0, dp(10), 0, 0); row2.setMinimumHeight(dp(52));
        TextView label2 = tv("网格视图（关=列表）", 16, cText(), false);
        label2.setLayoutParams(new LinearLayout.LayoutParams(0, -2, 1));
        row2.addView(label2);
        Switch sw2 = new Switch(this);
        sw2.setChecked(gridMode);
        sw2.setOnCheckedChangeListener((v, checked) -> {
            gridMode = checked; prefs.edit().putBoolean("grid", gridMode).apply(); });
        row2.addView(sw2);
        c1.addView(row2);
        list.addView(c1);

        LinearLayout c2 = card(); c2.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        c2.addView(tv("权限与关于", 18, cText(), true));
        String[][] rows = {
            {"全部文件访问", hasAllFiles() ? "已开启" : "未开启，点这里开启"},
            {"回收站", "删除的文件在这里恢复"},
            {"关于 Free Files", "版本 1.4 · 干净无广告无会员"}};
        for (String[] r : rows) {
            LinearLayout rr = new LinearLayout(this);
            rr.setOrientation(LinearLayout.VERTICAL);
            rr.setPadding(0, dp(12), 0, dp(2));
            rr.setMinimumHeight(dp(52));
            rr.addView(tv(r[0], 16, cText(), false));
            rr.addView(tv(r[1], 13, cSub(), false));
            final String key = r[0];
            rr.setOnClickListener(v -> {
                if (key.contains("全部文件")) requestAllFiles();
                else if (key.contains("回收站")) showTrash();
                else aboutDialog();
            });
            c2.addView(rr);
        }
        list.addView(c2);

        Button exit = pillBtn("退出 Free Files", 0xFFFF3B30, 0xFFFFFFFF);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-1, -2);
        elp.setMargins(0, dp(10), 0, 0);
        exit.setLayoutParams(elp);
        exit.setOnClickListener(v -> { stopServers(); finishAndRemoveTask(); });
        list.addView(exit);
        setContentView(root); applyBars();
    }

    // ---------- banner ----------
    class BannerView extends View {
        BannerView(Context c) { super(c); }
        @Override protected void onDraw(Canvas canvas) {
            int w = getWidth(), h = getHeight();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            // sky
            p.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{0xFF2B5EA7, 0xFF7FB2E0, 0xFFF2C48D}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, 0, w, h, p);
            p.setShader(null);
            // sun
            p.setColor(0xFFFFE3A3);
            canvas.drawCircle(w * 0.78f, h * 0.34f, h * 0.16f, p);
            p.setColor(0xFFFFC46B);
            canvas.drawCircle(w * 0.78f, h * 0.34f, h * 0.11f, p);
            // far mountains
            p.setColor(0xFF5B7FA6);
            Path m1 = new Path();
            m1.moveTo(0, h * 0.72f);
            m1.lineTo(w * 0.18f, h * 0.38f); m1.lineTo(w * 0.34f, h * 0.62f);
            m1.lineTo(w * 0.52f, h * 0.32f); m1.lineTo(w * 0.70f, h * 0.60f);
            m1.lineTo(w * 0.86f, h * 0.42f); m1.lineTo(w, h * 0.66f);
            m1.lineTo(w, h); m1.lineTo(0, h); m1.close();
            canvas.drawPath(m1, p);
            // snow caps
            p.setColor(0xE6FFFFFF);
            float[][] peaks = {{0.18f,0.38f},{0.52f,0.32f},{0.86f,0.42f}};
            for (float[] pk : peaks) {
                Path cap = new Path();
                cap.moveTo(w * pk[0], h * pk[1]);
                cap.lineTo(w * pk[0] - h * 0.07f, h * pk[1] + h * 0.10f);
                cap.lineTo(w * pk[0] + h * 0.07f, h * pk[1] + h * 0.10f);
                cap.close(); canvas.drawPath(cap, p);
            }
            // lake / foreground
            p.setShader(new LinearGradient(0, h * 0.72f, 0, h,
                new int[]{0xFF3E7CB1, 0xFF1F4E79}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, h * 0.74f, w, h, p);
            p.setShader(null);
            // pine silhouettes
            p.setColor(0xFF173F35);
            for (int i = 0; i < 9; i++) {
                float x = w * (0.03f + i * 0.115f);
                float base = h * 0.99f, th = h * (0.20f + (i % 3) * 0.05f);
                Path tree = new Path();
                tree.moveTo(x, base - th);
                tree.lineTo(x - th * 0.28f, base);
                tree.lineTo(x + th * 0.28f, base);
                tree.close(); canvas.drawPath(tree, p);
            }
            // soft bottom fade into bg
            p.setShader(new LinearGradient(0, h * 0.86f, 0, h,
                new int[]{0x00000000, cBg()}, null, Shader.TileMode.CLAMP));
            canvas.drawRect(0, h * 0.86f, w, h, p);
            p.setShader(null);
        }
    }

    String fmtSize(long s) {
        if (s < 1024) return s + " B";
        if (s < 1024 * 1024) return String.format(Locale.US, "%.1f KB", s / 1024.0);
        if (s < 1024L * 1024 * 1024) return String.format(Locale.US, "%.1f MB", s / 1048576.0);
        return String.format(Locale.US, "%.2f GB", s / 1073741824.0);
    }

    @Override public void onBackPressed() {
        if (multiMode) {
            multiMode = false; selected.clear();
            if (adapter != null) adapter.notifyDataSetChanged();
            updateMultiBar(); return;
        }
        switch (screen) {
            case "browser": {
                File parent = currentDir.getParentFile();
                String cp = currentDir.getAbsolutePath();
                boolean atTop = currentDir.equals(rootDir()) || parent == null
                        || cp.equals("/") || parent.getAbsolutePath().equals("/storage")
                        || parent.getAbsolutePath().equals("/");
                if (!atTop) showBrowser(parent); else showHome();
                break; }
            case "home": super.onBackPressed(); break;
            default: showHome();
        }
    }
}

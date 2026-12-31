package com.xicun.virtuallocation;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class MainActivity extends AppCompatActivity {
    // colors
    boolean dark;
    int BG, CARD, TEXT, SUB, BLUE, GREEN, RED, SEP, FIELD;
    SharedPreferences sp;
    FrameLayout content;
    LinearLayout tabBar;
    int tab = 0;
    MapView map;
    TextView coordText, statusText, placeText;
    Button startBtn;
    double selLat = 39.9042, selLon = 116.4074;
    String selName = "北京 · 天安门";

    static final Object[][] CITIES = {
        {"北京 · 天安门", 39.9042, 116.4074}, {"上海 · 外滩", 31.2400, 121.4900},
        {"广州 · 广州塔", 23.1065, 113.3245}, {"深圳 · 平安金融中心", 22.5333, 114.0560},
        {"台北 · 台北101", 25.0330, 121.5654}, {"香港 · 维多利亚港", 22.2930, 114.1693},
        {"澳门 · 大三巴", 22.1977, 113.5409}, {"成都 · 春熙路", 30.6570, 104.0810},
        {"重庆 · 解放碑", 29.5570, 106.5770}, {"西安 · 钟楼", 34.2610, 108.9420},
        {"杭州 · 西湖", 30.2431, 120.1500}, {"南京 · 夫子庙", 32.0200, 118.7900},
        {"武汉 · 黄鹤楼", 30.5440, 114.3020}, {"长沙 · 橘子洲", 28.1900, 112.9600},
        {"郑州 · 二七塔", 34.7540, 113.6700}, {"天津 · 天津之眼", 39.1530, 117.1800},
        {"东京 · 涩谷", 35.6595, 139.7005}, {"大阪 · 道顿堀", 34.6687, 135.5013},
        {"首尔 · 明洞", 37.5636, 126.9826}, {"曼谷 · 大皇宫", 13.7500, 100.4913},
        {"新加坡 · 滨海湾", 1.2836, 103.8607}, {"吉隆坡 · 双子塔", 3.1579, 101.7116},
        {"河内 · 还剑湖", 21.0287, 105.8524}, {"胡志明市 · 统一宫", 10.7770, 106.6953},
        {"雅加达 · 独立广场", -6.1754, 106.8272}, {"马尼拉 · 黎刹公园", 14.5826, 120.9787},
        {"新德里 · 印度门", 28.6129, 77.2295}, {"迪拜 · 哈利法塔", 25.1972, 55.2744},
        {"伦敦 · 大本钟", 51.5007, -0.1246}, {"巴黎 · 埃菲尔铁塔", 48.8584, 2.2945},
        {"柏林 · 勃兰登堡门", 52.5163, 13.3777}, {"罗马 · 罗马斗兽场", 41.8902, 12.4922},
        {"马德里 · 太阳门", 40.4169, -3.7035}, {"阿姆斯特丹 · 运河区", 52.3676, 4.9041},
        {"莫斯科 · 红场", 55.7539, 37.6208}, {"伊斯坦布尔 · 圣索菲亚", 41.0086, 28.9802},
        {"纽约 · 时代广场", 40.7580, -73.9855}, {"洛杉矶 · 好莱坞", 34.0928, -118.3287},
        {"旧金山 · 金门大桥", 37.8199, -122.4783}, {"芝加哥 · 千禧公园", 41.8826, -87.6226},
        {"多伦多 · CN塔", 43.6426, -79.3871}, {"温哥华 · 斯坦利公园", 49.3043, -123.1443},
        {"墨西哥城 · 宪法广场", 19.4326, -99.1332}, {"圣保罗 · 保利斯塔大道", -23.5614, -46.6559},
        {"里约 · 科帕卡巴纳", -22.9711, -43.1822}, {"悉尼 · 歌剧院", -33.8568, 151.2153},
        {"墨尔本 · 联邦广场", -37.8180, 144.9690}, {"奥克兰 · 天空塔", -36.8484, 174.7622},
        {"开罗 · 金字塔", 29.9792, 31.1342}, {"约翰内斯堡 · 宪法山", -26.1898, 28.0425},
        {"雷克雅未克 · 哈尔格林姆教堂", 64.1417, -21.9266}, {"北极点", 90.0, 0.0},
    };


    static String enName(String zh) {
        String[][] m = {{"北京","Beijing, China"},{"上海","Shanghai, China"},{"广州","Guangzhou, China"},{"深圳","Shenzhen, China"},
        {"台北","Taipei, Taiwan"},{"香港","Hong Kong"},{"澳门","Macau"},{"成都","Chengdu, China"},{"重庆","Chongqing, China"},
        {"西安","Xi'an, China"},{"杭州","Hangzhou, China"},{"南京","Nanjing, China"},{"武汉","Wuhan, China"},{"长沙","Changsha, China"},
        {"郑州","Zhengzhou, China"},{"天津","Tianjin, China"},{"东京","Tokyo, Japan"},{"大阪","Osaka, Japan"},{"首尔","Seoul, South Korea"},
        {"曼谷","Bangkok, Thailand"},{"新加坡","Singapore"},{"吉隆坡","Kuala Lumpur, Malaysia"},{"河内","Hanoi, Vietnam"},
        {"胡志明","Ho Chi Minh City, Vietnam"},{"雅加达","Jakarta, Indonesia"},{"马尼拉","Manila, Philippines"},{"新德里","New Delhi, India"},
        {"迪拜","Dubai, UAE"},{"伦敦","London, UK"},{"巴黎","Paris, France"},{"柏林","Berlin, Germany"},{"罗马","Rome, Italy"},
        {"马德里","Madrid, Spain"},{"阿姆斯特丹","Amsterdam, Netherlands"},{"莫斯科","Moscow, Russia"},{"伊斯坦布尔","Istanbul, Turkey"},
        {"纽约","New York, USA"},{"洛杉矶","Los Angeles, USA"},{"旧金山","San Francisco, USA"},{"芝加哥","Chicago, USA"},
        {"多伦多","Toronto, Canada"},{"温哥华","Vancouver, Canada"},{"墨西哥城","Mexico City, Mexico"},{"圣保罗","Sao Paulo, Brazil"},
        {"里约","Rio de Janeiro, Brazil"},{"悉尼","Sydney, Australia"},{"墨尔本","Melbourne, Australia"},{"奥克兰","Auckland, New Zealand"},
        {"开罗","Cairo, Egypt"},{"约翰内斯堡","Johannesburg, South Africa"},{"雷克雅未克","Reykjavik, Iceland"},{"北极点","North Pole"}};
        for (String[] x : m) if (zh.startsWith(x[0])) return x[1];
        return "";
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        sp = getSharedPreferences("vl", MODE_PRIVATE);
        int mode = sp.getInt("theme", 0); //0 follow 1 day 2 night
        AppCompatDelegate.setDefaultNightMode(mode == 1 ? AppCompatDelegate.MODE_NIGHT_NO
                : mode == 2 ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
        super.onCreate(savedInstanceState);
        dark = (getResources().getConfiguration().uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        BG = dark ? Color.rgb(35, 41, 54) : Color.rgb(242, 242, 247);
        CARD = dark ? Color.rgb(46, 53, 71) : Color.WHITE;
        TEXT = dark ? Color.WHITE : Color.BLACK;
        SUB = dark ? Color.rgb(170, 178, 195) : Color.rgb(110, 110, 120);
        BLUE = Color.rgb(0, 122, 255); GREEN = Color.rgb(52, 199, 89); RED = Color.rgb(255, 59, 48);
        SEP = dark ? Color.rgb(70, 78, 98) : Color.rgb(225, 225, 232);
        FIELD = dark ? Color.rgb(58, 66, 86) : Color.rgb(233, 233, 240);

        selLat = Double.longBitsToDouble(sp.getLong("sel_lat", Double.doubleToLongBits(selLat)));
        selLon = Double.longBitsToDouble(sp.getLong("sel_lon", Double.doubleToLongBits(selLon)));
        selName = sp.getString("sel_name", selName);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        content = new FrameLayout(this);
        root.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        tabBar = new LinearLayout(this);
        tabBar.setBackgroundColor(CARD);
        View tabSep = new View(this); tabSep.setBackgroundColor(SEP);
        root.addView(tabSep, new LinearLayout.LayoutParams(-1, 1));
        root.addView(tabBar, new LinearLayout.LayoutParams(-1, dp(64)));
        setContentView(root);
        buildTabs();
        showTab(0);
        requestPerms();
    }

    void requestPerms() {
        List<String> need = new ArrayList<>();
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) ActivityCompat.requestPermissions(this, need.toArray(new String[0]), 1);
    }

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }

    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color); g.setCornerRadius(dp(radius));
        return g;
    }

    TextView tv(String s, int size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s); t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    Button iosBtn(String s, int bg, int fg) {
        Button b = new Button(this);
        b.setText(s); b.setTextSize(16); b.setTextColor(fg);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(round(bg, 16));
        b.setStateListAnimator(null);
        b.setAllCaps(false);
        b.setMinHeight(dp(50));
        return b;
    }

    LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(round(CARD, 20));
        c.setElevation(dp(1));
        c.setPadding(dp(16), dp(14), dp(16), dp(14));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), dp(8), dp(16), dp(8));
        c.setLayoutParams(lp);
        return c;
    }

    View sep() { View v = new View(this); v.setBackgroundColor(SEP);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, 1); lp.leftMargin = dp(16); v.setLayoutParams(lp); return v; }
    TextView sectionTitle(String t) { TextView x = tv(t, 20, TEXT, true); x.setPadding(dp(20), dp(18), dp(20), dp(4)); return x; }
    TextView subtitle(String t) { TextView x = tv(t, 14, SUB, false); x.setPadding(dp(20), 0, dp(20), dp(8)); return x; }
    TextView iconChip(String glyph, int color) { TextView x = tv(glyph, 18, Color.WHITE, true); x.setGravity(Gravity.CENTER);
        x.setBackground(round(color, 10)); x.setLayoutParams(new LinearLayout.LayoutParams(dp(38), dp(38))); return x; }

    void buildTabs() {
        tabBar.removeAllViews();
        String[] names = {"定位", "应用", "收藏", "设置"};
        String[] icons = {"◎", "▦", "★", "⚙"};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(LinearLayout.VERTICAL);
            item.setGravity(Gravity.CENTER);
            TextView ic = tv(icons[i], 22, tab == i ? BLUE : SUB, false);
            ic.setGravity(Gravity.CENTER);
            TextView nm = tv(names[i], 11, tab == i ? BLUE : SUB, tab == i);
            nm.setGravity(Gravity.CENTER);
            item.addView(ic); item.addView(nm);
            item.setOnClickListener(v -> showTab(idx));
            tabBar.addView(item, new LinearLayout.LayoutParams(0, -1, 1));
        }
    }

    void showTab(int i) {
        tab = i; buildTabs(); content.removeAllViews();
        if (i == 0) content.addView(mapPage());
        else if (i == 1) content.addView(appsPage());
        else if (i == 2) content.addView(favPage());
        else content.addView(settingsPage());
    }

    LinearLayout header(String title, boolean gear) {
        LinearLayout h = new LinearLayout(this);
        h.setGravity(Gravity.CENTER_VERTICAL);
        h.setPadding(dp(20), dp(22), dp(16), dp(2));
        TextView t = tv(title, 34, TEXT, true);
        h.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        if (gear) {
            TextView g = tv("⚙", 20, BLUE, false);
            g.setGravity(Gravity.CENTER); g.setBackground(round(FIELD, 999));
            g.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
            g.setOnClickListener(v -> showTab(3));
            h.addView(g);
        }
        return h;
    }

    // ---------- Map page ----------
    View mapPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        page.addView(header("虚拟定位", true));
        page.addView(subtitle("选一个位置，把手机定位搬到全世界"));

        // search
        LinearLayout searchRow = new LinearLayout(this);
        searchRow.setPadding(dp(16), dp(6), dp(16), dp(6));
        EditText search = new EditText(this);
        search.setHint("🔍 搜中文或英文，如 东京 / Tokyo");
        search.setTextSize(15); search.setTextColor(TEXT); search.setHintTextColor(SUB);
        search.setBackground(round(FIELD, 999));
        search.setPadding(dp(18), dp(10), dp(18), dp(10));
        search.setSingleLine(true);
        searchRow.addView(search, new LinearLayout.LayoutParams(0, dp(50), 1));
        Button go = iosBtn("搜索", BLUE, Color.WHITE);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(dp(80), dp(50));
        glp.leftMargin = dp(8);
        searchRow.addView(go, glp);
        page.addView(searchRow);
        go.setOnClickListener(v -> doSearch(search.getText().toString().trim()));

        // map card
        FrameLayout mapWrap = new FrameLayout(this);
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(-1, dp(360));
        mlp.setMargins(dp(16), dp(8), dp(16), dp(8));
        mapWrap.setLayoutParams(mlp);
        map = new MapView(this);
        map.dark = dark;
        map.setCenter(selLat, selLon, selName.contains("北极") ? 3 : 11);
        map.listener = (lat, lon) -> {
            selLat = lat; selLon = lon; selName = "地图选点";
            updateCoord();
        };
        mapWrap.setBackground(round(CARD, 20)); mapWrap.setClipToOutline(true);
        mapWrap.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View v, android.graphics.Outline o) { o.setRoundRect(0, 0, v.getWidth(), v.getHeight(), dp(20)); }
        });
        mapWrap.addView(map, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout zoomCol = new LinearLayout(this);
        zoomCol.setOrientation(LinearLayout.VERTICAL);
        Button zp = iosBtn("+", CARD, TEXT); Button zm = iosBtn("−", CARD, TEXT);
        zoomCol.addView(zp, new LinearLayout.LayoutParams(dp(48), dp(48)));
        LinearLayout.LayoutParams zlp = new LinearLayout.LayoutParams(dp(48), dp(48));
        zlp.topMargin = dp(8);
        zoomCol.addView(zm, zlp);
        zp.setOnClickListener(v -> map.zoomIn());
        zm.setOnClickListener(v -> map.zoomOut());
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(-2, -2, Gravity.END | Gravity.CENTER_VERTICAL);
        flp.rightMargin = dp(10);
        mapWrap.addView(zoomCol, flp);
        page.addView(mapWrap);
        TextView tip = tv("点地图选位置，拖动移动，双指捏合缩放。地图为 OpenStreetMap（未内置 Google 地图密钥）；下方可一键在 Google 地图打开核对。", 12, SUB, false);
        tip.setPadding(dp(20), dp(2), dp(20), dp(4));
        page.addView(tip);

        // selected card
        LinearLayout sel = card();
        placeText = tv(selName, 20, TEXT, true);
        coordText = tv("", 14, SUB, false);
        statusText = tv("", 14, SUB, false);
        sel.addView(placeText); sel.addView(coordText); sel.addView(statusText);
        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setPadding(0, dp(12), 0, 0);
        startBtn = iosBtn("确定 · 开始虚拟定位", BLUE, Color.WHITE);
        btnRow.addView(startBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        Button fav = iosBtn("★ 收藏", FIELD, TEXT);
        LinearLayout.LayoutParams flp2 = new LinearLayout.LayoutParams(dp(92), dp(52));
        flp2.leftMargin = dp(10);
        btnRow.addView(fav, flp2);
        sel.addView(btnRow);
        Button gmap = iosBtn("在 Google 地图打开这个位置", FIELD, BLUE);
        LinearLayout.LayoutParams glp2 = new LinearLayout.LayoutParams(-1, dp(48));
        glp2.topMargin = dp(10);
        sel.addView(gmap, glp2);
        gmap.setOnClickListener(v -> {
            String uri = "https://www.google.com/maps/search/?api=1&query=" + selLat + "," + selLon;
            try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(uri))); }
            catch (Exception e) { toast("打不开浏览器"); }
        });
        fav.setOnClickListener(v -> { addToList("favs", selName, selLat, selLon); toast("已收藏：" + selName); });
        startBtn.setOnClickListener(v -> toggleMock());
        page.addView(sel);

        // cities
page.addView(sectionTitle("全世界热门地点"));
        LinearLayout cityCard = card();
        cityCard.setPadding(0, dp(4), 0, dp(4));
        int ci = 0;
        int[] chipColors = {BLUE, GREEN, Color.rgb(255,149,0), Color.rgb(175,82,222), Color.rgb(255,45,85), Color.rgb(90,200,250)};
        for (Object[] c : CITIES) {
            if (ci > 0) cityCard.addView(sep());
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(12), dp(10));
            row.setMinimumHeight(dp(58));
            row.addView(iconChip("◎", chipColors[ci % chipColors.length]));
            LinearLayout texts = new LinearLayout(this); texts.setOrientation(LinearLayout.VERTICAL);
            texts.setPadding(dp(12), 0, 0, 0);
            texts.addView(tv((String) c[0], 16, TEXT, false));
            texts.addView(tv(enName((String) c[0]) + " · " + String.format(Locale.US, "%.4f, %.4f", (double) c[1], (double) c[2]), 13, SUB, false));
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            row.addView(tv("›", 22, SUB, false));
            row.setOnClickListener(v -> selectPlace((String) c[0], (double) c[1], (double) c[2], true));
            cityCard.addView(row);
            ci++;
        }
        page.addView(cityCard);
        updateCoord();
        refreshStatus();
        return scroll;
    }

    LinearLayout listRow(String title, String sub) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(12));
        row.setMinimumHeight(dp(52));
        row.addView(tv(title, 16, TEXT, false));
        if (sub != null && !sub.isEmpty()) row.addView(tv(sub, 13, SUB, false));
        return row;
    }

    void selectPlace(String name, double lat, double lon, boolean scrollTop) {
        selName = name; selLat = lat; selLon = lon;
        saveSel();
        if (map != null) map.setCenter(lat, lon, name.contains("北极") ? 3 : 12);
        updateCoord();
        toast("已选：" + name + "，点「确定」开始");
    }

    void saveSel() {
        sp.edit().putLong("sel_lat", Double.doubleToLongBits(selLat))
                .putLong("sel_lon", Double.doubleToLongBits(selLon))
                .putString("sel_name", selName).apply();
    }

    void updateCoord() {
        if (placeText != null) placeText.setText(selName);
        if (coordText != null) coordText.setText(String.format(Locale.US, "纬度 %.6f · 经度 %.6f", selLat, selLon));
        saveSel();
    }

    boolean isRunning() { return MockService.running || sp.getBoolean("running", false); }

    void refreshStatus() {
        if (statusText == null || startBtn == null) return;
        if (isRunning()) {
            String rn = sp.getString("run_name", "");
            statusText.setText("● 正在虚拟定位" + (rn.isEmpty() ? "" : "：" + rn));
            statusText.setTextColor(GREEN);
            startBtn.setText("停止虚拟定位");
            startBtn.setBackground(round(RED, 16));
        } else {
            statusText.setText(MockService.lastError.isEmpty() ? "○ 未启动。选好位置点确定。" : MockService.lastError);
            statusText.setTextColor(MockService.lastError.isEmpty() ? SUB : RED);
            startBtn.setText("确定 · 开始虚拟定位");
            startBtn.setBackground(round(BLUE, 16));
        }
    }

    void toggleMock() {
        if (isRunning()) {
            Intent i = new Intent(this, MockService.class).setAction(MockService.ACTION_STOP);
            startService(i);
            sp.edit().putBoolean("running", false).apply();
            MockService.running = false;
            toast("已停止，恢复真实定位");
            refreshStatus();
            return;
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            requestPerms();
            toast("请先允许定位权限");
            return;
        }
        addToList("history", selName, selLat, selLon);
        Intent i = new Intent(this, MockService.class).setAction(MockService.ACTION_START)
                .putExtra("lat", selLat).putExtra("lon", selLon).putExtra("name", selName);
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(i); else startService(i);
        toast("正在启动虚拟定位…");
        if (statusText != null) statusText.postDelayed(this::refreshStatus, 900);
    }

    void doSearch(String q) {
        if (q.isEmpty()) { toast("先输入要搜的地点"); return; }
        for (Object[] c : CITIES) {
            if (((String) c[0]).contains(q) || enName((String) c[0]).toLowerCase(Locale.ROOT).contains(q.toLowerCase(Locale.ROOT))) { selectPlace((String) c[0], (double) c[1], (double) c[2], true); return; }
        }
        toast("正在搜索：" + q);
        new Thread(() -> {
            try {
                String u = "https://nominatim.openstreetmap.org/search?format=json&limit=1&accept-language=zh-CN,en&namedetails=1&q=" + URLEncoder.encode(q, "UTF-8");
                HttpURLConnection conn = (HttpURLConnection) new URL(u).openConnection();
                conn.setRequestProperty("User-Agent", "VirtualLocation/1.1 (Android)");
                conn.setConnectTimeout(10000); conn.setReadTimeout(10000);
                BufferedReader br = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                StringBuilder sb = new StringBuilder(); String line;
                while ((line = br.readLine()) != null) sb.append(line);
                JSONArray arr = new JSONArray(sb.toString());
                if (arr.length() == 0) { runOnUiThread(() -> toast("没搜到，换个名字或直接点地图选")); return; }
                JSONObject o = arr.getJSONObject(0);
                double lat = o.getDouble("lat"), lon = o.getDouble("lon");
                String name = o.optString("display_name", q);
                JSONObject nd = o.optJSONObject("namedetails");
                if (nd != null) {
                    String zh = nd.optString("name:zh", ""), en = nd.optString("name:en", "");
                    if (!zh.isEmpty() && !en.isEmpty()) name = zh + " · " + en;
                    else if (!zh.isEmpty()) name = zh;
                }
                if (name.length() > 40) name = name.substring(0, 40);
                final String fn = name;
                runOnUiThread(() -> selectPlace(fn, lat, lon, true));
            } catch (Exception e) {
                runOnUiThread(() -> toast("搜索失败，检查网络，或点地图选位置"));
            }
        }).start();
    }

    // ---------- storage lists ----------
    JSONArray getList(String key) {
        try { return new JSONArray(sp.getString(key, "[]")); } catch (Exception e) { return new JSONArray(); }
    }
    void addToList(String key, String name, double lat, double lon) {
        JSONArray arr = getList(key);
        JSONArray out = new JSONArray();
        try {
            JSONObject o = new JSONObject();
            o.put("name", name); o.put("lat", lat); o.put("lon", lon);
            out.put(o);
            for (int i = 0; i < arr.length() && out.length() < 50; i++) {
                JSONObject x = arr.getJSONObject(i);
                if (Math.abs(x.optDouble("lat") - lat) < 1e-6 && Math.abs(x.optDouble("lon") - lon) < 1e-6) continue;
                out.put(x);
            }
        } catch (Exception ignored) {}
        sp.edit().putString(key, out.toString()).apply();
    }
    void removeFromList(String key, int idx) {
        JSONArray arr = getList(key); JSONArray out = new JSONArray();
        for (int i = 0; i < arr.length(); i++) if (i != idx) out.put(arr.opt(i));
        sp.edit().putString(key, out.toString()).apply();
    }

    // ---------- Apps page ----------
    View appsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        page.addView(header("应用", true));
        page.addView(subtitle("开启虚拟定位后，点应用直接打开"));
        TextView note = tv("把应用加进来，虚拟定位开启后点它直接打开。说明：安卓模拟定位是全系统生效的（无需 root），不是只对单个应用；这里的列表是快捷入口。", 13, SUB, false);
        note.setPadding(dp(20), 0, dp(20), dp(6)); note.setLineSpacing(0, 1.25f);
        page.addView(note);
        Button add = iosBtn("＋ 添加应用", BLUE, Color.WHITE);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(-1, dp(52));
        alp.setMargins(dp(16), dp(8), dp(16), dp(8));
        page.addView(add, alp);
        add.setOnClickListener(v -> pickApp());

        JSONArray apps = getList("apps");
        if (apps.length() == 0) {
            LinearLayout c = card();
            c.addView(tv("还没有添加应用", 16, TEXT, true));
            c.addView(tv("点上面「添加应用」，从手机已安装应用里选。", 14, SUB, false));
            page.addView(c);
        } else {
            LinearLayout c = card(); c.setPadding(0, dp(4), 0, dp(4));
            for (int i = 0; i < apps.length(); i++) {
                JSONObject o = apps.optJSONObject(i);
                if (o == null) continue;
                final String pkg = o.optString("pkg"), name = o.optString("name");
                final int idx = i;
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(16), dp(10), dp(8), dp(10));
                row.setMinimumHeight(dp(56));
                try {
                    ImageView iv = new ImageView(this);
                    iv.setImageDrawable(getPackageManager().getApplicationIcon(pkg));
                    row.addView(iv, new LinearLayout.LayoutParams(dp(40), dp(40)));
                } catch (Exception ignored) {}
                LinearLayout texts = new LinearLayout(this);
                texts.setOrientation(LinearLayout.VERTICAL);
                texts.setPadding(dp(12), 0, 0, 0);
                texts.addView(tv(name, 16, TEXT, false));
                texts.addView(tv(pkg, 12, SUB, false));
                row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
                TextView del = tv("移除", 14, RED, false);
                del.setPadding(dp(12), dp(12), dp(12), dp(12));
                del.setOnClickListener(v -> { removeFromList("apps", idx); showTab(1); });
                row.addView(del);
                row.setOnClickListener(v -> launchApp(pkg, name));
                c.addView(row);
            }
            page.addView(c);
        }
        return scroll;
    }

    void launchApp(String pkg, String name) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i == null) { toast(name + " 打不开（可能已卸载）"); return; }
        toast(isRunning() ? "虚拟定位中，打开 " + name : "还没开启虚拟定位，先去定位页点确定");
        startActivity(i);
    }

    void pickApp() {
        toast("正在读取已安装应用…");
        new Thread(() -> {
            Intent main = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            List<ResolveInfo> list = getPackageManager().queryIntentActivities(main, 0);
            List<String[]> items = new ArrayList<>();
            for (ResolveInfo ri : list) {
                String pkg = ri.activityInfo.packageName;
                if (pkg.equals(getPackageName())) continue;
                String label = ri.loadLabel(getPackageManager()).toString();
                boolean dup = false;
                for (String[] x : items) if (x[1].equals(pkg)) { dup = true; break; }
                if (!dup) items.add(new String[]{label, pkg});
            }
            items.sort((a, b) -> a[0].compareTo(b[0]));
            runOnUiThread(() -> showAppPicker(items));
        }).start();
    }

    void showAppPicker(List<String[]> items) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(dp(16), dp(12), dp(16), 0);
        EditText search = new EditText(this);
        search.setHint("搜索应用");
        search.setBackground(round(FIELD, 999));
        search.setPadding(dp(18), dp(10), dp(18), dp(10));
        search.setTextColor(TEXT); search.setHintTextColor(SUB);
        wrap.addView(search, new LinearLayout.LayoutParams(-1, dp(46)));
        ScrollView sv = new ScrollView(this);
        LinearLayout listBox = new LinearLayout(this);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        wrap.addView(sv, new LinearLayout.LayoutParams(-1, dp(420)));
        AlertDialog dlg = new AlertDialog.Builder(this).setTitle("添加应用").setView(wrap)
                .setNegativeButton("取消", null).create();
        Runnable fill = () -> {
            listBox.removeAllViews();
            String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
            int shown = 0;
            for (String[] it : items) {
                if (!q.isEmpty() && !it[0].toLowerCase(Locale.ROOT).contains(q) && !it[1].contains(q)) continue;
                if (++shown > 200) break;
                LinearLayout row = new LinearLayout(this);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(6), dp(9), dp(6), dp(9));
                row.setMinimumHeight(dp(52));
                try {
                    ImageView iv = new ImageView(this);
                    iv.setImageDrawable(getPackageManager().getApplicationIcon(it[1]));
                    row.addView(iv, new LinearLayout.LayoutParams(dp(38), dp(38)));
                } catch (Exception ignored) {}
                TextView t = tv(it[0], 16, TEXT, false);
                t.setPadding(dp(12), 0, 0, 0);
                row.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
                row.addView(tv("＋", 20, BLUE, true));
                row.setOnClickListener(v -> {
                    JSONArray arr = getList("apps");
                    for (int i = 0; i < arr.length(); i++)
                        if (arr.optJSONObject(i) != null && arr.optJSONObject(i).optString("pkg").equals(it[1])) {
                            toast(it[0] + " 已经添加过了"); return;
                        }
                    try {
                        JSONObject o = new JSONObject(); o.put("name", it[0]); o.put("pkg", it[1]);
                        arr.put(o);
                        sp.edit().putString("apps", arr.toString()).apply();
                    } catch (Exception ignored) {}
                    toast("已添加：" + it[0]);
                    dlg.dismiss(); showTab(1);
                });
                listBox.addView(row);
            }
            if (shown == 0) listBox.addView(tv("没找到这个应用", 15, SUB, false));
        };
        fill.run();
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            public void onTextChanged(CharSequence s, int a, int b, int c) { fill.run(); }
            public void afterTextChanged(Editable s) {}
        });
        dlg.show();
    }

    // ---------- Favorites ----------
    View favPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        page.addView(header("收藏", true));
        page.addView(subtitle("收藏和最近用过的位置，点一下就选好"));
        page.addView(placeList("★ 我的收藏", "favs", "还没有收藏。在定位页选好位置点「★ 收藏」。"));
        page.addView(placeList("最近使用", "history", "还没有记录。开始一次虚拟定位后会出现在这里。"));
        return scroll;
    }

    View placeList(String title, String key, String empty) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
wrap.addView(sectionTitle(title));
        JSONArray arr = getList(key);
        LinearLayout c = card(); c.setPadding(0, dp(4), 0, dp(4));
        if (arr.length() == 0) {
            TextView e = tv(empty, 14, SUB, false);
            e.setPadding(dp(16), dp(12), dp(16), dp(12));
            c.addView(e);
        }
        for (int i = 0; i < arr.length(); i++) {
            JSONObject o = arr.optJSONObject(i);
            if (o == null) continue;
            final int idx = i;
            final String name = o.optString("name");
            final double lat = o.optDouble("lat"), lon = o.optDouble("lon");
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(10), dp(8), dp(10));
            row.setMinimumHeight(dp(54));
            LinearLayout texts = new LinearLayout(this);
            texts.setOrientation(LinearLayout.VERTICAL);
            texts.addView(tv(name, 16, TEXT, false));
            texts.addView(tv(String.format(Locale.US, "%.6f, %.6f", lat, lon), 13, SUB, false));
            row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));
            TextView del = tv("删除", 14, RED, false);
            del.setPadding(dp(12), dp(12), dp(12), dp(12));
            del.setOnClickListener(v -> { removeFromList(key, idx); showTab(2); });
            row.addView(del);
            row.setOnClickListener(v -> { selectPlace(name, lat, lon, true); showTab(0); });
            c.addView(row);
        }
        wrap.addView(c);
        return wrap;
    }

    // ---------- Settings ----------
    View settingsPage() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(page);
        page.addView(header("设置", false));
        page.addView(subtitle("第一次使用先看这里"));

        LinearLayout guide = card();
        guide.addView(tv("第一次使用（不用 root）", 18, TEXT, true));
        guide.addView(tv("1. 打开手机 设置 → 关于手机，连点「版本号」7 次，开启开发者选项\n"
                + "2. 设置 → 系统 → 开发者选项 → 选择模拟位置信息应用\n"
                + "3. 选择「虚拟定位」\n"
                + "4. 回到本应用，选位置点「确定」\n"
                + "没选这一步，虚拟定位启动不了，这是安卓系统规定。", 14, SUB, false));
        Button dev = iosBtn("打开开发者选项", BLUE, Color.WHITE);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, dp(50));
        dlp.topMargin = dp(12);
        guide.addView(dev, dlp);
        dev.setOnClickListener(v -> {
            try { startActivity(new Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)); }
            catch (Exception e) {
                try { startActivity(new Intent(Settings.ACTION_SETTINGS)); }
                catch (Exception e2) { toast("请手动到系统设置里找开发者选项"); }
            }
        });
        page.addView(guide);

        LinearLayout theme = card();
        theme.addView(tv("外观", 17, TEXT, true));
        String[] modes = {"跟随系统", "白天", "夜晚（柔和深蓝灰）"};
        int cur = sp.getInt("theme", 0);
        for (int i = 0; i < 3; i++) {
            final int m = i;
            LinearLayout row = listRow((cur == i ? "● " : "○ ") + modes[i], "");
            row.setOnClickListener(v -> {
                sp.edit().putInt("theme", m).apply();
                recreate();
            });
            theme.addView(row);
        }
        page.addView(theme);

        LinearLayout about = card();
        about.addView(tv("关于虚拟定位", 17, TEXT, true));
        about.addView(tv("版本 1.1\n把手机定位模拟到全世界任意地方，无需 root，使用安卓官方模拟定位（开发者选项）。\n"
                + "地图数据 © OpenStreetMap contributors；搜索由 Nominatim 提供。未内置 Google 地图密钥，可一键在 Google 地图打开位置核对。\n"
                + "注意：有些应用会检测模拟定位并拒绝使用，这是对方应用的规则，本应用无法绕过。滑掉应用不会停止定位，在通知栏或本页点停止。", 14, SUB, false));
        page.addView(about);
        return scroll;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    @Override protected void onResume() {
        super.onResume();
        if (tab == 0) refreshStatus();
    }
}

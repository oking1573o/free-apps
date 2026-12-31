
package com.xicun.freemusic;

import android.Manifest;
import android.content.*;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.text.*;
import android.view.*;
import android.widget.*;
import android.webkit.*;
import java.net.URLEncoder;
import androidx.appcompat.app.*;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.*;
import com.bumptech.glide.Glide;
import com.google.android.material.button.MaterialButton;
import com.google.android.material.card.MaterialCardView;
import com.google.android.material.materialswitch.MaterialSwitch;
import com.google.android.material.slider.Slider;
import org.json.*;
import java.util.*;

public class MainActivity extends AppCompatActivity implements PlayerService.Callback {
    private PlayerService svc; private boolean bound;
    private final List<Song> localSongs = new ArrayList<>(), sourceSongs = new ArrayList<>();
    private final List<MusicSource> sources = new ArrayList<>();
    private MusicSource currentSource;
    private TextView srcDetailInfo, srcDetailTitle;
    private RecyclerView srcTrackRv;
    private SongAdapter srcTrackAdapter;
    private final List<Song> srcDetailTracks = new ArrayList<>();
    private final List<Song> displayed = new ArrayList<>();
    private SongAdapter adapter;
    private int tab = 0; //0 all 1 local 2 source
    private String query = "";
    private FrameLayout root;
    private View mainPage, playerPage, settingsPage, effectsPage, aboutPage, sourcePage, lxPage;
    private LxMusic lx; private TextView lxStatus; private LinearLayout lxResults;
    private EditText lxSearchInput, homeSearchInput;
    private java.util.List<LxMusic.LxSong> lxResultsList = new ArrayList<>();
    private java.util.List<LxMusic.LxSong> lxQueue = new ArrayList<>();
    private int lxQueueIndex = -1; private boolean lxQueueActive = false;
    private MaterialButton lxPlayAllBtn, lxShuffleBtn, homePlayAllBtn, homeShuffleBtn, srcPlayAllBtn, srcShuffleBtn;
    private boolean lxResolving = false; private int lxGen = 0;
    private int lxSkipAttempts = 0;
    private TextView miniTitle, miniArtist, pTitle, pArtist, pTime, pDur, modeBtn, emptyView;
    private ImageView miniPlayIcon, playIcon, shuffleIcon, repeatIcon, miniHeart, pHeart;
    private ImageView[] bottomIcons; private TextView[] bottomLabels;
    private View miniProgressFill; private MaterialButton[] tabBtns; private LinearLayout bottomBar;
    private View miniPlayer;
    private View miniRestoreBtn;
    private View homeHeader, playlistHeader, sourceHeader, radioHeader;
    private int pageMode = 0; //0 home 1 source 2 radio 3 my
    private int radioFilter = 0; private MaterialButton[] radioChips;
    private String radioQuery = ""; private String srcDetailQuery = "";
    private String sourceQuery = "";
    private final List<MusicSource> srcSearchSources = new ArrayList<>();
    private final List<Song> srcSearchSongs = new ArrayList<>();
    // Mini player: hidden until playback is started; user can shrink-hide it,
    // and any explicit play action brings it back.
    private boolean playbackStarted = false;
    private boolean miniDismissed = false;
    private String lastRecentUri="";
    private String shownArtUri=null; private Boolean shownPlaying=null; private int shownMode=-1;
    private TextView fxStatusView;
    private ImageView miniArt, pArt;
        private SeekBar seek; private boolean seeking;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() { public void run() { refreshPlayer(); handler.postDelayed(this, 500); } };

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + 0.5f); }
    int col(int id) { return ContextCompat.getColor(this, id); }
    SharedPreferences prefs() { return getSharedPreferences("free_music", MODE_PRIVATE); }

    @Override protected void onCreate(Bundle b) {
        applyThemeMode();
        super.onCreate(b);
        root = new FrameLayout(this);
        root.setBackgroundColor(col(R.color.bg));
        setContentView(root);
        mainPage = buildMain(); playerPage = buildPlayer(); settingsPage = buildSettings();
        effectsPage = buildEffects(); aboutPage = buildAbout(); sourcePage = buildSourceDetail();
        lxPage = buildLx();
        for (View v : new View[]{mainPage, playerPage, settingsPage, effectsPage, aboutPage, sourcePage, lxPage}) root.addView(v);
        // Mini player is a global overlay (it used to live inside mainPage,
        // so the LX page covered it and playback showed no mini bar).
        detachToOverlay(miniPlayer, dp(14), dp(84));
        detachToOverlay(miniRestoreBtn, dp(16), dp(84));
        // hidden 1px LX script engine WebView
        FrameLayout.LayoutParams lxLp = new FrameLayout.LayoutParams(1, 1);
        lx.web.setAlpha(0f); root.addView(lx.web, lxLp);
        show(mainPage);
        handler.postDelayed(() -> { if (lx != null) lx.ensureLoaded(); }, 5000);
        ensurePermission();
        // Parse cached sources (hundreds of preset tracks) off the main
        // thread so first frame is not blocked on slow devices.
        new Thread(() -> {
            loadSources();
            runOnUiThread(() -> { refreshList(); ensurePresetSources(); });
        }).start();
        Intent i = new Intent(this, PlayerService.class);
        startService(i); bindService(i, conn, BIND_AUTO_CREATE);
        handler.post(ticker);
    }
    void applyThemeMode() {
        int m = prefs().getInt("theme", 2); //0 day 1 night 2 system
        AppCompatDelegate.setDefaultNightMode(m == 0 ? AppCompatDelegate.MODE_NIGHT_NO
            : m == 1 ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
    }
    private final ServiceConnection conn = new ServiceConnection() {
        public void onServiceConnected(ComponentName n, IBinder ib) {
            svc = ((PlayerService.LocalBinder) ib).get(); bound = true; svc.setCallback(MainActivity.this);
            svc.applyEffects();
            if (svc.current() != null && svc.isPlaying()) markPlaybackStarted();
            refreshPlayer();
        }
        public void onServiceDisconnected(ComponentName n) { bound = false; svc = null; }
    };
    @Override protected void onDestroy() {
        handler.removeCallbacks(ticker);
        if (bound) { try { unbindService(conn); } catch (Exception ignored) {} }
        super.onDestroy();
    }
    @Override public void onBackPressed() {
        if (lxPage.getVisibility() == View.VISIBLE) show(mainPage);
        else if (playerPage.getVisibility() == View.VISIBLE) shrinkToMini();
        else if (settingsPage.getVisibility() == View.VISIBLE || sourcePage.getVisibility() == View.VISIBLE) show(mainPage);
        else if (effectsPage.getVisibility() == View.VISIBLE || aboutPage.getVisibility() == View.VISIBLE) show(settingsPage);
        else super.onBackPressed();
    }
    void show(View page) {
        for (View v : new View[]{mainPage, playerPage, settingsPage, effectsPage, aboutPage, sourcePage, lxPage})
            v.setVisibility(v == page ? View.VISIBLE : View.GONE);
        if (page == effectsPage) rebuildEffects();
        if (page == lxPage && lx != null) lx.ensureLoaded();
        refreshPlayer();
    }
    void detachToOverlay(View v, int sideMargin, int bottomMargin) {
        if (v == null) return;
        if (v.getParent() instanceof ViewGroup) ((ViewGroup) v.getParent()).removeView(v);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(-1, -2);
        lp.gravity = Gravity.BOTTOM;
        lp.setMargins(sideMargin, 0, sideMargin, bottomMargin);
        root.addView(v, lp);
    }
    void updateMiniVisibility() {
        boolean hasSong = svc != null && svc.current() != null;
        boolean onPlayer = playerPage != null && playerPage.getVisibility() == View.VISIBLE;
        boolean showMini = playbackStarted && !miniDismissed && hasSong && !onPlayer;
        int bottom = (mainPage != null && mainPage.getVisibility() == View.VISIBLE) ? dp(84) : dp(16);
        for (View v : new View[]{miniPlayer, miniRestoreBtn}) {
            if (v != null && v.getLayoutParams() instanceof FrameLayout.LayoutParams) {
                FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) v.getLayoutParams();
                if (lp.bottomMargin != bottom) { lp.bottomMargin = bottom; v.setLayoutParams(lp); }
            }
        }
        if (miniPlayer != null)
            miniPlayer.setVisibility(showMini ? View.VISIBLE : View.GONE);
        // Restore handle: mini hidden but a song is current (playing or
        // paused) -> pink note button above the bottom bar brings it back.
        if (miniRestoreBtn != null)
            miniRestoreBtn.setVisibility(hasSong && !showMini && !onPlayer
                ? View.VISIBLE : View.GONE);
    }
    void markPlaybackStarted() {
        playbackStarted = true;
        miniDismissed = false;
        updateMiniVisibility();
    }
    void hideMiniPlayer() {
        miniDismissed = true;
        updateMiniVisibility();
    }
    // Big player shrinks back to the mini player form.
    void shrinkToMini() {
        if (svc != null && svc.current() != null) markPlaybackStarted();
        show(mainPage);
        updateMiniVisibility();
    }

    // ---------- helpers ----------
    TextView tv(String s, int sp, boolean bold, int color) {
        TextView t = new TextView(this); t.setText(s); t.setTextSize(sp);
        t.setTextColor(col(color)); if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }
    MaterialButton btn(String s) {
        MaterialButton b = new MaterialButton(this); b.setText(s); b.setAllCaps(false);
        b.setCornerRadius(dp(20)); b.setMinHeight(dp(48)); return b;
    }
    GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable(); g.setColor(color); g.setCornerRadius(dp(radius)); return g;
    }
    LinearLayout col() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    View header(String title, Runnable back) {
        LinearLayout h = row(); h.setPadding(dp(16), dp(40), dp(16), dp(8));
        if (back != null) {
            ImageView bk = iconView("chevronLeft", R.color.textPrimary, 48);
            bk.setContentDescription("返回");
            bk.setOnClickListener(v -> back.run()); h.addView(bk);
        }
        TextView t = tv(title, 24, true, R.color.textPrimary);
        h.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        return h;
    }
    ScrollView scroll(View content) {
        ScrollView s = new ScrollView(this); s.addView(content);
        s.setLayoutParams(new FrameLayout.LayoutParams(-1, -1)); return s;
    }


    // ---------- vector icons (Material paths, 24dp, unified) ----------
    int iconRes(String kind) {
        switch (kind) {
            case "gear": return R.drawable.ic_gear;
            case "search": return R.drawable.ic_search;
            case "heart": return R.drawable.ic_heart;
            case "heartFill": return R.drawable.ic_heart_fill;
            case "play": return R.drawable.ic_play;
            case "pause": return R.drawable.ic_pause;
            case "next": return R.drawable.ic_next;
            case "prev": return R.drawable.ic_prev;
            case "shuffle": return R.drawable.ic_shuffle;
            case "repeat": return R.drawable.ic_repeat;
            case "repeatOne": return R.drawable.ic_repeat_one;
            case "home": return R.drawable.ic_home;
            case "compass": return R.drawable.ic_compass;
            case "list": return R.drawable.ic_list;
            case "person": return R.drawable.ic_person;
            case "bars": return R.drawable.ic_bars;
            case "note": return R.drawable.ic_note;
            case "down": return R.drawable.ic_down;
            case "download": return R.drawable.ic_download;
            case "dots": return R.drawable.ic_dots;
            case "clock": return R.drawable.ic_clock;
            case "share": return R.drawable.ic_share;
            case "sliders": return R.drawable.ic_sliders;
            case "plus": return R.drawable.ic_plus;
            case "delete": return R.drawable.ic_delete;
            case "refresh": return R.drawable.ic_refresh;
            case "volumeDown": return R.drawable.ic_volume_down;
            case "volumeUp": return R.drawable.ic_volume_up;
            case "chevronRight": return R.drawable.ic_chevron_right;
            case "chevronLeft": return R.drawable.ic_chevron_left;
            case "moon": return R.drawable.ic_moon;
            case "sun": return R.drawable.ic_sun;
            case "check": return R.drawable.ic_check;
            case "close": return R.drawable.ic_close;
            case "info": return R.drawable.ic_info;
            case "exit": return R.drawable.ic_exit;
            case "source": return R.drawable.ic_source;
            default: return R.drawable.ic_note;
        }
    }
    // sizeDp = touch box (>=48 for buttons); glyph itself is 24dp centered
    ImageView iconView(String kind, int colorRes, int sizeDp) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes(kind));
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(col(colorRes)));
        iv.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        int pad = Math.max(0, (sizeDp - 24) / 2);
        iv.setPadding(dp(pad), dp(pad), dp(pad), dp(pad));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(sizeDp), dp(sizeDp)));
        return iv;
    }
    void setIcon(ImageView iv, String kind, int color) {
        if (iv == null) return;
        iv.setImageResource(iconRes(kind));
        iv.setImageTintList(android.content.res.ColorStateList.valueOf(color));
    }
    void styleSlider(Slider sl) {
        // iOS style: thin track, white round thumb, no tick dots
        sl.setTrackHeight(dp(4));
        sl.setThumbRadius(dp(13));
        sl.setThumbStrokeWidth(dp(1));
        sl.setThumbStrokeColor(android.content.res.ColorStateList.valueOf(0x1F000000));
        sl.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        sl.setTrackActiveTintList(android.content.res.ColorStateList.valueOf(0xFF34C759));
        sl.setTrackInactiveTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        sl.setTickActiveTintList(android.content.res.ColorStateList.valueOf(0x00000000));
        sl.setTickInactiveTintList(android.content.res.ColorStateList.valueOf(0x00000000));
        sl.setHaloTintList(android.content.res.ColorStateList.valueOf(0x2234C759));
        sl.setLabelBehavior(com.google.android.material.slider.LabelFormatter.LABEL_GONE);
    }
    void styleSeekBar(SeekBar sb) {
        sb.setProgressTintList(android.content.res.ColorStateList.valueOf(col(R.color.textPrimary)));
        sb.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        GradientDrawable thumb = new GradientDrawable();
        thumb.setShape(GradientDrawable.OVAL); thumb.setColor(0xFFFFFFFF);
        thumb.setStroke(dp(1), 0x1F000000); thumb.setSize(dp(20), dp(20));
        sb.setThumb(thumb); sb.setSplitTrack(false);
    }
    private final java.util.Map<String, Bitmap> placeholderCache = new java.util.HashMap<>();
    Bitmap coverPlaceholder(Song s) {
        String key = s.title + "\u0001" + s.artist;
        Bitmap cached = placeholderCache.get(key);
        if (cached != null) return cached;
        Bitmap made = makePlaceholder(s);
        if (placeholderCache.size() > 64) placeholderCache.clear();
        placeholderCache.put(key, made);
        return made;
    }
    Bitmap makePlaceholder(Song s) {
        int[][] pal = {{0xFF7B61FF,0xFF3A86FF},{0xFFFF6B9D,0xFFFF9A56},{0xFF11998E,0xFF38EF7D},
            {0xFFFC4A1A,0xFFF7B733},{0xFF4776E6,0xFF8E54E9},{0xFF0F2027,0xFF2C5364},
            {0xFFEE9CA7,0xFFFFDDE1},{0xFF134E5E,0xFF71B280}};
        int[] pair = pal[Math.abs((s.title + s.artist).hashCode()) % pal.length];
        int sz = dp(160); Bitmap b = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        Paint pt = new Paint(Paint.ANTI_ALIAS_FLAG);
        pt.setShader(new LinearGradient(0, 0, sz, sz, pair[0], pair[1], Shader.TileMode.CLAMP));
        c.drawRect(0, 0, sz, sz, pt);
        android.graphics.drawable.Drawable note = ContextCompat.getDrawable(this, R.drawable.ic_note);
        if (note != null) {
            note = note.mutate();
            note.setTint(0xCCFFFFFF);
            note.setBounds((int)(sz*0.28f), (int)(sz*0.28f), (int)(sz*0.72f), (int)(sz*0.72f));
            note.draw(c);
        }
        return b;
    }
    void roundClip(View v, int radiusDp) {
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            public void getOutline(View view, Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(radiusDp));
            }
        });
    }
    boolean isFav(Song s) { return prefs().getStringSet("favs", new HashSet<>()).contains(s.uri); }
    void toggleFav(Song s) {
        Set<String> f = new HashSet<>(prefs().getStringSet("favs", new HashSet<>()));
        if (!f.remove(s.uri)) f.add(s.uri);
        prefs().edit().putStringSet("favs", f).apply();
        shownArtUri = null; refreshPlayer(); if (pageMode == 3) refreshList();
    }

    // ---------- main page ----------
    View buildMain() {
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        // Home-only chrome (title/search/quick buttons/hero/category tabs).
        // Hidden on the 歌单 bottom tab so each bottom tab shows only its own page.
        LinearLayout homeChrome = col(); homeHeader = homeChrome;
        LinearLayout h = row(); h.setPadding(dp(20), dp(44), dp(16), dp(4));
        LinearLayout titles = col();
        titles.addView(tv("Free Music", 30, true, R.color.textPrimary));
        titles.addView(tv("发现好音乐 · 你的源你做主", 14, false, R.color.textSecondary));
        h.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView gear = iconView("gear", R.color.textPrimary, 48);
        gear.setBackground(round(col(R.color.card), 24));
        gear.setOnClickListener(v -> show(settingsPage));
        h.addView(gear);
        homeChrome.addView(h);

        LinearLayout searchBox = row();
        searchBox.setBackground(round(col(R.color.card), 24));
        searchBox.setPadding(dp(10), 0, dp(6), 0);
        searchBox.addView(iconView("search", R.color.textSecondary, 36));
        EditText search = new EditText(this); homeSearchInput = search;
        search.setHint("搜索歌曲、歌手、专辑"); search.setSingleLine(true);
        search.setTextColor(col(R.color.textPrimary)); search.setHintTextColor(col(R.color.textSecondary));
        search.setBackground(null); search.setPadding(dp(2), dp(12), dp(12), dp(12));
        searchBox.addView(search, new LinearLayout.LayoutParams(0, dp(48), 1));
        ImageView clearSearch = iconView("close", R.color.textSecondary, 48);
        clearSearch.setContentDescription("清除搜索");
        clearSearch.setVisibility(View.GONE);
        clearSearch.setOnClickListener(v -> { search.setText(""); query = ""; refreshList(); });
        searchBox.addView(clearSearch);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(48));
        sp.setMargins(dp(20), dp(10), dp(20), dp(12)); searchBox.setLayoutParams(sp);
        search.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { query = e.toString().trim().toLowerCase(); clearSearch.setVisibility(e.length() > 0 ? View.VISIBLE : View.GONE); refreshList(); }
            public void beforeTextChanged(CharSequence s, int a, int b2, int c) {}
            public void onTextChanged(CharSequence s, int a, int b2, int c) {}
        });
        homeChrome.addView(searchBox);
        HorizontalScrollView tabScroll = new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout tabs = row(); tabs.setPadding(dp(20), 0, dp(12), dp(8));
        String[] names = {"全部歌曲", "最近播放", "本地音乐", "收藏"};
        tabBtns = new MaterialButton[4];
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            tabBtns[i] = btn(names[i]); tabBtns[i].setTextSize(14);
            tabBtns[i].setOnClickListener(v -> { tab = idx; styleTabs(tabBtns); refreshList(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(48));
            lp.setMargins(0, 0, dp(8), 0); tabs.addView(tabBtns[i], lp);
        }
        styleTabs(tabBtns);
        tabScroll.addView(tabs);
        homeChrome.addView(tabScroll);
        LinearLayout homePlayBtns = row();
        homePlayBtns.setPadding(dp(20), dp(2), dp(20), dp(10));
        homePlayAllBtn = btn("全部播放"); homePlayAllBtn.setTextSize(15);
        homePlayAllBtn.setOnClickListener(v -> homePlayAll(false));
        homePlayBtns.addView(homePlayAllBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        View homePlayGap = new View(this);
        homePlayBtns.addView(homePlayGap, new LinearLayout.LayoutParams(dp(12), dp(50)));
        homeShuffleBtn = btn("随机播放"); homeShuffleBtn.setTextSize(15);
        homeShuffleBtn.setOnClickListener(v -> homePlayAll(true));
        homePlayBtns.addView(homeShuffleBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        homeChrome.addView(homePlayBtns);
        styleHomePlayButtons(false);
        page.addView(homeChrome);
        // Source page header: LX search entry + add source.
        LinearLayout srcHead = col(); sourceHeader = srcHead;
        srcHead.setPadding(dp(20), dp(44), dp(20), dp(10));
        srcHead.addView(tv("源", 30, true, R.color.textPrimary));
        srcHead.addView(tv("你的音乐源，点源进入播放", 14, false, R.color.textSecondary));
        LinearLayout srcSearchBox = row();
        srcSearchBox.setBackground(round(col(R.color.card), 24));
        srcSearchBox.setPadding(dp(10), 0, dp(6), 0);
        srcSearchBox.addView(iconView("search", R.color.textSecondary, 36));
        EditText srcSearch = new EditText(this);
        srcSearch.setHint("搜索源和源里的歌曲"); srcSearch.setSingleLine(true);
        srcSearch.setTextColor(col(R.color.textPrimary)); srcSearch.setHintTextColor(col(R.color.textSecondary));
        srcSearch.setBackground(null); srcSearch.setPadding(dp(2), dp(12), dp(12), dp(12));
        srcSearchBox.addView(srcSearch, new LinearLayout.LayoutParams(0, dp(48), 1));
        ImageView clearSrcSearch = iconView("close", R.color.textSecondary, 48);
        clearSrcSearch.setContentDescription("清除搜索");
        clearSrcSearch.setVisibility(View.GONE);
        clearSrcSearch.setOnClickListener(v -> { srcSearch.setText(""); sourceQuery = ""; refreshList(); });
        srcSearchBox.addView(clearSrcSearch);
        LinearLayout.LayoutParams ssp = new LinearLayout.LayoutParams(-1, dp(48));
        ssp.setMargins(0, dp(12), 0, 0); srcSearchBox.setLayoutParams(ssp);
        srcSearch.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { sourceQuery = e.toString().trim().toLowerCase(); clearSrcSearch.setVisibility(e.length() > 0 ? View.VISIBLE : View.GONE); refreshList(); }
            public void beforeTextChanged(CharSequence s2, int a, int b2, int c) {}
            public void onTextChanged(CharSequence s2, int a, int b2, int c) {}
        });
        srcHead.addView(srcSearchBox);
        LinearLayout srcBtns = row(); srcBtns.setPadding(0, dp(12), 0, 0);
        MaterialButton lxEntry = btn("LX 音乐搜歌");
        lxEntry.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE01C73));
        lxEntry.setTextColor(0xFFFFFFFF);
        lxEntry.setOnClickListener(v -> openLxWithQuery(""));
        srcBtns.addView(lxEntry, new LinearLayout.LayoutParams(0, dp(52), 1));
        View srcGap = new View(this); srcBtns.addView(srcGap, new LinearLayout.LayoutParams(dp(12), dp(52)));
        MaterialButton addSrc = btn("添加源 ＋");
        addSrc.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        addSrc.setTextColor(0xFFE01C73);
        addSrc.setOnClickListener(v -> addSourceDialog());
        srcBtns.addView(addSrc, new LinearLayout.LayoutParams(0, dp(52), 1));
        srcHead.addView(srcBtns);
        srcHead.setVisibility(View.GONE);
        page.addView(srcHead);
        // Radio page header: category chips + update.
        LinearLayout radHead = col(); radioHeader = radHead;
        radHead.setPadding(dp(20), dp(44), dp(20), dp(6));
        LinearLayout radTitleRow = row();
        LinearLayout radTitles = col();
        radTitles.addView(tv("电台", 30, true, R.color.textPrimary));
        radTitles.addView(tv("中文电台与 GitHub 电台", 14, false, R.color.textSecondary));
        radTitleRow.addView(radTitles, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialButton radUpd = btn("更新");
        radUpd.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF34C759));
        radUpd.setTextColor(0xFFFFFFFF);
        radUpd.setOnClickListener(v -> { for (MusicSource s : sources) if (isRadioSource(s)) updateSource(s, false); toast("正在更新电台…"); });
        radTitleRow.addView(radUpd, new LinearLayout.LayoutParams(dp(88), dp(48)));
        radHead.addView(radTitleRow);
        HorizontalScrollView radScroll = new HorizontalScrollView(this);
        radScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout radChipsRow = row(); radChipsRow.setPadding(0, dp(12), dp(8), dp(8));
        String[] radNames = {"全部", "收藏", "普通话", "粤语", "流行", "古典", "爵士"};
        radioChips = new MaterialButton[radNames.length];
        for (int i = 0; i < radNames.length; i++) {
            final int idx = i;
            radioChips[i] = btn(radNames[i]); radioChips[i].setTextSize(14);
            radioChips[i].setOnClickListener(v -> { radioFilter = idx; styleRadioChips(); refreshList(); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(48));
            lp.setMargins(0, 0, dp(8), 0); radChipsRow.addView(radioChips[i], lp);
        }
        styleRadioChips();
        radScroll.addView(radChipsRow);
        radHead.addView(radScroll);
        // Radio search + add station / add radio source.
        LinearLayout radSearchBox = row();
        radSearchBox.setBackground(round(col(R.color.card), 24));
        radSearchBox.setPadding(dp(10), 0, dp(6), 0);
        radSearchBox.addView(iconView("search", R.color.textSecondary, 36));
        EditText radSearch = new EditText(this);
        radSearch.setHint("搜索电台"); radSearch.setSingleLine(true);
        radSearch.setTextColor(col(R.color.textPrimary)); radSearch.setHintTextColor(col(R.color.textSecondary));
        radSearch.setBackground(null); radSearch.setPadding(dp(2), dp(12), dp(12), dp(12));
        radSearchBox.addView(radSearch, new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams rsp = new LinearLayout.LayoutParams(-1, dp(48));
        rsp.setMargins(0, dp(2), 0, dp(10)); radSearchBox.setLayoutParams(rsp);
        radSearch.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { radioQuery = e.toString().trim().toLowerCase(); refreshList(); }
            public void beforeTextChanged(CharSequence s2, int a, int b2, int c) {}
            public void onTextChanged(CharSequence s2, int a, int b2, int c) {}
        });
        radHead.addView(radSearchBox);
        LinearLayout radBtns = row();
        MaterialButton addStation = btn("添加电台 ＋");
        addStation.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE01C73));
        addStation.setTextColor(0xFFFFFFFF);
        addStation.setOnClickListener(v -> addStationDialog());
        radBtns.addView(addStation, new LinearLayout.LayoutParams(0, dp(52), 1));
        View radGap = new View(this); radBtns.addView(radGap, new LinearLayout.LayoutParams(dp(12), dp(52)));
        MaterialButton addRadSrc = btn("添加电台源 ＋");
        addRadSrc.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        addRadSrc.setTextColor(0xFFE01C73);
        addRadSrc.setOnClickListener(v -> addRadioSourceDialog());
        radBtns.addView(addRadSrc, new LinearLayout.LayoutParams(0, dp(52), 1));
        radHead.addView(radBtns);
        radHead.setVisibility(View.GONE);
        page.addView(radHead);
        // My page header: favorites + settings/about entries.
        LinearLayout plHead = col(); playlistHeader = plHead;
        plHead.setPadding(dp(20), dp(44), dp(20), dp(10));
        plHead.addView(tv("我的", 30, true, R.color.textPrimary));
        plHead.addView(tv("收藏歌单", 14, false, R.color.textSecondary));
        LinearLayout myBtns = row(); myBtns.setPadding(0, dp(12), 0, 0);
        MaterialButton setBtn = btn("设置");
        setBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        setBtn.setTextColor(col(R.color.textPrimary));
        setBtn.setOnClickListener(v -> show(settingsPage));
        myBtns.addView(setBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        View myGap = new View(this); myBtns.addView(myGap, new LinearLayout.LayoutParams(dp(12), dp(52)));
        MaterialButton aboutBtn = btn("关于");
        aboutBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        aboutBtn.setTextColor(col(R.color.textPrimary));
        aboutBtn.setOnClickListener(v -> show(aboutPage));
        myBtns.addView(aboutBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        plHead.addView(myBtns);
        LinearLayout myBtns2 = row(); myBtns2.setPadding(0, dp(12), 0, 0);
        MaterialButton dlBtn = btn("下载的歌曲");
        dlBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        dlBtn.setTextColor(col(R.color.textPrimary));
        dlBtn.setOnClickListener(v -> showDownloads());
        myBtns2.addView(dlBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        View myGap2 = new View(this); myBtns2.addView(myGap2, new LinearLayout.LayoutParams(dp(12), dp(52)));
        MaterialButton fxBtn = btn("音效设置");
        fxBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        fxBtn.setTextColor(col(R.color.textPrimary));
        fxBtn.setOnClickListener(v -> show(effectsPage));
        myBtns2.addView(fxBtn, new LinearLayout.LayoutParams(0, dp(52), 1));
        plHead.addView(myBtns2);
        plHead.setVisibility(View.GONE);
        page.addView(plHead);

        emptyView = tv("", 15, false, R.color.textSecondary);
        emptyView.setGravity(Gravity.CENTER); emptyView.setPadding(dp(20), dp(30), dp(20), dp(30));
        page.addView(emptyView);

        RecyclerView rv = new RecyclerView(this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        adapter = new SongAdapter();
        rv.setAdapter(adapter);
        page.addView(rv, new LinearLayout.LayoutParams(-1, 0, 1));

        // mini player (hidden until playback starts; see updateMiniVisibility)
        MaterialCardView mini = new MaterialCardView(this);
        miniPlayer = mini;
        mini.setVisibility(View.GONE);
        mini.setRadius(dp(18)); mini.setCardBackgroundColor(col(R.color.bg)); mini.setCardElevation(dp(8));
        mini.setStrokeWidth(dp(1)); mini.setStrokeColor(col(R.color.card));
        LinearLayout miniCol = col();
        // Tap the chevron handle (or swipe down on it) to shrink-hide the mini
        // player; music keeps playing and it returns on the next play action.
        FrameLayout miniHide = new FrameLayout(this);
        miniHide.setContentDescription("缩小隐藏播放器");
        ImageView miniHideIcon = iconView("down", R.color.textSecondary, 32);
        FrameLayout.LayoutParams mh = new FrameLayout.LayoutParams(dp(48), dp(32));
        mh.gravity = Gravity.CENTER;
        miniHide.addView(miniHideIcon, mh);
        miniHide.setOnClickListener(v -> hideMiniPlayer());
        miniHide.setOnTouchListener(new View.OnTouchListener() {
            private float downY;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) downY = e.getY();
                else if (e.getAction() == MotionEvent.ACTION_MOVE
                        && e.getY() - downY > dp(24)) { hideMiniPlayer(); return true; }
                return false;
            }
        });
        miniCol.addView(miniHide, new LinearLayout.LayoutParams(-1, dp(32)));
        LinearLayout mr = row(); mr.setPadding(dp(10), dp(2), dp(8), dp(4));
        miniArt = new ImageView(this); miniArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        roundClip(miniArt, 10);
        mr.addView(miniArt, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout mt = col(); mt.setPadding(dp(12), 0, 0, 0);
        miniTitle = tv("未播放", 16, true, R.color.textPrimary); miniTitle.setSingleLine(true);
        miniTitle.setEllipsize(TextUtils.TruncateAt.END);
        miniArtist = tv("", 13, false, R.color.textSecondary); miniArtist.setSingleLine(true);
        miniArtist.setEllipsize(TextUtils.TruncateAt.END);
        mt.addView(miniTitle); mt.addView(miniArtist);
        mr.addView(mt, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView miniPrev = iconView("prev", R.color.textPrimary, 48);
        miniPrev.setContentDescription("上一首");
        miniPrev.setOnClickListener(v -> guardPlay(this::queuePrev));
        mr.addView(miniPrev);
        FrameLayout playCircle = new FrameLayout(this);
        playCircle.setBackground(round(col(R.color.textPrimary), 24));
        miniPlayIcon = new ImageView(this); miniPlayIcon.setPadding(dp(12), dp(12), dp(12), dp(12));
        setIcon(miniPlayIcon, "play", col(R.color.bg));
        playCircle.addView(miniPlayIcon, new FrameLayout.LayoutParams(dp(48), dp(48)));
        playCircle.setOnClickListener(v -> guardPlay(() -> svc.toggle()));
        mr.addView(playCircle, new LinearLayout.LayoutParams(dp(48), dp(48)));
        ImageView miniNext = iconView("next", R.color.textPrimary, 48);
        miniNext.setContentDescription("下一首");
        miniNext.setOnClickListener(v -> guardPlay(this::queueNext));
        mr.addView(miniNext);
        miniHeart = iconView("heart", R.color.textSecondary, 48);
        miniHeart.setContentDescription("收藏");
        miniHeart.setOnClickListener(v -> { if (svc != null && svc.current() != null) toggleFav(svc.current()); });
        mr.addView(miniHeart);
        miniCol.addView(mr);
        FrameLayout prog = new FrameLayout(this);
        View progBg = new View(this); progBg.setBackgroundColor(col(R.color.card));
        prog.addView(progBg, new FrameLayout.LayoutParams(-1, dp(3)));
        miniProgressFill = new View(this); miniProgressFill.setBackgroundColor(0xFFE01C73);
        prog.addView(miniProgressFill, new FrameLayout.LayoutParams(0, dp(3)));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(-1, dp(3));
        pp.setMargins(dp(14), dp(2), dp(14), dp(10)); miniCol.addView(prog, pp);
        mini.addView(miniCol);
        mini.setOnClickListener(v -> show(playerPage));
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(-1, -2);
        mp.setMargins(dp(14), dp(6), dp(14), dp(8)); page.addView(mini, mp);

        // Mini restore handle (shown when mini is hidden but a song is current)
        LinearLayout restoreRow = row();
        restoreRow.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        restoreRow.setPadding(dp(16), dp(2), dp(16), dp(6));
        FrameLayout restoreCircle = new FrameLayout(this);
        restoreCircle.setBackground(round(0xFFE01C73, 28));
        restoreCircle.setContentDescription("打开播放器");
        ImageView restoreIcon = new ImageView(this);
        restoreIcon.setPadding(dp(14), dp(14), dp(14), dp(14));
        setIcon(restoreIcon, "note", 0xFFFFFFFF);
        restoreCircle.addView(restoreIcon, new FrameLayout.LayoutParams(dp(56), dp(56)));
        restoreCircle.setOnClickListener(v -> markPlaybackStarted());
        restoreRow.addView(restoreCircle, new LinearLayout.LayoutParams(dp(56), dp(56)));
        miniRestoreBtn = restoreRow;
        miniRestoreBtn.setVisibility(View.GONE);
        page.addView(restoreRow);

        // bottom tab bar
        bottomBar = row(); bottomBar.setPadding(dp(12), dp(4), dp(12), dp(14));
        String[][] bt = {{"home","首页"},{"list","源"},{"note","电台"},{"person","我的"}};
        bottomIcons = new ImageView[4]; bottomLabels = new TextView[4];
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = col(); item.setGravity(Gravity.CENTER);
            ImageView ic = iconView(bt[i][0], i == 0 ? R.color.textPrimary : R.color.textSecondary, 48);
            bottomIcons[i] = ic;
            TextView lb = tv(bt[i][1], 12, i == 0, i == 0 ? R.color.textPrimary : R.color.textSecondary);
            bottomLabels[i] = lb;
            lb.setGravity(Gravity.CENTER);
            item.addView(ic); item.addView(lb);
            item.setMinimumHeight(dp(52));
            item.setOnClickListener(v -> switchPage(idx));
            bottomBar.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        page.addView(bottomBar);
        return page;
    }
    void styleTabs(MaterialButton[] bs) {
        updateBottomBar(pageMode);
        for (int i = 0; i < bs.length; i++) {
            bs[i].setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                i == tab ? col(R.color.textPrimary) : col(R.color.card)));
            bs[i].setTextColor(i == tab ? col(R.color.bg) : col(R.color.textPrimary));
        }
    }
    void updateBottomBar(int sel) {
        if (bottomIcons == null) return;
        String[] kinds = {"home","list","note","person"};
        for (int i = 0; i < 4; i++) {
            setIcon(bottomIcons[i], kinds[i], i == sel ? 0xFFE01C73 : col(R.color.textSecondary));
            bottomLabels[i].setTextColor(i == sel ? 0xFFE01C73 : col(R.color.textSecondary));
            bottomLabels[i].setTypeface(i == sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        }
    }

    void switchPage(int mode) {
        pageMode = mode;
        if (mode != 0) query = "";
        show(mainPage);
        styleTabs(tabBtns); refreshList(); updateBottomBar(mode);
    }
    void styleRadioChips() {
        if (radioChips == null) return;
        for (int i = 0; i < radioChips.length; i++) {
            boolean sel = i == radioFilter;
            radioChips[i].setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                sel ? 0xFFE01C73 : col(R.color.card)));
            radioChips[i].setTextColor(sel ? 0xFFFFFFFF : col(R.color.textPrimary));
        }
    }
    boolean isRadioSource(MusicSource s) {
        if (s == null) return false;
        String n = s.name == null ? "" : s.name;
        String u = s.url == null ? "" : s.url;
        return n.contains("电台") || u.contains("radio-browser.info")
            || u.contains("junguler/m3u-radio-music-playlists");
    }
    List<Song> downloadedSongs() {
        List<Song> out = new ArrayList<>();
        java.io.File dir = new java.io.File(
            android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "FreeMusic");
        java.io.File[] files = dir.listFiles((d, n) -> {
            String ln = n.toLowerCase();
            return ln.endsWith(".mp3") || ln.endsWith(".m4a") || ln.endsWith(".flac") || ln.endsWith(".wav") || ln.endsWith(".ogg");
        });
        if (files != null) {
            java.util.Arrays.sort(files, (a, b) -> Long.compare(b.lastModified(), a.lastModified()));
            for (java.io.File f : files)
                out.add(new Song(f.getName(), "已下载", android.net.Uri.fromFile(f).toString(), 0, 0, false));
        }
        return out;
    }
    // Home "全部歌曲": local + downloads + favorites, built-in 16 last.
    // Source/radio tracks never mix into home (pages stay strictly separate).
    List<Song> mergeHome() {
        List<Song> m = new ArrayList<>();
        java.util.Set<String> seen = new HashSet<>();
        for (Song s : localSongs) if (seen.add(s.uri)) m.add(s);
        for (Song s : downloadedSongs()) if (seen.add(s.uri)) m.add(s);
        for (Song s : favSongs()) if (!isRadioTrack(s) && seen.add(s.uri)) m.add(s);
        for (Song s : builtinSongs()) if (seen.add(s.uri)) m.add(s);
        return m;
    }
    List<Song> radioTracks() {
        String[] keys = {"", "", "普通话", "粤语", "流行", "古典", "爵士"};
        List<Song> out = new ArrayList<>();
        for (MusicSource s : sources) {
            if (!isRadioSource(s)) continue;
            if (radioFilter > 1 && (s.name == null || !s.name.contains(keys[radioFilter]))) continue;
            for (Song t : s.tracks)
                if (radioFilter != 1 || isFav(t)) out.add(t);
        }
        return out;
    }

    class SongAdapter extends RecyclerView.Adapter<SongAdapter.Holder> {
        class Holder extends RecyclerView.ViewHolder {
            LinearLayout root; ImageView art, bars, del, heart; TextView title, artist, dur;
            Holder(View v) { super(v); }
        }
        public Holder onCreateViewHolder(ViewGroup parent, int type) {
            LinearLayout wrap = col();
            wrap.setLayoutParams(new RecyclerView.LayoutParams(-1, -2));
            LinearLayout r = row(); r.setPadding(dp(8), dp(8), dp(14), dp(8));
            r.setMinimumHeight(dp(72));
            Holder h = new Holder(wrap); h.root = r;
            h.heart = iconView("heart", R.color.textSecondary, 48);
            h.heart.setContentDescription("收藏");
            r.addView(h.heart);
            h.art = new ImageView(MainActivity.this); h.art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            roundClip(h.art, 10);
            r.addView(h.art, new LinearLayout.LayoutParams(dp(60), dp(60)));
            LinearLayout t = col(); t.setPadding(dp(14), 0, dp(8), 0);
            h.title = tv("", 16, true, R.color.textPrimary); h.title.setSingleLine(true);
            h.title.setEllipsize(TextUtils.TruncateAt.END);
            h.artist = tv("", 13, false, R.color.textSecondary); h.artist.setSingleLine(true);
            h.artist.setEllipsize(TextUtils.TruncateAt.END);
            t.addView(h.title); t.addView(h.artist);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            h.bars = iconView("bars", R.color.textPrimary, 32);
            h.bars.setPadding(dp(6), dp(8), dp(2), dp(8));
            r.addView(h.bars);
            h.dur = tv("", 13, false, R.color.textSecondary); r.addView(h.dur);
            h.del = iconView("delete", R.color.textSecondary, 48);
            h.del.setContentDescription("删除源");
            r.addView(h.del);
            wrap.addView(r);
            View div = new View(MainActivity.this); div.setBackgroundColor(col(R.color.card));
            LinearLayout.LayoutParams dl = new LinearLayout.LayoutParams(-1, dp(1));
            dl.setMargins(dp(130), 0, dp(16), 0); wrap.addView(div, dl);
            return h;
        }
        public void onBindViewHolder(Holder h, int pos) {
            if (pageMode == 1 && this == adapter) {
                if (sourceQuery.isEmpty()) { bindSourceRow(h, pos); return; }
                if (pos < srcSearchSources.size()) { bindSourceRow(h, pos); return; }
                pos = pos - srcSearchSources.size();
            }
            final int songPos = pos;
            Song s = (this == srcTrackAdapter) ? srcDetailTracks.get(pos)
                : (pageMode == 1 && this == adapter) ? srcSearchSongs.get(pos) : displayed.get(pos);
            boolean current = svc != null && svc.current() != null && svc.current().uri.equals(s.uri);
            h.title.setText(s.title); h.artist.setText(s.artist);
            h.title.setTextColor(current ? 0xFFE01C73 : col(R.color.textPrimary));
            h.dur.setText(s.duration > 0 ? fmt(s.duration) : "");
            h.bars.setVisibility(current ? View.VISIBLE : View.GONE);
            h.root.setBackground(current ? round(col(R.color.card), 16) : null);
            boolean customStation = pageMode == 2 && this == adapter && isCustomStation(s);
            h.del.setVisibility(customStation ? View.VISIBLE : View.GONE);
            if (customStation) h.del.setOnClickListener(v -> {
                MusicSource cs = customRadioSource(false);
                if (cs != null) { cs.tracks.removeIf(t -> t.uri.equals(s.uri) && t.title.equals(s.title)); saveSources(); refreshList(); toast("已删除电台"); }
            });
            loadArt(h.art, s);
            h.heart.setVisibility(View.VISIBLE);
            boolean fav = isFav(s);
            setIcon(h.heart, fav ? "heartFill" : "heart", fav ? 0xFFE01C73 : col(R.color.textSecondary));
            h.heart.setOnClickListener(v -> {
                toggleFav(s);
                boolean now = isFav(s);
                setIcon(h.heart, now ? "heartFill" : "heart", now ? 0xFFE01C73 : col(R.color.textSecondary));
                toast(now ? "已收藏" : "已取消收藏");
                if (pageMode == 3 || pageMode == 0) refreshList();
            });
            h.root.setOnClickListener(v -> {
                if (svc != null) {
                    List<Song> q = (this == srcTrackAdapter) ? srcDetailTracks
                        : (pageMode == 1 && this == adapter) ? srcSearchSongs : displayed;
                    lxQueueActive = false; lxGen++; lxResolving = false; svc.setExternalQueue(false); svc.playQueue(new ArrayList<>(q), songPos); markPlaybackStarted();
                    // Mini mode first: never open big player on song tap.
                    // Mini is a global overlay, so stay on the current page
                    // (source detail included) and just refresh the row state.
                    notifyDataSetChanged();
                    refreshPlayer();
                }
            });
        }
        void bindSourceRow(Holder h, int pos) {
            MusicSource src = sourceQuery.isEmpty() ? filteredSources().get(pos) : srcSearchSources.get(pos);
            h.title.setText(src.name);
            h.title.setTextColor(col(R.color.textPrimary));
            String when = src.updatedAt > 0
                ? new java.text.SimpleDateFormat("MM-dd HH:mm", Locale.CHINA).format(new java.util.Date(src.updatedAt))
                : "未更新";
            h.artist.setText(src.tracks.size() + " 首歌曲 · 更新于 " + when);
            h.dur.setText(src.updating ? "更新中…" : "更新");
            h.dur.setTextColor(0xFF34C759); h.dur.setTextSize(15);
            h.dur.setMinWidth(dp(56)); h.dur.setMinHeight(dp(48)); h.dur.setGravity(Gravity.CENTER);
            h.bars.setVisibility(View.GONE);
            h.heart.setVisibility(View.GONE);
            h.root.setBackgroundColor(col(R.color.bg));
            h.del.setVisibility(View.VISIBLE);
            loadArt(h.art, new Song(src.name, src.url, src.url, 0, 0, true));
            h.root.setOnClickListener(v -> openSource(src));
            h.dur.setOnClickListener(v -> updateSource(src, false));
            h.del.setOnClickListener(v -> new AlertDialog.Builder(MainActivity.this)
                .setTitle("删除这个源？").setMessage(src.name + "（已缓存的 " + src.tracks.size() + " 首歌也会删掉）")
                .setPositiveButton("删除", (d, w) -> { sources.remove(src); saveSources(); refreshList(); })
                .setNegativeButton("取消", null).show());
        }
        public int getItemCount() {
            if (this == srcTrackAdapter) return srcDetailTracks.size();
            return pageMode == 1 ? (sourceQuery.isEmpty() ? filteredSources().size()
                : srcSearchSources.size() + srcSearchSongs.size()) : displayed.size();
        }
    }
    void loadArt(ImageView iv, Song s) {
        android.graphics.drawable.BitmapDrawable ph =
            new android.graphics.drawable.BitmapDrawable(getResources(), coverPlaceholder(s));
        if (s.coverUrl != null && !s.coverUrl.isEmpty()) {
            Glide.with(this).load(s.coverUrl).override(dp(160), dp(160)).placeholder(ph).error(ph).centerCrop().into(iv);
        } else if (s.albumId > 0) {
            Uri art = ContentUris.withAppendedId(MediaStore.Audio.Albums.EXTERNAL_CONTENT_URI, s.albumId);
            Glide.with(this).load(art).placeholder(ph).error(ph).centerCrop().into(iv);
        } else {
            Glide.with(this).clear(iv);
            iv.setImageBitmap(coverPlaceholder(s));
        }
    }
    String fmt(long ms) { long sec = ms / 1000; return String.format(Locale.US, "%d:%02d", sec / 60, sec % 60); }

    void refreshList() {
        if (homeHeader != null) homeHeader.setVisibility(pageMode == 0 ? View.VISIBLE : View.GONE);
        if (sourceHeader != null) sourceHeader.setVisibility(pageMode == 1 ? View.VISIBLE : View.GONE);
        if (radioHeader != null) radioHeader.setVisibility(pageMode == 2 ? View.VISIBLE : View.GONE);
        if (playlistHeader != null) playlistHeader.setVisibility(pageMode == 3 ? View.VISIBLE : View.GONE);
        displayed.clear();
        srcSearchSources.clear(); srcSearchSongs.clear();
        if (pageMode == 1 && !sourceQuery.isEmpty()) {
            for (MusicSource src : sources) {
                if (isRadioSource(src)) continue;
                if (src.name != null && src.name.toLowerCase().contains(sourceQuery)) srcSearchSources.add(src);
                for (Song t : src.tracks) {
                    if (srcSearchSongs.size() >= 200) break;
                    if (t.title.toLowerCase().contains(sourceQuery) || t.artist.toLowerCase().contains(sourceQuery)) {
                        Song c = new Song(t.title, t.artist + " · " + src.name, t.uri, t.duration, t.albumId, t.isSource);
                        c.coverUrl = t.coverUrl;
                        srcSearchSongs.add(c);
                    }
                }
            }
        }
        List<Song> base = pageMode == 1 ? new ArrayList<>()
            : pageMode == 2 ? radioTracks()
            : pageMode == 3 ? favSongs()
            : tab == 3 ? favGrouped() : tab == 2 ? localSongs : tab == 1 ? recentSongs() : mergeHome();
        String q = pageMode == 2 ? radioQuery : query;
        for (Song s : base) {
            if (displayed.size() >= 400) break;
            if (q.isEmpty() || s.title.toLowerCase().contains(q) || s.artist.toLowerCase().contains(q))
                displayed.add(s);
        }
        if (adapter != null) adapter.notifyDataSetChanged();
        if (emptyView != null) {
            emptyView.setVisibility((pageMode == 1 ? (sourceQuery.isEmpty() ? filteredSources().isEmpty()
                : srcSearchSources.isEmpty() && srcSearchSongs.isEmpty()) : displayed.isEmpty()) ? View.VISIBLE : View.GONE);
            emptyView.setText(pageMode == 1 && !sourceQuery.isEmpty() ? "源里没搜到，换个关键词试试"
                : pageMode == 1 ? "还没有源，点上面「添加源」添加。支持 M3U 歌单、JSON 列表、GitHub/Gitee 仓库、音频直链"
                : pageMode == 2 ? "电台还没加载好，点上面「更新」试试"
                : pageMode == 3 ? "歌单是空的，点播放栏的爱心收藏"
                : tab == 3 ? "还没有收藏，点歌曲前面的爱心收藏"
                : tab == 1 ? "还没有播放记录"
                : !query.isEmpty() ? "本页没搜到，去第二页「源」LX 搜歌" : "没有歌曲。允许音乐权限后本地歌曲会显示在这里");
        }
    }
    List<Song> merge() { List<Song> m = new ArrayList<>(localSongs); m.addAll(builtinSongs()); synchronized (sourceSongs) { m.addAll(sourceSongs); } return m; }
    // Built-in free songs so the player has music out of the box.
    // SoundHelix demo tracks, direct MP3, verified reachable.
    List<Song> builtinSongs() {
        List<Song> out = new ArrayList<>();
        for (int i = 1; i <= 16; i++) {
            out.add(new Song("免费歌曲 " + i, "SoundHelix · 内置",
                "https://www.soundhelix.com/examples/mp3/SoundHelix-Song-" + i + ".mp3",
                0, 0, true));
        }
        return out;
    }
    List<Song> recentSongs() {
        List<Song> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs().getString("recent_v2", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Song s = new Song(o.optString("title"), o.optString("artist"), o.optString("url"),
                    o.optLong("duration", 0), 0, true);
                s.coverUrl = o.optString("cover", "");
                if (!s.uri.isEmpty()) out.add(s);
            }
            if (out.isEmpty()) { // migrate old uri-only list
                JSONArray old = new JSONArray(prefs().getString("recent", "[]"));
                for (int i = 0; i < old.length(); i++)
                    for (Song s : merge()) if (s.uri.equals(old.getString(i))) { out.add(s); break; }
            }
        } catch (Exception ignored) {}
        return out;
    }
    // Home 收藏: favorite songs first, favorite radio stations after (grouped).
    List<Song> favGrouped() {
        List<Song> songs = new ArrayList<>(), radios = new ArrayList<>();
        for (Song s : favSongs()) (isRadioTrack(s) ? radios : songs).add(s);
        songs.addAll(radios);
        return songs;
    }
    boolean isRadioTrack(Song s) {
        for (MusicSource src : sources) {
            if (!isRadioSource(src)) continue;
            for (Song t : src.tracks) if (t.uri.equals(s.uri)) return true;
        }
        return false;
    }
    List<Song> favSongs() {
        List<Song> out = new ArrayList<>();
        Set<String> f = prefs().getStringSet("favs", new HashSet<>());
        java.util.Set<String> seen = new HashSet<>();
        for (Song s : merge()) if (f.contains(s.uri) && seen.add(s.uri)) out.add(s);
        try {
            JSONArray arr = new JSONArray(prefs().getString("fav_lx", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String url = o.optString("url");
                if (!url.isEmpty() && f.contains(url) && seen.add(url)) {
                    Song s = new Song(o.optString("title"), o.optString("artist"), url,
                        o.optLong("duration", 0), 0, true);
                    s.coverUrl = o.optString("cover", "");
                    out.add(s);
                }
            }
        } catch (Exception ignored) {}
        return out;
    }
    JSONObject lxFavRecord(LxMusic.LxSong s) {
        try {
            JSONArray arr = new JSONArray(prefs().getString("fav_lx", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                if (o.optString("title").equals(s.title) && o.optString("artist").equals(s.artist)
                        && prefs().getStringSet("favs", new HashSet<>()).contains(o.optString("url")))
                    return o;
            }
        } catch (Exception ignored) {}
        return null;
    }
    void toggleLxFav(LxMusic.LxSong s, ImageView heart) {
        JSONObject exist = lxFavRecord(s);
        if (exist != null) {
            Set<String> f = new HashSet<>(prefs().getStringSet("favs", new HashSet<>()));
            f.remove(exist.optString("url"));
            prefs().edit().putStringSet("favs", f).apply();
            setIcon(heart, "heart", col(R.color.textSecondary));
            toast("已取消收藏");
            return;
        }
        toast("收藏中…");
        lxResolve(s, url -> {
            if (url == null) { toast("解析失败，收藏不了，换一首试试"); return; }
            try {
                JSONArray arr = new JSONArray(prefs().getString("fav_lx", "[]"));
                arr.put(new JSONObject().put("title", s.title).put("artist", s.artist)
                    .put("url", url).put("duration", s.durationMs)
                    .put("cover", s.cover == null ? "" : s.cover));
                Set<String> f = new HashSet<>(prefs().getStringSet("favs", new HashSet<>()));
                f.add(url);
                prefs().edit().putString("fav_lx", arr.toString()).putStringSet("favs", f).apply();
            } catch (Exception ignored) {}
            setIcon(heart, "heartFill", 0xFFE01C73);
            toast("已收藏，到首页收藏页听");
        });
    }
    void recordRecent(Song s) {
        if (s == null || s.uri.equals(lastRecentUri)) return;
        lastRecentUri = s.uri;
        try {
            JSONArray old = new JSONArray(prefs().getString("recent_v2", "[]"));
            JSONArray arr = new JSONArray();
            arr.put(new JSONObject().put("title", s.title).put("artist", s.artist)
                .put("url", s.uri).put("duration", s.duration)
                .put("cover", s.coverUrl == null ? "" : s.coverUrl));
            for (int i = 0; i < old.length() && arr.length() < 50; i++)
                if (!old.getJSONObject(i).optString("url").equals(s.uri)) arr.put(old.getJSONObject(i));
            prefs().edit().putString("recent_v2", arr.toString()).apply();
        } catch (Exception ignored) {}
    }

    // ---------- data ----------
    void ensurePermission() {
        String perm = Build.VERSION.SDK_INT >= 33 ? Manifest.permission.READ_MEDIA_AUDIO
            : Manifest.permission.READ_EXTERNAL_STORAGE;
        if (ContextCompat.checkSelfPermission(this, perm) == PackageManager.PERMISSION_GRANTED) loadLocal();
        else ActivityCompat.requestPermissions(this, new String[]{perm,
            Manifest.permission.POST_NOTIFICATIONS}, 1);
    }
    @Override public void onRequestPermissionsResult(int rc, String[] p, int[] g) {
        super.onRequestPermissionsResult(rc, p, g); loadLocal();
    }
    void loadLocal() {
        localSongs.clear();
        try {
            Uri uri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI;
            String[] proj = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST, MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.ALBUM_ID};
            try (Cursor c = getContentResolver().query(uri, proj,
                    MediaStore.Audio.Media.IS_MUSIC + "!=0", null, MediaStore.Audio.Media.TITLE + " ASC")) {
                if (c != null) while (c.moveToNext()) {
                    long id = c.getLong(0);
                    localSongs.add(new Song(c.getString(1), c.getString(2) == null ? "未知歌手" : c.getString(2),
                        ContentUris.withAppendedId(uri, id).toString(), c.getLong(3), c.getLong(4), false));
                }
            }
        } catch (Exception ignored) {}
        refreshList();
    }
    List<MusicSource> filteredSources() {
        List<MusicSource> out = new ArrayList<>();
        for (MusicSource src : sources)
            if (!isRadioSource(src)) out.add(src);
        return out;
    }
    void rebuildSourceSongs() {
        synchronized (sourceSongs) {
            sourceSongs.clear();
            for (MusicSource src : sources) sourceSongs.addAll(src.tracks);
        }
    }
    void loadSources() {
        sources.clear();
        try {
            String v2 = prefs().getString("sources_v2", null);
            if (v2 != null) {
                JSONArray arr = new JSONArray(v2);
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    MusicSource src = new MusicSource(o.optString("name", "我的源"), o.optString("url", ""));
                    src.updatedAt = o.optLong("updated", 0);
                    JSONArray tr = o.optJSONArray("tracks");
                    if (tr != null) for (int j = 0; j < tr.length(); j++) {
                        JSONObject t = tr.getJSONObject(j);
                        Song ts = new Song(t.optString("title"), t.optString("artist", "我的源"),
                            t.optString("url"), t.optLong("duration", 0), 0, true);
                        ts.coverUrl = t.optString("cover", ""); src.tracks.add(ts);
                    }
                    if (!src.url.isEmpty()) sources.add(src);
                }
            } else {
                // migrate v2.1 single-URL sources
                JSONArray arr = new JSONArray(prefs().getString("sources", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.getJSONObject(i);
                    sources.add(new MusicSource(o.optString("name", "我的源"), o.optString("url", "")));
                }
                if (!sources.isEmpty()) saveSources();
            }
        } catch (Exception ignored) {}
        rebuildSourceSongs();
    }
    private static final String[][] PRESET_SOURCES = {
        {"GitHub流行电台", "https://gh-proxy.org/raw.githubusercontent.com/junguler/m3u-radio-music-playlists/main/pop.m3u"},
        {"GitHub古典电台", "https://gh-proxy.org/raw.githubusercontent.com/junguler/m3u-radio-music-playlists/main/classical.m3u"},
        {"GitHub爵士电台", "https://gh-proxy.org/raw.githubusercontent.com/junguler/m3u-radio-music-playlists/main/jazz.m3u"},
        {"普通话电台（大陆以外）", "https://de1.api.radio-browser.info/json/stations/search?language=chinese&hidebroken=true&order=votes&reverse=true&limit=2000"},
        {"粤语电台（大陆以外）", "https://de1.api.radio-browser.info/json/stations/search?language=cantonese&hidebroken=true&order=votes&reverse=true&limit=500"},
    };
    boolean isPresetUrl(String url) {
        for (String[] ps : PRESET_SOURCES) if (ps[1].equals(url)) return true;
        return url != null && url.contains("junguler/m3u-radio-music-playlists");
    }
    void ensurePresetSources() {
        // Migrate preset GitHub radio sources to the accelerated mirror.
        boolean migrated = false;
        for (MusicSource s : sources) {
            if (s.url != null && s.url.startsWith("https://raw.githubusercontent.com/junguler/")) {
                s.url = "https://gh-proxy.org/" + s.url.substring(8);
                migrated = true;
            }
        }
        if (migrated) saveSources();
        if (!prefs().getBoolean("preset_sources_v2", false)) {
            for (String[] ps : PRESET_SOURCES) {
                boolean exists = false;
                for (MusicSource s : sources) if (s.url.equals(ps[1])) exists = true;
                if (!exists) sources.add(new MusicSource(ps[0], ps[1]));
            }
            // Mark preset done right away so deleting a preset source later
            // does not bring it back on every launch. Fetch failures are
            // retried below while the source still exists with no tracks.
            prefs().edit().putBoolean("preset_sources_v2", true).apply();
            saveSources();
        }
        // Stagger preset fetches so slow devices are not swamped at launch.
        final List<MusicSource> todo = new ArrayList<>();
        for (MusicSource s : sources)
            if (isPresetUrl(s.url) && s.tracks.isEmpty() && !s.updating) todo.add(s);
        if (!todo.isEmpty()) new Thread(() -> {
            for (MusicSource s : todo) {
                runOnUiThread(() -> updateSource(s, false, true));
                try { Thread.sleep(4000); } catch (Exception ignored) {}
            }
        }).start();
    }
    void saveSources() {
        rebuildSourceSongs();
        // Serialize off the main thread: preset radio sources hold
        // hundreds of tracks and JSON building can jank/ANR slow devices.
        final List<MusicSource> snapshot = new ArrayList<>(sources);
        new Thread(() -> saveSourcesNow(snapshot)).start();
    }
    void saveSourcesNow(List<MusicSource> snapshot) {
        try {
            JSONArray arr = new JSONArray();
            for (MusicSource src : snapshot) {
                JSONObject o = new JSONObject().put("name", src.name).put("url", src.url)
                    .put("updated", src.updatedAt);
                JSONArray tr = new JSONArray();
                for (Song t : src.tracks)
                    tr.put(new JSONObject().put("title", t.title).put("artist", t.artist)
                        .put("url", t.uri).put("duration", t.duration).put("cover", t.coverUrl == null ? "" : t.coverUrl));
                o.put("tracks", tr);
                arr.put(o);
            }
            prefs().edit().putString("sources_v2", arr.toString()).apply();
        } catch (Exception ignored) {}
    }
    void addSourceDialog() {
        LinearLayout form = col(); form.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = new EditText(this); name.setHint("源名称，如 git 音乐库");
        EditText url = new EditText(this); url.setHint("源地址 http:// 或 https://");
        TextView help = tv("支持：M3U/M3U8 歌单、JSON 音乐列表、GitHub/Gitee 仓库、PLS、播客 RSS、音频直链。\n可以不写 https://，分享文字里带链接也能识别。添加后自动拉取，点「更新」同步最新歌曲。",
            13, false, R.color.textSecondary);
        help.setPadding(0, dp(10), 0, dp(4));
        form.addView(name); form.addView(url);
        MaterialButton paste = btn("粘贴剪贴板地址");
        paste.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        paste.setTextColor(0xFFE01C73);
        paste.setOnClickListener(v -> {
            android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (cm != null && cm.hasPrimaryClip() && cm.getPrimaryClip().getItemCount() > 0) {
                CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
                if (cs != null) url.setText(cs.toString().trim());
            }
        });
        form.addView(paste, new LinearLayout.LayoutParams(-1, dp(48)));
        form.addView(help);
        new AlertDialog.Builder(this).setTitle("添加源").setView(form)
            .setPositiveButton("添加并更新", (d, w) -> {
                String n = name.getText().toString().trim();
                String u = SourceFetcher.normalizeUrl(url.getText().toString());
                if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) {
                    toast("请粘贴正确的源地址"); return;
                }
                if (n.isEmpty()) {
                    try { n = new java.net.URL(u).getHost(); } catch (Exception ignored) { n = "我的源"; }
                }
                for (MusicSource exist : sources)
                    if (exist.url.equals(u)) { toast("这个源已经添加过了"); openSource(exist); return; }
                MusicSource src = new MusicSource(n, u);
                sources.add(src);
                saveSources(); switchPage(1);
                updateSource(src, true);
            }).setNegativeButton("取消", null).show();
    }
    void updateSource(MusicSource src, boolean openAfter) { updateSource(src, openAfter, false); }
    void updateSource(MusicSource src, boolean openAfter, boolean quiet) {
        if (src.url != null && src.url.startsWith("custom://")) { if (!quiet) toast("手动添加的电台不用更新"); return; }
        if (src.updating) { if (!quiet) toast("正在更新…"); return; }
        src.updating = true;
        refreshList(); refreshSourceDetail();
        if (!quiet) toast("正在拉取「" + src.name + "」的音乐…");
        new Thread(() -> {
            try {
                List<Song> tracks = SourceFetcher.fetch(src.url);
                int cap = src.url.contains("radio-browser.info") ? 500 : 200;
                if (isPresetUrl(src.url) && tracks.size() > cap)
                    tracks = new ArrayList<>(tracks.subList(0, cap));
                final List<Song> finalTracks = tracks;
                runOnUiThread(() -> {
                    src.updating = false;
                    src.tracks = finalTracks;
                    src.updatedAt = System.currentTimeMillis();
                    saveSources(); refreshList(); refreshSourceDetail();
                    if (!quiet) toast("「" + src.name + "」已更新，共 " + finalTracks.size() + " 首");
                    if (openAfter) openSource(src);
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    src.updating = false;
                    refreshList(); refreshSourceDetail();
                    if (quiet || isFinishing() || isDestroyed()) return;
                    new AlertDialog.Builder(MainActivity.this)
                        .setTitle("更新失败")
                        .setMessage(e.getMessage() + (src.tracks.isEmpty() ? "" : "\n\n已保留上次缓存的 " + src.tracks.size() + " 首歌。"))
                        .setPositiveButton("知道了", null).show();
                });
            }
        }).start();
    }
    MusicSource customRadioSource(boolean create) {
        for (MusicSource s : sources) if ("custom://radio".equals(s.url)) return s;
        if (!create) return null;
        MusicSource cs = new MusicSource("我的电台", "custom://radio");
        sources.add(cs); return cs;
    }
    boolean isCustomStation(Song s) {
        MusicSource cs = customRadioSource(false);
        if (cs == null) return false;
        for (Song t : cs.tracks) if (t.uri.equals(s.uri) && t.title.equals(s.title)) return true;
        return false;
    }
    void addStationDialog() {
        LinearLayout form = col(); form.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = new EditText(this); name.setHint("电台名称，如 我的电台");
        EditText url = new EditText(this); url.setHint("电台流地址 http:// 或 https://（mp3/m3u8）");
        form.addView(name); form.addView(url);
        new AlertDialog.Builder(this).setTitle("添加电台").setView(form)
            .setPositiveButton("添加", (d, w) -> {
                String n = name.getText().toString().trim();
                String u = SourceFetcher.normalizeUrl(url.getText().toString());
                if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) { toast("请填正确的电台流地址"); return; }
                if (n.isEmpty()) n = "我的电台";
                MusicSource cs = customRadioSource(true);
                cs.tracks.add(0, new Song(n, "我的电台", u, 0, 0, true));
                cs.updatedAt = System.currentTimeMillis();
                saveSources(); radioFilter = 0; styleRadioChips(); switchPage(2);
                toast("已添加电台「" + n + "」");
            }).setNegativeButton("取消", null).show();
    }
    void addRadioSourceDialog() {
        LinearLayout form = col(); form.setPadding(dp(20), dp(8), dp(20), 0);
        EditText name = new EditText(this); name.setHint("电台源名称，如 我的电台源");
        EditText url = new EditText(this); url.setHint("电台源地址（M3U/JSON 列表）");
        TextView help = tv("支持 M3U/M3U8 电台列表、JSON 列表、GitHub 仓库。可以不写 https://。添加后自动拉取电台。", 13, false, R.color.textSecondary);
        help.setPadding(0, dp(10), 0, dp(4));
        form.addView(name); form.addView(url); form.addView(help);
        new AlertDialog.Builder(this).setTitle("添加电台源").setView(form)
            .setPositiveButton("添加并更新", (d, w) -> {
                String n = name.getText().toString().trim();
                String u = SourceFetcher.normalizeUrl(url.getText().toString());
                if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://"))) { toast("请粘贴正确的电台源地址"); return; }
                if (n.isEmpty()) n = "我的电台源";
                if (!n.contains("电台")) n = n + "电台";
                for (MusicSource exist : sources)
                    if (exist.url.equals(u)) { toast("这个电台源已经添加过了"); switchPage(2); return; }
                MusicSource src = new MusicSource(n, u);
                sources.add(src); saveSources(); switchPage(2);
                updateSource(src, false);
            }).setNegativeButton("取消", null).show();
    }
    void showDownloads() {
        List<Song> songs = downloadedSongs();
        if (songs.isEmpty()) { toast("还没有下载的歌曲，在 LX 页点下载图标下载"); return; }
        String[] names = new String[songs.size()];
        for (int i = 0; i < songs.size(); i++) names[i] = songs.get(i).title;
        new AlertDialog.Builder(this).setTitle("下载的歌曲")
            .setItems(names, (d, w) -> {
                if (svc != null) { lxQueueActive = false; lxGen++; lxResolving = false;
                    svc.setExternalQueue(false); svc.playQueue(songs, w); markPlaybackStarted(); refreshPlayer(); }
            }).setNegativeButton("关闭", null).show();
    }
    // ---------- source detail page ----------
    View buildSourceDetail() {
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        LinearLayout h = row(); h.setPadding(dp(14), dp(40), dp(16), dp(4));
        ImageView back = iconView("chevronLeft", R.color.textPrimary, 48);
        back.setOnClickListener(v -> show(mainPage)); h.addView(back);
        srcDetailTitle = tv("我的源", 24, true, R.color.textPrimary);
        srcDetailTitle.setSingleLine(true); srcDetailTitle.setEllipsize(TextUtils.TruncateAt.END);
        h.addView(srcDetailTitle, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialButton upd = btn("更新");
        upd.setIconResource(R.drawable.ic_refresh);
        upd.setIconTint(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        upd.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFF34C759));
        upd.setTextColor(0xFFFFFFFF);
        upd.setOnClickListener(v -> { if (currentSource != null) updateSource(currentSource, false); });
        h.addView(upd, new LinearLayout.LayoutParams(dp(104), dp(48)));
        page.addView(h);
        srcDetailInfo = tv("", 13, false, R.color.textSecondary);
        srcDetailInfo.setPadding(dp(20), dp(2), dp(20), dp(10));
        page.addView(srcDetailInfo);
        LinearLayout sdSearchBox = row();
        sdSearchBox.setBackground(round(col(R.color.card), 24));
        sdSearchBox.setPadding(dp(10), 0, dp(6), 0);
        sdSearchBox.addView(iconView("search", R.color.textSecondary, 36));
        EditText sdSearch = new EditText(this);
        sdSearch.setHint("搜索这个源里的歌曲"); sdSearch.setSingleLine(true);
        sdSearch.setTextColor(col(R.color.textPrimary)); sdSearch.setHintTextColor(col(R.color.textSecondary));
        sdSearch.setBackground(null); sdSearch.setPadding(dp(2), dp(12), dp(12), dp(12));
        sdSearchBox.addView(sdSearch, new LinearLayout.LayoutParams(0, dp(48), 1));
        LinearLayout.LayoutParams sdsp = new LinearLayout.LayoutParams(-1, dp(48));
        sdsp.setMargins(dp(20), dp(2), dp(20), dp(10)); sdSearchBox.setLayoutParams(sdsp);
        sdSearch.addTextChangedListener(new TextWatcher() {
            public void afterTextChanged(Editable e) { srcDetailQuery = e.toString().trim().toLowerCase(); refreshSourceDetail(); }
            public void beforeTextChanged(CharSequence s2, int a, int b2, int c) {}
            public void onTextChanged(CharSequence s2, int a, int b2, int c) {}
        });
        page.addView(sdSearchBox);
        LinearLayout srcPlayBtns = row();
        srcPlayBtns.setPadding(dp(20), dp(0), dp(20), dp(10));
        srcPlayAllBtn = btn("全部播放"); srcPlayAllBtn.setTextSize(15);
        srcPlayAllBtn.setOnClickListener(v -> srcDetailPlayAll(false));
        srcPlayBtns.addView(srcPlayAllBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        View srcPlayGap = new View(this);
        srcPlayBtns.addView(srcPlayGap, new LinearLayout.LayoutParams(dp(12), dp(50)));
        srcShuffleBtn = btn("随机播放"); srcShuffleBtn.setTextSize(15);
        srcShuffleBtn.setOnClickListener(v -> srcDetailPlayAll(true));
        srcPlayBtns.addView(srcShuffleBtn, new LinearLayout.LayoutParams(0, dp(50), 1));
        page.addView(srcPlayBtns);
        styleSrcPlayButtons(false);
        srcTrackRv = new RecyclerView(this);
        srcTrackRv.setLayoutManager(new LinearLayoutManager(this));
        srcTrackAdapter = new SongAdapter();
        srcTrackRv.setAdapter(srcTrackAdapter);
        // Leave room for the floating mini player at the bottom.
        srcTrackRv.setClipToPadding(false);
        srcTrackRv.setPadding(0, 0, 0, dp(110));
        page.addView(srcTrackRv, new LinearLayout.LayoutParams(-1, 0, 1));
        return page;
    }
    void openSource(MusicSource src) {
        currentSource = src; srcDetailQuery = "";
        refreshSourceDetail();
        show(sourcePage);
        if (src.tracks.isEmpty() && !src.updating) updateSource(src, false);
    }
    void refreshSourceDetail() {
        if (currentSource == null || srcDetailTitle == null) return;
        srcDetailTitle.setText(currentSource.name);
        String when = currentSource.updatedAt > 0
            ? new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(new java.util.Date(currentSource.updatedAt))
            : "还没更新过";
        srcDetailInfo.setText(currentSource.tracks.size() + " 首歌曲 · 更新于 " + when
            + (currentSource.updating ? " · 更新中…" : "") + "\n" + currentSource.url);
        srcDetailTracks.clear();
        for (Song t : currentSource.tracks)
            if (srcDetailQuery.isEmpty() || t.title.toLowerCase().contains(srcDetailQuery)
                || t.artist.toLowerCase().contains(srcDetailQuery)) srcDetailTracks.add(t);
        if (srcTrackAdapter != null) srcTrackAdapter.notifyDataSetChanged();
    }
    void styleSrcPlayButtons(boolean shuffleSelected) {
        if (srcPlayAllBtn != null) {
            srcPlayAllBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                shuffleSelected ? col(R.color.card) : 0xFFE01C73));
            srcPlayAllBtn.setTextColor(shuffleSelected ? 0xFFE01C73 : 0xFFFFFFFF);
        }
        if (srcShuffleBtn != null) {
            srcShuffleBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                shuffleSelected ? 0xFFE01C73 : col(R.color.card)));
            srcShuffleBtn.setTextColor(shuffleSelected ? 0xFFFFFFFF : 0xFFE01C73);
        }
    }
    void srcDetailPlayAll(boolean shuffle) {
        styleSrcPlayButtons(shuffle);
        if (srcDetailTracks.isEmpty()) { toast("这个源还没有歌曲，点更新试试"); return; }
        if (svc == null) return;
        svc.setMode(shuffle ? PlayerService.MODE_SHUFFLE : PlayerService.MODE_LOOP);
        lxQueueActive = false; lxGen++; lxResolving = false; svc.setExternalQueue(false);
        svc.playQueue(new ArrayList<>(srcDetailTracks),
            shuffle ? (int) (Math.random() * srcDetailTracks.size()) : 0);
        markPlaybackStarted();
        toast(shuffle ? "随机播放" : "全部播放");
        refreshPlayer();
    }
    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }
    void guardPlay(Runnable r) {
        if (svc == null || svc.current() == null) { toast("先选一首歌播放"); return; }
        markPlaybackStarted();
        r.run();
        refreshPlayer();
    }

    // ---------- player page ----------
    View buildPlayer() {
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        LinearLayout h = row(); h.setPadding(dp(14), dp(40), dp(14), dp(2));
        ImageView down = iconView("down", R.color.textPrimary, 48);
        down.setContentDescription("缩小播放器");
        down.setOnClickListener(v -> shrinkToMini()); h.addView(down);
        LinearLayout ht = col(); ht.setGravity(Gravity.CENTER);
        TextView t1 = tv("正在播放", 13, false, R.color.textSecondary); t1.setGravity(Gravity.CENTER);
        TextView t2 = tv("Hi-Res · 无损音质", 14, true, R.color.textPrimary); t2.setGravity(Gravity.CENTER);
        ht.addView(t1); ht.addView(t2);
        h.addView(ht, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView dots = iconView("dots", R.color.textPrimary, 48);
        dots.setOnClickListener(v -> show(effectsPage)); h.addView(dots);
        page.addView(h);

        MaterialCardView coverCard = new MaterialCardView(this);
        coverCard.setRadius(dp(20)); coverCard.setCardElevation(dp(10));
        coverCard.setCardBackgroundColor(col(R.color.card));
        pArt = new ImageView(this); pArt.setScaleType(ImageView.ScaleType.CENTER_CROP);
        int coverDp = Math.min(320, getResources().getDisplayMetrics().widthPixels
            / (int) Math.max(1, getResources().getDisplayMetrics().density) - 40);
        coverCard.addView(pArt, new FrameLayout.LayoutParams(dp(coverDp), dp(coverDp)));
        LinearLayout.LayoutParams ap = new LinearLayout.LayoutParams(dp(coverDp), dp(coverDp));
        ap.gravity = Gravity.CENTER_HORIZONTAL; ap.setMargins(dp(20), dp(14), dp(20), dp(22));
        page.addView(coverCard, ap);

        LinearLayout titleRow = row(); titleRow.setPadding(dp(28), 0, dp(20), 0);
        LinearLayout tt = col();
        pTitle = tv("未播放", 24, true, R.color.textPrimary); pTitle.setSingleLine(true);
        pTitle.setEllipsize(TextUtils.TruncateAt.END);
        pArtist = tv("", 15, false, R.color.textSecondary); pArtist.setSingleLine(true);
        tt.addView(pTitle); tt.addView(pArtist);
        titleRow.addView(tt, new LinearLayout.LayoutParams(0, -2, 1));
        pHeart = iconView("heart", R.color.textSecondary, 52);
        pHeart.setOnClickListener(v -> { if (svc != null && svc.current() != null) toggleFav(svc.current()); });
        titleRow.addView(pHeart);
        page.addView(titleRow);

        seek = new SeekBar(this);
        styleSeekBar(seek);
        LinearLayout.LayoutParams sk = new LinearLayout.LayoutParams(-1, dp(48));
        sk.setMargins(dp(24), dp(10), dp(24), 0); page.addView(seek, sk);
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int pr, boolean user) {}
            public void onStartTrackingTouch(SeekBar sb) { seeking = true; }
            public void onStopTrackingTouch(SeekBar sb) {
                seeking = false; if (svc != null) svc.seekTo(sb.getProgress());
            }
        });
        LinearLayout times = row(); times.setPadding(dp(28), 0, dp(28), 0);
        pTime = tv("0:00", 13, false, R.color.textSecondary);
        pDur = tv("0:00", 13, false, R.color.textSecondary); pDur.setGravity(Gravity.END);
        times.addView(pTime, new LinearLayout.LayoutParams(0, -2, 1));
        times.addView(pDur, new LinearLayout.LayoutParams(0, -2, 1));
        page.addView(times);

        LinearLayout ctrls = row(); ctrls.setGravity(Gravity.CENTER);
        ctrls.setPadding(dp(16), dp(14), dp(16), dp(2));
        shuffleIcon = iconView("shuffle", R.color.textPrimary, 56);
        shuffleIcon.setContentDescription("随机播放");
        shuffleIcon.setOnClickListener(v -> { if (svc != null) { svc.setMode(svc.getMode() == 2 ? 0 : 2); toast(svc.modeLabel()); refreshPlayer(); } });
        ctrls.addView(shuffleIcon, new LinearLayout.LayoutParams(0, dp(56), 1));
        ImageView prev = iconView("prev", R.color.textPrimary, 64);
        prev.setContentDescription("上一首");
        prev.setOnClickListener(v -> guardPlay(this::queuePrev));
        ctrls.addView(prev, new LinearLayout.LayoutParams(0, dp(64), 1));
        FrameLayout playCircle = new FrameLayout(this);
        playCircle.setBackground(round(col(R.color.textPrimary), 40));
        playIcon = new ImageView(this); playIcon.setPadding(dp(22), dp(22), dp(22), dp(22));
        setIcon(playIcon, "play", col(R.color.bg));
        playCircle.addView(playIcon, new FrameLayout.LayoutParams(dp(76), dp(76)));
        playCircle.setOnClickListener(v -> guardPlay(() -> svc.toggle()));
        ctrls.addView(playCircle, new LinearLayout.LayoutParams(dp(76), dp(76)));
        ImageView next = iconView("next", R.color.textPrimary, 64);
        next.setContentDescription("下一首");
        next.setOnClickListener(v -> guardPlay(this::queueNext));
        ctrls.addView(next, new LinearLayout.LayoutParams(0, dp(64), 1));
        repeatIcon = iconView("repeat", R.color.textPrimary, 56);
        repeatIcon.setContentDescription("循环模式");
        repeatIcon.setOnClickListener(v -> { if (svc != null) { svc.setMode((svc.getMode() + 1) % 3); toast(svc.modeLabel()); refreshPlayer(); } });
        ctrls.addView(repeatIcon, new LinearLayout.LayoutParams(0, dp(56), 1));
        page.addView(ctrls);
        modeBtn = tv("列表循环", 13, false, R.color.textSecondary);
        modeBtn.setGravity(Gravity.CENTER); page.addView(modeBtn);

        // volume
        LinearLayout vol = row(); vol.setPadding(dp(28), dp(10), dp(28), 0);
        vol.addView(iconView("volumeDown", R.color.textSecondary, 48));
        SeekBar volBar = new SeekBar(this);
        android.media.AudioManager am = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        volBar.setMax(am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC));
        volBar.setProgress(am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC));
        styleSeekBar(volBar);
        volBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onProgressChanged(SeekBar sb, int pr, boolean user) {
                if (user) am.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, pr, 0);
            }
            public void onStartTrackingTouch(SeekBar sb) {}
            public void onStopTrackingTouch(SeekBar sb) {}
        });
        vol.addView(volBar, new LinearLayout.LayoutParams(0, dp(48), 1));
        vol.addView(iconView("volumeUp", R.color.textSecondary, 48));
        page.addView(vol);

        // lyrics / info card
        MaterialCardView lyric = new MaterialCardView(this);
        lyric.setRadius(dp(18)); lyric.setCardBackgroundColor(col(R.color.card)); lyric.setCardElevation(0);
        TextView lyricText = tv("暂无歌词\n享受音乐就好", 16, false, R.color.textSecondary);
        lyricText.setGravity(Gravity.CENTER); lyricText.setPadding(dp(20), dp(22), dp(20), dp(22));
        lyricText.setLineSpacing(dp(6), 1f);
        lyric.addView(lyricText);
        LinearLayout.LayoutParams lp2 = new LinearLayout.LayoutParams(-1, -2);
        lp2.setMargins(dp(20), dp(16), dp(20), dp(10)); page.addView(lyric, lp2);

        // bottom actions
        LinearLayout acts = row(); acts.setPadding(dp(12), dp(6), dp(12), dp(26));
        String[][] ab = {{"list","列表"},{"share","分享"},{"sliders","音效"},{"clock","定时关闭"}};
        for (int i = 0; i < 4; i++) {
            final int idx = i;
            LinearLayout item = col(); item.setGravity(Gravity.CENTER);
            ImageView ic = iconView(ab[i][0], R.color.textPrimary, 48);
            TextView lb = tv(ab[i][1], 12, false, R.color.textPrimary); lb.setGravity(Gravity.CENTER);
            item.addView(ic); item.addView(lb); item.setMinimumHeight(dp(56));
            item.setOnClickListener(v -> {
                if (idx == 0) shrinkToMini();
                else if (idx == 1) shareCurrent();
                else if (idx == 2) show(effectsPage);
                else timerDialog();
            });
            acts.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
        }
        page.addView(acts);
        return scroll(page);
    }
    void shareCurrent() {
        Song s = svc == null ? null : svc.current();
        if (s == null) { toast("先播放一首歌"); return; }
        Intent i = new Intent(Intent.ACTION_SEND);
        i.setType("text/plain");
        i.putExtra(Intent.EXTRA_TEXT, s.title + " - " + s.artist);
        startActivity(Intent.createChooser(i, "分享"));
    }
    void timerDialog() {
        String[] opts = {"15 分钟后关闭", "30 分钟后关闭", "60 分钟后关闭", "取消定时"};
        new AlertDialog.Builder(this).setTitle("定时关闭").setItems(opts, (d, w) -> {
            handler.removeCallbacks(timerStop);
            if (w < 3) {
                handler.postDelayed(timerStop, (w == 0 ? 15 : w == 1 ? 30 : 60) * 60_000L);
                toast(opts[w]);
            } else toast("已取消定时");
        }).show();
    }
    private final Runnable timerStop = () -> { if (svc != null) svc.stopAll(); finishAndRemoveTask(); };
    void refreshPlayer() {
        if (svc == null) return;
        Song s = svc.current();
        if (lxResolving) { updateMiniVisibility(); return; }
        boolean songChanged = s != null && !s.uri.equals(shownArtUri);
        // Keep mini/big titles in sync even if art did not change, so the mini
        // player never sits on 未播放 while a song is current.
        if (s != null) {
            if (miniTitle != null && !s.title.equals(miniTitle.getText().toString())) {
                miniTitle.setText(s.title); miniArtist.setText(s.artist);
            }
            if (pTitle != null && !s.title.equals(pTitle.getText().toString())) {
                pTitle.setText(s.title); pArtist.setText(s.artist);
            }
        }
        updateMiniVisibility();
        if (s != null && songChanged) {
            shownArtUri = s.uri;
            recordRecent(s);
            if (miniTitle != null) { miniTitle.setText(s.title); miniArtist.setText(s.artist); loadArt(miniArt, s); }
            if (pTitle != null) { pTitle.setText(s.title); pArtist.setText(s.artist); loadArt(pArt, s); }
            boolean fav = isFav(s);
            setIcon(miniHeart, fav ? "heartFill" : "heart", fav ? 0xFFFF3B30 : col(R.color.textSecondary));
            setIcon(pHeart, fav ? "heartFill" : "heart", fav ? 0xFFFF3B30 : col(R.color.textSecondary));
        }
        boolean playing = svc.isPlaying();
        if (shownPlaying == null || shownPlaying != playing) {
            shownPlaying = playing;
            setIcon(miniPlayIcon, playing ? "pause" : "play", col(R.color.bg));
            setIcon(playIcon, playing ? "pause" : "play", col(R.color.bg));
        }
        long dur = svc.duration(), pos = svc.position();
        boolean live = dur < 0;
        if (seek != null && !seeking) {
            seek.setEnabled(!live);
            seek.setMax((int) Math.max(1, Math.min(dur, Integer.MAX_VALUE)));
            seek.setProgress((int) Math.min(pos, seek.getMax()));
        }
        if (pTime != null) { pTime.setText(fmt(pos)); pDur.setText(live ? "直播" : fmt(dur)); }
        int mode = svc.getMode();
        if (mode != shownMode) {
            shownMode = mode;
            if (modeBtn != null) modeBtn.setText(svc.modeLabel());
            setIcon(shuffleIcon, "shuffle", mode == 2 ? 0xFF34C759 : col(R.color.textSecondary));
            setIcon(repeatIcon, mode == 1 ? "repeatOne" : "repeat",
                mode == 2 ? col(R.color.textSecondary) : 0xFF34C759);
        }
        if (miniProgressFill != null && miniProgressFill.getParent() instanceof View) {
            View parent = (View) miniProgressFill.getParent();
            int w = dur > 0 ? (int) (parent.getWidth() * Math.min(1f, (float) pos / dur)) : 0;
            FrameLayout.LayoutParams fl = (FrameLayout.LayoutParams) miniProgressFill.getLayoutParams();
            if (fl.width != w) { fl.width = w; miniProgressFill.setLayoutParams(fl); }
        }
        if (songChanged && adapter != null && mainPage.getVisibility() == View.VISIBLE) adapter.notifyDataSetChanged();
    }
    public void onUpdate() { runOnUiThread(this::refreshPlayer); }
    public void onError(String msg) { runOnUiThread(() -> toast(msg)); }
    public void onEnded() { runOnUiThread(() -> { if (lxQueueActive && !lxResolving) lxAdvance(false); }); }
    public void onNextRequested() { runOnUiThread(this::queueNext); }
    public void onPrevRequested() { runOnUiThread(this::queuePrev); }
    void queueNext() { if (lxQueueActive) lxAdvance(true); else if (svc != null) svc.next(); }
    void queuePrev() {
        if (lxQueueActive && !lxQueue.isEmpty()) {
            int idx = lxQueueIndex <= 0 ? lxQueue.size() - 1 : lxQueueIndex - 1;
            lxSkipAttempts = 0; lxPlayAt(idx);
        } else if (svc != null) svc.prev();
    }
    void lxAdvance(boolean manual) {
        if (lxQueue.isEmpty()) return;
        int mode = svc == null ? 0 : svc.getMode();
        int idx;
        if (!manual && mode == PlayerService.MODE_SINGLE) idx = lxQueueIndex;
        else if (mode == PlayerService.MODE_SHUFFLE && lxQueue.size() > 1) {
            do { idx = (int) (Math.random() * lxQueue.size()); } while (idx == lxQueueIndex);
        } else idx = (lxQueueIndex + 1) % lxQueue.size();
        lxPlayAt(idx);
    }

    // ---------- settings / effects / about ----------
    View settingRow(String title, String sub, Runnable action) { return settingRow(null, title, sub, action); }
    View settingRow(String icon, String title, String sub, Runnable action) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(16)); card.setCardBackgroundColor(col(R.color.card)); card.setCardElevation(0);
        LinearLayout r = row(); r.setPadding(dp(12), dp(8), dp(8), dp(8)); r.setMinimumHeight(dp(60));
        if (icon != null) r.addView(iconView(icon, R.color.textPrimary, 48));
        LinearLayout t = col();
        t.addView(tv(title, 16, true, R.color.textPrimary));
        if (sub != null) t.addView(tv(sub, 13, false, R.color.textSecondary));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(iconView("chevronRight", R.color.textSecondary, 48));
        card.addView(r); card.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), dp(5), dp(16), dp(5)); card.setLayoutParams(lp);
        return card;
    }
    // ---------- LX music page ----------
    View buildLx() {
        lx = new LxMusic(this, status -> {
            if (lxStatus != null) lxStatus.setText(status);
        });
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        page.addView(header("LX 音乐", () -> show(mainPage)));
        LinearLayout statusRow = row();
        statusRow.setPadding(dp(20), 0, dp(16), dp(6));
        lxStatus = tv(lx.status, 14, false, R.color.textSecondary);
        statusRow.addView(lxStatus, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialButton retry = btn("重试");
        retry.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        retry.setTextColor(0xFFE01C73);
        retry.setOnClickListener(v -> lx.reload());
        retry.setPadding(0,0,0,0); retry.setTextSize(15);
        statusRow.addView(retry, new LinearLayout.LayoutParams(dp(96), dp(48)));
        page.addView(statusRow);
        LinearLayout searchBox = row();
        searchBox.setBackground(round(col(R.color.card), 24));
        searchBox.setPadding(dp(10), 0, dp(6), 0);
        searchBox.addView(iconView("search", R.color.textSecondary, 36));
        EditText search = new EditText(this); lxSearchInput = search;
        search.setHint("搜歌名、歌手");
        search.setSingleLine(true);
        search.setTextColor(col(R.color.textPrimary));
        search.setHintTextColor(col(R.color.textSecondary));
        search.setBackground(null); search.setPadding(dp(2), dp(12), dp(8), dp(12));
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        searchBox.addView(search, new LinearLayout.LayoutParams(0, dp(48), 1));
        MaterialButton go = btn("搜索");
        go.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE01C73));
        go.setTextColor(0xFFFFFFFF);
        go.setPadding(0,0,0,0); go.setTextSize(15);
        searchBox.addView(go, new LinearLayout.LayoutParams(dp(96), dp(48)));
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, dp(52));
        sp.setMargins(dp(16), dp(2), dp(16), dp(8)); searchBox.setLayoutParams(sp);
        page.addView(searchBox);
        TextView note = tv("输入歌名或歌手直接搜，点歌曲就能播放。",
            13, false, R.color.textSecondary);
        note.setPadding(dp(20), 0, dp(20), dp(8));
        page.addView(note);
        ScrollView scroll = new ScrollView(this);
        lxResults = col();
        scroll.addView(lxResults);
        page.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        go.setOnClickListener(v -> lxSearch(search.getText().toString()));
        search.setOnEditorActionListener((v, actionId, event) -> {
            lxSearch(search.getText().toString()); return true;
        });
        return page;
    }
    void openLxWithQuery(String raw) {
        show(lxPage);
        String q = raw == null ? "" : raw.trim();
        if (!q.isEmpty()) {
            if (lxSearchInput != null) lxSearchInput.setText(q);
            lxSearch(q);
        }
    }
    void lxSearch(String raw) {
        String q = raw == null ? "" : raw.trim();
        if (q.isEmpty()) { toast("先输入歌名或歌手"); return; }
        lx.ensureLoaded();
        lxResults.removeAllViews();
        TextView loading = tv("搜索中…", 15, false, R.color.textSecondary);
        loading.setGravity(Gravity.CENTER); loading.setPadding(0, dp(30), 0, dp(30));
        lxResults.addView(loading);
        new Thread(() -> {
            try {
                // No platform picker: search several lines and merge, dedupe
                // by title+artist. Kuwo first (most reliable results).
                java.util.List<LxMusic.LxSong> results = new ArrayList<>();
                java.util.Set<String> seen = new HashSet<>();
                for (String platform : new String[]{"kw", "wy", "kg"}) {
                    try {
                        for (LxMusic.LxSong s : LxMusic.search(platform, q)) {
                            String key = (s.title + "|" + s.artist).toLowerCase();
                            if (seen.add(key)) results.add(s);
                        }
                    } catch (Exception ignored) {}
                    if (results.size() >= 60) break;
                }
                handler.post(() -> showLxResults(results));
            } catch (Exception e) {
                handler.post(() -> {
                    lxResults.removeAllViews();
                    TextView err = tv("搜索失败，检查网络后重试", 15, false,
                        R.color.textSecondary);
                    err.setGravity(Gravity.CENTER); err.setPadding(dp(20), dp(30), dp(20), dp(30));
                    lxResults.addView(err);
                });
            }
        }).start();
    }
    void showLxResults(java.util.List<LxMusic.LxSong> results) {
        lxResultsList = new ArrayList<>(results);
        lxResults.removeAllViews();
        if (results.isEmpty()) {
            TextView empty = tv("没有搜到，换个歌名或歌手试试", 15, false, R.color.textSecondary);
            empty.setGravity(Gravity.CENTER); empty.setPadding(0, dp(30), 0, dp(30));
            lxResults.addView(empty);
            return;
        }
        LinearLayout head = row(); head.setPadding(dp(20), dp(4), dp(20), dp(10));
        MaterialButton playAll = btn("全部播放"); lxPlayAllBtn = playAll;
        playAll.setPadding(0,0,0,0); playAll.setTextSize(15);
        playAll.setBackgroundTintList(android.content.res.ColorStateList.valueOf(0xFFE01C73));
        playAll.setTextColor(0xFFFFFFFF);
        playAll.setOnClickListener(v -> lxPlayAll(false));
        head.addView(playAll, new LinearLayout.LayoutParams(0, dp(50), 1));
        View headGap = new View(this); head.addView(headGap, new LinearLayout.LayoutParams(dp(12), dp(50)));
        MaterialButton shuffleAll = btn("随机播放"); lxShuffleBtn = shuffleAll;
        shuffleAll.setPadding(0,0,0,0); shuffleAll.setTextSize(15);
        shuffleAll.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
        shuffleAll.setTextColor(0xFFE01C73);
        shuffleAll.setOnClickListener(v -> lxPlayAll(true));
        head.addView(shuffleAll, new LinearLayout.LayoutParams(0, dp(50), 1));
        lxResults.addView(head);
        styleLxPlayButtons(svc != null && svc.getMode() == PlayerService.MODE_SHUFFLE);
        int rowIndex = 0;
        for (LxMusic.LxSong s : results) {
            final int idx = rowIndex++;
            LinearLayout r = row(); r.setPadding(dp(8), dp(8), dp(16), dp(8));
            r.setMinimumHeight(dp(72));
            ImageView lxHeart = iconView("heart", R.color.textSecondary, 48);
            lxHeart.setContentDescription("收藏");
            if (lxFavRecord(s) != null) setIcon(lxHeart, "heartFill", 0xFFE01C73);
            lxHeart.setOnClickListener(v -> toggleLxFav(s, lxHeart));
            r.addView(lxHeart);
            ImageView art = new ImageView(this);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            roundClip(art, 10);
            Song tmp = new Song(s.title, s.artist, "", s.durationMs, 0, true);
            tmp.coverUrl = s.cover == null ? "" : s.cover;
            loadArt(art, tmp);
            r.addView(art, new LinearLayout.LayoutParams(dp(60), dp(60)));
            LinearLayout t = col(); t.setPadding(dp(14), 0, dp(8), 0);
            TextView title = tv(s.title, 16, true, R.color.textPrimary);
            title.setSingleLine(true); title.setEllipsize(TextUtils.TruncateAt.END);
            TextView artist = tv(s.artist + (s.album == null || s.album.isEmpty()
                ? "" : " · " + s.album), 13, false, R.color.textSecondary);
            artist.setSingleLine(true); artist.setEllipsize(TextUtils.TruncateAt.END);
            t.addView(title); t.addView(artist);
            r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
            TextView dur = tv(s.durationMs > 0 ? fmt(s.durationMs) : "", 13, false,
                R.color.textSecondary);
            r.addView(dur);
            ImageView dl = iconView("download", R.color.textPrimary, 48);
            dl.setImageTintList(android.content.res.ColorStateList.valueOf(0xFFE01C73));
            dl.setContentDescription("下载");
            dl.setOnClickListener(v -> lxDownload(s));
            r.addView(dl);
            r.setOnClickListener(v -> { lxQueue = new ArrayList<>(lxResultsList); lxSkipAttempts = 0; lxPlayAt(idx); });
            lxResults.addView(r);
        }
    }
    void styleHomePlayButtons(boolean shuffleSelected) {
        if (homePlayAllBtn != null) {
            homePlayAllBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                shuffleSelected ? col(R.color.card) : 0xFFE01C73));
            homePlayAllBtn.setTextColor(shuffleSelected ? 0xFFE01C73 : 0xFFFFFFFF);
        }
        if (homeShuffleBtn != null) {
            homeShuffleBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                shuffleSelected ? 0xFFE01C73 : col(R.color.card)));
            homeShuffleBtn.setTextColor(shuffleSelected ? 0xFFFFFFFF : 0xFFE01C73);
        }
    }
    void homePlayAll(boolean shuffle) {
        styleHomePlayButtons(shuffle);
        if (displayed.isEmpty()) { toast("当前列表没有歌曲"); return; }
        if (svc == null) return;
        svc.setMode(shuffle ? PlayerService.MODE_SHUFFLE : PlayerService.MODE_LOOP);
        lxQueueActive = false; lxGen++; lxResolving = false; svc.setExternalQueue(false);
        svc.playQueue(new ArrayList<>(displayed),
            shuffle ? (int) (Math.random() * displayed.size()) : 0);
        markPlaybackStarted();
        toast(shuffle ? "随机播放" : "全部播放");
        refreshPlayer();
    }
    void styleLxPlayButtons(boolean shuffleSelected) {
        if (lxPlayAllBtn != null) {
            lxPlayAllBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                shuffleSelected ? col(R.color.card) : 0xFFE01C73));
            lxPlayAllBtn.setTextColor(shuffleSelected ? 0xFFE01C73 : 0xFFFFFFFF);
        }
        if (lxShuffleBtn != null) {
            lxShuffleBtn.setBackgroundTintList(android.content.res.ColorStateList.valueOf(
                shuffleSelected ? 0xFFE01C73 : col(R.color.card)));
            lxShuffleBtn.setTextColor(shuffleSelected ? 0xFFFFFFFF : 0xFFE01C73);
        }
    }
    void lxPlayAll(boolean shuffle) {
        if (lxResultsList.isEmpty()) return;
        styleLxPlayButtons(shuffle);
        lxQueue = new ArrayList<>(lxResultsList);
        if (svc != null) svc.setMode(shuffle ? PlayerService.MODE_SHUFFLE : PlayerService.MODE_LOOP);
        toast(shuffle ? "随机播放全部" : "全部播放");
        lxSkipAttempts = 0;
        lxPlayAt(shuffle ? (int) (Math.random() * lxQueue.size()) : 0);
    }
    void lxPlayAt(int idx) {
        if (idx < 0 || idx >= lxQueue.size()) return;
        lxQueueIndex = idx; lxQueueActive = true;
        if (svc != null) { svc.setExternalQueue(true); svc.pausePlayback(); }
        // Show the target song in mini immediately and stop the old song,
        // so a slow resolve never looks like the wrong song is playing.
        LxMusic.LxSong target = lxQueue.get(idx);
        lxResolving = true;
        int gen = ++lxGen;
        markPlaybackStarted();
        if (miniTitle != null) {
            miniTitle.setText(target.title);
            miniArtist.setText("解析中… " + target.artist);
            Song tmp = new Song(target.title, target.artist, "", target.durationMs, 0, true);
            tmp.coverUrl = target.cover == null ? "" : target.cover;
            loadArt(miniArt, tmp);
        }
        if (pTitle != null) { pTitle.setText(target.title); pArtist.setText(target.artist); }
        lxPlay(target, gen);
    }
    void lxPlayFailed(LxMusic.LxSong s) {
        if (lxQueueActive && lxQueue.size() > 1 && ++lxSkipAttempts < lxQueue.size()) {
            toast("这首解析失败，跳下一首");
            lxAdvance(true);
        } else {
            lxSkipAttempts = 0;
            if (lxStatus != null) lxStatus.setText("解析失败，换一首试试");
            toast("解析失败，换一首试试");
        }
    }
    void lxResolve(LxMusic.LxSong s, java.util.function.Consumer<String> done) {
        // Race: oiapi fallback and LX script run at the same time,
        // first playable link wins. Script waits at most 8s.
        final java.util.concurrent.atomic.AtomicBoolean finished =
            new java.util.concurrent.atomic.AtomicBoolean(false);
        final java.util.concurrent.atomic.AtomicInteger pending =
            new java.util.concurrent.atomic.AtomicInteger(2);
        java.util.function.Consumer<String> once = url -> {
            if (url != null && finished.compareAndSet(false, true)) {
                runOnUiThread(() -> done.accept(url));
            } else if (pending.decrementAndGet() == 0
                    && finished.compareAndSet(false, true)) {
                runOnUiThread(() -> done.accept(null));
            }
        };
        if (lxStatus != null) lxStatus.setText("解析中…");
        new Thread(() -> once.accept(oiapiKuwo(s.title, s.artist))).start();
        lx.resolve(s.source, "320k", s.musicInfo, (url, error) -> once.accept(url));
    }
    void lxDownload(LxMusic.LxSong s) {
        toast("解析下载链接…");
        lxResolve(s, url -> {
            if (url == null) { toast("解析失败，下载不了，换一首试试"); return; }
            try {
                String name = ((s.artist == null ? "" : s.artist) + " - " + s.title)
                    .replaceAll("[\\\\/:*?\"<>|]", "_").trim() + ".mp3";
                android.app.DownloadManager dm =
                    (android.app.DownloadManager) getSystemService(DOWNLOAD_SERVICE);
                android.app.DownloadManager.Request req =
                    new android.app.DownloadManager.Request(android.net.Uri.parse(url));
                req.setTitle(name);
                req.setDescription("Free Music 下载");
                req.setNotificationVisibility(
                    android.app.DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(
                    android.os.Environment.DIRECTORY_DOWNLOADS, "FreeMusic/" + name);
                req.addRequestHeader("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36");
                dm.enqueue(req);
                toast("开始下载：" + name + "（在 Download/FreeMusic）");
            } catch (Exception e) {
                toast("下载失败：" + e.getMessage());
            }
        });
    }
    void lxPlay(LxMusic.LxSong s, int gen) {
        if (svc == null) { lxResolving = false; toast("播放器还没准备好"); return; }
        toast("解析中…");
        if (lxStatus != null) lxStatus.setText("解析中：" + s.title);
        lxResolve(s, url -> {
            if (gen != lxGen) return; // stale resolve, a newer tap won
            lxResolving = false;
            if (url != null) { lxSkipAttempts = 0; playLxUrl(s, url); }
            else lxPlayFailed(s);
        });
    }
    // Fallback when the LX script lines time out: oiapi Kuwo lookup by
    // title + artist. br=5 (mp3 320k) verified playable; br=7 links 410.
    void lxFallback(LxMusic.LxSong s) {
        if (lxStatus != null) lxStatus.setText("备用线路…");
        toast("备用线路…");
        new Thread(() -> {
            String url = oiapiKuwo(s.title, s.artist);
            runOnUiThread(() -> {
                if (url != null) playLxUrl(s, url);
                else {
                    if (lxStatus != null) lxStatus.setText("解析失败，换一首或换平台试试");
                    toast("解析失败，换一首或换平台试试");
                }
            });
        }).start();
    }
    String oiapiKuwo(String title, String artist) {
        String msg = (title == null ? "" : title.trim())
            + (artist == null || artist.trim().isEmpty() ? "" : " " + artist.trim());
        for (int br : new int[]{5, 6, 1}) {
            java.net.HttpURLConnection conn = null;
            try {
                String api = "https://oiapi.net/api/Kuwo?msg="
                    + URLEncoder.encode(msg, "UTF-8") + "&n=1&br=" + br;
                conn = (java.net.HttpURLConnection) new java.net.URL(api).openConnection();
                conn.setConnectTimeout(8000);
                conn.setReadTimeout(10000);
                conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
                    + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36");
                if (conn.getResponseCode() != 200) continue;
                java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
                try (java.io.InputStream in = conn.getInputStream()) {
                    byte[] buf = new byte[8192]; int n;
                    while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
                }
                JSONObject data = new JSONObject(bos.toString("UTF-8")).optJSONObject("data");
                if (data == null) continue;
                String got = data.optString("song", "").trim();
                String want = title == null ? "" : title.trim();
                if (!want.isEmpty() && !got.isEmpty()
                        && !got.contains(want) && !want.contains(got)) continue;
                String url = data.optString("url", "");
                if (url.startsWith("http://") || url.startsWith("https://")) return url;
            } catch (Exception ignored) {
            } finally {
                if (conn != null) conn.disconnect();
            }
        }
        return null;
    }
    void playLxUrl(LxMusic.LxSong s, String url) {
        Song song = new Song(s.title, s.artist, url, s.durationMs, 0, true);
        song.coverUrl = s.cover == null ? "" : s.cover;
        java.util.List<Song> queue = new ArrayList<>();
        queue.add(song);
        svc.playQueue(queue, 0);
        markPlaybackStarted();
        refreshPlayer();
        toast("正在播放：" + s.title);
    }
    View buildSettings() {
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        page.addView(header("设置", () -> show(mainPage)));
        page.addView(tv("外观", 14, true, R.color.textSecondary));
        String[] modes = {"白天模式", "夜晚模式", "跟随系统"};
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            page.addView(settingRow(i == 0 ? "sun" : i == 1 ? "moon" : "check", modes[i], prefs().getInt("theme", 2) == idx ? "当前使用" : null, () -> {
                prefs().edit().putInt("theme", idx).apply(); applyThemeMode(); recreate();
            }));
        }
        page.addView(settingRow("sliders", "音效设置", "蝰蛇 / 杜比风格、低音、均衡器", () -> show(effectsPage)));
        page.addView(settingRow("source", "添加源", "填你自己的音乐源地址", this::addSourceDialog));
        page.addView(settingRow("note", "LX 音乐", "搜歌播放 · 加速镜像优先", () -> show(lxPage)));
        page.addView(settingRow("info", "关于 Free Music", "版本 3.11", () -> show(aboutPage)));
        page.addView(settingRow("exit", "退出播放器", "停止播放并关闭", () -> {
            if (svc != null) svc.stopAll(); finishAndRemoveTask();
        }));
        return scroll(page);
    }
    private LinearLayout effectsBody;
    View buildEffects() {
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        page.addView(header("音效设置", () -> show(settingsPage)));
        effectsBody = col(); page.addView(effectsBody);
        return scroll(page);
    }
    View switchRow(String title, String sub, String key, int tileColor, String glyph) {
        MaterialCardView card = new MaterialCardView(this);
        card.setRadius(dp(16)); card.setCardBackgroundColor(col(R.color.card)); card.setCardElevation(0);
        LinearLayout r = row(); r.setPadding(dp(14), dp(12), dp(16), dp(12)); r.setMinimumHeight(dp(64));
        FrameLayout tile = new FrameLayout(this);
        tile.setBackground(round(tileColor, 12));
        if (glyph.length() == 1) {
            TextView gt = tv(glyph, 22, true, R.color.bg); gt.setTextColor(0xFFFFFFFF);
            gt.setGravity(Gravity.CENTER);
            tile.addView(gt, new FrameLayout.LayoutParams(dp(46), dp(46)));
        } else {
            ImageView gi = new ImageView(this); gi.setPadding(dp(9), dp(9), dp(9), dp(9));
            setIcon(gi, glyph, 0xFFFFFFFF);
            tile.addView(gi, new FrameLayout.LayoutParams(dp(46), dp(46)));
        }
        LinearLayout.LayoutParams tileLp = new LinearLayout.LayoutParams(dp(46), dp(46));
        tileLp.setMargins(0, 0, dp(14), 0); r.addView(tile, tileLp);
        LinearLayout t = col();
        t.addView(tv(title, 16, true, R.color.textPrimary));
        t.addView(tv(sub, 13, false, R.color.textSecondary));
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        MaterialSwitch sw = new MaterialSwitch(this);
        sw.setThumbTintList(android.content.res.ColorStateList.valueOf(0xFFFFFFFF));
        sw.setTrackTintList(new android.content.res.ColorStateList(
            new int[][]{{android.R.attr.state_checked}, {}},
            new int[]{0xFF34C759, 0xFFE5E5EA}));
        sw.setChecked(prefs().getBoolean(key, false));
        sw.setOnCheckedChangeListener((b, checked) -> {
            prefs().edit().putBoolean(key, checked).apply();
            if (svc != null) {
                svc.applyEffects();
                if (svc.effectError != null) toast(svc.effectError);
                if (fxStatusView != null) fxStatusView.setText(svc.effectStatus);
            }
        });
        r.addView(sw);
        card.addView(r);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.setMargins(dp(16), dp(5), dp(16), dp(5)); card.setLayoutParams(lp);
        return card;
    }
    void rebuildEffects() {
        if (effectsBody == null) return;
        effectsBody.removeAllViews();
        if (svc != null) svc.applyEffects();
        fxStatusView = tv(svc == null ? "音效状态：先播放一首歌" : svc.effectStatus,
            14, true, R.color.textPrimary);
        fxStatusView.setPadding(dp(20), dp(10), dp(20), dp(2)); effectsBody.addView(fxStatusView);
        TextView fxHint = tv("试听提示：先播放一首歌，再开关音效，声音会立即变化；没播放时播放后自动生效。",
            13, false, R.color.textSecondary);
        fxHint.setPadding(dp(20), dp(2), dp(20), dp(8)); effectsBody.addView(fxHint);
        effectsBody.addView(switchRow("蝰蛇音效", "Viper Audio · 高清音质优化", "fx_viper", 0xFF7B61FF, "S"));
        effectsBody.addView(switchRow("杜比音效", "Dolby Audio · 环绕空间音效", "fx_dolby", 0xFF111111, "D"));
        effectsBody.addView(switchRow("低音增强", "Bass Boost · 强化低频，震撼有力", "fx_bass", 0xFF0A84FF, "bars"));
        // bass strength slider
        LinearLayout bassBox = col(); bassBox.setPadding(dp(24), dp(4), dp(24), dp(4));
        bassBox.addView(tv("低音强度", 14, false, R.color.textSecondary));
        Slider bassSlider = new Slider(this);
        bassSlider.setValueFrom(0); bassSlider.setValueTo(1000); bassSlider.setStepSize(50);
        bassSlider.setValue(prefs().getInt("fx_bass_strength", 850));
        styleSlider(bassSlider);
        bassSlider.addOnChangeListener((s, val, user) -> {
            prefs().edit().putInt("fx_bass_strength", (int) val).apply();
            if (svc != null) svc.applyEffects();
        });
        bassBox.addView(bassSlider); effectsBody.addView(bassBox);
        effectsBody.addView(switchRow("均衡器", "自定义各频段音色", "fx_eq", 0xFFFF9500, "sliders"));
        // presets
        LinearLayout presets = row(); presets.setPadding(dp(16), dp(8), dp(16), dp(8));
        String[] names = {"默认", "流行", "摇滚", "爵士", "人声", "电子"};
        int[][] curves = {{0,0,0,0,0},{200,100,0,100,200},{300,100,-100,100,300},
            {200,100,100,0,100},{0,100,300,200,0},{300,0,0,100,300}};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            MaterialButton b = btn(names[i]);
            b.setBackgroundTintList(android.content.res.ColorStateList.valueOf(col(R.color.card)));
            b.setTextColor(col(R.color.textPrimary));
            b.setOnClickListener(v -> {
                SharedPreferences.Editor e = prefs().edit();
                short bands = (short) (svc == null ? 5 : Math.max(1, svc.eqBands()));
                for (short band = 0; band < bands; band++) {
                    int ci = Math.min(curves[idx].length - 1, band * curves[idx].length / bands);
                    e.putInt("fx_eq_band_" + band, curves[idx][ci]);
                }
                e.putBoolean("fx_eq", true).apply();
                if (svc != null) svc.applyEffects();
                rebuildEffects(); toast(names[idx]);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, dp(48));
            lp.setMargins(0, 0, dp(6), 0); presets.addView(b, lp);
        }
        HorizontalScrollView hsv = new HorizontalScrollView(this); hsv.addView(presets);
        effectsBody.addView(hsv);
        // band sliders
        short bands = svc == null ? 0 : svc.eqBands();
        if (bands == 0) {
            effectsBody.addView(tv("先播放一首歌，均衡器频段就会出现", 14, false, R.color.textSecondary));
        } else {
            for (short band = 0; band < bands; band++) {
                final short bb = band;
                LinearLayout box = col(); box.setPadding(dp(24), dp(2), dp(24), dp(2));
                int hz = svc.eqCenterFreq(band);
                box.addView(tv(hz >= 1000 ? (hz / 1000.0) + " kHz" : hz + " Hz", 13, false, R.color.textSecondary));
                Slider sl = new Slider(this);
                sl.setValueFrom(-1500); sl.setValueTo(1500); sl.setStepSize(50);
                sl.setValue(Math.max(-1500, Math.min(1500, prefs().getInt("fx_eq_band_" + band, 0))));
                styleSlider(sl);
                sl.addOnChangeListener((s, val, user) -> {
                    prefs().edit().putInt("fx_eq_band_" + bb, (int) val).apply();
                    if (svc != null) svc.applyEffects();
                });
                box.addView(sl); effectsBody.addView(box);
            }
        }
        TextView note = tv("音效使用安卓系统音频效果实现，非原版蝰蛇/杜比。开启后对所有歌曲生效。",
            13, false, R.color.textSecondary);
        note.setPadding(dp(20), dp(16), dp(20), dp(30)); effectsBody.addView(note);
    }
    View buildAbout() {
        LinearLayout page = col(); page.setBackgroundColor(col(R.color.bg));
        page.addView(header("关于 Free Music", () -> show(settingsPage)));
        TextView body = tv("Free Music 3.11\n\n一款简约的安卓音乐播放器：\n\n"
            + "• 播放手机本地音乐\n• 自己添加音乐源（M3U 歌单 / JSON 列表 / GitHub、Gitee 仓库 / PLS / 播客 RSS / 音频直链），点更新同步对方最新歌曲\n"
            + "• 内置 16 首免费歌曲，装上就能听\n"
            + "• LX 音乐：搜歌名或歌手，点歌播放\n"
            + "• 随机播放、列表循环、单曲循环\n"
            + "• 白天 / 夜晚 / 跟随系统外观\n"
            + "• 蝰蛇风格、杜比风格音效开关，低音增强与均衡器\n"
            + "• 从最近任务滑掉即彻底关闭\n\n"
            + "音效由安卓系统音频效果（均衡器、低音增强、环绕、响度增强）实现，"
            + "不是原版蝰蛇或杜比。\n\n不收集个人信息，无广告。联网仅用于播放你自己添加的源。",
            16, false, R.color.textPrimary);
        body.setPadding(dp(24), dp(12), dp(24), dp(30)); body.setLineSpacing(dp(4), 1f);
        page.addView(body);
        return scroll(page);
    }
}

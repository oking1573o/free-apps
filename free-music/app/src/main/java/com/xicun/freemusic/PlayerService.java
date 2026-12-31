package com.xicun.freemusic;

import android.app.*;
import android.content.*;
import android.media.AudioManager;
import android.media.audiofx.*;
import android.net.Uri;
import android.os.*;
import androidx.core.app.NotificationCompat;
import androidx.media3.common.*;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.session.MediaSession;
import java.util.*;

public class PlayerService extends Service {
    public interface Callback { void onUpdate(); void onError(String msg); void onEnded(); void onNextRequested(); void onPrevRequested(); }
    public class LocalBinder extends Binder { PlayerService get() { return PlayerService.this; } }

    public static final int MODE_LOOP = 0, MODE_SINGLE = 1, MODE_SHUFFLE = 2;
    private final IBinder binder = new LocalBinder();
    private ExoPlayer player;
    private MediaSession session;
    private final List<Song> queue = new ArrayList<>();
    private int mode = MODE_LOOP;
    private Callback cb;
    private Equalizer eq; private BassBoost bass; private Virtualizer virt; private LoudnessEnhancer loud;
    private int effectSession = -1;
    public String effectError = null;
    public String effectStatus = "音效状态：未播放，先播放一首歌再开音效";
    private int ownSessionId = 0;
    private int consecutiveErrors = 0;
    private boolean externalQueue = false;
    public void setExternalQueue(boolean v) { externalQueue = v; applyMode(); }

    @Override public void onCreate() {
        super.onCreate();
        // Browser-like headers so source CDNs with hotlink protection still play
        androidx.media3.datasource.DefaultHttpDataSource.Factory httpFactory =
            new androidx.media3.datasource.DefaultHttpDataSource.Factory()
                .setUserAgent("Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
                .setAllowCrossProtocolRedirects(true)
                .setConnectTimeoutMs(15000).setReadTimeoutMs(20000);
        player = new ExoPlayer.Builder(this)
            .setMediaSourceFactory(new androidx.media3.exoplayer.source.DefaultMediaSourceFactory(this)
                .setDataSourceFactory(new androidx.media3.datasource.DefaultDataSource.Factory(this, httpFactory)))
            .build();
        player.setWakeMode(C.WAKE_MODE_NETWORK);
        // Own a fixed audio session BEFORE any playback so effects attach to the
        // exact session ExoPlayer renders on. Previously applyEffects() ran right
        // after prepare() when getAudioSessionId() was still 0, returned early and
        // was never retried -> toggles changed nothing audible.
        try {
            AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
            ownSessionId = am.generateAudioSessionId();
            if (ownSessionId != AudioManager.ERROR) player.setAudioSessionId(ownSessionId);
            else ownSessionId = 0;
        } catch (Exception ignored) { ownSessionId = 0; }
        player.setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), true);
        session = new MediaSession.Builder(this, player).build();
        mode = prefs().getInt("mode", MODE_LOOP);
        applyMode();
        player.addListener(new Player.Listener() {
            @Override public void onMediaItemTransition(MediaItem item, int reason) { notifyBar(); update(); }
            @Override public void onIsPlayingChanged(boolean playing) {
                if (playing) consecutiveErrors = 0;
                notifyBar(); update();
            }
            @Override public void onPlaybackStateChanged(int state) {
                update();
                if (state == Player.STATE_ENDED && externalQueue && cb != null) cb.onEnded();
            }
            @Override public void onPlayerError(PlaybackException e) {
                // Radio lists hold hundreds of streams and many are dead or
                // unsupported. Skipping through the whole queue flooded the
                // main thread with prepare/toast and looked like a crash.
                // Try at most 3 stations, spaced out, then stop cleanly.
                consecutiveErrors++;
                if (!externalQueue && queue.size() > 1 && consecutiveErrors <= 3
                        && player.hasNextMediaItem()) {
                    if (cb != null) cb.onError("这个电台播不了，换下一个试试");
                    new Handler(Looper.getMainLooper()).postDelayed(() -> {
                        try {
                            player.seekToNextMediaItem();
                            player.prepare(); player.play();
                        } catch (Exception ignored) {}
                        update();
                    }, 900);
                } else {
                    try { player.pause(); } catch (Exception ignored) {}
                    if (externalQueue && cb != null) cb.onEnded();
                    else if (cb != null) cb.onError("播放失败，这个源可能失效了，换一个试试");
                }
                update();
            }
        });
        createChannel();
    }

    SharedPreferences prefs() { return getSharedPreferences("free_music", MODE_PRIVATE); }
    public void setCallback(Callback c) { cb = c; }
    private void update() { if (cb != null) cb.onUpdate(); }

    public void playQueue(List<Song> songs, int index) { consecutiveErrors = 0;
        // Cap the ExoPlayer timeline: preset radio sources put 800+ streams
        // in one list and building that many MediaItems janked/crashed slow
        // phones. Keep a window around the tapped item for next/prev.
        int from = 0, to = songs.size();
        if (songs.size() > 120) {
            from = Math.max(0, Math.min(index - 20, songs.size() - 120));
            to = from + 120;
        }
        List<Song> window = new ArrayList<>(songs.subList(from, to));
        int startIndex = index - from;
        queue.clear(); queue.addAll(window);
        List<MediaItem> items = new ArrayList<>();
        for (Song s : window) {
            String uri = s.uri == null ? "" : s.uri.trim().replace(" ", "%20");
            items.add(new MediaItem.Builder().setUri(Uri.parse(uri))
                .setMediaMetadata(new MediaMetadata.Builder()
                    .setTitle(s.title == null ? "" : s.title)
                    .setArtist(s.artist == null ? "" : s.artist).build())
                .build());
        }
        player.setMediaItems(items, startIndex, 0);
        applyMode();
        player.prepare(); player.play();
        applyEffects();
        try { startForeground(1, buildNotification()); } catch (Exception ignored) {}
        update();
    }
    public void pausePlayback() { if (player != null) player.pause(); update(); }
    public void toggle() { if (player.isPlaying()) player.pause(); else player.play(); }
    public void next() { player.seekToNextMediaItem(); player.play(); }
    public void prev() { player.seekToPreviousMediaItem(); player.play(); }
    public void seekTo(long ms) { player.seekTo(ms); }
    public boolean isPlaying() { return player != null && player.isPlaying(); }
    public long position() { return player == null ? 0 : Math.max(0, player.getCurrentPosition()); }
    public long duration() {
        if (player == null) return 0;
        if (player.isCurrentMediaItemLive()) return -1; // live radio
        long d = player.getDuration();
        return d == C.TIME_UNSET ? -1 : Math.max(0, d);
    }
    public Song current() {
        int i = player == null ? -1 : player.getCurrentMediaItemIndex();
        return (i >= 0 && i < queue.size()) ? queue.get(i) : null;
    }
    public int getMode() { return mode; }
    public void setMode(int m) { mode = m; prefs().edit().putInt("mode", mode).apply(); applyMode(); update(); }
    public void cycleMode() { mode = (mode + 1) % 3; prefs().edit().putInt("mode", mode).apply(); applyMode(); update(); }
    private void applyMode() {
        if (player == null) return;
        player.setShuffleModeEnabled(!externalQueue && mode == MODE_SHUFFLE);
        // External (LX) queue is advanced by the activity after resolving
        // the next song, so the player itself must not repeat the single item.
        player.setRepeatMode(externalQueue ? Player.REPEAT_MODE_OFF
            : mode == MODE_SINGLE ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_ALL);
    }
    public String modeLabel() { return mode == MODE_SINGLE ? "单曲循环" : mode == MODE_SHUFFLE ? "随机播放" : "列表循环"; }

    // ---- audio effects (Android system effects) ----
    public synchronized void applyEffects() {
        effectError = null;
        try {
            int sid = ownSessionId != 0 ? ownSessionId : (player == null ? 0 : player.getAudioSessionId());
            if (sid == 0) {
                effectStatus = "音效状态：等待播放（播放一首歌后自动生效）";
                return;
            }
            if (sid != effectSession) { releaseEffects(); effectSession = sid;
                try { eq = new Equalizer(1000, sid); } catch (Exception e) { effectError = "均衡器不可用"; }
                try { bass = new BassBoost(1000, sid); } catch (Exception e) { effectError = "低音增强不可用"; }
                try { virt = new Virtualizer(1000, sid); } catch (Exception e) { effectError = "环绕音效不可用"; }
                try { loud = new LoudnessEnhancer(sid); } catch (Exception e) { effectError = "响度增强不可用"; }
            }
            SharedPreferences p = prefs();
            boolean viper = p.getBoolean("fx_viper", false);
            boolean dolby = p.getBoolean("fx_dolby", false);
            boolean bassOn = p.getBoolean("fx_bass", false);
            boolean eqOn = p.getBoolean("fx_eq", false);
            // Stronger, clearly audible values (old: gain 400mB, virt 800, weak EQ curve)
            if (loud != null) { loud.setTargetGain(viper ? 900 : 0); loud.setEnabled(viper); }
            if (virt != null) { if (virt.getStrengthSupported()) virt.setStrength((short) (dolby ? 1000 : 0)); virt.setEnabled(dolby); }
            if (bass != null) { if (bass.getStrengthSupported()) bass.setStrength((short) Math.max(0, Math.min(1000, p.getInt("fx_bass_strength", 850)))); bass.setEnabled(bassOn); }
            if (eq != null) {
                short bands = eq.getNumberOfBands();
                short[] range = eq.getBandLevelRange();
                for (short b = 0; b < bands; b++) {
                    int v = eqOn ? p.getInt("fx_eq_band_" + b, 0) : 0;
                    if (viper) { // add Viper-style V curve on top of user EQ, single Equalizer
                        int frac = bands <= 1 ? 0 : (b * 4) / (bands - 1); // 0..4 across bands
                        int[] curve = {700, 250, -150, 350, 800};
                        v += curve[Math.min(4, frac)];
                    }
                    eq.setBandLevel(b, (short) Math.max(range[0], Math.min(range[1], v)));
                }
                eq.setEnabled(eqOn || viper);
            }
            boolean anyOn = viper || dolby || bassOn || eqOn;
            boolean control = (eq == null || eq.hasControl()) && (bass == null || bass.hasControl())
                && (virt == null || virt.hasControl());
            if (!anyOn) effectStatus = "音效状态：全部关闭（会话 " + sid + "）";
            else if (!control) effectStatus = "音效状态：设备不支持/被系统音效占用（会话 " + sid + "）";
            else effectStatus = "音效状态：已生效" + (isPlaying() ? "，正在播放中立即听" : "，播放时生效")
                + "（会话 " + sid + "）";
            if (effectError != null) effectStatus += " · " + effectError;
        } catch (Exception e) {
            effectError = "音效开启失败：" + e.getMessage();
            effectStatus = "音效状态：开启失败 " + e.getMessage();
        }
    }
    public short eqBands() { try { return eq == null ? 0 : eq.getNumberOfBands(); } catch (Exception e) { return 0; } }
    public int eqCenterFreq(short b) { try { return eq == null ? 0 : eq.getCenterFreq(b) / 1000; } catch (Exception e) { return 0; } }
    private void releaseEffects() {
        try { if (eq != null) eq.release(); } catch (Exception ignored) {}
        try { if (bass != null) bass.release(); } catch (Exception ignored) {}
        try { if (virt != null) virt.release(); } catch (Exception ignored) {}
        try { if (loud != null) loud.release(); } catch (Exception ignored) {}
        eq = null; bass = null; virt = null; loud = null;
    }

    private void createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationChannel ch = new NotificationChannel("playback", "播放", NotificationManager.IMPORTANCE_LOW);
            ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).createNotificationChannel(ch);
        }
    }
    private PendingIntent svcIntent(String action) {
        Intent i = new Intent(this, PlayerService.class).setAction(action);
        return PendingIntent.getService(this, action.hashCode(), i,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
    private Notification buildNotification() {
        Song s = current();
        Intent open = new Intent(this, MainActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open,
            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        return new NotificationCompat.Builder(this, "playback")
            .setSmallIcon(R.drawable.ic_note)
            .setContentTitle(s == null ? "Free Music" : s.title)
            .setContentText(s == null ? "" : s.artist)
            .setContentIntent(pi).setOngoing(isPlaying()).setOnlyAlertOnce(true)
            .addAction(R.drawable.ic_prev, "上一首", svcIntent("prev"))
            .addAction(isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play,
                isPlaying() ? "暂停" : "播放", svcIntent("toggle"))
            .addAction(R.drawable.ic_next, "下一首", svcIntent("next"))
            .build();
    }
    private void notifyBar() {
        try { ((NotificationManager) getSystemService(NOTIFICATION_SERVICE)).notify(1, buildNotification()); }
        catch (Exception ignored) {}
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.getAction() != null) {
            switch (intent.getAction()) {
                case "toggle": toggle(); break;
                case "next": if (externalQueue && cb != null) cb.onNextRequested(); else next(); break;
                case "prev": if (externalQueue && cb != null) cb.onPrevRequested(); else prev(); break;
                case "stop": stopAll(); break;
            }
        }
        return START_NOT_STICKY;
    }
    public void stopAll() {
        try { player.stop(); } catch (Exception ignored) {}
        stopForeground(true); stopSelf();
    }
    @Override public void onTaskRemoved(Intent rootIntent) {
        // Swipe away from recents = truly close
        stopAll();
        super.onTaskRemoved(rootIntent);
    }
    @Override public IBinder onBind(Intent intent) { return binder; }
    @Override public void onDestroy() {
        releaseEffects();
        if (session != null) session.release();
        if (player != null) player.release();
        super.onDestroy();
    }
}

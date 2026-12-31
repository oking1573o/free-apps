package com.xicun.freemusic;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.crypto.Cipher;
import javax.crypto.spec.SecretKeySpec;

/**
 * LX Music custom-source engine.
 * Runs the user-provided LX source script in a hidden WebView and bridges
 * lx.request / lx.utils.crypto to native code. Playback URL resolution is
 * delegated to the script's request handler (action=musicUrl).
 */
public class LxMusic {
    public interface StatusListener { void onStatus(String status); }
    public interface ResolveCallback { void onResult(String url, String error); }

    // Six-source LX script from hebijunge/musicfree-plugins (user supplied
    // site); pdone all-in-one kept as download fallback.
    // Accelerated mirror first (gh-proxy), direct as fallback. Mirror
    // URLs verified downloadable 2026-12-31.
    static final String[] SCRIPT_URLS = {
        "https://gh-proxy.org/raw.githubusercontent.com/hebijunge/musicfree-plugins/main/plugins/lx.plugin.js",
        "https://gh-proxy.org/raw.githubusercontent.com/pdone/lx-music-source/main/allinone/latest.js",
        "https://hebijunge.github.io/musicfree-plugins/plugins/lx.plugin.js",
        "https://raw.githubusercontent.com/pdone/lx-music-source/main/allinone/latest.js",
    };
    volatile boolean scriptViaMirror = false;
    private static final String UA =
        "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 "
        + "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36";

    final WebView web;
    private final Context ctx;
    private final StatusListener listener;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newCachedThreadPool();
    private final Map<String, ResolveCallback> pending = new ConcurrentHashMap<>();
    private int seq = 0;
    volatile boolean ready = false;
    volatile boolean loading = false;
    volatile String status = "LX 源未加载";

    public LxMusic(Context context, StatusListener listener) {
        this.ctx = context.getApplicationContext();
        this.listener = listener;
        web = new WebView(context);
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        web.setWebViewClient(new android.webkit.WebViewClient() {
            @Override public boolean onRenderProcessGone(WebView view,
                    android.webkit.RenderProcessGoneDetail detail) {
                // Never let a WebView render crash kill the whole player.
                ready = false; loading = false;
                setStatus("LX 源引擎重启中，点重试");
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "AndroidLx");
        web.loadDataWithBaseURL("https://localhost/", "<html><body></body></html>",
            "text/html", "utf-8", null);
    }

    private void setStatus(String s) {
        status = s;
        main.post(() -> { if (listener != null) listener.onStatus(s); });
    }

    public synchronized void ensureLoaded() {
        if (ready || loading) return;
        loading = true;
        setStatus("LX 源加载中…");
        pool.execute(() -> {
            File cache = new File(ctx.getFilesDir(), "lx-source-v2.js");
            String script = null;
            if (cache.exists() && cache.length() > 1000) {
                try { script = readFile(cache); } catch (Exception ignored) {}
            }
            if (script != null) {
                loadScript(script);
                // background refresh for next time
                String fresh = downloadScript();
                if (fresh != null) writeFile(cache, fresh);
            } else {
                script = downloadScript();
                if (script == null) {
                    loading = false;
                    setStatus("LX 源加载失败，检查网络后重试");
                    return;
                }
                writeFile(cache, script);
                loadScript(script);
            }
        });
    }

    public synchronized void reload() {
        ready = false;
        loading = false;
        new File(ctx.getFilesDir(), "lx-source-v2.js").delete();
        ensureLoaded();
    }

    private String downloadScript() {
        for (String url : SCRIPT_URLS) {
            try {
                String body = httpGet(url, null);
                if (body != null && body.length() > 1000) {
                    scriptViaMirror = url.contains("gh-proxy.org");
                    return body;
                }
            } catch (Exception ignored) {}
        }
        return null;
    }

    private void loadScript(String script) {
        main.post(() -> {
            web.evaluateJavascript(BRIDGE_JS, null);
            web.evaluateJavascript(script, null);
            // inited callback flips ready; timeout guard
            main.postDelayed(() -> {
                if (!ready) {
                    loading = false;
                    setStatus("LX 源初始化超时，点重试");
                }
            }, 20000);
        });
    }

    public void resolve(String source, String quality, JSONObject musicInfo,
                        ResolveCallback cb) {
        if (!ready) {
            ensureLoaded();
            cb.onResult(null, "LX 源还没就绪，等状态显示就绪再点");
            return;
        }
        String id = "p" + (++seq);
        pending.put(id, cb);
        String js = "window.__lxResolve(" + JSONObject.quote(id) + ","
            + JSONObject.quote(source) + "," + JSONObject.quote(quality) + ","
            + JSONObject.quote(musicInfo.toString()) + ")";
        main.post(() -> web.evaluateJavascript(js, null));
        main.postDelayed(() -> {
            ResolveCallback c = pending.remove(id);
            if (c != null) c.onResult(null, "解析超时");
        }, 8000);
    }

    private class Bridge {
        @JavascriptInterface
        public void inited(String json) {
            ready = true;
            loading = false;
            setStatus("LX 源已就绪（" + (scriptViaMirror ? "加速镜像" : "直连") + "）");
        }

        @JavascriptInterface
        public void resolveDone(String id, String url, String error) {
            ResolveCallback cb = pending.remove(id);
            if (cb == null) return;
            main.post(() -> cb.onResult(
                url == null || url.isEmpty() ? null : url,
                error == null || error.isEmpty() ? null : error));
        }

        @JavascriptInterface
        public void request(String id, String url, String optionsJson) {
            pool.execute(() -> {
                String err = null;
                JSONObject resp = null;
                try {
                    resp = httpRequest(url, new JSONObject(
                        optionsJson == null || optionsJson.isEmpty() ? "{}" : optionsJson));
                } catch (Exception e) {
                    err = e.getMessage() == null ? "请求失败" : e.getMessage();
                }
                String js = "window.__lxHttpDone(" + JSONObject.quote(id) + ","
                    + (err == null ? "null" : JSONObject.quote(err)) + ","
                    + (resp == null ? "null" : JSONObject.quote(resp.toString())) + ")";
                main.post(() -> web.evaluateJavascript(js, null));
            });
        }

        @JavascriptInterface
        public String md5(String s) {
            try {
                MessageDigest md = MessageDigest.getInstance("MD5");
                return hex(md.digest(s.getBytes(StandardCharsets.UTF_8)));
            } catch (Exception e) { return ""; }
        }

        @JavascriptInterface
        public String aesEncrypt(String raw, String mode, String key, String iv) {
            try {
                Cipher cipher = Cipher.getInstance("AES/ECB/PKCS5Padding");
                cipher.init(Cipher.ENCRYPT_MODE,
                    new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "AES"));
                return hex(cipher.doFinal(raw.getBytes(StandardCharsets.UTF_8)));
            } catch (Exception e) { return ""; }
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    private JSONObject httpRequest(String url, JSONObject options) throws Exception {
        String method = options.optString("method", "GET").toUpperCase();
        int timeout = options.optInt("timeout", 15000);
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod(method);
        conn.setConnectTimeout(timeout);
        conn.setReadTimeout(timeout);
        conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("User-Agent", UA);
        JSONObject headers = options.optJSONObject("headers");
        if (headers != null) {
            Iterator<String> keys = headers.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                conn.setRequestProperty(k, headers.optString(k));
            }
        }
        String body = null;
        JSONObject form = options.optJSONObject("form");
        if (form != null) {
            StringBuilder sb = new StringBuilder();
            Iterator<String> keys = form.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                if (sb.length() > 0) sb.append('&');
                sb.append(URLEncoder.encode(k, "UTF-8")).append('=')
                  .append(URLEncoder.encode(form.optString(k), "UTF-8"));
            }
            body = sb.toString();
            if (conn.getRequestProperty("Content-Type") == null)
                conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        } else if (options.has("body") && !options.isNull("body")) {
            Object b = options.opt("body");
            body = b instanceof String ? (String) b : String.valueOf(b);
        }
        if (body != null && !method.equals("GET") && !method.equals("HEAD")) {
            conn.setDoOutput(true);
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            conn.setRequestProperty("Content-Length", String.valueOf(bytes.length));
            try (OutputStream os = conn.getOutputStream()) { os.write(bytes); }
        }
        int code = conn.getResponseCode();
        InputStream in = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
        String ctype = conn.getContentType() == null ? "" : conn.getContentType();
        String text;
        if (in == null || method.equals("HEAD") || ctype.startsWith("audio/")
                || ctype.startsWith("video/") || ctype.startsWith("image/")) {
            text = "";
            if (in != null) try { in.close(); } catch (Exception ignored) {}
        } else {
            text = new String(readCapped(in, 2_000_000), StandardCharsets.UTF_8);
        }
        JSONObject respHeaders = new JSONObject();
        for (Map.Entry<String, List<String>> e : conn.getHeaderFields().entrySet()) {
            if (e.getKey() != null && e.getValue() != null && !e.getValue().isEmpty())
                respHeaders.put(e.getKey().toLowerCase(), e.getValue().get(0));
        }
        JSONObject resp = new JSONObject();
        resp.put("statusCode", code);
        resp.put("statusMessage", conn.getResponseMessage() == null ? "" : conn.getResponseMessage());
        resp.put("headers", respHeaders);
        resp.put("body", text);
        resp.put("raw", text);
        resp.put("bytes", text.getBytes(StandardCharsets.UTF_8).length);
        conn.disconnect();
        return resp;
    }

    static String httpGet(String url, String referer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", UA);
        if (referer != null) conn.setRequestProperty("Referer", referer);
        try (InputStream in = conn.getInputStream()) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } finally { conn.disconnect(); }
    }

    static String httpPostJson(String url, String json, String referer) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        conn.setRequestMethod("POST");
        conn.setConnectTimeout(15000);
        conn.setReadTimeout(15000);
        conn.setDoOutput(true);
        conn.setRequestProperty("User-Agent", UA);
        conn.setRequestProperty("Content-Type", "application/json");
        if (referer != null) conn.setRequestProperty("Referer", referer);
        try (OutputStream os = conn.getOutputStream()) {
            os.write(json.getBytes(StandardCharsets.UTF_8));
        }
        try (InputStream in = conn.getInputStream()) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        } finally { conn.disconnect(); }
    }

    private static byte[] readCapped(InputStream in, int cap) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while (out.size() < cap && (n = in.read(buf, 0,
                Math.min(buf.length, cap - out.size()))) > 0)
            out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static byte[] readAll(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        return out.toByteArray();
    }

    private static String readFile(File f) throws Exception {
        try (InputStream in = new FileInputStream(f)) {
            return new String(readAll(in), StandardCharsets.UTF_8);
        }
    }

    private static void writeFile(File f, String content) {
        try (OutputStream os = new FileOutputStream(f)) {
            os.write(content.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ignored) {}
    }

    private static final String BRIDGE_JS =
        "window.__lxSeq=0;window.__lxCallbacks={};window.__lxHandler=null;"
        + "window.lx={EVENT_NAMES:{request:'request',inited:'inited'},"
        + "on:function(n,h){window.__lxHandler=h;},"
        + "send:function(n,d){AndroidLx.inited(JSON.stringify(d||{}));},"
        + "request:function(url,options,callback){var id='r'+(++window.__lxSeq);"
        + "window.__lxCallbacks[id]=callback;"
        + "AndroidLx.request(id,url,JSON.stringify(options||{}));"
        + "return function(){delete window.__lxCallbacks[id];};},"
        + "utils:{crypto:{md5:function(s){return AndroidLx.md5(String(s));},"
        + "aesEncrypt:function(raw,mode,key,iv){return AndroidLx.aesEncrypt(String(raw),String(mode),String(key),String(iv||''));}},"
        + "buffer:{bufToString:function(buf,enc){return typeof buf==='string'?buf:String(buf);}}}};"
        + "window.__lxHttpDone=function(id,err,respJson){var cb=window.__lxCallbacks[id];"
        + "delete window.__lxCallbacks[id];if(!cb)return;"
        + "var resp=respJson?JSON.parse(respJson):null;"
        + "cb(err?new Error(err):null,resp,resp?resp.body:null);};"
        + "window.__lxResolve=function(id,source,quality,musicInfoJson){"
        + "try{var p=window.__lxHandler({action:'musicUrl',source:source,"
        + "info:{type:quality,musicInfo:JSON.parse(musicInfoJson)}});"
        + "Promise.resolve(p).then(function(u){AndroidLx.resolveDone(id,String(u||''),'');},"
        + "function(e){AndroidLx.resolveDone(id,'',String((e&&e.message)||e));});}"
        + "catch(e){AndroidLx.resolveDone(id,'',String((e&&e.message)||e));}};";

    // ---------- platform search ----------
    public static class LxSong {
        public String source, title, artist, album, cover;
        public long durationMs;
        public JSONObject musicInfo;
    }

    public static List<LxSong> search(String platform, String keyword) throws Exception {
        String q = URLEncoder.encode(keyword, "UTF-8");
        switch (platform) {
            case "kw": return searchKw(q);
            case "kg": return searchKg(q);
            case "tx": return searchTx(keyword);
            case "mg": return searchMg(q);
            default: return searchWy(q);
        }
    }

    private static List<LxSong> searchWy(String q) throws Exception {
        String text = httpGet("https://music.163.com/api/search/get?s=" + q
            + "&type=1&limit=30&offset=0", "https://music.163.com/");
        JSONArray songs = new JSONObject(text).optJSONObject("result")
            .optJSONArray("songs");
        List<LxSong> out = new ArrayList<>();
        if (songs == null) return out;
        for (int i = 0; i < songs.length(); i++) {
            JSONObject s = songs.optJSONObject(i);
            if (s == null) continue;
            LxSong song = new LxSong();
            song.source = "wy";
            song.title = s.optString("name");
            JSONArray artists = s.optJSONArray("artists");
            song.artist = artists != null && artists.length() > 0
                ? artists.optJSONObject(0).optString("name") : "";
            JSONObject album = s.optJSONObject("album");
            song.album = album == null ? "" : album.optString("name");
            song.cover = album == null ? "" : album.optString("picUrl", "");
            song.durationMs = s.optLong("duration", 0);
            song.musicInfo = new JSONObject()
                .put("id", s.optLong("id")).put("songmid", s.optLong("id"))
                .put("name", song.title).put("singer", song.artist)
                .put("albumName", song.album).put("source", "wy");
            out.add(song);
        }
        return out;
    }

    private static List<LxSong> searchKw(String q) throws Exception {
        String text = httpGet("https://search.kuwo.cn/r.s?client=kt&all=" + q
            + "&pn=0&rn=30&uid=123456789&ver=kwplayer_ar_9.2.2.1&vipver=1"
            + "&show_copyright_off=1&newver=1&ft=music&cluster=0&strategy=2012"
            + "&encoding=utf8&rformat=json&vermerge=1&mobi=1&issubtitle=1", null);
        JSONArray list = new JSONObject(text).optJSONArray("abslist");
        List<LxSong> out = new ArrayList<>();
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            LxSong song = new LxSong();
            song.source = "kw";
            song.title = s.optString("SONGNAME");
            song.artist = s.optString("ARTIST");
            song.album = s.optString("ALBUM");
            String pic = s.optString("web_albumpic_short", "");
            song.cover = pic.isEmpty() ? "" : "https://img1.kuwo.cn/star/albumcover/" + pic;
            song.durationMs = s.optLong("DURATION", 0) * 1000;
            String rid = s.optString("DC_TARGETID");
            song.musicInfo = new JSONObject()
                .put("rid", rid).put("songmid", rid).put("id", rid)
                .put("albumId", s.optString("ALBUMID"))
                .put("name", song.title).put("singer", song.artist)
                .put("albumName", song.album).put("source", "kw");
            out.add(song);
        }
        return out;
    }

    private static List<LxSong> searchKg(String q) throws Exception {
        String text = httpGet("http://mobilecdn.kugou.com/api/v3/search/song"
            + "?format=json&keyword=" + q + "&page=1&pagesize=30&showtype=1", null);
        JSONObject data = new JSONObject(text).optJSONObject("data");
        JSONArray list = data == null ? null : data.optJSONArray("info");
        List<LxSong> out = new ArrayList<>();
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            LxSong song = new LxSong();
            song.source = "kg";
            song.title = s.optString("songname");
            song.artist = s.optString("singername");
            song.album = s.optString("album_name");
            song.cover = s.optString("imgurl", "").replace("{size}", "240");
            song.durationMs = s.optLong("duration", 0) * 1000;
            song.musicInfo = new JSONObject()
                .put("hash", s.optString("hash"))
                .put("albumId", s.optString("album_id"))
                .put("name", song.title).put("singer", song.artist)
                .put("albumName", song.album).put("source", "kg");
            out.add(song);
        }
        return out;
    }

    private static List<LxSong> searchTx(String keyword) throws Exception {
        JSONObject param = new JSONObject()
            .put("num_per_page", 30).put("page_num", 1)
            .put("query", keyword).put("search_type", 0);
        JSONObject req = new JSONObject()
            .put("comm", new JSONObject().put("ct", 24).put("cv", 0))
            .put("req", new JSONObject()
                .put("method", "DoSearchForQQMusicDesktop")
                .put("module", "music.search.SearchCgiService")
                .put("param", param));
        String text = httpPostJson("https://u.y.qq.com/cgi-bin/musicu.fcg",
            req.toString(), "https://y.qq.com/");
        JSONObject body = new JSONObject(text).optJSONObject("req")
            .optJSONObject("data").optJSONObject("body");
        JSONArray list = body == null ? null
            : body.optJSONObject("song").optJSONArray("list");
        List<LxSong> out = new ArrayList<>();
        if (list == null) return out;
        for (int i = 0; i < list.length(); i++) {
            JSONObject s = list.optJSONObject(i);
            if (s == null) continue;
            LxSong song = new LxSong();
            song.source = "tx";
            song.title = s.optString("name");
            JSONArray singers = s.optJSONArray("singer");
            song.artist = singers != null && singers.length() > 0
                ? singers.optJSONObject(0).optString("name") : "";
            JSONObject album = s.optJSONObject("album");
            song.album = album == null ? "" : album.optString("name");
            String pmid = album == null ? "" : album.optString("pmid", "");
            song.cover = pmid.isEmpty() ? ""
                : "https://y.gtimg.cn/music/photo_new/T002R300x300M000" + pmid + ".jpg";
            song.durationMs = s.optLong("interval", 0) * 1000;
            JSONObject file = s.optJSONObject("file");
            String mediaMid = file == null ? s.optString("mid")
                : file.optString("media_mid", s.optString("mid"));
            song.musicInfo = new JSONObject()
                .put("songmid", s.optString("mid")).put("id", s.optString("mid"))
                .put("strMediaMid", mediaMid).put("mediaMid", mediaMid)
                .put("albumId", album == null ? "" : album.optString("mid"))
                .put("name", song.title).put("singer", song.artist)
                .put("albumName", song.album).put("source", "tx");
            out.add(song);
        }
        return out;
    }

    private static List<LxSong> searchMg(String q) throws Exception {
        String text = httpGet("https://pd.musicapp.migu.cn/MIGUM3.0/v1.0/content/"
            + "search_all.do?isCopyright=1&isCorrect=1&pageNo=1&pageSize=30"
            + "&searchSwitch=%7B%22song%22%3A1%7D&text=" + q,
            "https://music.migu.cn/");
        List<LxSong> out = new ArrayList<>();
        collectMg(new JSONObject(text), out);
        return out;
    }

    private static void collectMg(Object node, List<LxSong> out) throws Exception {
        if (out.size() >= 30) return;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            if (o.has("copyrightId") && (o.has("songName") || o.has("name"))) {
                LxSong song = new LxSong();
                song.source = "mg";
                song.title = o.optString("songName", o.optString("name"));
                song.artist = o.optString("singerName", o.optString("singer", ""));
                song.album = o.optString("albumName", "");
                song.cover = o.optString("cover", o.optString("img1", ""));
                song.durationMs = 0;
                song.musicInfo = new JSONObject()
                    .put("copyrightId", o.optString("copyrightId"))
                    .put("id", o.optString("copyrightId"))
                    .put("songmid", o.optString("copyrightId"))
                    .put("name", song.title).put("singer", song.artist)
                    .put("albumName", song.album).put("source", "mg");
                out.add(song);
                return;
            }
            Iterator<String> keys = o.keys();
            while (keys.hasNext()) collectMg(o.opt(keys.next()), out);
        } else if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) collectMg(arr.opt(i), out);
        }
    }
}

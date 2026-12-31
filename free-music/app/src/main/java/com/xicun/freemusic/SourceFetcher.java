package com.xicun.freemusic;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetches a user-added music source and turns it into a track list.
 * Supported: M3U/M3U8 playlist, JSON music list, GitHub repo, single audio link, HTML page with audio links.
 * No Android dependencies so parsers can be unit-tested on a plain JVM.
 */
public class SourceFetcher {

    public static class FetchException extends Exception {
        public FetchException(String msg) { super(msg); }
    }

    private static final String[] AUDIO_EXT = {".mp3", ".flac", ".wav", ".m4a", ".aac", ".ogg", ".opus", ".wma", ".ape", ".m4s", ".ts"};
    private static final Pattern GITHUB_REPO = Pattern.compile(
            "^https?://github\\.com/([^/\\s]+)/([^/\\s#?]+?)(?:\\.git)?(?:/tree/([^/\\s#?]+)(?:/(\\S*?))?)?/?(?:[?#]\\S*)?$",
            Pattern.CASE_INSENSITIVE);

    public static boolean isAudioUrl(String u) {
        String s = u.toLowerCase(Locale.US);
        int q = s.indexOf('?'); if (q >= 0) s = s.substring(0, q);
        int h = s.indexOf('#'); if (h >= 0) s = s.substring(0, h);
        for (String e : AUDIO_EXT) if (s.endsWith(e)) return true;
        return false;
    }

    public static String normalizeUrl(String url) {
        if (url == null) return "";
        String u = url.trim().replace("\u00A0", " ");
        // pasted share text: pull first URL out
        java.util.regex.Matcher m = Pattern.compile("https?://[^\\s\\u4e00-\\u9fff\"<>]+").matcher(u);
        if (m.find()) u = m.group();
        u = u.replaceAll("[,;，。；）)]+$", "");
        if (!u.toLowerCase(Locale.US).startsWith("http://") && !u.toLowerCase(Locale.US).startsWith("https://")) {
            if (u.contains(".") && !u.contains(" ")) u = "https://" + u;
        }
        // GitHub/Gitee blob page -> raw file
        u = u.replaceFirst("^https?://github\\.com/([^/]+)/([^/]+)/blob/(.+)$",
                "https://raw.githubusercontent.com/$1/$2/$3");
        u = u.replaceFirst("^https?://gitee\\.com/([^/]+)/([^/]+)/blob/(.+)$",
                "https://gitee.com/$1/$2/raw/$3");
        u = u.replaceFirst("^https?://gitlab\\.com/(.+)/-/blob/(.+)$",
                "https://gitlab.com/$1/-/raw/$2");
        return u;
    }

    public static List<Song> fetch(String url) throws FetchException {
        String u = normalizeUrl(url);
        if (u.isEmpty() || !(u.startsWith("http://") || u.startsWith("https://")))
            throw new FetchException("源地址不对，请粘贴完整的 http/https 地址");
        // Gitee repo root -> tree API equivalent via gitee API
        java.util.regex.Matcher gt = Pattern.compile("^https?://gitee\\.com/([^/\\s]+)/([^/\\s#?]+?)(?:\\.git)?/?$").matcher(u);
        if (gt.matches() && !isAudioUrl(u)) return fetchGitee(gt.group(1), gt.group(2));
        Matcher gh = GITHUB_REPO.matcher(u);
        if (gh.matches() && !isAudioUrl(u)) {
            return fetchGithub(gh.group(1), gh.group(2), gh.group(3), gh.group(4));
        }
        if (isAudioUrl(u)) {
            List<Song> one = new ArrayList<>();
            one.add(new Song(titleFromUrl(u), "我的源", u, 0, 0, true));
            return one;
        }
        HttpResult r = httpGet(u);
        String body = r.body.startsWith("\uFEFF") ? r.body.substring(1) : r.body;
        String trimmed = body.trim();
        String lowerUrl = u.toLowerCase(Locale.US);
        // HLS live stream: play as one track
        if (trimmed.contains("#EXT-X-") && !trimmed.contains("#EXTINF:")) {
            List<Song> one = new ArrayList<>();
            one.add(new Song(titleFromUrl(u), "直播源", u, 0, 0, true));
            return one;
        }
        if (trimmed.startsWith("#EXTM3U") || trimmed.contains("#EXTINF") || lowerUrl.contains(".m3u")) {
            List<Song> songs = parseM3u(body, u);
            if (!songs.isEmpty()) return songs;
            throw new FetchException("歌单里解析不到歌曲，请确认是 M3U/M3U8 歌单地址");
        }
        if (lowerUrl.contains("radio-browser.info") || trimmed.contains("\"url_resolved\"")) {
            List<Song> songs = parseRadioBrowser(body);
            if (!songs.isEmpty()) return songs;
            throw new FetchException("电台数据里解析不到可播电台");
        }
        if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            List<Song> songs = parseJson(body, u);
            if (!songs.isEmpty()) return songs;
            throw new FetchException("JSON 里解析不到歌曲，需要包含歌曲名和播放地址的列表");
        }
        if (trimmed.startsWith("[playlist]") || lowerUrl.contains(".pls")) {
            List<Song> songs = parsePls(body, u);
            if (!songs.isEmpty()) return songs;
        }
        if (trimmed.startsWith("<") && (trimmed.contains("<rss") || trimmed.contains("<feed") || trimmed.contains("enclosure"))) {
            List<Song> songs = parseRss(body, u);
            if (!songs.isEmpty()) return songs;
        }
        // plain text list: one "title,url" / "title url" / url per line
        {
            List<Song> songs = parseTextList(body, u);
            if (songs.size() >= 2) return songs;
        }
        // JS plugin source (LX Music / MusicFree): cannot execute scripts safely;
        // try to pull any playlist/API URLs embedded in it, else explain clearly.
        if (lowerUrl.contains(".js") || trimmed.contains("lx.on") || trimmed.contains("module.exports")) {
            List<Song> songs = parseHtmlLinks(body.replace("\\/", "/"), u);
            if (!songs.isEmpty()) return songs;
            throw new FetchException("这是 JS 脚本源（落雪/MusicFree 插件），本应用不能运行脚本。"
                + "请改填它对应的 M3U 歌单、JSON 列表、GitHub/Gitee 仓库或音频直链地址");
        }
        // HTML page: pull audio links out
        List<Song> fromHtml = parseHtmlLinks(body, u);
        if (!fromHtml.isEmpty()) return fromHtml;
        if (r.contentType != null && r.contentType.startsWith("audio")) {
            List<Song> one = new ArrayList<>();
            one.add(new Song(titleFromUrl(u), "我的源", u, 0, 0, true));
            return one;
        }
        throw new FetchException("这个地址解析不到歌曲。支持 M3U/M3U8 歌单、JSON 音乐列表、GitHub 仓库、单个音频直链");
    }

    // ---------- GitHub ----------
    static List<Song> fetchGithub(String owner, String repo, String branch, String path) throws FetchException {
        if (branch == null || branch.isEmpty()) {
            try {
                HttpResult meta = httpGet("https://api.github.com/repos/" + owner + "/" + repo);
                branch = new JSONObject(meta.body).optString("default_branch", "main");
            } catch (Exception e) {
                branch = "main";
            }
        }
        String api = "https://api.github.com/repos/" + owner + "/" + repo
                + "/git/trees/" + branch + "?recursive=1";
        HttpResult r;
        try {
            r = httpGet(api);
        } catch (FetchException e) {
            throw new FetchException("GitHub 仓库打不开：" + e.getMessage() + "（仓库要公开）");
        }
        List<Song> songs = parseGithubTree(r.body, owner, repo, branch, path);
        if (songs.isEmpty())
            throw new FetchException("这个 GitHub 仓库里没找到音乐文件（mp3/flac/wav/m4a/aac/ogg）");
        return songs;
    }

    public static List<Song> parseGithubTree(String json, String owner, String repo, String branch, String pathPrefix) {
        List<Song> out = new ArrayList<>();
        try {
            JSONArray tree = new JSONObject(json).optJSONArray("tree");
            if (tree == null) return out;
            for (int i = 0; i < tree.length(); i++) {
                JSONObject node = tree.optJSONObject(i);
                if (node == null || !"blob".equals(node.optString("type"))) continue;
                String path = node.optString("path");
                if (path.isEmpty() || !isAudioUrl(path)) continue;
                if (pathPrefix != null && !pathPrefix.isEmpty() && !path.startsWith(pathPrefix.endsWith("/") ? pathPrefix : pathPrefix + "/")) continue;
                String raw = "https://raw.githubusercontent.com/" + owner + "/" + repo + "/" + branch + "/" + encodePath(path);
                String file = path.substring(path.lastIndexOf('/') + 1);
                out.add(new Song(stripExt(file), owner + "/" + repo, raw, 0, 0, true));
            }
        } catch (Exception ignored) {}
        return out;
    }

    // ---------- M3U ----------
    public static List<Song> parseM3u(String body, String baseUrl) {
        List<Song> out = new ArrayList<>();
        String pendingTitle = null; String pendingCover = ""; String pendingGroup = "";
        long pendingDur = 0;
        for (String rawLine : body.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty()) continue;
            if (line.startsWith("#EXTINF")) {
                int comma = extinfComma(line);
                pendingTitle = comma >= 0 ? line.substring(comma + 1).trim() : null;
                Matcher lg = Pattern.compile("tvg-logo=\"([^\"]*)\"").matcher(line);
                pendingCover = lg.find() ? resolve(baseUrl, lg.group(1)) : "";
                Matcher gg = Pattern.compile("group-title=\"([^\"]*)\"").matcher(line);
                pendingGroup = gg.find() ? gg.group(1) : "";
                Matcher m = Pattern.compile("#EXTINF:\\s*(-?\\d+)").matcher(line);
                pendingDur = m.find() ? Math.max(0, Long.parseLong(m.group(1))) * 1000 : 0;
                continue;
            }
            if (line.startsWith("#")) continue;
            String trackUrl = resolve(baseUrl, line);
            String title = (pendingTitle != null && !pendingTitle.isEmpty()) ? pendingTitle : titleFromUrl(trackUrl);
            String artist = pendingGroup.isEmpty() ? "我的源" : pendingGroup;
            int dash = title.indexOf(" - ");
            if (dash > 0) { artist = title.substring(0, dash).trim(); title = title.substring(dash + 3).trim(); }
            Song s = new Song(title, artist, encodeUrl(trackUrl), pendingDur, 0, true);
            s.coverUrl = pendingCover;
            out.add(s);
            pendingTitle = null; pendingDur = 0; pendingCover = ""; pendingGroup = "";
        }
        return out;
    }

    // ---------- radio-browser.info ----------
    // Chinese stations outside mainland China only: countrycode CN is
    // dropped, https streams first, duplicates removed.
    public static List<Song> parseRadioBrowser(String body) {
        List<Song> https = new ArrayList<>(), http = new ArrayList<>();
        java.util.Set<String> seen = new java.util.HashSet<>();
        try {
            JSONArray arr = new JSONArray(body);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject s = arr.optJSONObject(i);
                if (s == null) continue;
                if ("CN".equalsIgnoreCase(s.optString("countrycode"))) continue;
                String url = s.optString("url_resolved", "");
                if (url.isEmpty()) url = s.optString("url", "");
                if (!(url.startsWith("http://") || url.startsWith("https://"))) continue;
                if (!seen.add(url)) continue;
                String name = s.optString("name", "").trim();
                if (name.isEmpty()) continue;
                String region = s.optString("country", s.optString("countrycode"));
                Song song = new Song(name, region + "电台", url, 0, 0, true);
                song.coverUrl = s.optString("favicon", "");
                (url.startsWith("https://") ? https : http).add(song);
            }
        } catch (Exception ignored) {}
        https.addAll(http);
        return https;
    }

    // ---------- JSON ----------
    public static List<Song> parseJson(String body, String baseUrl) {
        List<Song> out = new ArrayList<>();
        try {
            String t = body.trim();
            Object root = t.startsWith("[") ? new JSONArray(t) : new JSONObject(t);
            collectJson(root, baseUrl, out, 0);
        } catch (Exception ignored) {}
        return out;
    }
    private static void collectJson(Object node, String baseUrl, List<Song> out, int depth) {
        if (node == null || depth > 6 || out.size() > 2000) return;
        if (node instanceof JSONArray) {
            JSONArray arr = (JSONArray) node;
            for (int i = 0; i < arr.length(); i++) {
                Object item = arr.opt(i);
                if (item instanceof String) {
                    String u = resolve(baseUrl, (String) item);
                    if (isAudioUrl(u)) out.add(new Song(titleFromUrl(u), "我的源", encodeUrl(u), 0, 0, true));
                } else collectJson(item, baseUrl, out, depth + 1);
            }
        } else if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            Song s = songFromJson(o, baseUrl);
            if (s != null) { out.add(s); return; }
            java.util.Iterator<String> keys = o.keys();
            while (keys.hasNext()) {
                Object v = o.opt(keys.next());
                if (v instanceof JSONArray || v instanceof JSONObject)
                    collectJson(v, baseUrl, out, depth + 1);
            }
        }
    }

    private static Song songFromJson(JSONObject o, String baseUrl) {
        String url = firstStr(o, "url", "src", "link", "playUrl", "play_url", "audio", "audioUrl", "audio_url", "musicUrl", "music_url", "songUrl", "song_url", "mp3", "stream", "streamUrl", "file", "fileUrl", "path", "download_url", "href");
        if (url == null || url.isEmpty()) return null;
        url = resolve(baseUrl, url);
        String title = firstStr(o, "title", "name", "song", "songName", "song_name", "musicName", "trackName");
        if (title == null || title.isEmpty()) title = titleFromUrl(url);
        String artist = firstStr(o, "artist", "singer", "author", "artistName", "singerName", "album", "group");
        if (artist == null || artist.isEmpty()) artist = "我的源";
        long dur = 0;
        Object d = o.opt("duration");
        if (d instanceof Number) {
            long v = ((Number) d).longValue();
            dur = v > 10000 ? v : v * 1000;
        }
        Song s = new Song(title, artist, encodeUrl(url), dur, 0, true);
        String cover = firstStr(o, "cover", "coverUrl", "pic", "picUrl", "image", "img", "artwork", "thumbnail", "albumPic");
        if (cover != null) s.coverUrl = resolve(baseUrl, cover);
        return s;
    }

    private static String firstStr(JSONObject o, String... keys) {
        for (String k : keys) {
            String v = o.optString(k, "");
            if (!v.isEmpty() && !"null".equals(v)) return v;
        }
        return null;
    }

    // ---------- HTML ----------
    public static List<Song> parseHtmlLinks(String body, String baseUrl) {
        List<Song> out = new ArrayList<>();
        Matcher m = Pattern.compile("(?:href|src)\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE).matcher(body);
        java.util.Set<String> seen = new java.util.HashSet<>();
        while (m.find()) {
            String u = resolve(baseUrl, m.group(1).replace("&amp;", "&"));
            if (isAudioUrl(u) && seen.add(u))
                out.add(new Song(titleFromUrl(u), "我的源", encodeUrl(u), 0, 0, true));
        }
        return out;
    }

    // ---------- Gitee / PLS / RSS / text ----------
    static List<Song> fetchGitee(String owner, String repo) throws FetchException {
        String api = "https://gitee.com/api/v5/repos/" + owner + "/" + repo + "/git/trees/master?recursive=1";
        HttpResult r;
        try { r = httpGet(api); }
        catch (FetchException e) {
            try { r = httpGet("https://gitee.com/api/v5/repos/" + owner + "/" + repo + "/git/trees/main?recursive=1"); }
            catch (FetchException e2) { throw new FetchException("Gitee 仓库打不开：" + e2.getMessage() + "（仓库要公开）"); }
        }
        List<Song> out = new ArrayList<>();
        try {
            JSONArray tree = new JSONObject(r.body).optJSONArray("tree");
            if (tree != null) for (int i = 0; i < tree.length(); i++) {
                JSONObject node = tree.optJSONObject(i);
                if (node == null || !"blob".equals(node.optString("type"))) continue;
                String path = node.optString("path");
                if (path.isEmpty() || !isAudioUrl(path)) continue;
                String raw = "https://gitee.com/" + owner + "/" + repo + "/raw/master/" + encodePath(path);
                String file = path.substring(path.lastIndexOf('/') + 1);
                out.add(new Song(stripExt(file), owner + "/" + repo, raw, 0, 0, true));
            }
        } catch (Exception ignored) {}
        if (out.isEmpty()) throw new FetchException("这个 Gitee 仓库里没找到音乐文件");
        return out;
    }
    public static List<Song> parsePls(String body, String baseUrl) {
        java.util.Map<Integer,String> files = new java.util.TreeMap<>(), titles = new java.util.TreeMap<>();
        for (String rawLine : body.split("\\r?\\n")) {
            String line = rawLine.trim();
            Matcher mf = Pattern.compile("(?i)^File(\\d+)\\s*=\\s*(.+)$").matcher(line);
            Matcher mt = Pattern.compile("(?i)^Title(\\d+)\\s*=\\s*(.+)$").matcher(line);
            if (mf.matches()) files.put(Integer.parseInt(mf.group(1)), mf.group(2).trim());
            else if (mt.matches()) titles.put(Integer.parseInt(mt.group(1)), mt.group(2).trim());
        }
        List<Song> out = new ArrayList<>();
        for (java.util.Map.Entry<Integer,String> e : files.entrySet()) {
            String u = resolve(baseUrl, e.getValue());
            String title = titles.getOrDefault(e.getKey(), titleFromUrl(u));
            out.add(new Song(title, "我的源", encodeUrl(u), 0, 0, true));
        }
        return out;
    }
    public static List<Song> parseRss(String body, String baseUrl) {
        List<Song> out = new ArrayList<>();
        Matcher items = Pattern.compile("(?is)<item[^>]*>(.*?)</item>").matcher(body);
        while (items.find()) {
            String item = items.group(1);
            Matcher enc = Pattern.compile("(?is)<enclosure[^>]+url=\"([^\"]+)\"").matcher(item);
            if (!enc.find()) continue;
            String u = resolve(baseUrl, enc.group(1).replace("&amp;", "&"));
            Matcher tm = Pattern.compile("(?is)<title>(?:<!\\[CDATA\\[)?(.*?)(?:\\]\\]>)?</title>").matcher(item);
            String title = tm.find() ? tm.group(1).trim() : titleFromUrl(u);
            out.add(new Song(title, "播客源", encodeUrl(u), 0, 0, true));
        }
        return out;
    }
    public static List<Song> parseTextList(String body, String baseUrl) {
        List<Song> out = new ArrayList<>();
        for (String rawLine : body.split("\\r?\\n")) {
            String line = rawLine.trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            Matcher m = Pattern.compile("(https?://[^\\s,，]+)").matcher(line);
            if (!m.find()) continue;
            String u = m.group(1);
            if (!isAudioUrl(u) && !u.contains(".m3u8")) continue;
            String title = line.substring(0, m.start()).replaceAll("[,，\\s]+$", "").trim();
            if (title.isEmpty()) title = titleFromUrl(u);
            String artist = "我的源";
            int dash = title.indexOf(" - ");
            if (dash > 0) { artist = title.substring(0, dash).trim(); title = title.substring(dash + 3).trim(); }
            out.add(new Song(title, artist, encodeUrl(u), 0, 0, true));
        }
        return out;
    }
    static int extinfComma(String line) {
        boolean inQuote = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') inQuote = !inQuote;
            else if (c == ',' && !inQuote) return i;
        }
        return -1;
    }
    /** Percent-encode spaces / non-ASCII in a track URL so ExoPlayer can play it. */
    public static String encodeUrl(String u) {
        if (u == null) return "";
        StringBuilder sb = new StringBuilder();
        for (byte b : u.trim().getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            boolean ok = c < 128 && c > 32 && c != '"' && c != '<' && c != '>' && c != '\\' && c != '^' && c != '`' && c != '{' && c != '|' && c != '}';
            if (ok) sb.append((char) c);
            else sb.append(String.format(Locale.US, "%%%02X", c));
        }
        return sb.toString();
    }

    // ---------- helpers ----------
    static String resolve(String base, String ref) {
        try {
            return new URL(new URL(base), ref).toString();
        } catch (Exception e) {
            return ref;
        }
    }

    static String encodePath(String path) {
        // Percent-encode each segment (Chinese names, spaces, # ? etc.) so
        // raw.githubusercontent URLs play in ExoPlayer; keep '/' separators.
        StringBuilder sb = new StringBuilder();
        for (byte b : path.getBytes(StandardCharsets.UTF_8)) {
            int c = b & 0xFF;
            boolean ok = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
                    || c == '/' || c == '-' || c == '_' || c == '.' || c == '~';
            if (ok) sb.append((char) c);
            else sb.append(String.format(Locale.US, "%%%02X", c));
        }
        return sb.toString();
    }

    static String stripExt(String file) {
        int dot = file.lastIndexOf('.');
        String s = dot > 0 ? file.substring(0, dot) : file;
        try { s = URLDecoder.decode(s, "UTF-8"); } catch (Exception ignored) {}
        return s.replace('_', ' ').trim();
    }

    static String titleFromUrl(String u) {
        String s = u;
        int q = s.indexOf('?'); if (q >= 0) s = s.substring(0, q);
        int slash = s.lastIndexOf('/');
        if (slash >= 0) s = s.substring(slash + 1);
        if (s.isEmpty()) return "未知歌曲";
        return stripExt(s);
    }

    private static class HttpResult { String body; String contentType; }

    private static HttpResult httpGet(String url) throws FetchException {
        // GitHub raw via accelerated mirror first, direct as fallback.
        if (url.startsWith("https://raw.githubusercontent.com/")) {
            try {
                return httpGetDirect("https://gh-proxy.org/" + url.substring(8));
            } catch (FetchException ignored) {
                // fall through to direct
            }
        }
        return httpGetDirect(url);
    }

    private static HttpResult httpGetDirect(String url) throws FetchException {
        HttpURLConnection conn = null;
        try {
            String current = url;
            for (int hop = 0; hop < 5; hop++) {
                conn = (HttpURLConnection) new URL(current).openConnection();
                conn.setConnectTimeout(15000);
                conn.setReadTimeout(20000);
                conn.setInstanceFollowRedirects(false);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 FreeMusic/2.7");
                conn.setRequestProperty("Accept-Encoding", "gzip");
                conn.setRequestProperty("Accept", "application/json, text/plain, */*");
                int code = conn.getResponseCode();
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null) throw new FetchException("地址跳转失败");
                    current = resolve(current, loc);
                    continue;
                }
                if (code == 404) throw new FetchException("地址不存在（404）");
                if (code == 403) throw new FetchException("对方拒绝访问（403），可能需要登录或有防盗链");
                if (code < 200 || code >= 300) throw new FetchException("对方返回错误（" + code + "）");
                HttpResult r = new HttpResult();
                r.contentType = conn.getContentType();
                java.io.InputStream in = conn.getInputStream();
                if ("gzip".equalsIgnoreCase(conn.getContentEncoding()))
                    in = new java.util.zip.GZIPInputStream(in);
                r.body = readBody(in, r.contentType);
                return r;
            }
            throw new FetchException("跳转次数太多");
        } catch (FetchException e) {
            throw e;
        } catch (Exception e) {
            String msg = e.getMessage();
            throw new FetchException("地址打不开" + (msg != null ? "：" + msg : "，检查网络和地址"));
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readBody(InputStream in, String contentType) throws Exception {
        java.nio.charset.Charset cs = StandardCharsets.UTF_8;
        if (contentType != null) {
            Matcher cm = Pattern.compile("charset=([\\w.-]+)", Pattern.CASE_INSENSITIVE).matcher(contentType);
            if (cm.find()) { try { cs = java.nio.charset.Charset.forName(cm.group(1)); } catch (Exception ignored) {} }
        }
        java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
        byte[] buf = new byte[8192]; int n;
        while ((n = in.read(buf)) > 0) {
            bos.write(buf, 0, n);
            if (bos.size() > 8_000_000) break;
        }
        byte[] bytes = bos.toByteArray();
        String s = new String(bytes, cs);
        if (cs == StandardCharsets.UTF_8 && s.contains("\uFFFD")) {
            try {
                String gbk = new String(bytes, java.nio.charset.Charset.forName("GBK"));
                if (!gbk.contains("\uFFFD")) s = gbk;
            } catch (Exception ignored) {}
        }
        return s;
    }
}

package com.xicun.freefiles;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

/** Simple LAN HTTP file server for 快传: browse + download + upload (multipart). */
public class HttpServer {
    private final int port; private final File root;
    private ServerSocket server; private volatile boolean running;
    public HttpServer(int port, File root) { this.port = port; this.root = root; }
    public boolean isRunning() { return running; }

    public synchronized void start() throws IOException {
        if (running) return;
        server = new ServerSocket(port); running = true;
        Thread t = new Thread(() -> {
            while (running) {
                try { Socket s = server.accept(); new Thread(() -> handle(s)).start(); }
                catch (IOException ignored) {}
            }
        }); t.setDaemon(true); t.start();
    }
    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
    }

    private File resolve(String path) {
        try {
            File f = new File(root, URLDecoder.decode(path, "UTF-8"));
            String cp = f.getCanonicalPath(), rp = root.getCanonicalPath();
            if (!cp.equals(rp) && !cp.startsWith(rp + File.separator)) return root;
            return new File(cp);
        } catch (Exception e) { return root; }
    }
    private String esc(String s) { return s.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;").replace("\"","&quot;"); }

    private void handle(Socket s) {
        try {
            s.setSoTimeout(60000);
            InputStream in = new BufferedInputStream(s.getInputStream());
            // read header block byte-wise until CRLFCRLF
            ByteArrayOutputStream hb = new ByteArrayOutputStream();
            int state = 0, c;
            while ((c = in.read()) != -1) {
                hb.write(c);
                if (state == 0 && c == '\r') state = 1;
                else if (state == 1 && c == '\n') state = 2;
                else if (state == 2 && c == '\r') state = 3;
                else if (state == 3 && c == '\n') break;
                else state = (c == '\r') ? 1 : 0;
                if (hb.size() > 65536) return;
            }
            String head = new String(hb.toByteArray(), StandardCharsets.UTF_8);
            String[] lines = head.split("\r\n");
            if (lines.length == 0) return;
            String[] parts = lines[0].split(" "); if (parts.length < 2) return;
            String method = parts[0], path = parts[1];
            Map<String,String> headers = new HashMap<>();
            for (int i = 1; i < lines.length; i++) {
                int idx = lines[i].indexOf(':');
                if (idx > 0) headers.put(lines[i].substring(0,idx).trim().toLowerCase(Locale.US), lines[i].substring(idx+1).trim());
            }
            OutputStream out = s.getOutputStream();
            if (method.equals("POST") && path.startsWith("/upload")) {
                handleUpload(in, headers, path, out); return;
            }
            String clean = path.split("\\?")[0];
            File f = resolve(clean);
            if (f.isDirectory()) {
                StringBuilder sb = new StringBuilder();
                sb.append("<!doctype html><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'>")
                  .append("<title>Free Files 快传</title><body style='font-family:sans-serif;max-width:800px;margin:20px auto;padding:0 16px'>")
                  .append("<h2>Free Files 快传</h2><p>").append(esc(clean)).append("</p>")
                  .append("<form method=post enctype='multipart/form-data' action='/upload?dir=")
                  .append(URLEncoder.encode(clean, "UTF-8")).append("'><input type=file name=file multiple> <button>上传到此目录</button></form><hr>");
                if (!clean.equals("/")) sb.append("<p><a href='../'>⬆ 上一级</a></p>");
                File[] files = f.listFiles();
                if (files != null) {
                    Arrays.sort(files, (a,b) -> a.isDirectory()!=b.isDirectory() ? (a.isDirectory()?-1:1) : a.getName().compareToIgnoreCase(b.getName()));
                    for (File x : files) {
                        String href = URLEncoder.encode(x.getName(), "UTF-8").replace("+","%20") + (x.isDirectory()?"/":"");
                        sb.append("<p>").append(x.isDirectory()?"[文件夹] ":"[文件] ")
                          .append("<a href='").append(href).append("'>").append(esc(x.getName())).append("</a>");
                        if (!x.isDirectory()) sb.append(" <small>").append(x.length()/1024).append(" KB</small>");
                        sb.append("</p>");
                    }
                }
                sb.append("</body>");
                byte[] body = sb.toString().getBytes(StandardCharsets.UTF_8);
                writeHead(out, 200, "text/html; charset=utf-8", body.length, null);
                out.write(body);
            } else if (f.isFile()) {
                writeHead(out, 200, "application/octet-stream", f.length(),
                    "attachment; filename=\"" + f.getName().replace("\"","") + "\"");
                try (InputStream fis = new FileInputStream(f)) {
                    byte[] buf = new byte[65536]; int n;
                    while ((n = fis.read(buf)) > 0) out.write(buf, 0, n);
                }
            } else {
                byte[] body = "404 Not Found".getBytes(StandardCharsets.UTF_8);
                writeHead(out, 404, "text/plain", body.length, null); out.write(body);
            }
            out.flush();
        } catch (Exception ignored) {
        } finally { try { s.close(); } catch (IOException ignored) {} }
    }

    private void handleUpload(InputStream in, Map<String,String> headers, String path, OutputStream out) throws IOException {
        String ct = headers.getOrDefault("content-type", "");
        String boundary = null;
        for (String p : ct.split(";")) { p = p.trim(); if (p.startsWith("boundary=")) boundary = p.substring(9).replace("\"", ""); }
        long len = 0;
        try { len = Long.parseLong(headers.getOrDefault("content-length","0")); } catch (Exception ignored) {}
        String dir = "/";
        int qi = path.indexOf("dir=");
        if (qi >= 0) dir = URLDecoder.decode(path.substring(qi+4).split("&")[0], "UTF-8");
        File destDir = resolve(dir);
        // stream body to a temp file first (large uploads must not OOM)
        File tmp = File.createTempFile("ff-upload", ".tmp");
        try {
            try (OutputStream fos = new BufferedOutputStream(new FileOutputStream(tmp))) {
                byte[] buf = new byte[65536]; long remain = len;
                while (remain > 0) {
                    int n = in.read(buf, 0, (int)Math.min(buf.length, remain));
                    if (n < 0) break;
                    fos.write(buf, 0, n); remain -= n;
                }
            }
            int saved = 0;
            if (boundary != null) {
                byte[] delim = ("--" + boundary).getBytes(StandardCharsets.UTF_8);
                List<Long> idx = new ArrayList<>();
                try (RandomAccessFile raf = new RandomAccessFile(tmp, "r")) {
                    long flen = raf.length();
                    byte[] window = new byte[65536 + delim.length];
                    long pos = 0;
                    while (pos < flen) {
                        raf.seek(pos);
                        int n = raf.read(window);
                        if (n <= 0) break;
                        for (int i = 0; i + delim.length <= n; i++) {
                            boolean m = true;
                            for (int j = 0; j < delim.length; j++) if (window[i+j] != delim[j]) { m = false; break; }
                            if (m) idx.add(pos + i);
                        }
                        if (n < window.length) break;
                        pos += 65536;
                    }
                    for (int k = 0; k + 1 < idx.size(); k++) {
                        long start = idx.get(k) + delim.length;
                        long end = idx.get(k+1);
                        // part headers (small) read into memory
                        int headLen = (int)Math.min(8192, end - start);
                        byte[] head = new byte[headLen];
                        raf.seek(start); raf.readFully(head);
                        int he = -1;
                        for (int i = 0; i + 3 < headLen; i++) {
                            if (head[i]=='\r' && head[i+1]=='\n' && head[i+2]=='\r' && head[i+3]=='\n') { he = i; break; }
                        }
                        if (he < 0) continue;
                        String ph = new String(head, 0, he, StandardCharsets.UTF_8);
                        int fn = ph.indexOf("filename=\"");
                        if (fn < 0) continue;
                        int fnEnd = ph.indexOf('"', fn + 10);
                        if (fnEnd < 0) continue;
                        String name = new File(ph.substring(fn + 10, fnEnd)).getName();
                        if (name.isEmpty()) continue;
                        long dataStart = start + he + 4;
                        long dataEnd = end;
                        if (dataEnd >= dataStart + 2) {
                            raf.seek(dataEnd - 2);
                            if (raf.read()=='\r' && raf.read()=='\n') dataEnd -= 2;
                        }
                        File dest = new File(destDir, name);
                        try (OutputStream fos = new BufferedOutputStream(new FileOutputStream(dest))) {
                            raf.seek(dataStart);
                            byte[] buf = new byte[65536]; long remain = dataEnd - dataStart;
                            while (remain > 0) {
                                int n = raf.read(buf, 0, (int)Math.min(buf.length, remain));
                                if (n < 0) break;
                                fos.write(buf, 0, n); remain -= n;
                            }
                        }
                        saved++;
                    }
                }
            }
            byte[] resp = ("<meta charset=utf-8><p>已上传 " + saved + " 个文件。<a href='/'>返回</a></p>")
                .getBytes(StandardCharsets.UTF_8);
            writeHead(out, 200, "text/html; charset=utf-8", resp.length, null);
            out.write(resp); out.flush();
        } finally { tmp.delete(); }
    }

    private void writeHead(OutputStream out, int code, String type, long len, String disp) throws IOException {
        StringBuilder sb = new StringBuilder();
        sb.append("HTTP/1.1 ").append(code).append(code==200?" OK":" Not Found").append("\r\n")
          .append("Content-Type: ").append(type).append("\r\n")
          .append("Content-Length: ").append(len).append("\r\n");
        if (disp != null) sb.append("Content-Disposition: ").append(disp).append("\r\n");
        sb.append("Connection: close\r\n\r\n");
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }
}

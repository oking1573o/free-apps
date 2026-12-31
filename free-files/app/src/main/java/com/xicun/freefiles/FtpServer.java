package com.xicun.freefiles;

import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.*;

/** Minimal FTP server: anonymous login, passive mode, list/download/upload/delete/mkdir/rename. */
public class FtpServer {
    private final int port;
    private final File root;
    private ServerSocket server;
    private volatile boolean running;
    private Thread thread;

    public FtpServer(int port, File root) { this.port = port; this.root = root; }
    public boolean isRunning() { return running; }

    public synchronized void start() throws IOException {
        if (running) return;
        server = new ServerSocket(port);
        running = true;
        thread = new Thread(() -> {
            while (running) {
                try { Socket s = server.accept(); new Thread(() -> handle(s)).start(); }
                catch (IOException e) { if (running) { /* continue */ } }
            }
        });
        thread.setDaemon(true); thread.start();
    }

    public synchronized void stop() {
        running = false;
        try { if (server != null) server.close(); } catch (IOException ignored) {}
    }

    private File resolve(File cwd, String arg) {
        File f;
        if (arg == null || arg.isEmpty()) f = cwd;
        else if (arg.startsWith("/")) f = new File(root, arg.substring(1));
        else f = new File(cwd, arg);
        try {
            String cp = f.getCanonicalPath(), rp = root.getCanonicalPath();
            if (!cp.equals(rp) && !cp.startsWith(rp + File.separator)) return root;
            return new File(cp);
        } catch (IOException e) { return root; }
    }
    private String rel(File f) {
        try {
            String cp = f.getCanonicalPath(), rp = root.getCanonicalPath();
            if (cp.equals(rp)) return "/";
            return cp.substring(rp.length());
        } catch (IOException e) { return "/"; }
    }

    private void handle(Socket s) {
        File cwd = root;
        ServerSocket pasv = null;
        String rnfr = null;
        try (BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8));
             BufferedWriter out = new BufferedWriter(new OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))) {
            send(out, "220 Free Files FTP ready");
            String line;
            while (running && (line = in.readLine()) != null) {
                String cmd, arg = "";
                int sp = line.indexOf(' ');
                if (sp > 0) { cmd = line.substring(0, sp).toUpperCase(Locale.US); arg = line.substring(sp + 1).trim(); }
                else cmd = line.toUpperCase(Locale.US);
                switch (cmd) {
                    case "USER": send(out, "331 Password required"); break;
                    case "PASS": send(out, "230 Login successful"); break;
                    case "SYST": send(out, "215 UNIX Type: L8"); break;
                    case "FEAT": send(out, "211-Features:\r\n UTF8\r\n211 End"); break;
                    case "OPTS": send(out, "200 OK"); break;
                    case "NOOP": send(out, "200 OK"); break;
                    case "TYPE": send(out, "200 Type set"); break;
                    case "MODE": case "STRU": send(out, "200 OK"); break;
                    case "PWD": case "XPWD": send(out, "257 \"" + rel(cwd) + "\""); break;
                    case "CWD": {
                        File f = resolve(cwd, arg);
                        if (f.isDirectory()) { cwd = f; send(out, "250 Directory changed"); }
                        else send(out, "550 Not a directory");
                        break; }
                    case "CDUP": cwd = resolve(cwd, ".."); send(out, "250 OK"); break;
                    case "PASV": {
                        if (pasv != null) try { pasv.close(); } catch (IOException ignored) {}
                        pasv = new ServerSocket(0);
                        pasv.setSoTimeout(30000);
                        String host = s.getLocalAddress().getHostAddress();
                        String ip = host.contains(":") ? "127,0,0,1" : host.replace('.', ',');
                        int p = pasv.getLocalPort();
                        send(out, "227 Entering Passive Mode (" + ip + "," + (p >> 8) + "," + (p & 255) + ")");
                        break; }
                    case "EPSV": {
                        if (pasv != null) try { pasv.close(); } catch (IOException ignored) {}
                        pasv = new ServerSocket(0); pasv.setSoTimeout(30000);
                        send(out, "229 Entering Extended Passive Mode (|||" + pasv.getLocalPort() + "|)");
                        break; }
                    case "LIST": case "NLST": {
                        if (pasv == null) { send(out, "425 Use PASV first"); break; }
                        String a = arg.startsWith("-") ? "" : arg;
                        File dir = a.isEmpty() ? cwd : resolve(cwd, a);
                        send(out, "150 Opening data connection");
                        try (Socket d = pasv.accept();
                             BufferedWriter dw = new BufferedWriter(new OutputStreamWriter(d.getOutputStream(), StandardCharsets.UTF_8))) {
                            File[] files = dir.isDirectory() ? dir.listFiles() : new File[]{dir};
                            if (files != null) {
                                Arrays.sort(files, (x, y) -> x.getName().compareToIgnoreCase(y.getName()));
                                SimpleDateFormat df = new SimpleDateFormat("MMM dd HH:mm", Locale.US);
                                for (File f : files) {
                                    if (cmd.equals("NLST")) dw.write(f.getName() + "\r\n");
                                    else dw.write((f.isDirectory() ? "drwxr-xr-x" : "-rw-r--r--")
                                        + " 1 owner group " + (f.isDirectory() ? 4096 : f.length())
                                        + " " + df.format(new Date(f.lastModified())) + " " + f.getName() + "\r\n");
                                }
                            }
                            dw.flush();
                        } catch (IOException e) { /* fallthrough */ }
                        try { pasv.close(); } catch (IOException ignored) {} pasv = null;
                        send(out, "226 Transfer complete");
                        break; }
                    case "RETR": {
                        File f = resolve(cwd, arg);
                        if (!f.isFile() || pasv == null) { send(out, "550 Cannot open file"); break; }
                        send(out, "150 Opening data connection");
                        try (Socket d = pasv.accept(); InputStream fis = new FileInputStream(f);
                             OutputStream dos = d.getOutputStream()) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = fis.read(buf)) > 0) dos.write(buf, 0, n);
                            dos.flush();
                        } catch (IOException ignored) {}
                        try { pasv.close(); } catch (IOException ignored) {} pasv = null;
                        send(out, "226 Transfer complete");
                        break; }
                    case "STOR": {
                        if (pasv == null) { send(out, "425 Use PASV first"); break; }
                        File f = resolve(cwd, arg);
                        if (f.getParentFile() != null) f.getParentFile().mkdirs();
                        send(out, "150 Opening data connection");
                        try (Socket d = pasv.accept(); InputStream dis = d.getInputStream();
                             OutputStream fos = new FileOutputStream(f)) {
                            byte[] buf = new byte[65536]; int n;
                            while ((n = dis.read(buf)) > 0) fos.write(buf, 0, n);
                            fos.flush();
                        } catch (IOException ignored) {}
                        try { pasv.close(); } catch (IOException ignored) {} pasv = null;
                        send(out, "226 Transfer complete");
                        break; }
                    case "DELE": { File f = resolve(cwd, arg);
                        send(out, f.isFile() && f.delete() ? "250 Deleted" : "550 Delete failed"); break; }
                    case "RMD": case "XRMD": { File f = resolve(cwd, arg);
                        send(out, f.isDirectory() && f.delete() ? "250 Removed" : "550 Remove failed"); break; }
                    case "MKD": case "XMKD": { File f = resolve(cwd, arg);
                        send(out, f.mkdirs() ? "257 Created" : "550 Create failed"); break; }
                    case "RNFR": rnfr = arg; send(out, "350 Ready for RNTO"); break;
                    case "RNTO": { File from = resolve(cwd, rnfr), to = resolve(cwd, arg);
                        send(out, from.renameTo(to) ? "250 Renamed" : "550 Rename failed"); rnfr = null; break; }
                    case "SIZE": { File f = resolve(cwd, arg);
                        send(out, f.isFile() ? "213 " + f.length() : "550 Not a file"); break; }
                    case "MDTM": { File f = resolve(cwd, arg);
                        SimpleDateFormat df = new SimpleDateFormat("yyyyMMddHHmmss", Locale.US);
                        send(out, f.exists() ? "213 " + df.format(new Date(f.lastModified())) : "550 Not found"); break; }
                    case "QUIT": send(out, "221 Bye"); return;
                    default: send(out, "502 Command not implemented");
                }
            }
        } catch (IOException ignored) {
        } finally {
            if (pasv != null) try { pasv.close(); } catch (IOException ignored) {}
            try { s.close(); } catch (IOException ignored) {}
        }
    }
    private void send(BufferedWriter out, String s) throws IOException { out.write(s + "\r\n"); out.flush(); }
}

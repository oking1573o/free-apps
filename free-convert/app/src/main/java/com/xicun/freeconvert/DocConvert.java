package com.xicun.freeconvert;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;

import com.tom_roush.pdfbox.pdmodel.PDDocument;
import com.tom_roush.pdfbox.text.PDFTextStripper;
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader;
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException;

import java.io.*;
import java.nio.charset.*;
import java.util.*;
import java.util.regex.*;
import java.util.zip.*;

/** 电子书/文档互转: txt / epub / docx / pdf(文本型) */
public class DocConvert {

    public interface Progress { void on(int pct, String msg); }

    public static String extOf(String name) {
        int i = name == null ? -1 : name.lastIndexOf('.');
        return i < 0 ? "" : name.substring(i + 1).toLowerCase(Locale.ROOT);
    }

    /** 读取任意支持格式的纯文本 */
    public static String readText(Context ctx, File in, String ext, Progress p) throws Exception {
        switch (ext) {
            case "txt": case "md": case "log": case "csv":
                return readTxt(in);
            case "epub":
                return readEpub(in, p);
            case "docx":
                return readDocx(in);
            case "pdf":
                return readPdf(ctx, in, p);
            default:
                throw new IOException("不支持的文档格式: ." + ext + "（支持 txt/epub/docx/pdf）");
        }
    }

    public static void writeText(Context ctx, String text, String title, File out, String ext, Progress p) throws Exception {
        switch (ext) {
            case "txt":
                try (OutputStreamWriter w = new OutputStreamWriter(new FileOutputStream(out), StandardCharsets.UTF_8)) {
                    w.write(text);
                }
                break;
            case "epub": writeEpub(text, title, out, p); break;
            case "docx": writeDocx(text, out); break;
            case "pdf": writePdf(text, title, out, p); break;
            default: throw new IOException("不支持的目标格式: ." + ext);
        }
    }

    // ---------- TXT ----------
    static String readTxt(File in) throws Exception {
        byte[] b = readAll(in);
        // BOM / 编码嗅探: UTF-8, UTF-16, GBK
        if (b.length >= 3 && (b[0] & 0xFF) == 0xEF && (b[1] & 0xFF) == 0xBB && (b[2] & 0xFF) == 0xBF)
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xFE)
            return new String(b, StandardCharsets.UTF_16LE);
        if (b.length >= 2 && (b[0] & 0xFF) == 0xFE && (b[1] & 0xFF) == 0xFF)
            return new String(b, StandardCharsets.UTF_16BE);
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(java.nio.ByteBuffer.wrap(b)).toString();
        } catch (CharacterCodingException e) {
            return new String(b, Charset.forName("GBK"));
        }
    }

    // ---------- EPUB ----------
    static String readEpub(File in, Progress p) throws Exception {
        Map<String, byte[]> files = unzipAll(in);
        // 找 OPF
        String opfPath = null;
        byte[] container = files.get("META-INF/container.xml");
        if (container != null) {
            Matcher m = Pattern.compile("full-path=\"([^\"]+)\"").matcher(new String(container, StandardCharsets.UTF_8));
            if (m.find()) opfPath = m.group(1);
        }
        if (opfPath == null) for (String k : files.keySet()) if (k.endsWith(".opf")) { opfPath = k; break; }
        List<String> order = new ArrayList<>();
        if (opfPath != null && files.containsKey(opfPath)) {
            String opf = new String(files.get(opfPath), StandardCharsets.UTF_8);
            String base = opfPath.contains("/") ? opfPath.substring(0, opfPath.lastIndexOf('/') + 1) : "";
            Map<String, String> idHref = new HashMap<>();
            Matcher im = Pattern.compile("<item[^>]+id=\"([^\"]+)\"[^>]+href=\"([^\"]+)\"").matcher(opf);
            while (im.find()) idHref.put(im.group(1), im.group(2));
            Matcher im2 = Pattern.compile("<item[^>]+href=\"([^\"]+)\"[^>]+id=\"([^\"]+)\"").matcher(opf);
            while (im2.find()) idHref.put(im2.group(2), im2.group(1));
            Matcher sm = Pattern.compile("<itemref[^>]+idref=\"([^\"]+)\"").matcher(opf);
            while (sm.find()) {
                String href = idHref.get(sm.group(1));
                if (href != null) order.add(norm(base + urlDecode(href.split("#")[0])));
            }
        }
        if (order.isEmpty()) {
            for (String k : files.keySet())
                if (k.endsWith(".xhtml") || k.endsWith(".html") || k.endsWith(".htm")) order.add(k);
            Collections.sort(order);
        }
        StringBuilder sb = new StringBuilder();
        int i = 0;
        for (String path : order) {
            byte[] data = files.get(path);
            if (data == null) continue;
            String t = htmlToText(new String(data, StandardCharsets.UTF_8));
            if (!t.trim().isEmpty()) sb.append(t.trim()).append("\n\n");
            if (p != null) p.on(10 + (int) (70.0 * (++i) / Math.max(1, order.size())), "读取章节 " + i + "/" + order.size());
        }
        if (sb.length() == 0) throw new IOException("EPUB 里没有读到文字内容");
        return sb.toString();
    }

    static void writeEpub(String text, String title, File out, Progress p) throws Exception {
        List<String> paras = splitParas(text);
        // 每约 60 段一章, 避免单文件过大
        int per = 60;
        int chapters = Math.max(1, (paras.size() + per - 1) / per);
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            // mimetype 必须第一个且不压缩
            ZipEntry mt = new ZipEntry("mimetype");
            mt.setMethod(ZipEntry.STORED);
            byte[] mtb = "application/epub+zip".getBytes(StandardCharsets.UTF_8);
            CRC32 crc = new CRC32(); crc.update(mtb);
            mt.setCrc(crc.getValue()); mt.setSize(mtb.length); mt.setCompressedSize(mtb.length);
            z.putNextEntry(mt); z.write(mtb); z.closeEntry();
            put(z, "META-INF/container.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>");
            StringBuilder manifest = new StringBuilder(), spine = new StringBuilder(), nav = new StringBuilder();
            for (int c = 1; c <= chapters; c++) {
                manifest.append("<item id=\"ch").append(c).append("\" href=\"ch").append(c).append(".xhtml\" media-type=\"application/xhtml+xml\"/>");
                spine.append("<itemref idref=\"ch").append(c).append("\"/>");
                nav.append("<li><a href=\"ch").append(c).append(".xhtml\">第").append(c).append("章</a></li>");
            }
            String opf = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                + "<package xmlns=\"http://www.idpf.org/2007/opf\" unique-identifier=\"bookid\" version=\"3.0\">"
                + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
                + "<dc:identifier id=\"bookid\">urn:uuid:" + UUID.randomUUID() + "</dc:identifier>"
                + "<dc:title>" + esc(title) + "</dc:title><dc:language>zh-CN</dc:language>"
                + "<meta property=\"dcterms:modified\">2026-01-01T00:00:00Z</meta></metadata>"
                + "<manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                + manifest + "</manifest><spine>" + spine + "</spine></package>";
            put(z, "OEBPS/content.opf", opf);
            put(z, "OEBPS/nav.xhtml", xhtml(title, "<nav epub:type=\"toc\"><h1>" + esc(title) + "</h1><ol>" + nav + "</ol></nav>"));
            for (int c = 0; c < chapters; c++) {
                StringBuilder body = new StringBuilder();
                body.append("<h1>").append(esc(title)).append(capters(chapters, c)).append("</h1>");
                for (int i = c * per; i < Math.min(paras.size(), (c + 1) * per); i++)
                    body.append("<p>").append(esc(paras.get(i))).append("</p>");
                put(z, "OEBPS/ch" + (c + 1) + ".xhtml", xhtml(title, body.toString()));
                if (p != null) p.on(20 + (int) (70.0 * (c + 1) / chapters), "生成章节 " + (c + 1) + "/" + chapters);
            }
        }
    }
    static String capters(int total, int idx) { return total > 1 ? "（" + (idx + 1) + "）" : ""; }

    // ---------- DOCX (zip+xml, 无需 POI) ----------
    static String readDocx(File in) throws Exception {
        Map<String, byte[]> files = unzipAll(in);
        byte[] doc = files.get("word/document.xml");
        if (doc == null) throw new IOException("不是有效的 docx 文件（缺 word/document.xml）");
        String xml = new String(doc, StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder();
        // 按段落切
        String[] paras = xml.split("</w:p>");
        for (String para : paras) {
            StringBuilder line = new StringBuilder();
            Matcher m = Pattern.compile("<w:t[^>]*>([^<]*)</w:t>|<w:tab[^>]*/>|<w:br[^>]*/>").matcher(para);
            while (m.find()) {
                if (m.group(1) != null) line.append(unesc(m.group(1)));
                else line.append(m.group(0).startsWith("<w:tab") ? "\t" : "\n");
            }
            sb.append(line).append("\n");
        }
        String t = sb.toString().trim();
        if (t.isEmpty()) throw new IOException("docx 里没有读到文字");
        return t;
    }

    static void writeDocx(String text, File out) throws Exception {
        StringBuilder body = new StringBuilder();
        for (String para : text.replace("\r\n", "\n").split("\n")) {
            body.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(esc(para)).append("</w:t></w:r></w:p>");
        }
        String document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
            + "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
            + body
            + "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/><w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\"/></w:sectPr>"
            + "</w:body></w:document>";
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(out))) {
            put(z, "[Content_Types].xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/></Types>");
            put(z, "_rels/.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>");
            put(z, "word/_rels/document.xml.rels",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/></Relationships>");
            put(z, "word/styles.xml",
                "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n<w:styles xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\">"
                + "<w:docDefaults><w:rPrDefault><w:rPr><w:rFonts w:ascii=\"Calibri\" w:eastAsia=\"SimSun\" w:hAnsi=\"Calibri\"/><w:sz w:val=\"24\"/></w:rPr></w:rPrDefault></w:docDefaults></w:styles>");
            put(z, "word/document.xml", document);
        }
    }

    // ---------- PDF ----------
    static String readPdf(Context ctx, File in, Progress p) throws Exception {
        PDFBoxResourceLoader.init(ctx);
        PDDocument loaded;
        try { loaded = PDDocument.load(in); }
        catch (InvalidPasswordException e) { throw new IOException("PDF 已加密（有打开密码），无法提取文字"); }
        try (PDDocument doc = loaded) {
            if (doc.isEncrypted()) throw new IOException("PDF 已加密，无法提取文字");
            PDFTextStripper stripper = new PDFTextStripper();
            int pages = doc.getNumberOfPages();
            StringBuilder sb = new StringBuilder();
            for (int i = 1; i <= pages; i++) {
                stripper.setStartPage(i); stripper.setEndPage(i);
                sb.append(stripper.getText(doc)).append("\n");
                if (p != null) p.on(10 + (int) (75.0 * i / Math.max(1, pages)), "提取第 " + i + "/" + pages + " 页");
            }
            String t = sb.toString().trim();
            if (t.isEmpty()) throw new IOException("PDF 里没有可提取的文字（可能是扫描图片版，需要 OCR，本应用不做 OCR）");
            return t;
        }
    }

    static void writePdf(String text, String title, File out, Progress p) throws Exception {
        int W = 595, H = 842, margin = 48; // A4 pt
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setTextSize(13);
        paint.setColor(0xFF111111);
        float lineH = 20f;
        int maxLines = (int) ((H - margin * 2) / lineH);
        List<String> lines = new ArrayList<>();
        float maxW = W - margin * 2;
        List<String> all = new ArrayList<>();
        all.add(title); all.add("");
        all.addAll(Arrays.asList(text.replace("\r\n", "\n").replace("\t", "    ").split("\n", -1)));
        for (String para : all) {
            if (para.isEmpty()) { lines.add(""); continue; }
            StringBuilder cur = new StringBuilder();
            float curW = 0;
            for (int i = 0; i < para.length(); i++) {
                char ch = para.charAt(i);
                float cw = paint.measureText(String.valueOf(ch));
                if (curW + cw > maxW && cur.length() > 0) {
                    lines.add(cur.toString());
                    cur = new StringBuilder();
                    curW = 0;
                    if (ch == ' ') continue;
                }
                cur.append(ch); curW += cw;
            }
            lines.add(cur.toString());
        }
        PdfDocument pdf = new PdfDocument();
        int pages = Math.max(1, (lines.size() + maxLines - 1) / maxLines);
        for (int pg = 0; pg < pages; pg++) {
            PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(W, H, pg + 1).create());
            float y = margin + 13;
            for (int i = pg * maxLines; i < Math.min(lines.size(), (pg + 1) * maxLines); i++) {
                page.getCanvas().drawText(lines.get(i), margin, y, paint);
                y += lineH;
            }
            pdf.finishPage(page);
            if (p != null) p.on(20 + (int) (70.0 * (pg + 1) / pages), "生成第 " + (pg + 1) + "/" + pages + " 页");
        }
        try (FileOutputStream fos = new FileOutputStream(out)) { pdf.writeTo(fos); }
        pdf.close();
    }

    // ---------- helpers ----------
    static byte[] readAll(File f) throws Exception {
        try (InputStream is = new FileInputStream(f); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[65536]; int n;
            while ((n = is.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }
    static Map<String, byte[]> unzipAll(File in) throws Exception {
        Map<String, byte[]> map = new LinkedHashMap<>();
        try (ZipFile zf = new ZipFile(in)) {
            Enumeration<? extends ZipEntry> en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                try (InputStream is = zf.getInputStream(e); ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
                    byte[] buf = new byte[65536]; int n; long total = 0;
                    while ((n = is.read(buf)) > 0) {
                        total += n;
                        if (total > 256L * 1024 * 1024) throw new IOException("文件内容过大，无法处理");
                        bos.write(buf, 0, n);
                    }
                    map.put(e.getName(), bos.toByteArray());
                }
            }
        } catch (ZipException e) {
            throw new IOException("文件不是有效的 zip 包（epub/docx 都是 zip 结构）: " + e.getMessage());
        }
        return map;
    }
    static void put(ZipOutputStream z, String name, String content) throws Exception {
        z.putNextEntry(new ZipEntry(name));
        z.write(content.getBytes(StandardCharsets.UTF_8));
        z.closeEntry();
    }
    static String xhtml(String title, String body) {
        return "<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">"
            + "<head><title>" + esc(title) + "</title><style>body{line-height:1.7;font-family:serif}p{text-indent:2em;margin:0.4em 0}</style></head>"
            + "<body>" + body + "</body></html>";
    }
    static List<String> splitParas(String text) {
        List<String> out = new ArrayList<>();
        for (String s : text.replace("\r\n", "\n").split("\n")) if (!s.trim().isEmpty()) out.add(s.trim());
        if (out.isEmpty()) out.add("");
        return out;
    }
    static String htmlToText(String html) {
        String s = html;
        s = s.replaceAll("(?is)<script.*?</script>", " ");
        s = s.replaceAll("(?is)<style.*?</style>", " ");
        s = s.replaceAll("(?i)</p>|</div>|</h[1-6]>|</li>|</tr>|<br[^>]*>", "\n");
        s = s.replaceAll("(?s)<[^>]+>", "");
        return unesc(s).replaceAll("[ \\t\\x0B\\f]+", " ").replaceAll("\n{3,}", "\n\n");
    }
    static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
                .replace("\"", "&quot;").replace("'", "&apos;");
    }
    static String unesc(String s) {
        Matcher m = Pattern.compile("&#(x[0-9a-fA-F]+|\\d+);").matcher(s);
        StringBuffer sb = new StringBuffer();
        while (m.find()) {
            String g = m.group(1);
            int cp;
            try { cp = g.startsWith("x") ? Integer.parseInt(g.substring(1), 16) : Integer.parseInt(g); }
            catch (NumberFormatException e) { cp = 32; }
            String rep = (cp > 0 && cp < 0x110000) ? new String(Character.toChars(cp)) : " ";
            m.appendReplacement(sb, Matcher.quoteReplacement(rep));
        }
        m.appendTail(sb);
        return sb.toString().replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&");
    }
    static String norm(String p) {
        // 处理 ../
        Deque<String> parts = new ArrayDeque<>();
        for (String seg : p.split("/")) {
            if (seg.equals("..")) parts.pollLast();
            else if (!seg.equals(".") && !seg.isEmpty()) parts.addLast(seg);
        }
        return String.join("/", parts);
    }
    static String urlDecode(String s) {
        // EPUB href 是 URI: %XX 解码, '+' 是字面加号不能变空格
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '%' && i + 2 < s.length()) {
                    bos.write(Integer.parseInt(s.substring(i + 1, i + 3), 16)); i += 2;
                } else {
                    byte[] b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
                    bos.write(b, 0, b.length);
                }
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } catch (Exception e) { return s; }
    }
}

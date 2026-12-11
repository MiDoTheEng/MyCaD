package com.mycad.core.dwf;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Transform;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Units;

import org.xml.sax.Attributes;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipException;
import java.util.zip.ZipInputStream;

/**
 * Opens DWF / DWFx files and imports their 2D sheets as MyCaD drawings.
 *
 * Supported containers: DWF 6.x (ZIP package with W2D sheets), DWFx (OPC/XPS package with
 * FixedPage sheets), classic single-sheet DWF / W2D streams (uncompressed or zlib-compressed).
 * The original file is never modified. Geometry lands in paper millimetres (1:1 with the plotted
 * sheet); use CALIBRATE to switch to real-world units.
 */
public final class DwfFile {

    public enum Kind { DWF6, DWFX, CLASSIC }

    public static final class Sheet {
        public final String name;
        final String href;          // graphics entry in the package
        final boolean xps;
        double paperW, paperH;      // mm
        double[] transform;         // 4x4 logical→paper (W2D), may be null
        double paperUnit = 1;       // multiply transform output by this to get mm
        Sheet(String name, String href, boolean xps) { this.name = name; this.href = href; this.xps = xps; }
        @Override public String toString() { return name; }
    }

    public final Kind kind;
    public final String version;
    private final Map<String, byte[]> entries;
    private final byte[] classic;
    private final List<Sheet> sheets = new ArrayList<>();
    private final List<String> openNotes = new ArrayList<>();
    private XpsPageReader.Resources resources;

    public List<Sheet> sheets() { return Collections.unmodifiableList(sheets); }
    public List<String> notes() { return openNotes; }

    private DwfFile(Kind kind, String version, Map<String, byte[]> entries, byte[] classic) {
        this.kind = kind;
        this.version = version;
        this.entries = entries;
        this.classic = classic;
    }

    /** True when the bytes look like a DWF/DWFx/W2D file. */
    public static boolean looksLikeDwf(byte[] b) {
        if (b.length < 4) return false;
        String h = new String(b, 0, Math.min(12, b.length), StandardCharsets.ISO_8859_1);
        if (h.startsWith("(DWF V") || h.startsWith("(W2D V")) return true;
        if (b[0] == 'P' && b[1] == 'K') {
            try {
                for (String n : readZip(b, 0, true).keySet()) {
                    String l = n.toLowerCase(Locale.US);
                    if (l.endsWith(".fpage") || l.endsWith(".w2d") || l.endsWith("descriptor.xml")) return true;
                }
            } catch (IOException ignored) { }
        }
        return false;
    }

    public static DwfFile open(byte[] b) throws IOException {
        String h = new String(b, 0, Math.min(12, b.length), StandardCharsets.ISO_8859_1);
        DwfFile f;
        if (h.startsWith("(DWF V") || h.startsWith("(W2D V")) {
            int major;
            try { major = Integer.parseInt(h.substring(6, 8)); } catch (RuntimeException e) { throw new IOException("Unrecognised DWF header."); }
            String ver = h.substring(6, 11);
            if (major >= 6 && h.startsWith("(DWF")) {
                f = new DwfFile(Kind.DWF6, ver, readZip(b, 12, false), null);
            } else {
                f = new DwfFile(Kind.CLASSIC, ver, null, b);
                f.sheets.add(new Sheet("Sheet", null, false));
                return f;
            }
        } else if (b.length > 2 && b[0] == 'P' && b[1] == 'K') {
            Map<String, byte[]> z = readZip(b, 0, false);
            boolean xps = false;
            for (String n : z.keySet()) if (n.toLowerCase(Locale.US).endsWith(".fpage")) { xps = true; break; }
            f = new DwfFile(xps ? Kind.DWFX : Kind.DWF6, xps ? "DWFx" : "6", z, null);
        } else {
            throw new IOException("This is not a DWF or DWFx file.");
        }
        f.findSheets();
        if (f.sheets.isEmpty()) throw new IOException("No 2D sheets were found in this DWF (3D-only DWF files are not supported yet).");
        return f;
    }

    // ------------------------------------------------------------------ package
    private static Map<String, byte[]> readZip(byte[] b, int offset, boolean namesOnly) throws IOException {
        Map<String, byte[]> m = new LinkedHashMap<>();
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(b, offset, b.length - offset))) {
            ZipEntry e;
            byte[] buf = new byte[1 << 16];
            while ((e = z.getNextEntry()) != null) {
                if (e.isDirectory()) continue;
                String name = e.getName().replace('\\', '/');
                if (name.startsWith("/")) name = name.substring(1);
                String l = name.toLowerCase(Locale.US);
                boolean image = l.endsWith(".png") || l.endsWith(".jpg") || l.endsWith(".jpeg") || l.endsWith(".tif") || l.endsWith(".tiff") || l.endsWith(".bmp");
                if (namesOnly || image) { m.put(name, new byte[0]); continue; }
                ByteArrayOutputStream bo = new ByteArrayOutputStream();
                int n;
                while ((n = z.read(buf)) > 0) bo.write(buf, 0, n);
                m.put(name, bo.toByteArray());
            }
        } catch (ZipException ze) {
            String msg = String.valueOf(ze.getMessage()).toLowerCase(Locale.US);
            if (msg.contains("encrypt")) throw new IOException("This DWF is password-protected. Protected DWF content cannot be opened.");
            if (m.isEmpty()) throw new IOException("The DWF package could not be read: " + ze.getMessage());
        }
        return m;
    }

    private static String base(String p) {
        String s = p.replace('\\', '/');
        int k = s.lastIndexOf('/');
        return (k >= 0 ? s.substring(k + 1) : s).toLowerCase(Locale.US);
    }

    private static final class Graphic {
        String href, title, transform, paperUnits;
        double paperW, paperH;
        String owner;
    }

    private void findSheets() throws IOException {
        // 1. descriptors: titles, paper sizes and W2D transforms
        List<Graphic> graphics = new ArrayList<>();
        List<String> sectionOrder = new ArrayList<>();
        for (Map.Entry<String, byte[]> e : entries.entrySet()) {
            String l = e.getKey().toLowerCase(Locale.US);
            if (!l.endsWith(".xml") || e.getValue().length == 0) continue;
            if (l.endsWith("manifest.xml")) sectionOrder.addAll(manifestSections(e.getValue()));
            graphics.addAll(descriptorGraphics(e.getKey(), e.getValue()));
        }

        if (kind == Kind.DWFX) {
            resources = new XpsPageReader.Resources();
            for (Map.Entry<String, byte[]> e : entries.entrySet())
                if (e.getKey().toLowerCase(Locale.US).endsWith(".dict")) XpsPageReader.readDictionary(e.getValue(), resources);
            List<String> pages = pageOrder();
            int n = 1;
            for (String p : pages) {
                Graphic g = null;
                for (Graphic x : graphics) if (x.href != null && base(x.href).equals(base(p))) { g = x; break; }
                String title = g != null && g.title != null ? g.title : "Sheet " + n;
                Sheet s = new Sheet(title, p, true);
                double[] wh = XpsPageReader.pageSize(entries.get(p));
                if (wh != null) { s.paperW = wh[0]; s.paperH = wh[1]; }
                sheets.add(s);
                n++;
            }
            return;
        }

        // DWF 6: W2D graphics in manifest order
        List<Graphic> w2d = new ArrayList<>();
        for (Graphic g : graphics) if (g.href != null && g.href.toLowerCase(Locale.US).endsWith(".w2d")) w2d.add(g);
        w2d.sort((a, c) -> Integer.compare(orderOf(sectionOrder, a.owner), orderOf(sectionOrder, c.owner)));
        int n = 1;
        for (Graphic g : w2d) {
            String entry = findEntry(g.href);
            if (entry == null) { openNotes.add("Missing sheet graphics: " + g.href); continue; }
            Sheet s = new Sheet(g.title != null ? g.title : "Sheet " + n, entry, false);
            s.paperW = g.paperW; s.paperH = g.paperH;
            s.paperUnit = "in".equalsIgnoreCase(g.paperUnits) || "inches".equalsIgnoreCase(g.paperUnits) ? 25.4 : 1;
            s.paperW *= s.paperUnit; s.paperH *= s.paperUnit;
            s.transform = parseMatrix(g.transform);
            sheets.add(s);
            n++;
        }
        if (sheets.isEmpty()) {
            // no descriptors: any W2D stream is a sheet
            for (String k : entries.keySet())
                if (k.toLowerCase(Locale.US).endsWith(".w2d")) sheets.add(new Sheet(base(k).replace(".w2d", ""), k, false));
        }
    }

    private static int orderOf(List<String> order, String owner) {
        if (owner == null) return Integer.MAX_VALUE;
        for (int k = 0; k < order.size(); k++) if (owner.startsWith(order.get(k))) return k;
        return Integer.MAX_VALUE;
    }

    private String findEntry(String href) {
        if (entries.containsKey(href)) return href;
        String b = base(href);
        for (String k : entries.keySet()) if (base(k).equals(b)) return k;
        return null;
    }

    private static double[] parseMatrix(String s) {
        if (s == null) return null;
        String[] p = s.trim().split("[\\s,]+");
        if (p.length != 16) return null;
        double[] m = new double[16];
        try { for (int k = 0; k < 16; k++) m[k] = Double.parseDouble(p[k]); } catch (NumberFormatException e) { return null; }
        return m;
    }

    private static List<String> manifestSections(byte[] xml) {
        List<String> l = new ArrayList<>();
        try {
            XpsPageReader.parser().parse(new ByteArrayInputStream(xml), new DefaultHandler() {
                @Override public void startElement(String uri, String local, String q, Attributes a) {
                    if (XpsPageReader.name(local, q).equals("Section")) {
                        String n = a.getValue("name");
                        if (n != null) l.add(n);
                    }
                }
            });
        } catch (Exception ignored) { }
        return l;
    }

    private static List<Graphic> descriptorGraphics(String owner, byte[] xml) {
        List<Graphic> out = new ArrayList<>();
        final String[] title = {null};
        final double[] paper = {0, 0};
        final String[] units = {"mm"};
        try {
            XpsPageReader.parser().parse(new ByteArrayInputStream(xml), new DefaultHandler() {
                int depth = 0;
                @Override public void startElement(String uri, String local, String q, Attributes a) {
                    String n = XpsPageReader.name(local, q);
                    if (depth++ == 0) {
                        String t = a.getValue("title");
                        if (t == null) t = a.getValue("name");
                        title[0] = t;
                    }
                    if (n.equals("Paper")) {
                        paper[0] = XpsPageReader.num(a.getValue("width"));
                        paper[1] = XpsPageReader.num(a.getValue("height"));
                        if (a.getValue("units") != null) units[0] = a.getValue("units");
                    } else if (n.equals("GraphicResource")) {
                        Graphic g = new Graphic();
                        g.href = a.getValue("href");
                        g.transform = a.getValue("transform");
                        g.owner = owner;
                        out.add(g);
                    }
                }
                @Override public void endElement(String uri, String local, String q) { depth--; }
            });
        } catch (Exception ignored) { }
        for (Graphic g : out) { g.title = title[0]; g.paperW = paper[0]; g.paperH = paper[1]; g.paperUnits = units[0]; }
        return out;
    }

    /** FixedPage entries in document order (fdseq → fdoc → PageContent), falling back to name order. */
    private List<String> pageOrder() {
        List<String> pages = new ArrayList<>();
        List<String> fdocs = new ArrayList<>();
        for (String k : entries.keySet()) if (k.toLowerCase(Locale.US).endsWith(".fdoc")) fdocs.add(k);
        Collections.sort(fdocs);
        for (String doc : fdocs) {
            String dir = doc.contains("/") ? doc.substring(0, doc.lastIndexOf('/') + 1) : "";
            try {
                XpsPageReader.parser().parse(new ByteArrayInputStream(entries.get(doc)), new DefaultHandler() {
                    @Override public void startElement(String uri, String local, String q, Attributes a) {
                        if (XpsPageReader.name(local, q).equals("PageContent")) {
                            String src = a.getValue("Source");
                            if (src == null) return;
                            String path = src.startsWith("/") ? src.substring(1) : dir + src;
                            String e = null;
                            for (String k : entries.keySet()) if (k.equalsIgnoreCase(path)) { e = k; break; }
                            if (e == null) for (String k : entries.keySet()) if (base(k).equals(base(src))) { e = k; break; }
                            if (e != null && !pages.contains(e)) pages.add(e);
                        }
                    }
                });
            } catch (Exception ignored) { }
        }
        if (pages.isEmpty()) {
            for (String k : entries.keySet()) if (k.toLowerCase(Locale.US).endsWith(".fpage")) pages.add(k);
            Collections.sort(pages);
        }
        return pages;
    }

    // ------------------------------------------------------------------ import
    public static final class Result {
        public final Drawing drawing;
        public final DwfReport report;
        Result(Drawing d, DwfReport r) { drawing = d; report = r; }
    }

    public Result importSheet(Sheet s) {
        Drawing d = new Drawing();
        d.units = Units.MILLIMETERS;
        DwfReport rep = new DwfReport();
        rep.sheet = s.name;
        Sink sink = new Sink(d, rep, "DWF");
        try {
            if (s.xps) {
                rep.format = "DWFx (XPS) sheet";
                XpsPageReader.read(entries.get(s.href), sink, rep, resources);
            } else if (kind == Kind.CLASSIC) {
                rep.format = "Classic DWF " + version;
                new W2dReader(classic, sink, Transform.IDENTITY, rep).read();
                fitUnknownScale(d, rep);
            } else {
                rep.format = "DWF " + version + " sheet (W2D)";
                Transform t = Transform.IDENTITY;
                if (s.transform != null) {
                    double[] m = s.transform;
                    double k = s.paperUnit;
                    t = new Transform(m[0] * k, m[1] * k, m[4] * k, m[5] * k, m[12] * k, m[13] * k);
                }
                String fmt = rep.format;
                new W2dReader(entries.get(s.href), sink, t, rep).read();
                rep.format = fmt;
                if (s.transform == null) fitUnknownScale(d, rep);
            }
        } catch (Exception e) {
            rep.incomplete = true;
            rep.note("The sheet could not be read: " + e.getMessage());
        }
        d.reindex();
        if (rep.convertedTotal() == 0 && !rep.incomplete) rep.note("No 2D vector content was found on this sheet.");
        rep.note("Geometry is in paper millimetres as plotted. Use CALIBRATE on a known dimension to measure in real units.");
        return new Result(d, rep);
    }

    /** Without a paper transform the logical units are arbitrary: scale to a 1000 mm-wide sheet. */
    private static void fitUnknownScale(Drawing d, DwfReport rep) {
        BBox b = d.extents();
        if (b.isEmpty() || b.width() <= 0) return;
        double k = 1000.0 / b.width();
        Transform t = Transform.scale(com.mycad.core.geom.Vec2.ZERO, k).compose(Transform.translate(-b.minX, -b.minY));
        for (Entity e : new ArrayList<>(d.all())) { e.transform(t); d.updated(e); }
        rep.note("This file has no plot scale information; the sheet was sized to 1000 mm wide. CALIBRATE it before measuring.");
    }
}

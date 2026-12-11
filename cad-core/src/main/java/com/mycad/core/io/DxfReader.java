package com.mycad.core.io;

import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.model.Units;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * ASCII DXF reader (R12 … 2018 ASCII). Imports LINE, CIRCLE, ARC, LWPOLYLINE, POLYLINE (2D),
 * POINT, TEXT and MTEXT (as single-line text) plus the LAYER table.
 * Everything else is counted in the compatibility report — never silently dropped.
 * Binary DXF is detected and refused with a clear message.
 */
public final class DxfReader {
    private DxfReader() {}

    public static final class Report {
        public final Map<String, Integer> imported = new TreeMap<>();
        public final Map<String, Integer> skipped = new TreeMap<>();
        public final List<String> notes = new ArrayList<>();
        void imp(String t) { imported.merge(t, 1, Integer::sum); }
        void skip(String t) { skipped.merge(t, 1, Integer::sum); }
        void note(String n) { if (!notes.contains(n)) notes.add(n); }

        public String summary() {
            StringBuilder sb = new StringBuilder("DXF compatibility report\n");
            sb.append("Imported:");
            if (imported.isEmpty()) sb.append(" nothing");
            for (Map.Entry<String, Integer> e : imported.entrySet()) sb.append("\n  ").append(e.getKey()).append(": ").append(e.getValue());
            if (!skipped.isEmpty()) {
                sb.append("\nNot supported yet (not imported):");
                for (Map.Entry<String, Integer> e : skipped.entrySet()) sb.append("\n  ").append(e.getKey()).append(": ").append(e.getValue());
            }
            for (String n : notes) sb.append("\n• ").append(n);
            return sb.toString();
        }
    }

    public static final class Result {
        public final Drawing drawing;
        public final Report report;
        Result(Drawing d, Report r) { drawing = d; report = r; }
    }

    private static final class Pair { int code; String value; }

    private static final class Tokens {
        final BufferedReader r; Pair pushed;
        Tokens(Reader r) { this.r = new BufferedReader(r); }
        Pair next() throws IOException {
            if (pushed != null) { Pair p = pushed; pushed = null; return p; }
            String c = r.readLine();
            if (c == null) return null;
            String v = r.readLine();
            if (v == null) return null;
            Pair p = new Pair();
            try { p.code = Integer.parseInt(c.trim()); } catch (NumberFormatException e) { throw new IOException("Malformed DXF group code: \"" + c + "\""); }
            p.value = v.trim();
            return p;
        }
        void push(Pair p) { pushed = p; }
    }

    public static Result read(String text) throws IOException { return read(new StringReader(text)); }

    public static Result read(Reader in) throws IOException {
        BufferedReader br = new BufferedReader(in);
        br.mark(64);
        char[] head = new char[22];
        int n = br.read(head);
        if (n > 0 && new String(head, 0, n).startsWith("AutoCAD Binary DXF")) throw new IOException("Binary DXF is not supported yet. Please save the file as ASCII DXF.");
        br.reset();

        Drawing d = new Drawing();
        Report rep = new Report();
        Tokens t = new Tokens(br);
        Pair p;
        String section = null;
        while ((p = t.next()) != null) {
            if (p.code == 0 && p.value.equals("SECTION")) {
                Pair nm = t.next();
                section = nm == null ? null : nm.value;
                continue;
            }
            if (p.code == 0 && p.value.equals("ENDSEC")) { section = null; continue; }
            if (p.code == 0 && p.value.equals("EOF")) break;
            if ("HEADER".equals(section) && p.code == 9 && p.value.equals("$INSUNITS")) {
                Pair v = t.next();
                if (v != null) d.units = units((int) num(v.value), rep);
            } else if ("TABLES".equals(section) && p.code == 0 && p.value.equals("LAYER")) {
                readLayer(t, d);
            } else if ("BLOCKS".equals(section) && p.code == 0 && p.value.equals("BLOCK")) {
                rep.skip("BLOCK definition");
            } else if ("ENTITIES".equals(section) && p.code == 0) {
                readEntity(p.value, t, d, rep);
            }
        }
        sizeDimensions(d, rep);
        d.reindex();
        if (rep.skipped.containsKey("INSERT")) rep.notes.add("Block references (INSERT) need block support, planned for the CAD-engine phase.");
        return new Result(d, rep);
    }

    /** DXF dimension styles are not read yet: give imported dimensions a size relative to the drawing. */
    private static void sizeDimensions(Drawing d, Report rep) {
        com.mycad.core.geom.BBox ext = new com.mycad.core.geom.BBox();
        boolean any = false;
        for (Entity e : d.all()) { if (e instanceof Entities.Dim) any = true; else ext.add(e.bounds()); }
        if (!any) return;
        double h = ext.isEmpty() ? 2.5 : Math.max(ext.width(), ext.height()) / 150;
        int dec = d.units == Units.MILLIMETERS ? 0 : 2;
        for (Entity e : d.all()) if (e instanceof Entities.Dim) {
            Entities.Dim dm = (Entities.Dim) e;
            dm.textHeight = h; dm.arrow = h; dm.decimals = dec;
        }
        rep.note("Dimension styles are not imported yet: dimensions use a default text size; values are re-measured from their points.");
    }

    private static Units units(int code, Report rep) {
        switch (code) {
            case 1: return Units.INCHES;
            case 2: return Units.FEET;
            case 4: return Units.MILLIMETERS;
            case 6: return Units.METERS;
            case 0: rep.notes.add("Drawing has no units set ($INSUNITS = 0); millimetres assumed."); return Units.MILLIMETERS;
            default: rep.notes.add("Units code " + code + " not supported; millimetres assumed."); return Units.MILLIMETERS;
        }
    }

    private static double num(String s) {
        try { return Double.parseDouble(s); } catch (NumberFormatException e) { return 0; }
    }

    /** Reads group codes until the next 0 code; returns them as a list (multi-valued codes kept in order). */
    private static List<Pair> body(Tokens t) throws IOException {
        List<Pair> l = new ArrayList<>();
        Pair p;
        while ((p = t.next()) != null) {
            if (p.code == 0) { t.push(p); break; }
            l.add(p);
        }
        return l;
    }

    private static String str(List<Pair> b, int code, String def) {
        for (Pair p : b) if (p.code == code) return p.value;
        return def;
    }

    private static double dbl(List<Pair> b, int code, double def) {
        for (Pair p : b) if (p.code == code) return num(p.value);
        return def;
    }

    private static void readLayer(Tokens t, Drawing d) throws IOException {
        List<Pair> b = body(t);
        String name = str(b, 2, null);
        if (name == null) return;
        int aci = (int) dbl(b, 62, 7);
        int flags = (int) dbl(b, 70, 0);
        Layer l = d.layer(name) != null ? d.layer(name) : new Layer(name, 0xFFFFFFFF);
        String tc = str(b, 420, null);
        l.color = tc != null ? (0xFF000000 | (int) num(tc)) : Aci.toArgb(aci);
        l.visible = aci >= 0 && (flags & 1) == 0;
        l.locked = (flags & 4) != 0;
        l.linetype = str(b, 6, "Continuous");
        double lw = dbl(b, 370, -3);
        if (lw >= 0) l.lineweight = lw / 100.0;
        d.addLayer(l);
    }

    private static void common(Entity e, List<Pair> b, Drawing d) {
        e.layer = str(b, 8, Layer.DEFAULT);
        String tc = str(b, 420, null);
        int aci = (int) dbl(b, 62, 256);
        if (tc != null) e.color = 0xFF000000 | (int) num(tc);
        else if (aci > 0 && aci < 256) e.color = Aci.toArgb(aci);
        String lt = str(b, 6, null);
        if (lt != null && !lt.equalsIgnoreCase("BYLAYER")) e.linetype = lt;
        double lw = dbl(b, 370, -1);
        if (lw >= 0) e.lineweight = lw / 100.0;
        if (d.layer(e.layer) == null) d.addLayer(new Layer(e.layer, 0xFFFFFFFF));
    }

    private static Vec2 xy(List<Pair> b, int code) { return new Vec2(dbl(b, code, 0), dbl(b, code + 10, 0)); }

    private static void readEntity(String type, Tokens t, Drawing d, Report rep) throws IOException {
        List<Pair> b = body(t);
        switch (type) {
            case "LINE": {
                Entity e = new Entities.Line(xy(b, 10), xy(b, 11));
                common(e, b, d); d.add(e); rep.imp(type); break;
            }
            case "CIRCLE": {
                Entity e = new Entities.Circle(xy(b, 10), dbl(b, 40, 0));
                common(e, b, d); d.add(e); rep.imp(type); break;
            }
            case "ARC": {
                Entity e = new Entities.Arc(xy(b, 10), dbl(b, 40, 0), Math.toRadians(dbl(b, 50, 0)), Math.toRadians(dbl(b, 51, 0)));
                common(e, b, d); d.add(e); rep.imp(type); break;
            }
            case "POINT": {
                Entity e = new Entities.Point(xy(b, 10));
                common(e, b, d); d.add(e); rep.imp(type); break;
            }
            case "TEXT": {
                Entity e = new Entities.Text(xy(b, 10), dbl(b, 40, 1), Math.toRadians(dbl(b, 50, 0)), str(b, 1, ""));
                common(e, b, d); d.add(e); rep.imp(type);
                if (dbl(b, 72, 0) != 0 || dbl(b, 73, 0) != 0) rep.note("Justified TEXT is placed at its insertion point (alignment not supported yet).");
                break;
            }
            case "MTEXT": {
                StringBuilder sb = new StringBuilder();
                for (Pair p : b) if (p.code == 3) sb.append(p.value);
                sb.append(str(b, 1, ""));
                String plain = sb.toString().replaceAll("\\\\P", " ").replaceAll("\\\\[A-Za-z][^;]*;", "").replace("{", "").replace("}", "");
                double rot = Math.toRadians(dbl(b, 50, 0));
                Entity e = new Entities.Text(xy(b, 10), dbl(b, 40, 1), rot, plain);
                common(e, b, d); d.add(e); rep.imp("MTEXT (as single-line TEXT)"); break;
            }
            case "LWPOLYLINE": {
                List<Vec2> pts = new ArrayList<>();
                List<Double> bulges = new ArrayList<>();
                double x = 0;
                boolean haveX = false;
                for (Pair p : b) {
                    if (p.code == 10) { x = num(p.value); haveX = true; }
                    else if (p.code == 20 && haveX) { pts.add(new Vec2(x, num(p.value))); bulges.add(0.0); haveX = false; }
                    else if (p.code == 42 && !bulges.isEmpty()) bulges.set(bulges.size() - 1, num(p.value));
                }
                boolean closed = ((int) dbl(b, 70, 0) & 1) != 0;
                addPolyline(pts, bulges, closed, b, d, rep, "LWPOLYLINE");
                break;
            }
            case "POLYLINE": {
                int flags = (int) dbl(b, 70, 0);
                List<Vec2> pts = new ArrayList<>();
                List<Double> bulges = new ArrayList<>();
                Pair p;
                while ((p = t.next()) != null) {
                    if (p.code != 0) continue;
                    if (p.value.equals("VERTEX")) {
                        List<Pair> v = body(t);
                        pts.add(xy(v, 10));
                        bulges.add(dbl(v, 42, 0));
                    } else if (p.value.equals("SEQEND")) { body(t); break; }
                    else { t.push(p); break; }
                }
                if ((flags & (8 | 16 | 64)) != 0) { rep.skip("POLYLINE (3D / mesh)"); break; }
                addPolyline(pts, bulges, (flags & 1) != 0, b, d, rep, "POLYLINE");
                break;
            }
            case "DIMENSION": {
                int dt = (int) dbl(b, 70, 0) & 7;
                Entities.Dim dm = null;
                String ov = str(b, 1, "");
                if (dt == 0 || dt == 1) {
                    Vec2 p1 = xy(b, 13), p2 = xy(b, 14), loc = xy(b, 10);
                    dm = new Entities.Dim(dt == 0 ? Entities.Dim.Kind.LINEAR : Entities.Dim.Kind.ALIGNED, p1, p2, loc,
                            Math.toRadians(dbl(b, 50, 0)), 0, 2);
                } else if (dt == 4) {
                    dm = new Entities.Dim(Entities.Dim.Kind.RADIUS, xy(b, 10), xy(b, 15), xy(b, 11), 0, 0, 2);
                } else if (dt == 3) {
                    Vec2 a = xy(b, 15), c = xy(b, 10);
                    dm = new Entities.Dim(Entities.Dim.Kind.DIAMETER, a.mid(c), a, xy(b, 11), 0, 0, 2);
                }
                if (dm == null) { rep.skip("DIMENSION (angular/ordinate)"); break; }
                if (!ov.isEmpty() && !ov.equals("<>")) dm.override = ov.replaceAll("\\\\[A-Za-z][^;]*;", "").replace("{", "").replace("}", "");
                common(dm, b, d); d.add(dm); rep.imp("DIMENSION");
                break;
            }
            default:
                rep.skip(type);
        }
    }

    /** Straight polylines stay polylines; polylines with arc segments are split into LINE + ARC. */
    private static void addPolyline(List<Vec2> pts, List<Double> bulges, boolean closed, List<Pair> b, Drawing d, Report rep, String type) {
        if (pts.size() < 2) { rep.skip(type + " (fewer than 2 vertices)"); return; }
        boolean hasBulge = false;
        for (double v : bulges) if (Math.abs(v) > 1e-12) { hasBulge = true; break; }
        if (!hasBulge) {
            Entity e = new Entities.Polyline(pts, closed);
            common(e, b, d); d.add(e); rep.imp(type);
            return;
        }
        int segs = closed ? pts.size() : pts.size() - 1;
        for (int i = 0; i < segs; i++) {
            Vec2 a = pts.get(i), c = pts.get((i + 1) % pts.size());
            double bulge = bulges.get(i);
            Entity e;
            if (Math.abs(bulge) < 1e-12) e = new Entities.Line(a, c);
            else e = bulgeArc(a, c, bulge);
            if (e == null) continue;
            common(e, b, d); d.add(e);
        }
        rep.imp(type + " with arcs (split into LINE/ARC)");
        rep.note("Polylines with arc segments were split into separate lines and arcs (arc polylines are planned).");
    }

    /** Arc for a polyline bulge segment (bulge = tan(θ/4), positive = CCW). */
    static Entities.Arc bulgeArc(Vec2 a, Vec2 c, double bulge) {
        double chord = a.dist(c);
        if (chord < Geom.EPS) return null;
        double theta = 4 * Math.atan(bulge);
        double r = chord / (2 * Math.sin(Math.abs(theta) / 2));
        Vec2 mid = a.mid(c);
        double h = r * Math.cos(Math.abs(theta) / 2); // centre distance from chord
        Vec2 dir = c.sub(a).normalized().perp();
        Vec2 center = bulge > 0 ? mid.add(dir.mul(h * Math.signum(Math.PI - Math.abs(theta)))) : mid.sub(dir.mul(h * Math.signum(Math.PI - Math.abs(theta))));
        double sa = center.angleTo(a), ea = center.angleTo(c);
        return bulge > 0 ? new Entities.Arc(center, Math.abs(r), sa, ea) : new Entities.Arc(center, Math.abs(r), ea, sa);
    }
}

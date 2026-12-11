package com.mycad.core.io;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Transform;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/**
 * ASCII DXF reader (R12 … 2018), also used for DWG files after conversion by LibreDWG.
 *
 * Model space only. Supported: LINE, CIRCLE, ARC, LWPOLYLINE/POLYLINE (bulges → arcs), POINT,
 * TEXT (with alignment), MTEXT (multi-line, attachment, formatting stripped, %%c/%%d/%%p symbols),
 * ELLIPSE, SPLINE (NURBS evaluated), SOLID/TRACE/3DFACE, HATCH (solid fills filled; patterns shown
 * as boundaries), LEADER, DIMENSION (linear/aligned/radius/diameter), INSERT with nested blocks,
 * arrays, attributes, layer-0 / ByBlock inheritance, OCS extrusion (mirrored objects), LAYER table.
 * Everything else is counted in the compatibility report — never silently dropped.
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
            StringBuilder sb = new StringBuilder("Compatibility report\n");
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

    // ------------------------------------------------------------------ tokens
    static final class Pair { int code; String value; }

    /** One entity: its group codes plus sub-records (POLYLINE vertices, INSERT attributes). */
    static final class Rec {
        final String type;
        final List<Pair> b;
        final List<Rec> children = new ArrayList<>();
        Rec(String type, List<Pair> b) { this.type = type; this.b = b; }
    }

    static final class Block {
        final String name;
        Vec2 base = Vec2.ZERO;
        final List<Rec> recs = new ArrayList<>();
        int flags;
        Block(String name) { this.name = name; }
    }

    private static List<Pair> pairs(BufferedReader r) throws IOException {
        List<Pair> l = new ArrayList<>(1 << 16);
        String c;
        while ((c = r.readLine()) != null) {
            String v = r.readLine();
            if (v == null) break;
            Pair p = new Pair();
            try { p.code = Integer.parseInt(c.trim()); } catch (NumberFormatException e) { throw new IOException("Malformed DXF group code: \"" + c + "\""); }
            p.value = p.code == 1 || p.code == 3 ? stripEnd(v) : v.trim();
            l.add(p);
            if (p.code == 0 && p.value.equals("EOF")) break;
        }
        return l;
    }

    private static String stripEnd(String s) {
        int e = s.length();
        while (e > 0 && (s.charAt(e - 1) == '\r' || s.charAt(e - 1) == '\n')) e--;
        return s.substring(0, e);
    }

    private static double num(String s) {
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    static String str(List<Pair> b, int code, String def) {
        for (Pair p : b) if (p.code == code) return p.value;
        return def;
    }

    static double dbl(List<Pair> b, int code, double def) {
        for (Pair p : b) if (p.code == code) return num(p.value);
        return def;
    }

    private static Vec2 xy(List<Pair> b, int code) { return new Vec2(dbl(b, code, 0), dbl(b, code + 10, 0)); }

    // ------------------------------------------------------------------ entry
    public static Result read(String text) throws IOException { return read(new StringReader(text)); }

    public static Result read(Reader in) throws IOException {
        BufferedReader br = new BufferedReader(in, 1 << 16);
        br.mark(64);
        char[] head = new char[22];
        int n = br.read(head);
        if (n > 0 && new String(head, 0, n).startsWith("AutoCAD Binary DXF")) throw new IOException("Binary DXF is not supported yet. Please save the file as ASCII DXF.");
        br.reset();

        List<Pair> all = pairs(br);
        Drawing d = new Drawing();
        Report rep = new Report();
        Map<String, Block> blocks = new HashMap<>();
        List<Rec> entities = new ArrayList<>();

        String section = null;
        int i = 0;
        while (i < all.size()) {
            Pair p = all.get(i);
            if (p.code == 0 && p.value.equals("SECTION")) {
                section = i + 1 < all.size() ? all.get(i + 1).value : null;
                i += 2;
                continue;
            }
            if (p.code == 0 && p.value.equals("ENDSEC")) { section = null; i++; continue; }
            if (p.code == 0 && p.value.equals("EOF")) break;
            if ("HEADER".equals(section) && p.code == 9 && p.value.equals("$INSUNITS") && i + 1 < all.size()) {
                d.units = units((int) num(all.get(i + 1).value), rep);
                i += 2;
                continue;
            }
            if (p.code == 0 && "TABLES".equals(section) && p.value.equals("LAYER")) {
                int j = bodyEnd(all, i + 1);
                readLayer(all.subList(i + 1, j), d);
                i = j;
                continue;
            }
            if (p.code == 0 && "BLOCKS".equals(section) && p.value.equals("BLOCK")) {
                int j = bodyEnd(all, i + 1);
                List<Pair> hb = all.subList(i + 1, j);
                Block blk = new Block(str(hb, 2, ""));
                blk.base = xy(hb, 10);
                blk.flags = (int) dbl(hb, 70, 0);
                i = j;
                List<Rec> recs = new ArrayList<>();
                i = records(all, i, recs, "ENDBLK");
                blk.recs.addAll(recs);
                blocks.put(blk.name.toUpperCase(Locale.US), blk);
                continue;
            }
            if (p.code == 0 && "ENTITIES".equals(section)) {
                i = records(all, i, entities, "ENDSEC");
                section = null;
                continue;
            }
            i++;
        }

        Ctx ctx = new Ctx(d, rep, blocks);
        for (Rec r : entities) {
            if ((int) dbl(r.b, 67, 0) == 1) { rep.skip("Paper-space (layout) objects"); continue; }
            ctx.emit(r, Transform.IDENTITY, null, null, 0);
        }
        sizeDimensions(d, rep);
        d.reindex();
        if (rep.skipped.containsKey("Paper-space (layout) objects")) rep.note("Only model space is shown; layouts (paper space, title blocks on layouts) are not imported yet.");
        return new Result(d, rep);
    }

    /** Index of the next 0-group after `from`. */
    private static int bodyEnd(List<Pair> all, int from) {
        int j = from;
        while (j < all.size() && all.get(j).code != 0) j++;
        return j;
    }

    /** Reads entity records starting at index i until a 0-group with value `stop` (consumed). */
    private static int records(List<Pair> all, int i, List<Rec> out, String stop) {
        Rec last = null;
        boolean inSeq = false;
        while (i < all.size()) {
            Pair p = all.get(i);
            if (p.code != 0) { i++; continue; }
            if (p.value.equals(stop)) return stop.equals("ENDSEC") ? i + 1 : bodyEnd(all, i + 1);
            if (p.value.equals("ENDSEC") || p.value.equals("EOF")) return i;
            int j = bodyEnd(all, i + 1);
            Rec r = new Rec(p.value, new ArrayList<>(all.subList(i + 1, j)));
            if (inSeq && (r.type.equals("VERTEX") || r.type.equals("ATTRIB"))) {
                last.children.add(r);
            } else if (inSeq && r.type.equals("SEQEND")) {
                inSeq = false;
            } else {
                out.add(r);
                last = r;
                inSeq = r.type.equals("POLYLINE") || (r.type.equals("INSERT") && (int) dbl(r.b, 66, 0) == 1);
            }
            i = j;
        }
        return i;
    }

    private static Units units(int code, Report rep) {
        switch (code) {
            case 1: return Units.INCHES;
            case 2: return Units.FEET;
            case 4: return Units.MILLIMETERS;
            case 5: rep.note("Drawing units are centimetres: values are shown as drawn (labelled mm)."); return Units.MILLIMETERS;
            case 6: return Units.METERS;
            case 0: rep.note("Drawing has no units set ($INSUNITS = 0); millimetres assumed."); return Units.MILLIMETERS;
            default: rep.note("Units code " + code + " not supported; millimetres assumed."); return Units.MILLIMETERS;
        }
    }

    private static void readLayer(List<Pair> b, Drawing d) {
        String name = str(b, 2, null);
        if (name == null) return;
        int aci = (int) dbl(b, 62, 7);
        int flags = (int) dbl(b, 70, 0);
        Layer l = d.layer(name) != null ? d.layer(name) : new Layer(name, 0xFFFFFFFF);
        String tc = str(b, 420, null);
        l.color = tc != null ? (0xFF000000 | (int) num(tc)) : Aci.toArgb(aci);
        l.visible = aci >= 0 && (flags & 1) == 0;       // off or frozen → hidden
        l.locked = (flags & 4) != 0;
        l.linetype = str(b, 6, "Continuous");
        double lw = dbl(b, 370, -3);
        if (lw >= 0) l.lineweight = lw / 100.0;
        d.addLayer(l);
    }

    /** DXF dimension styles are not read yet: give imported dimensions a size relative to the drawing. */
    private static void sizeDimensions(Drawing d, Report rep) {
        BBox ext = new BBox();
        boolean any = false;
        for (Entity e : d.all()) { if (e instanceof Entities.Dim) any = true; else ext.add(e.bounds()); }
        if (!any) return;
        double h = ext.isEmpty() ? 2.5 : Math.max(ext.width(), ext.height()) / 150;
        int dec = d.units == Units.MILLIMETERS ? 0 : 2;
        for (Entity e : d.all()) if (e instanceof Entities.Dim) {
            Entities.Dim dm = (Entities.Dim) e;
            if (dm.textHeight <= 0) { dm.textHeight = h; dm.arrow = h; }
            dm.decimals = dec;
        }
        rep.note("Dimension styles are not imported yet: dimensions use a default text size; values are re-measured from their points.");
    }

    // ------------------------------------------------------------------ text helpers
    /** Plain text from TEXT/MTEXT values: control codes and MTEXT formatting removed. */
    static String plain(String s, boolean mtext) {
        s = s.replace("%%c", "Ø").replace("%%C", "Ø").replace("%%d", "°").replace("%%D", "°")
                .replace("%%p", "±").replace("%%P", "±").replace("%%%", "%")
                .replace("%%u", "").replace("%%U", "").replace("%%o", "").replace("%%O", "");
        if (!mtext) return s;
        StringBuilder out = new StringBuilder();
        int i = 0;
        while (i < s.length()) {
            char c = s.charAt(i);
            if (c == '{' || c == '}') { i++; continue; }
            if (c == '\\' && i + 1 < s.length()) {
                char k = s.charAt(i + 1);
                switch (k) {
                    case 'P': case 'n': out.append('\n'); i += 2; continue;
                    case '~': out.append(' '); i += 2; continue;
                    case '\\': case '{': case '}': out.append(k); i += 2; continue;
                    case 'L': case 'l': case 'O': case 'o': case 'K': case 'k': i += 2; continue;
                    case 'U':
                        if (s.length() >= i + 7 && s.charAt(i + 2) == '+') {
                            try { out.append((char) Integer.parseInt(s.substring(i + 3, i + 7), 16)); i += 7; continue; }
                            catch (NumberFormatException ignored) { }
                        }
                        i += 2; continue;
                    case 'S': {           // stacked fraction a^b / a/b
                        int e = s.indexOf(';', i);
                        String f = e < 0 ? s.substring(i + 2) : s.substring(i + 2, e);
                        out.append(f.replace('^', '/').replace('#', '/'));
                        i = e < 0 ? s.length() : e + 1;
                        continue;
                    }
                    default: {            // \fArial|b0;  \H2.5x;  \C1;  \A1;  \W0.8;  \Q15;  \T1.2;
                        int e = s.indexOf(';', i);
                        i = e < 0 ? i + 2 : e + 1;
                        continue;
                    }
                }
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    // ------------------------------------------------------------------ emission
    private static final class Ctx {
        final Drawing d;
        final Report rep;
        final Map<String, Block> blocks;
        Ctx(Drawing d, Report rep, Map<String, Block> blocks) { this.d = d; this.rep = rep; this.blocks = blocks; }

        /** Adds e transformed by m, resolving layer 0 / ByBlock inside blocks. */
        void put(Entity e, List<Pair> b, Transform m, String blockLayer, Integer blockColor, String kind) {
            String layer = str(b, 8, Layer.DEFAULT);
            if (blockLayer != null && layer.equals("0")) layer = blockLayer;
            e.layer = layer;
            String tc = str(b, 420, null);
            int aci = (int) dbl(b, 62, 256);
            if (tc != null) e.color = 0xFF000000 | (int) num(tc);
            else if (aci == 0) e.color = blockColor;            // ByBlock
            else if (aci > 0 && aci < 256) e.color = Aci.toArgb(aci);
            String lt = str(b, 6, null);
            if (lt != null && !lt.equalsIgnoreCase("BYLAYER") && !lt.equalsIgnoreCase("BYBLOCK")) e.linetype = lt;
            double lw = dbl(b, 370, -1);
            if (lw >= 0) e.lineweight = lw / 100.0;
            if (d.layer(e.layer) == null) d.addLayer(new Layer(e.layer, 0xFFFFFFFF));
            if (m != Transform.IDENTITY) e.transform(m);
            d.add(e);
            rep.imp(kind);
        }

        /** Entity colour as seen by nested ByBlock objects. */
        Integer colorOf(List<Pair> b, Integer blockColor) {
            String tc = str(b, 420, null);
            if (tc != null) return 0xFF000000 | (int) num(tc);
            int aci = (int) dbl(b, 62, 256);
            if (aci == 0) return blockColor;
            if (aci > 0 && aci < 256) return Aci.toArgb(aci);
            return null;
        }

        /** OCS → WCS for 2D objects: extrusion (0,0,-1) mirrors X. */
        static Transform ocs(List<Pair> b) {
            return dbl(b, 230, 1) < 0 ? new Transform(-1, 0, 0, 1, 0, 0) : Transform.IDENTITY;
        }

        static boolean uniform(Transform m) {
            double sx = Math.hypot(m.a, m.b), sy = Math.hypot(m.c, m.d);
            return Math.abs(sx - sy) <= 1e-9 * Math.max(1, sx) && Math.abs(m.a * m.c + m.b * m.d) <= 1e-9 * Math.max(1, sx * sy);
        }

        void emitCurve(Entity e, List<Pair> b, Transform m, String bl, Integer bc, String kind) {
            if (uniform(m)) { put(e, b, m, bl, bc, kind); return; }
            // non-uniform block scale: circles/arcs become ellipses → polyline
            List<Vec2> pts = new ArrayList<>();
            boolean closed = e instanceof Entities.Circle;
            Vec2 c = closed ? ((Entities.Circle) e).c : ((Entities.Arc) e).c;
            double r = closed ? ((Entities.Circle) e).r : ((Entities.Arc) e).r;
            double s = closed ? 0 : ((Entities.Arc) e).start, sw = closed ? Geom.TWO_PI : ((Entities.Arc) e).sweep();
            int n = Math.max(16, (int) Math.ceil(sw / (Math.PI / 48)));
            for (int k = 0; k <= (closed ? n - 1 : n); k++) pts.add(m.apply(c.add(Vec2.polar(r, s + sw * k / n))));
            put(new Entities.Polyline(pts, closed), b, Transform.IDENTITY, bl, bc, kind + " (scaled non-uniformly)");
        }

        void emit(Rec r, Transform m, String bl, Integer bc, int depth) {
            List<Pair> b = r.b;
            if ((int) dbl(b, 60, 0) == 1) return;           // invisible object
            switch (r.type) {
                case "LINE": put(new Entities.Line(xy(b, 10), xy(b, 11)), b, m, bl, bc, "LINE"); break;
                case "CIRCLE": emitCurve(new Entities.Circle(xy(b, 10), dbl(b, 40, 0)), b, m.compose(ocs(b)), bl, bc, "CIRCLE"); break;
                case "ARC": emitCurve(new Entities.Arc(xy(b, 10), dbl(b, 40, 0), Math.toRadians(dbl(b, 50, 0)), Math.toRadians(dbl(b, 51, 0))), b, m.compose(ocs(b)), bl, bc, "ARC"); break;
                case "POINT": put(new Entities.Point(xy(b, 10)), b, m, bl, bc, "POINT"); break;
                case "TEXT": case "ATTRIB": text(r, m, bl, bc); break;
                case "MTEXT": mtext(r, m, bl, bc); break;
                case "LWPOLYLINE": lwpolyline(r, m, bl, bc); break;
                case "POLYLINE": polyline(r, m, bl, bc); break;
                case "ELLIPSE": ellipse(r, m, bl, bc); break;
                case "SPLINE": spline(r, m, bl, bc); break;
                case "SOLID": case "TRACE": case "3DFACE": solid(r, m, bl, bc); break;
                case "HATCH": hatch(r, m, bl, bc); break;
                case "LEADER": leader(r, m, bl, bc); break;
                case "DIMENSION": dimension(r, m, bl, bc); break;
                case "INSERT": insert(r, m, bl, bc, depth); break;
                case "ATTDEF": break;                         // template; values come from ATTRIB
                case "VIEWPORT": break;
                default: rep.skip(r.type);
            }
        }

        boolean hasCode(List<Pair> b, int code) { for (Pair p : b) if (p.code == code) return true; return false; }

        // ---------------------------------------------------------- text
        void text(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            boolean attrib = r.type.equals("ATTRIB");
            if (attrib && ((int) dbl(b, 70, 0) & 1) != 0) return;   // invisible attribute
            String s = plain(str(b, 1, ""), false);
            if (s.trim().isEmpty()) return;
            double h = dbl(b, 40, 1), rot = Math.toRadians(dbl(b, 50, 0));
            double wf = dbl(b, 41, 1);
            int hj = (int) dbl(b, 72, 0), vj = (int) dbl(b, attrib ? 74 : 73, 0);
            Vec2 p = xy(b, 10);
            if ((hj != 0 || vj != 0) && hj != 3 && hj != 5 && hasCode(b, 11)) {
                Vec2 a = xy(b, 11);
                double w = s.length() * h * 0.6 * wf;
                double dx = hj == 1 || hj == 4 ? -w / 2 : hj == 2 ? -w : 0;
                double dy = vj == 2 || hj == 4 ? -h / 2 : vj == 3 ? -h : 0;
                p = a.add(new Vec2(dx, dy).rotate(rot));
            }
            put(new Entities.Text(p, h, rot, s), b, m.compose(ocs(b)), bl, bc, attrib ? "ATTRIB (as TEXT)" : "TEXT");
        }

        void mtext(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            StringBuilder raw = new StringBuilder();
            for (Pair p : b) if (p.code == 3) raw.append(p.value);
            raw.append(str(b, 1, ""));
            String s = plain(raw.toString(), true);
            String[] lines = s.split("\n", -1);
            double h = dbl(b, 40, 1);
            double rot = hasCode(b, 11) ? Math.atan2(dbl(b, 21, 0), dbl(b, 11, 1)) : Math.toRadians(dbl(b, 50, 0));
            int att = Math.max(1, Math.min(9, (int) dbl(b, 71, 1)));
            int col = (att - 1) % 3, row = (att - 1) / 3;   // col 0 left 1 centre 2 right; row 0 top 1 middle 2 bottom
            double spacing = h * 1.667 * dbl(b, 44, 1);
            int n = lines.length;
            double blockH = h + (n - 1) * spacing;
            double topY = row == 0 ? 0 : row == 1 ? blockH / 2 : blockH;
            Vec2 ins = xy(b, 10);
            Vec2 u = Vec2.polar(1, rot), v = u.perp();
            boolean any = false;
            for (int k = 0; k < n; k++) {
                String line = lines[k];
                if (line.trim().isEmpty()) continue;
                double w = line.length() * h * 0.6;
                double dx = col == 0 ? 0 : col == 1 ? -w / 2 : -w;
                double dy = topY - h - k * spacing;
                Vec2 p = ins.add(u.mul(dx)).add(v.mul(dy));
                put(new Entities.Text(p, h, rot, line), b, m, bl, bc, "MTEXT lines (as TEXT)");
                any = true;
            }
            if (any) rep.note("MTEXT is imported as single-line texts (one per line); fonts and word-wrapping are not kept.");
        }

        // ---------------------------------------------------------- polylines
        void lwpolyline(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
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
            addPolyline(pts, bulges, closed, b, m.compose(ocs(b)), bl, bc, "LWPOLYLINE");
        }

        void polyline(Rec r, Transform m, String bl, Integer bc) {
            int flags = (int) dbl(r.b, 70, 0);
            if ((flags & (16 | 64)) != 0) { rep.skip("POLYLINE (3D mesh)"); return; }
            List<Vec2> pts = new ArrayList<>();
            List<Double> bulges = new ArrayList<>();
            for (Rec v : r.children) {
                if (!v.type.equals("VERTEX")) continue;
                int vf = (int) dbl(v.b, 70, 0);
                if ((vf & 16) != 0) continue;    // spline frame control point
                pts.add(xy(v.b, 10));
                bulges.add(dbl(v.b, 42, 0));
            }
            Transform t = (flags & 8) != 0 ? m : m.compose(ocs(r.b));
            addPolyline(pts, bulges, (flags & 1) != 0, r.b, t, bl, bc, (flags & 8) != 0 ? "POLYLINE (3D, flattened)" : "POLYLINE");
        }

        void addPolyline(List<Vec2> pts, List<Double> bulges, boolean closed, List<Pair> b, Transform m, String bl, Integer bc, String kind) {
            if (pts.size() < 2) { rep.skip(kind + " (fewer than 2 vertices)"); return; }
            boolean hasBulge = false;
            for (double v : bulges) if (Math.abs(v) > 1e-12) { hasBulge = true; break; }
            if (!hasBulge) { put(new Entities.Polyline(pts, closed), b, m, bl, bc, kind); return; }
            int segs = closed ? pts.size() : pts.size() - 1;
            for (int k = 0; k < segs; k++) {
                Vec2 a = pts.get(k), c = pts.get((k + 1) % pts.size());
                double bulge = bulges.get(k);
                if (Math.abs(bulge) < 1e-12) { if (a.dist(c) > 1e-12) put(new Entities.Line(a, c), b, m, bl, bc, kind + " segments"); }
                else {
                    Entities.Arc arc = bulgeArc(a, c, bulge);
                    if (arc != null) emitCurve(arc, b, m, bl, bc, kind + " segments");
                }
            }
            rep.note("Polylines with arc segments were split into separate lines and arcs.");
        }

        // ---------------------------------------------------------- curves
        void ellipse(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            Vec2 c = xy(b, 10), maj = xy(b, 11);
            double ratio = dbl(b, 40, 1), s = dbl(b, 41, 0), e = dbl(b, 42, Geom.TWO_PI);
            double a = maj.length(), rot = maj.angle(), bb = a * ratio;
            Transform t = m.compose(ocs(b));
            double sweep = e - s;
            if (sweep <= 0) sweep += Geom.TWO_PI;
            boolean full = sweep >= Geom.TWO_PI - 1e-9;
            if (Math.abs(ratio - 1) < 1e-9) {
                emitCurve(full ? new Entities.Circle(c, a) : new Entities.Arc(c, a, s + rot, e + rot), b, t, bl, bc, "ELLIPSE (circular)");
                return;
            }
            int n = Math.max(24, (int) Math.ceil(sweep / (Math.PI / 48)));
            List<Vec2> pts = new ArrayList<>();
            for (int k = 0; k <= (full ? n - 1 : n); k++) {
                double p = s + sweep * k / n;
                pts.add(c.add(new Vec2(a * Math.cos(p), bb * Math.sin(p)).rotate(rot)));
            }
            put(new Entities.Polyline(pts, full), b, t, bl, bc, "ELLIPSE (as polyline)");
        }

        void spline(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            int degree = (int) dbl(b, 71, 3);
            List<Double> knots = new ArrayList<>(), weights = new ArrayList<>();
            List<Vec2> ctrl = new ArrayList<>(), fit = new ArrayList<>();
            double x = 0, fx = 0;
            boolean hx = false, hfx = false;
            for (Pair p : b) {
                switch (p.code) {
                    case 40: knots.add(num(p.value)); break;
                    case 41: weights.add(num(p.value)); break;
                    case 10: x = num(p.value); hx = true; break;
                    case 20: if (hx) { ctrl.add(new Vec2(x, num(p.value))); hx = false; } break;
                    case 11: fx = num(p.value); hfx = true; break;
                    case 21: if (hfx) { fit.add(new Vec2(fx, num(p.value))); hfx = false; } break;
                    default: break;
                }
            }
            List<Vec2> pts;
            if (degree >= 1 && ctrl.size() > degree && knots.size() == ctrl.size() + degree + 1) {
                pts = nurbs(degree, knots, ctrl, weights.size() == ctrl.size() ? weights : null);
            } else if (fit.size() >= 2) {
                pts = fit;
            } else if (ctrl.size() >= 2) {
                pts = ctrl;
            } else { rep.skip("SPLINE (no points)"); return; }
            boolean closed = ((int) dbl(b, 70, 0) & 1) != 0;
            put(new Entities.Polyline(pts, closed), b, m, bl, bc, "SPLINE (as polyline)");
        }

        // ---------------------------------------------------------- fills
        void solid(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            Vec2 a = xy(b, 10), c1 = xy(b, 11), c2 = xy(b, 12), c3 = hasCode(b, 13) ? xy(b, 13) : c2;
            List<Vec2> pts = new ArrayList<>();
            boolean face = r.type.equals("3DFACE");
            pts.add(a); pts.add(c1);
            if (face) { pts.add(c2); if (c3.dist(c2) > 1e-12) pts.add(c3); }
            else { if (c3.dist(c2) > 1e-12) pts.add(c3); pts.add(c2); }     // SOLID vertex order 1,2,4,3
            Entities.Polyline pl = new Entities.Polyline(pts, true);
            pl.filled = !face;
            put(pl, b, face ? m : m.compose(ocs(b)), bl, bc, face ? "3DFACE (outline)" : r.type + " (filled)");
        }

        void hatch(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            boolean solidFill = (int) dbl(b, 70, 0) == 1;
            Transform t = m.compose(ocs(b));
            int i = 0;
            while (i < b.size() && b.get(i).code != 91) i++;
            if (i >= b.size()) { rep.skip("HATCH (no boundary)"); return; }
            int paths = (int) num(b.get(i).value);
            i++;
            int made = 0;
            for (int pth = 0; pth < paths && i < b.size(); pth++) {
                while (i < b.size() && b.get(i).code != 92) i++;
                if (i >= b.size()) break;
                int type = (int) num(b.get(i).value);
                i++;
                List<Vec2> loop = new ArrayList<>();
                if ((type & 2) != 0) {                 // polyline boundary
                    boolean hasBulge = false, closed = true;
                    int count = 0;
                    while (i < b.size() && b.get(i).code != 93) {
                        if (b.get(i).code == 72) hasBulge = num(b.get(i).value) != 0;
                        if (b.get(i).code == 73) closed = num(b.get(i).value) != 0;
                        i++;
                    }
                    if (i < b.size()) { count = (int) num(b.get(i).value); i++; }
                    List<Vec2> vs = new ArrayList<>();
                    List<Double> bulges = new ArrayList<>();
                    for (int k = 0; k < count && i < b.size(); k++) {
                        double vx = 0, vy = 0, bu = 0;
                        if (b.get(i).code == 10) { vx = num(b.get(i).value); i++; }
                        if (i < b.size() && b.get(i).code == 20) { vy = num(b.get(i).value); i++; }
                        if (hasBulge && i < b.size() && b.get(i).code == 42) { bu = num(b.get(i).value); i++; }
                        vs.add(new Vec2(vx, vy));
                        bulges.add(bu);
                    }
                    for (int k = 0; k < vs.size(); k++) {
                        loop.add(vs.get(k));
                        double bu = bulges.get(k);
                        if (Math.abs(bu) > 1e-12 && (closed || k + 1 < vs.size())) {
                            Vec2 p0 = vs.get(k), p1 = vs.get((k + 1) % vs.size());
                            Entities.Arc a = bulgeArc(p0, p1, bu);
                            if (a != null) {
                                double st = a.c.angleTo(p0), sw = 4 * Math.atan(bu);   // signed sweep from p0
                                arcPoints(loop, a.c, a.r, st, sw);
                            }
                        }
                    }
                } else {                               // edge boundary
                    while (i < b.size() && b.get(i).code != 93) i++;
                    if (i >= b.size()) break;
                    int edges = (int) num(b.get(i).value);
                    i++;
                    for (int ed = 0; ed < edges && i < b.size(); ed++) {
                        while (i < b.size() && b.get(i).code != 72) i++;
                        if (i >= b.size()) break;
                        int et = (int) num(b.get(i).value);
                        i++;
                        Map<Integer, Double> v = new HashMap<>();
                        List<Vec2> splineCtrl = new ArrayList<>();
                        while (i < b.size()) {
                            Pair q = b.get(i);
                            if (q.code == 72 || q.code == 97 || q.code == 92 || q.code == 75) break;
                            if (et == 4 && q.code == 10) splineCtrl.add(new Vec2(num(q.value), 0));
                            else if (et == 4 && q.code == 20 && !splineCtrl.isEmpty()) { Vec2 l = splineCtrl.remove(splineCtrl.size() - 1); splineCtrl.add(new Vec2(l.x, num(q.value))); }
                            else if (!v.containsKey(q.code)) v.put(q.code, num(q.value));
                            i++;
                        }
                        if (et == 1) { loop.add(new Vec2(g(v, 10), g(v, 20))); loop.add(new Vec2(g(v, 11), g(v, 21))); }
                        else if (et == 2) {
                            double sa = Math.toRadians(g(v, 50)), ea = Math.toRadians(g(v, 51));
                            double sw = Geom.normAngle(ea - sa); if (sw == 0) sw = Geom.TWO_PI;
                            Vec2 c = new Vec2(g(v, 10), g(v, 20));
                            // clockwise edges store mirrored angles
                            if (g(v, 73) != 0) arcPoints(loop, c, g(v, 40), sa, sw);
                            else arcPoints(loop, c, g(v, 40), -sa, -sw);
                        } else if (et == 3) {
                            Vec2 c = new Vec2(g(v, 10), g(v, 20)), maj = new Vec2(g(v, 11), g(v, 21));
                            double ratio = g(v, 40), sa = Math.toRadians(g(v, 50)), ea = Math.toRadians(g(v, 51));
                            double sw = Geom.normAngle(ea - sa); if (sw == 0) sw = Geom.TWO_PI;
                            boolean ccw = g(v, 73) != 0;
                            int n = 32;
                            for (int k = 0; k <= n; k++) {
                                double p = ccw ? sa + sw * k / n : -(sa + sw * k / n);
                                loop.add(c.add(new Vec2(maj.length() * Math.cos(p), maj.length() * ratio * Math.sin(p)).rotate(maj.angle())));
                            }
                        } else if (et == 4) loop.addAll(splineCtrl);
                    }
                }
                if (loop.size() >= 2) {
                    List<Vec2> clean = new ArrayList<>();
                    for (Vec2 p : loop) if (clean.isEmpty() || clean.get(clean.size() - 1).dist(p) > 1e-12) clean.add(p);
                    if (clean.size() >= 2) {
                        Entities.Polyline pl = new Entities.Polyline(clean, true);
                        pl.filled = solidFill;
                        put(pl, b, t, bl, bc, solidFill ? "HATCH solid (filled)" : "HATCH pattern (boundary only)");
                        made++;
                    }
                }
            }
            if (!solidFill && made > 0) rep.note("Pattern hatches are shown as their boundary outlines (hatch patterns are not drawn yet).");
        }

        static double g(Map<Integer, Double> v, int code) { Double d = v.get(code); return d == null ? 0 : d; }

        /** Appends points of an arc from angle a0 sweeping sw (negative = clockwise). */
        static void arcPoints(List<Vec2> out, Vec2 c, double r, double a0, double sw) {
            int n = Math.max(4, (int) Math.ceil(Math.abs(sw) / (Math.PI / 24)));
            for (int k = 0; k <= n; k++) out.add(c.add(Vec2.polar(r, a0 + sw * k / n)));
        }

        // ---------------------------------------------------------- annotation
        void leader(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            List<Vec2> pts = new ArrayList<>();
            double x = 0;
            boolean hx = false;
            for (Pair p : b) {
                if (p.code == 10) { x = num(p.value); hx = true; }
                else if (p.code == 20 && hx) { pts.add(new Vec2(x, num(p.value))); hx = false; }
            }
            if (pts.size() < 2) return;
            double len = 0;
            for (int k = 0; k + 1 < pts.size(); k++) len += pts.get(k).dist(pts.get(k + 1));
            boolean arrow = (int) dbl(b, 71, 1) != 0;
            put(new Entities.Leader(pts, arrow ? Math.max(len / 12, 1e-9) : 0), b, m, bl, bc, "LEADER");
        }

        void dimension(Rec r, Transform m, String bl, Integer bc) {
            List<Pair> b = r.b;
            int dt = (int) dbl(b, 70, 0) & 7;
            Entities.Dim dm = null;
            String ov = str(b, 1, "");
            if (dt == 0 || dt == 1) {
                dm = new Entities.Dim(dt == 0 ? Entities.Dim.Kind.LINEAR : Entities.Dim.Kind.ALIGNED, xy(b, 13), xy(b, 14), xy(b, 10),
                        Math.toRadians(dbl(b, 50, 0)), 0, 2);
            } else if (dt == 4) {
                dm = new Entities.Dim(Entities.Dim.Kind.RADIUS, xy(b, 10), xy(b, 15), xy(b, 11), 0, 0, 2);
            } else if (dt == 3) {
                Vec2 a = xy(b, 15), c = xy(b, 10);
                dm = new Entities.Dim(Entities.Dim.Kind.DIAMETER, a.mid(c), a, xy(b, 11), 0, 0, 2);
            }
            if (dm == null) {
                // angular / ordinate: show the dimension's own drawing block instead
                String blk = str(b, 2, null);
                Block block = blk == null ? null : blocks.get(blk.toUpperCase(Locale.US));
                if (block != null) { insertBlock(block, b, m, bl, bc, 1); rep.imp("DIMENSION (angular/ordinate, as graphics)"); }
                else rep.skip("DIMENSION (angular/ordinate)");
                return;
            }
            if (!ov.isEmpty() && !ov.equals("<>")) dm.override = plain(ov, true).replace('\n', ' ');
            put(dm, b, m, bl, bc, "DIMENSION");
        }

        // ---------------------------------------------------------- blocks
        void insert(Rec r, Transform m, String bl, Integer bc, int depth) {
            List<Pair> b = r.b;
            String name = str(b, 2, "");
            Block blk = blocks.get(name.toUpperCase(Locale.US));
            if (blk == null) { rep.skip("INSERT of missing block"); return; }
            if ((blk.flags & 4) != 0) { rep.skip("XREF (external reference, file not included)"); return; }
            if (depth > 16) { rep.skip("INSERT (nesting deeper than 16)"); return; }
            double sx = dbl(b, 41, 1), sy = dbl(b, 42, 1), rot = Math.toRadians(dbl(b, 50, 0));
            int cols = Math.max(1, (int) dbl(b, 70, 1)), rows = Math.max(1, (int) dbl(b, 71, 1));
            double cs = dbl(b, 44, 0), rs = dbl(b, 45, 0);
            Vec2 ins = xy(b, 10);
            Transform o = ocs(b);
            for (int ci = 0; ci < cols; ci++) for (int ri = 0; ri < rows; ri++) {
                Transform t = Transform.translate(ins).compose(Transform.rotate(Vec2.ZERO, rot))
                        .compose(Transform.translate(ci * cs, ri * rs))
                        .compose(new Transform(sx, 0, 0, sy, 0, 0))
                        .compose(Transform.translate(blk.base.mul(-1)));
                insertBlock(blk, b, m.compose(o).compose(t), bl, bc, depth + 1);
            }
            rep.imp("INSERT (block references, expanded)");
            for (Rec a : r.children) if (a.type.equals("ATTRIB")) emit(a, m, bl, bc, depth);
        }

        void insertBlock(Block blk, List<Pair> insB, Transform m, String bl, Integer bc, int depth) {
            String layer = str(insB, 8, Layer.DEFAULT);
            if (bl != null && layer.equals("0")) layer = bl;
            Integer color = colorOf(insB, bc);
            for (Rec e : blk.recs) emit(e, m, layer, color, depth);
        }
    }

    /** NURBS curve sampled with the Cox–de Boor recursion. */
    static List<Vec2> nurbs(int p, List<Double> U, List<Vec2> P, List<Double> W) {
        int n = P.size() - 1;
        double u0 = U.get(p), u1 = U.get(n + 1);
        int samples = Math.max(16, (n - p + 1) * 12);
        List<Vec2> out = new ArrayList<>(samples + 1);
        for (int k = 0; k <= samples; k++) {
            double u = u0 + (u1 - u0) * k / samples;
            if (k == samples) u = u1 - 1e-12 * Math.max(1, Math.abs(u1));
            int span = p;
            while (span < n && u >= U.get(span + 1)) span++;
            double[] N = new double[p + 1], left = new double[p + 1], right = new double[p + 1];
            N[0] = 1;
            for (int j = 1; j <= p; j++) {
                left[j] = u - U.get(span + 1 - j);
                right[j] = U.get(span + j) - u;
                double saved = 0;
                for (int r = 0; r < j; r++) {
                    double den = right[r + 1] + left[j - r];
                    double tmp = den == 0 ? 0 : N[r] / den;
                    N[r] = saved + right[r + 1] * tmp;
                    saved = left[j - r] * tmp;
                }
                N[j] = saved;
            }
            double sx = 0, sy = 0, sw = 0;
            for (int j = 0; j <= p; j++) {
                int idx = span - p + j;
                double w = W == null ? 1 : W.get(idx);
                sx += N[j] * w * P.get(idx).x;
                sy += N[j] * w * P.get(idx).y;
                sw += N[j] * w;
            }
            out.add(sw == 0 ? P.get(Math.min(n, span)) : new Vec2(sx / sw, sy / sw));
        }
        return out;
    }

    /** Arc for a polyline bulge segment (bulge = tan(θ/4), positive = CCW). */
    static Entities.Arc bulgeArc(Vec2 a, Vec2 c, double bulge) {
        double chord = a.dist(c);
        if (chord < Geom.EPS) return null;
        double theta = 4 * Math.atan(bulge);
        double r = chord / (2 * Math.sin(Math.abs(theta) / 2));
        Vec2 mid = a.mid(c);
        double h = r * Math.cos(Math.abs(theta) / 2);
        Vec2 dir = c.sub(a).normalized().perp();
        Vec2 center = bulge > 0 ? mid.add(dir.mul(h * Math.signum(Math.PI - Math.abs(theta)))) : mid.sub(dir.mul(h * Math.signum(Math.PI - Math.abs(theta))));
        double sa = center.angleTo(a), ea = center.angleTo(c);
        return bulge > 0 ? new Entities.Arc(center, Math.abs(r), sa, ea) : new Entities.Arc(center, Math.abs(r), ea, sa);
    }
}

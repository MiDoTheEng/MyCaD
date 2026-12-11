package com.mycad.core.io;

import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.model.Units;

import java.util.ArrayList;
import java.util.List;

/**
 * Writes ASCII DXF R12 (AC1009), the most widely readable DXF flavour.
 * R12 limits (reported in {@link Result#notes}): colours are written as nearest ACI index,
 * lineweights are not stored.
 */
public final class DxfWriter {
    private DxfWriter() {}

    public static final class Result {
        public final String dxf;
        public final List<String> notes;
        Result(String dxf, List<String> notes) { this.dxf = dxf; this.notes = notes; }
    }

    public static Result write(Drawing d) {
        StringBuilder sb = new StringBuilder(64 * 1024);
        List<String> notes = new ArrayList<>();
        boolean trueColor = false, lw = false;

        g(sb, 0, "SECTION"); g(sb, 2, "HEADER");
        g(sb, 9, "$ACADVER"); g(sb, 1, "AC1009");
        g(sb, 9, "$INSUNITS"); g(sb, 70, String.valueOf(insunits(d.units)));
        g(sb, 0, "ENDSEC");

        g(sb, 0, "SECTION"); g(sb, 2, "TABLES");
        g(sb, 0, "TABLE"); g(sb, 2, "LTYPE"); g(sb, 70, "1");
        g(sb, 0, "LTYPE"); g(sb, 2, "CONTINUOUS"); g(sb, 70, "0"); g(sb, 3, "Solid line");
        g(sb, 72, "65"); g(sb, 73, "0"); g(sb, 40, "0.0");
        g(sb, 0, "ENDTAB");
        g(sb, 0, "TABLE"); g(sb, 2, "LAYER"); g(sb, 70, String.valueOf(d.layers().size()));
        for (Layer l : d.layers()) {
            g(sb, 0, "LAYER"); g(sb, 2, l.name);
            g(sb, 70, l.locked ? "4" : "0");
            int aci = Aci.fromArgb(l.color);
            if (Aci.toArgb(aci) != (l.color | 0xFF000000)) trueColor = true;
            g(sb, 62, String.valueOf(l.visible ? aci : -aci));
            g(sb, 6, "CONTINUOUS");
            if (Math.abs(l.lineweight - 0.25) > 1e-9) lw = true;
        }
        g(sb, 0, "ENDTAB");
        g(sb, 0, "ENDSEC");

        g(sb, 0, "SECTION"); g(sb, 2, "ENTITIES");
        int written = 0;
        java.util.Set<String> exploded = new java.util.TreeSet<>();
        boolean fills = false;
        for (Entity e : d.all()) {
            if (e.color != null) {
                int aci = Aci.fromArgb(e.color);
                if (Aci.toArgb(aci) != (e.color | 0xFF000000)) trueColor = true;
            }
            if (e.lineweight >= 0) lw = true;
            if (e instanceof Entities.Line) {
                Entities.Line l = (Entities.Line) e;
                head(sb, "LINE", e); xy(sb, 10, l.a); xy(sb, 11, l.b);
            } else if (e instanceof Entities.Circle) {
                Entities.Circle c = (Entities.Circle) e;
                head(sb, "CIRCLE", e); xy(sb, 10, c.c); g(sb, 40, n(c.r));
            } else if (e instanceof Entities.Arc) {
                Entities.Arc a = (Entities.Arc) e;
                head(sb, "ARC", e); xy(sb, 10, a.c); g(sb, 40, n(a.r));
                g(sb, 50, n(Math.toDegrees(a.start))); g(sb, 51, n(Math.toDegrees(a.end)));
            } else if (e instanceof Entities.Polyline) {
                Entities.Polyline p = (Entities.Polyline) e;
                if (p.filled) fills = true;
                head(sb, "POLYLINE", e); g(sb, 66, "1"); g(sb, 70, p.closed ? "1" : "0");
                xy(sb, 10, Vec2.ZERO);
                for (Vec2 v : p.pts) { g(sb, 0, "VERTEX"); g(sb, 8, e.layer); xy(sb, 10, v); }
                g(sb, 0, "SEQEND"); g(sb, 8, e.layer);
            } else if (e instanceof Entities.Point) {
                head(sb, "POINT", e); xy(sb, 10, ((Entities.Point) e).p);
            } else if (e instanceof Entities.Text) {
                Entities.Text t = (Entities.Text) e;
                head(sb, "TEXT", e); xy(sb, 10, t.p); g(sb, 40, n(t.height));
                g(sb, 1, t.text.replace("\n", " "));
                if (Math.abs(t.rotation) > 1e-12) g(sb, 50, n(Math.toDegrees(t.rotation)));
            } else {
                // Exploded to its primitives (lines / arcs) so nothing is lost in R12.
                for (com.mycad.core.geom.Prim pr : e.prims()) {
                    if (pr instanceof com.mycad.core.geom.Prim.Seg) {
                        com.mycad.core.geom.Prim.Seg sg = (com.mycad.core.geom.Prim.Seg) pr;
                        head(sb, "LINE", e); xy(sb, 10, sg.a); xy(sb, 11, sg.b);
                    } else {
                        com.mycad.core.geom.Prim.Arc a = (com.mycad.core.geom.Prim.Arc) pr;
                        head(sb, "ARC", e); xy(sb, 10, a.c); g(sb, 40, n(a.r));
                        g(sb, 50, n(Math.toDegrees(a.start))); g(sb, 51, n(Math.toDegrees(a.start + a.sweep)));
                    }
                }
                if (e instanceof Entities.Dim) {
                    Entities.Dim dm = (Entities.Dim) e;
                    head(sb, "TEXT", e); xy(sb, 10, dm.textPos()); g(sb, 40, n(dm.textHeight)); g(sb, 1, dm.text());
                    if (Math.abs(dm.textAngle()) > 1e-12) g(sb, 50, n(Math.toDegrees(dm.textAngle())));
                    g(sb, 72, "1"); xy(sb, 11, dm.textPos());
                }
                exploded.add(e.type());
            }
            written++;
        }
        g(sb, 0, "ENDSEC");
        g(sb, 0, "EOF");

        notes.add(0, written + " of " + d.size() + " entities exported (DXF R12).");
        if (trueColor) notes.add("Some colours are not standard ACI colours; nearest ACI colour was used (R12 has no true colour).");
        if (!exploded.isEmpty()) notes.add("Exported as lines/arcs (no R12 equivalent): " + String.join(", ", exploded) + ".");
        if (fills) notes.add("Solid fills were exported as outlines.");
        if (lw) notes.add("Lineweights are not stored in DXF R12 and were not exported.");
        return new Result(sb.toString(), notes);
    }

    static int insunits(Units u) {
        switch (u) {
            case INCHES: return 1;
            case FEET: return 2;
            case METERS: return 6;
            default: return 4;
        }
    }

    private static void head(StringBuilder sb, String type, Entity e) {
        g(sb, 0, type);
        g(sb, 8, e.layer);
        if (e.color != null) g(sb, 62, String.valueOf(Aci.fromArgb(e.color)));
    }

    private static void xy(StringBuilder sb, int code, Vec2 v) {
        g(sb, code, n(v.x)); g(sb, code + 10, n(v.y)); g(sb, code + 20, "0.0");
    }

    /** Full-precision number (shortest representation that round-trips). */
    private static String n(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return ((long) v) + ".0";
        return Double.toString(v);
    }

    private static void g(StringBuilder sb, int code, String value) {
        sb.append(code < 10 ? "  " : code < 100 ? " " : "").append(code).append('\n').append(value).append('\n');
    }
}

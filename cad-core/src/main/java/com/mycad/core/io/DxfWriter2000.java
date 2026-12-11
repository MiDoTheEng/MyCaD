package com.mycad.core.io;

import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

/**
 * Writes a complete ASCII DXF in AutoCAD 2000 format (AC1015): header, tables with handles and
 * owners, block records for model/paper space, entities with subclass markers, and the root
 * dictionary. This is the input LibreDWG needs to produce a valid DWG (it cannot build one from R12),
 * and also a better DXF for AutoCAD: true colours and lineweights are kept.
 */
public final class DxfWriter2000 {
    private DxfWriter2000() {}

    public static final class Result {
        public final String dxf;
        public final List<String> notes;
        Result(String dxf, List<String> notes) { this.dxf = dxf; this.notes = notes; }
    }

    private static final int[] LINEWEIGHTS = {0, 5, 9, 13, 15, 18, 20, 25, 30, 35, 40, 50, 53, 60, 70, 80, 90, 100, 106, 120, 140, 158, 200, 211};

    private final static class W {
        final StringBuilder sb = new StringBuilder(1 << 16);
        int next = 0x30;          // first free handle (lower ones are fixed below)
        String h() { return Integer.toHexString(next++).toUpperCase(Locale.US); }
        W g(int code, String v) {
            sb.append(code < 10 ? "  " : code < 100 ? " " : "").append(code).append('\n').append(v).append('\n');
            return this;
        }
        W g(int code, int v) { return g(code, String.valueOf(v)); }
        W n(int code, double v) { return g(code, num(v)); }
        W xy(int code, Vec2 p) { n(code, p.x); n(code + 10, p.y); return n(code + 20, 0); }
    }

    static String num(double v) {
        if (v == Math.rint(v) && Math.abs(v) < 1e15) return ((long) v) + ".0";
        return Double.toString(v);
    }

    static int lw(double mm) {
        int h = (int) Math.round(mm * 100);
        int best = LINEWEIGHTS[0];
        for (int c : LINEWEIGHTS) if (Math.abs(c - h) < Math.abs(best - h)) best = c;
        return best;
    }

    // fixed handles
    private static final String H_BLOCK_RECORD_TABLE = "1", H_LAYER_TABLE = "2", H_STYLE_TABLE = "3", H_LTYPE_TABLE = "5",
            H_VIEW_TABLE = "6", H_UCS_TABLE = "7", H_VPORT_TABLE = "8", H_APPID_TABLE = "9", H_DIMSTYLE_TABLE = "A",
            H_ROOT_DICT = "C", H_GROUP_DICT = "D", H_LAYER0 = "10", H_STYLE_STD = "11", H_LT_BYBLOCK = "14",
            H_LT_BYLAYER = "15", H_LT_CONT = "16", H_APPID_ACAD = "12", H_DIMSTYLE_STD = "27", H_VPORT_ACTIVE = "29",
            H_BR_MODEL = "1F", H_BR_PAPER = "1B", H_BLK_MODEL = "20", H_END_MODEL = "21", H_BLK_PAPER = "1C", H_END_PAPER = "1D";

    public static Result write(Drawing d) {
        W w = new W();
        List<String> notes = new ArrayList<>();
        Set<String> exploded = new TreeSet<>();
        boolean fills = false;

        // ---- entities first (into a separate buffer) so $HANDSEED is known for the header
        W ents = new W();
        ents.next = 0x100 + d.layers().size() + 8;
        int written = 0;
        for (Entity e : d.all()) {
            if (e instanceof Entities.Line) {
                Entities.Line l = (Entities.Line) e;
                head(ents, d, e, "LINE"); ents.g(100, "AcDbLine").xy(10, l.a).xy(11, l.b);
            } else if (e instanceof Entities.Circle) {
                Entities.Circle c = (Entities.Circle) e;
                head(ents, d, e, "CIRCLE"); ents.g(100, "AcDbCircle").xy(10, c.c).n(40, c.r);
            } else if (e instanceof Entities.Arc) {
                Entities.Arc a = (Entities.Arc) e;
                head(ents, d, e, "ARC"); ents.g(100, "AcDbCircle").xy(10, a.c).n(40, a.r)
                        .g(100, "AcDbArc").n(50, Math.toDegrees(a.start)).n(51, Math.toDegrees(a.end));
            } else if (e instanceof Entities.Polyline) {
                Entities.Polyline p = (Entities.Polyline) e;
                if (p.filled) fills = true;
                head(ents, d, e, "LWPOLYLINE"); ents.g(100, "AcDbPolyline").g(90, p.pts.size()).g(70, p.closed ? 1 : 0).n(43, 0);
                for (Vec2 v : p.pts) { ents.n(10, v.x); ents.n(20, v.y); }
            } else if (e instanceof Entities.Point) {
                head(ents, d, e, "POINT"); ents.g(100, "AcDbPoint").xy(10, ((Entities.Point) e).p);
            } else if (e instanceof Entities.Text) {
                Entities.Text t = (Entities.Text) e;
                text(ents, d, e, t.p, t.height, t.rotation, t.text);
            } else {
                for (Prim pr : e.prims()) {
                    if (pr instanceof Prim.Seg) {
                        Prim.Seg s = (Prim.Seg) pr;
                        if (s.length() <= 0) continue;
                        head(ents, d, e, "LINE"); ents.g(100, "AcDbLine").xy(10, s.a).xy(11, s.b);
                    } else {
                        Prim.Arc a = (Prim.Arc) pr;
                        head(ents, d, e, "ARC"); ents.g(100, "AcDbCircle").xy(10, a.c).n(40, a.r)
                                .g(100, "AcDbArc").n(50, Math.toDegrees(a.start)).n(51, Math.toDegrees(a.start + a.sweep));
                    }
                }
                if (e instanceof Entities.Dim) {
                    Entities.Dim dm = (Entities.Dim) e;
                    String s = dm.text();
                    double wdt = s.length() * dm.textHeight * 0.6;
                    text(ents, d, e, dm.textPos().add(Vec2.polar(-wdt / 2, dm.textAngle())), dm.textHeight, dm.textAngle(), s);
                }
                exploded.add(e.type());
            }
            written++;
        }

        // ---- header
        w.g(999, "MyCaD");
        w.g(0, "SECTION").g(2, "HEADER");
        w.g(9, "$ACADVER").g(1, "AC1015");
        w.g(9, "$ACADMAINTVER").g(70, 6);
        w.g(9, "$DWGCODEPAGE").g(3, "ANSI_1252");
        w.g(9, "$INSBASE").n(10, 0).n(20, 0).n(30, 0);
        com.mycad.core.geom.BBox ext = d.extents();
        if (ext.isEmpty()) ext = new com.mycad.core.geom.BBox(0, 0, 1000, 1000);
        w.g(9, "$EXTMIN").n(10, ext.minX).n(20, ext.minY).n(30, 0);
        w.g(9, "$EXTMAX").n(10, ext.maxX).n(20, ext.maxY).n(30, 0);
        w.g(9, "$LIMMIN").n(10, 0).n(20, 0);
        w.g(9, "$LIMMAX").n(10, 420).n(20, 297);
        w.g(9, "$CLAYER").g(8, d.currentLayer);
        w.g(9, "$CELTYPE").g(6, "ByLayer");
        w.g(9, "$CECOLOR").g(62, 256);
        w.g(9, "$TEXTSTYLE").g(7, "Standard");
        w.g(9, "$DIMSTYLE").g(2, "Standard");
        w.g(9, "$MEASUREMENT").g(70, d.units.isImperial() ? 0 : 1);
        w.g(9, "$INSUNITS").g(70, DxfWriter.insunits(d.units));
        w.g(9, "$LUNITS").g(70, 2);
        w.g(9, "$LUPREC").g(70, 4);
        w.g(9, "$HANDSEED").g(5, Integer.toHexString(ents.next).toUpperCase(Locale.US));
        w.g(0, "ENDSEC");

        // ---- tables
        w.g(0, "SECTION").g(2, "TABLES");
        table(w, "VPORT", H_VPORT_TABLE, 1);
        w.g(0, "VPORT").g(5, H_VPORT_ACTIVE).g(330, H_VPORT_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbViewportTableRecord")
                .g(2, "*Active").g(70, 0).n(10, 0).n(20, 0).n(11, 1).n(21, 1)
                .n(12, ext.center().x).n(22, ext.center().y).n(13, 0).n(23, 0).n(14, 10).n(24, 10).n(15, 10).n(25, 10)
                .n(16, 0).n(26, 0).n(36, 1).n(17, 0).n(27, 0).n(37, 0)
                .n(40, Math.max(ext.height(), ext.width() * 0.6) * 1.1).n(41, 1.6).n(42, 50).n(43, 0).n(44, 0).n(50, 0).n(51, 0)
                .g(71, 0).g(72, 100).g(73, 1).g(74, 3).g(75, 0).g(76, 0).g(77, 0).g(78, 0)
                .g(281, 0).g(65, 1).n(110, 0).n(120, 0).n(130, 0).n(111, 1).n(121, 0).n(131, 0).n(112, 0).n(122, 1).n(132, 0)
                .g(79, 0).n(146, 0);
        w.g(0, "ENDTAB");

        table(w, "LTYPE", H_LTYPE_TABLE, 3);
        ltype(w, H_LT_BYBLOCK, "ByBlock", "");
        ltype(w, H_LT_BYLAYER, "ByLayer", "");
        ltype(w, H_LT_CONT, "Continuous", "Solid line");
        w.g(0, "ENDTAB");

        table(w, "LAYER", H_LAYER_TABLE, d.layers().size());
        int lh = 0x100;
        boolean trueColor = false;
        for (Layer l : d.layers()) {
            String h = Layer.DEFAULT.equals(l.name) ? H_LAYER0 : Integer.toHexString(lh++).toUpperCase(Locale.US);
            int aci = Aci.fromArgb(l.color);
            w.g(0, "LAYER").g(5, h).g(330, H_LAYER_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbLayerTableRecord")
                    .g(2, l.name).g(70, l.locked ? 4 : 0).g(62, l.visible ? aci : -aci);
            if ((Aci.toArgb(aci) & 0xFFFFFF) != (l.color & 0xFFFFFF)) { w.g(420, l.color & 0xFFFFFF); trueColor = true; }
            w.g(6, "Continuous").g(370, lw(l.lineweight)).g(390, "F");
        }
        w.g(0, "ENDTAB");

        table(w, "STYLE", H_STYLE_TABLE, 1);
        w.g(0, "STYLE").g(5, H_STYLE_STD).g(330, H_STYLE_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbTextStyleTableRecord")
                .g(2, "Standard").g(70, 0).n(40, 0).n(41, 1).n(50, 0).g(71, 0).n(42, 2.5).g(3, "txt").g(4, "");
        w.g(0, "ENDTAB");

        table(w, "VIEW", H_VIEW_TABLE, 0); w.g(0, "ENDTAB");
        table(w, "UCS", H_UCS_TABLE, 0); w.g(0, "ENDTAB");

        table(w, "APPID", H_APPID_TABLE, 1);
        w.g(0, "APPID").g(5, H_APPID_ACAD).g(330, H_APPID_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbRegAppTableRecord")
                .g(2, "ACAD").g(70, 0);
        w.g(0, "ENDTAB");

        w.g(0, "TABLE").g(2, "DIMSTYLE").g(5, H_DIMSTYLE_TABLE).g(330, "0").g(100, "AcDbSymbolTable").g(70, 1)
                .g(100, "AcDbDimStyleTable").g(71, 0);
        w.g(0, "DIMSTYLE").g(105, H_DIMSTYLE_STD).g(330, H_DIMSTYLE_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbDimStyleTableRecord")
                .g(2, "Standard").g(70, 0).g(340, H_STYLE_STD);
        w.g(0, "ENDTAB");

        table(w, "BLOCK_RECORD", H_BLOCK_RECORD_TABLE, 2);
        w.g(0, "BLOCK_RECORD").g(5, H_BR_MODEL).g(330, H_BLOCK_RECORD_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbBlockTableRecord")
                .g(2, "*Model_Space").g(340, "0").g(70, 0).g(280, 1).g(281, 0);
        w.g(0, "BLOCK_RECORD").g(5, H_BR_PAPER).g(330, H_BLOCK_RECORD_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbBlockTableRecord")
                .g(2, "*Paper_Space").g(340, "0").g(70, 0).g(280, 1).g(281, 0);
        w.g(0, "ENDTAB");
        w.g(0, "ENDSEC");

        // ---- blocks
        w.g(0, "SECTION").g(2, "BLOCKS");
        block(w, H_BLK_MODEL, H_END_MODEL, H_BR_MODEL, "*Model_Space");
        block(w, H_BLK_PAPER, H_END_PAPER, H_BR_PAPER, "*Paper_Space");
        w.g(0, "ENDSEC");

        // ---- entities
        w.g(0, "SECTION").g(2, "ENTITIES");
        w.sb.append(ents.sb);
        w.g(0, "ENDSEC");

        // ---- objects: root dictionary + group dictionary
        w.g(0, "SECTION").g(2, "OBJECTS");
        w.g(0, "DICTIONARY").g(5, H_ROOT_DICT).g(330, "0").g(100, "AcDbDictionary").g(281, 1).g(3, "ACAD_GROUP").g(350, H_GROUP_DICT);
        w.g(0, "DICTIONARY").g(5, H_GROUP_DICT).g(330, H_ROOT_DICT).g(100, "AcDbDictionary").g(281, 1);
        w.g(0, "ENDSEC");
        w.g(0, "EOF");

        notes.add(written + " of " + d.size() + " objects written (DXF AutoCAD 2000 format).");
        if (!exploded.isEmpty()) notes.add("Written as lines/arcs/text: " + String.join(", ", exploded) + ".");
        if (fills) notes.add("Solid fills were written as outlines.");
        if (trueColor) notes.add("True colours are kept.");
        return new Result(w.sb.toString(), notes);
    }

    private static void table(W w, String name, String handle, int count) {
        w.g(0, "TABLE").g(2, name).g(5, handle).g(330, "0").g(100, "AcDbSymbolTable").g(70, count);
    }

    private static void ltype(W w, String h, String name, String desc) {
        w.g(0, "LTYPE").g(5, h).g(330, H_LTYPE_TABLE).g(100, "AcDbSymbolTableRecord").g(100, "AcDbLinetypeTableRecord")
                .g(2, name).g(70, 0).g(3, desc).g(72, 65).g(73, 0).n(40, 0);
    }

    private static void block(W w, String hb, String he, String owner, String name) {
        w.g(0, "BLOCK").g(5, hb).g(330, owner).g(100, "AcDbEntity").g(8, "0").g(100, "AcDbBlockBegin")
                .g(2, name).g(70, 0).n(10, 0).n(20, 0).n(30, 0).g(3, name).g(1, "");
        w.g(0, "ENDBLK").g(5, he).g(330, owner).g(100, "AcDbEntity").g(8, "0").g(100, "AcDbBlockEnd");
    }

    private static void head(W w, Drawing d, Entity e, String type) {
        w.g(0, type).g(5, w.h()).g(330, H_BR_MODEL).g(100, "AcDbEntity").g(8, e.layer);
        if (e.color != null) {
            int aci = Aci.fromArgb(e.color);
            w.g(62, aci);
            if ((Aci.toArgb(aci) & 0xFFFFFF) != (e.color & 0xFFFFFF)) w.g(420, e.color & 0xFFFFFF);
        }
        if (e.lineweight >= 0) w.g(370, lw(e.lineweight));
    }

    private static void text(W w, Drawing d, Entity e, Vec2 p, double h, double rot, String s) {
        head(w, d, e, "TEXT");
        w.g(100, "AcDbText").xy(10, p).n(40, h).g(1, s.replace("\n", " "));
        double deg = Math.toDegrees(com.mycad.core.geom.Geom.normAngle(rot));     // 0..360: negative angles do not survive DWG
        if (deg > 1e-10 && deg < 360 - 1e-10) w.n(50, deg);
        w.g(7, "Standard").g(100, "AcDbText");
    }
}

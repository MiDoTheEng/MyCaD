package com.mycad.core.cmd;

import com.mycad.core.edit.Edit;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Implementations of the interactive drawing and editing commands. */
final class Commands {
    private Commands() {}

    private static String fmt(double v) { return String.format(Locale.US, "%.4f", v); }

    private static void add(CommandProcessor p, String label, Entity... es) {
        List<Entity> l = new ArrayList<>();
        for (Entity e : es) l.add(p.drawing.onCurrentLayer(e));
        p.perform(new Edit.Add(label, l));
    }

    // ================================================================ LINE
    static final class LineCmd extends Cmd {
        private final List<Vec2> pts = new ArrayList<>();
        private int segments = 0;
        @Override public String name() { return "LINE"; }
        @Override public String prompt() {
            if (pts.isEmpty()) return "Specify first point:";
            return pts.size() >= 3 ? "Specify next point or [Close/Undo]:" : "Specify next point or [Undo]:";
        }
        @Override public void point(Vec2 pt) {
            if (!pts.isEmpty()) {
                Vec2 prev = pts.get(pts.size() - 1);
                if (prev.dist(pt) < Geom.EPS) { p.say("Zero-length segment ignored."); return; }
                add(p, "LINE", new Entities.Line(prev, pt));
                segments++;
            }
            pts.add(pt);
        }
        @Override public boolean option(String o) {
            if (o.equals("U") || o.equals("UNDO")) {
                if (segments > 0) { p.undo.undo(); segments--; pts.remove(pts.size() - 1); p.lastPoint = pts.get(pts.size() - 1); }
                else if (!pts.isEmpty()) pts.clear();
                return true;
            }
            if ((o.equals("C") || o.equals("CLOSE")) && pts.size() >= 3) {
                point(pts.get(0));
                finish();
                return true;
            }
            return false;
        }
        @Override public Vec2 base() { return pts.isEmpty() ? null : pts.get(pts.size() - 1); }
        @Override public void preview(Vec2 c, List<Entity> out) { if (base() != null) out.add(new Entities.Line(base(), c)); }
    }

    // ================================================================ PLINE
    static final class PlineCmd extends Cmd {
        private final List<Vec2> pts = new ArrayList<>();
        @Override public String name() { return "PLINE"; }
        @Override public String prompt() {
            return pts.isEmpty() ? "Specify start point:" : "Specify next point or [Close/Undo], Enter to finish:";
        }
        @Override public void point(Vec2 pt) {
            if (!pts.isEmpty() && pts.get(pts.size() - 1).dist(pt) < Geom.EPS) return;
            pts.add(pt);
        }
        @Override public boolean option(String o) {
            if (o.equals("U") || o.equals("UNDO")) { if (!pts.isEmpty()) pts.remove(pts.size() - 1); return true; }
            if ((o.equals("C") || o.equals("CLOSE")) && pts.size() >= 3) { create(true); return true; }
            return false;
        }
        @Override public void enter() { create(false); }
        @Override public void cancel() { create(false); }
        private void create(boolean closed) {
            if (pts.size() >= 2) add(p, "PLINE", new Entities.Polyline(pts, closed));
            finish();
        }
        @Override public Vec2 base() { return pts.isEmpty() ? null : pts.get(pts.size() - 1); }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (pts.isEmpty()) return;
            List<Vec2> l = new ArrayList<>(pts);
            l.add(c);
            out.add(new Entities.Polyline(l, false));
        }
    }

    // =============================================================== CIRCLE
    static final class CircleCmd extends Cmd {
        private Vec2 center;
        private boolean diameter;
        @Override public String name() { return "CIRCLE"; }
        @Override public String prompt() {
            if (center == null) return "Specify center point:";
            return diameter ? "Specify diameter:" : "Specify radius or [Diameter]:";
        }
        @Override public void point(Vec2 pt) {
            if (center == null) { center = pt; return; }
            make(center.dist(pt) * (diameter ? 0.5 : 1));
        }
        @Override public boolean number(double v) {
            if (center == null) return false;
            if (v <= 0) { p.say("Value must be positive."); return true; }
            make(diameter ? v / 2 : v);
            return true;
        }
        @Override public boolean option(String o) {
            if (center != null && (o.equals("D") || o.equals("DIAMETER"))) { diameter = true; return true; }
            return false;
        }
        private void make(double r) {
            if (r < Geom.EPS) { p.say("Radius must be greater than zero."); return; }
            add(p, "CIRCLE", new Entities.Circle(center, r));
            finish();
        }
        @Override public Vec2 base() { return center; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (center != null) {
                double r = center.dist(c) * (diameter ? 0.5 : 1);
                if (r > Geom.EPS) out.add(new Entities.Circle(center, r));
                out.add(new Entities.Line(center, c));
            }
        }
    }

    // ================================================================== ARC
    /** Three-point arc. */
    static final class ArcCmd extends Cmd {
        private Vec2 p1, p2;
        @Override public String name() { return "ARC"; }
        @Override public String prompt() {
            if (p1 == null) return "Specify start point:";
            if (p2 == null) return "Specify second point:";
            return "Specify end point:";
        }
        static Entities.Arc build(Vec2 a, Vec2 b, Vec2 c) {
            double[] k = Geom.circleFrom3(a, b, c);
            if (k == null) return null;
            Vec2 ctr = new Vec2(k[0], k[1]);
            boolean ccw = b.sub(a).cross(c.sub(b)) > 0;
            double sa = ctr.angleTo(a), ea = ctr.angleTo(c);
            return ccw ? new Entities.Arc(ctr, k[2], sa, ea) : new Entities.Arc(ctr, k[2], ea, sa);
        }
        @Override public void point(Vec2 pt) {
            if (p1 == null) { p1 = pt; return; }
            if (p2 == null) { p2 = pt; return; }
            Entities.Arc a = build(p1, p2, pt);
            if (a == null) { p.say("The three points are collinear."); return; }
            add(p, "ARC", a);
            finish();
        }
        @Override public Vec2 base() { return p2 != null ? p2 : p1; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (p1 != null && p2 == null) out.add(new Entities.Line(p1, c));
            if (p2 != null) { Entities.Arc a = build(p1, p2, c); if (a != null) out.add(a); }
        }
    }

    // ============================================================ RECTANGLE
    static final class RectCmd extends Cmd {
        private Vec2 c1;
        @Override public String name() { return "RECTANGLE"; }
        @Override public String prompt() { return c1 == null ? "Specify first corner:" : "Specify other corner (e.g. @600,300):"; }
        static Entities.Polyline rect(Vec2 a, Vec2 b) {
            List<Vec2> l = new ArrayList<>(4);
            l.add(a); l.add(new Vec2(b.x, a.y)); l.add(b); l.add(new Vec2(a.x, b.y));
            return new Entities.Polyline(l, true);
        }
        @Override public void point(Vec2 pt) {
            if (c1 == null) { c1 = pt; return; }
            if (Math.abs(pt.x - c1.x) < Geom.EPS || Math.abs(pt.y - c1.y) < Geom.EPS) { p.say("Rectangle has zero width or height."); return; }
            add(p, "RECTANGLE", rect(c1, pt));
            finish();
        }
        @Override public Vec2 base() { return c1; }
        @Override public void preview(Vec2 c, List<Entity> out) { if (c1 != null) out.add(rect(c1, c)); }
    }

    // ============================================================== POLYGON
    static final class PolygonCmd extends Cmd {
        private int sides = 0;
        private Vec2 center;
        @Override public String name() { return "POLYGON"; }
        @Override public String prompt() {
            if (sides == 0) return "Enter number of sides <4>:";
            if (center == null) return "Specify center of polygon:";
            return "Specify radius of circle (inscribed):";
        }
        static Entities.Polyline poly(Vec2 c, int n, double r, double rot) {
            List<Vec2> l = new ArrayList<>(n);
            for (int i = 0; i < n; i++) l.add(c.add(Vec2.polar(r, rot + i * Geom.TWO_PI / n)));
            return new Entities.Polyline(l, true);
        }
        @Override public boolean number(double v) {
            if (sides == 0) {
                int n = (int) Math.round(v);
                if (n < 3 || n > 1024) { p.say("Number of sides must be between 3 and 1024."); return true; }
                sides = n;
                return true;
            }
            if (center != null) {
                if (v <= 0) { p.say("Radius must be positive."); return true; }
                add(p, "POLYGON", poly(center, sides, v, Math.PI / 2));
                finish();
                return true;
            }
            return false;
        }
        @Override public void enter() { if (sides == 0) sides = 4; else finish(); }
        @Override public void point(Vec2 pt) {
            if (sides == 0) sides = 4;
            if (center == null) { center = pt; return; }
            double r = center.dist(pt);
            if (r < Geom.EPS) return;
            add(p, "POLYGON", poly(center, sides, r, center.angleTo(pt)));
            finish();
        }
        @Override public Vec2 base() { return center; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (center != null && center.dist(c) > Geom.EPS) out.add(poly(center, sides, center.dist(c), center.angleTo(c)));
        }
    }

    // ================================================================ POINT
    static final class PointCmd extends Cmd {
        @Override public String name() { return "POINT"; }
        @Override public String prompt() { return "Specify a point (Enter to finish):"; }
        @Override public void point(Vec2 pt) { add(p, "POINT", new Entities.Point(pt)); }
    }

    // ================================================================= TEXT
    static final class TextCmd extends Cmd {
        private Vec2 at;
        private int stage = 0; // 0 point, 1 height, 2 rotation, 3 text
        private double height, rotation;
        @Override public String name() { return "TEXT"; }
        @Override public String prompt() {
            switch (stage) {
                case 0: return "Specify start point of text:";
                case 1: return "Specify height <" + fmt(p.textHeight) + ">:";
                case 2: return "Specify rotation angle <0>:";
                default: return "Enter text:";
            }
        }
        @Override public void point(Vec2 pt) {
            if (stage == 0) { at = pt; stage = 1; }
            else if (stage == 1) { setHeight(at.dist(pt)); }
            else if (stage == 2) { rotation = at.angleTo(pt); stage = 3; }
        }
        private void setHeight(double h) {
            if (h <= 0) { p.say("Height must be positive."); return; }
            height = h; p.textHeight = h; stage = 2;
        }
        @Override public boolean number(double v) {
            if (stage == 1) { setHeight(v); return true; }
            if (stage == 2) { rotation = Math.toRadians(v); stage = 3; return true; }
            return false;
        }
        @Override public void enter() {
            if (stage == 1) { height = p.textHeight; stage = 2; }
            else if (stage == 2) { rotation = 0; stage = 3; }
            else finish();
        }
        @Override public boolean wantsRawText() { return stage == 3; }
        @Override public void rawText(String s) {
            add(p, "TEXT", new Entities.Text(at, height, rotation, s));
            // next line below, like DTEXT
            at = at.add(Vec2.polar(height * 1.6, rotation - Math.PI / 2));
        }
        @Override public Vec2 base() { return at; }
    }

    // ===================================================== selection based
    /** Base for commands that operate on a selection set (pick-first or pick-after). */
    abstract static class SelCmd extends Cmd {
        protected List<Entity> sel = Collections.emptyList();
        private boolean selecting;
        @Override public void start(CommandProcessor proc) {
            super.start(proc);
            if (proc.selected().isEmpty()) selecting = true;
            else begin();
        }
        private void begin() {
            sel = p.selected();
            selecting = false;
            p.say(sel.size() + " object(s) found.");
            onSelected();
        }
        protected void onSelected() {}
        @Override public boolean selecting() { return selecting; }
        @Override public String prompt() { return selecting ? "Select objects (Enter when done):" : stagePrompt(); }
        protected abstract String stagePrompt();
        @Override public void enter() {
            if (selecting) {
                if (p.selected().isEmpty()) { finish(); return; }
                begin();
                return;
            }
            stageEnter();
        }
        protected void stageEnter() { finish(); }
        @Override protected void finish() {
            super.finish();
            if (p != null) p.selection.clear();
        }
        /** Copies of the selection transformed by t (for previews and COPY). */
        protected List<Entity> transformed(Transform t, int limit) {
            List<Entity> l = new ArrayList<>();
            for (Entity e : sel) {
                if (l.size() >= limit) break;
                Entity c = e.snapshot();
                c.transform(t);
                l.add(c);
            }
            return l;
        }
        protected void applyModify(String label, Transform t) {
            List<Entity> after = transformed(t, Integer.MAX_VALUE);
            p.perform(new Edit.Modify(label, sel, after));
            // refresh references to the new objects so a following step sees them
            List<Entity> fresh = new ArrayList<>();
            for (Entity e : after) fresh.add(p.drawing.get(e.id()));
            sel = fresh;
        }
        protected void applyCopy(String label, Transform t) {
            List<Entity> l = new ArrayList<>();
            for (Entity e : sel) { Entity c = e.copy(); c.transform(t); l.add(c); }
            p.perform(new Edit.Add(label, l));
        }
    }

    // ======================================================== MOVE / COPY
    static class MoveCmd extends SelCmd {
        protected Vec2 basePt;
        @Override public String name() { return "MOVE"; }
        @Override protected String stagePrompt() { return basePt == null ? "Specify base point:" : "Specify second point:"; }
        @Override public void point(Vec2 pt) {
            if (basePt == null) { basePt = pt; return; }
            act(Transform.translate(pt.sub(basePt)));
        }
        protected void act(Transform t) { applyModify("MOVE", t); finish(); }
        @Override public Vec2 base() { return basePt; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (basePt == null) return;
            out.add(new Entities.Line(basePt, c));
            out.addAll(transformed(Transform.translate(c.sub(basePt)), 300));
        }
    }

    static final class CopyCmd extends MoveCmd {
        private int copies = 0;
        @Override public String name() { return "COPY"; }
        @Override protected String stagePrompt() {
            return basePt == null ? "Specify base point:" : "Specify second point (Enter to finish):";
        }
        @Override protected void act(Transform t) { applyCopy("COPY", t); copies++; }
        @Override protected void finish() { if (copies > 0 && p != null) p.say(copies + " copies made."); super.finish(); }
    }

    // ================================================================ ROTATE
    static final class RotateCmd extends SelCmd {
        private Vec2 basePt;
        @Override public String name() { return "ROTATE"; }
        @Override protected String stagePrompt() { return basePt == null ? "Specify base point:" : "Specify rotation angle (degrees) or pick a point:"; }
        @Override public void point(Vec2 pt) {
            if (basePt == null) { basePt = pt; return; }
            rotate(basePt.angleTo(pt));
        }
        @Override public boolean number(double v) {
            if (basePt == null) return false;
            rotate(Math.toRadians(v));
            return true;
        }
        private void rotate(double a) { applyModify("ROTATE", Transform.rotate(basePt, a)); finish(); }
        @Override public Vec2 base() { return basePt; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (basePt == null || basePt.dist(c) < Geom.EPS) return;
            out.add(new Entities.Line(basePt, c));
            out.addAll(transformed(Transform.rotate(basePt, basePt.angleTo(c)), 300));
        }
    }

    // ================================================================= SCALE
    static final class ScaleCmd extends SelCmd {
        private Vec2 basePt;
        @Override public String name() { return "SCALE"; }
        @Override protected String stagePrompt() { return basePt == null ? "Specify base point:" : "Specify scale factor:"; }
        @Override public void point(Vec2 pt) {
            if (basePt == null) { basePt = pt; return; }
            scale(basePt.dist(pt));
        }
        @Override public boolean number(double v) {
            if (basePt == null) return false;
            scale(v);
            return true;
        }
        private void scale(double k) {
            if (k <= Geom.EPS) { p.say("Scale factor must be positive."); return; }
            applyModify("SCALE", Transform.scale(basePt, k));
            finish();
        }
        @Override public Vec2 base() { return basePt; }
    }

    // ================================================================ MIRROR
    static final class MirrorCmd extends SelCmd {
        private Vec2 a, b;
        @Override public String name() { return "MIRROR"; }
        @Override protected String stagePrompt() {
            if (a == null) return "Specify first point of mirror line:";
            if (b == null) return "Specify second point of mirror line:";
            return "Erase source objects? [Yes/No] <No>:";
        }
        @Override public void point(Vec2 pt) {
            if (a == null) { a = pt; return; }
            if (b == null && pt.dist(a) > Geom.EPS) b = pt;
        }
        @Override public boolean option(String o) {
            if (b == null) return false;
            if (o.startsWith("Y")) { applyModify("MIRROR", Transform.mirror(a, b)); finish(); return true; }
            if (o.startsWith("N")) { applyCopy("MIRROR", Transform.mirror(a, b)); finish(); return true; }
            return false;
        }
        @Override protected void stageEnter() {
            if (b != null) applyCopy("MIRROR", Transform.mirror(a, b));
            finish();
        }
        @Override public Vec2 base() { return b == null ? a : null; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (a != null && b == null && a.dist(c) > Geom.EPS) {
                out.add(new Entities.Line(a, c));
                out.addAll(transformed(Transform.mirror(a, c), 300));
            }
        }
    }

    // ================================================================= ERASE
    static final class EraseCmd extends SelCmd {
        @Override public String name() { return "ERASE"; }
        @Override protected String stagePrompt() { return ""; }
        @Override protected void onSelected() {
            p.perform(new Edit.Remove("ERASE", sel));
            p.say(sel.size() + " erased.");
            finish();
        }
        @Override public void point(Vec2 pt) {}
    }

    // ================================================================== DIST
    static final class DistCmd extends Cmd {
        private Vec2 a;
        @Override public String name() { return "DIST"; }
        @Override public String prompt() { return a == null ? "Specify first point:" : "Specify second point:"; }
        @Override public void point(Vec2 pt) {
            if (a == null) { a = pt; return; }
            Vec2 d = pt.sub(a);
            String u = p.drawing.units.symbol;
            p.say("Distance = " + fmt(d.length()) + " " + u + ",  Angle = " + fmt(Math.toDegrees(Geom.normAngle(d.angle()))) + "°");
            p.say("Delta X = " + fmt(d.x) + ",  Delta Y = " + fmt(d.y));
            finish();
        }
        @Override public Vec2 base() { return a; }
        @Override public void preview(Vec2 c, List<Entity> out) { if (a != null) out.add(new Entities.Line(a, c)); }
    }
}

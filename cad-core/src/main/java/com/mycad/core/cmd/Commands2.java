package com.mycad.core.cmd;

import com.mycad.core.edit.Edit;
import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Modify commands (OFFSET, TRIM, EXTEND, FILLET, CHAMFER, BREAK, JOIN, EXPLODE, STRETCH, ARRAY) and dimensions. */
final class Commands2 {
    private Commands2() {}

    private static String fmt(double v) { return String.format(Locale.US, "%.4f", v); }

    private static void replace(CommandProcessor p, String label, Entity old, List<Entity> pieces) {
        List<Edit> ed = new ArrayList<>();
        ed.add(new Edit.Remove(label, Collections.singletonList(old)));
        if (!pieces.isEmpty()) ed.add(new Edit.Add(label, pieces));
        p.perform(new Edit.Group(label, ed));
    }

    // ================================================================ OFFSET
    static final class OffsetCmd extends Cmd {
        private int stage;          // 0 distance, 1 pick object, 2 side
        private Entity target;
        @Override public String name() { return "OFFSET"; }
        @Override public void start(CommandProcessor proc) { super.start(proc); }
        @Override public String prompt() {
            if (stage == 0) return "Specify offset distance" + (Double.isNaN(p.offsetDist) ? ":" : " <" + fmt(p.offsetDist) + ">:");
            if (stage == 1) return "Select object to offset (Enter to finish):";
            return "Specify point on side to offset:";
        }
        @Override public boolean picksObjects() { return stage == 1; }
        @Override public boolean number(double v) {
            if (stage != 0) return false;
            if (v <= 0) { p.say("Distance must be positive."); return true; }
            p.offsetDist = v; stage = 1; return true;
        }
        @Override public void enter() {
            if (stage == 0 && !Double.isNaN(p.offsetDist)) stage = 1;
            else finish();
        }
        @Override public void point(Vec2 pt) {
            if (stage == 0) { p.say("Type the offset distance first."); return; }
            if (stage == 1) {
                Entity e = p.pick(pt, p.pickTol);
                if (e == null) { p.say("No object found."); return; }
                if (Ops.offset(e, p.offsetDist, pt) == null && !(e instanceof Entities.Line)) { p.say("Cannot offset " + e.type() + "."); return; }
                target = e; stage = 2; return;
            }
            Entity r = Ops.offset(target, p.offsetDist, pt);
            if (r == null) { p.say("Cannot offset to that side (radius would be zero or negative)."); }
            else p.perform(new Edit.Add("OFFSET", Collections.singletonList(r)));
            target = null; stage = 1;
        }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (stage == 2 && target != null) { Entity r = Ops.offset(target, p.offsetDist, c); if (r != null) out.add(r); }
        }
    }

    // ================================================================ TRIM / EXTEND
    static final class TrimCmd extends Cmd {
        @Override public String name() { return "TRIM"; }
        @Override public String prompt() { return "Select the part to trim (all objects are cutting edges; Enter to finish):"; }
        @Override public boolean picksObjects() { return true; }
        @Override public void point(Vec2 pt) {
            Entity e = p.pick(pt, p.pickTol);
            if (e == null) { p.say("No object found."); return; }
            List<Entity> r = Ops.trim(p.drawing, e, pt);
            if (r == null) { p.say(e.type() + " cannot be trimmed here (no cutting edges on both sides)."); return; }
            replace(p, "TRIM", e, r);
            if (r.isEmpty()) p.say("Object had no cutting edges and was deleted.");
        }
    }

    static final class ExtendCmd extends Cmd {
        @Override public String name() { return "EXTEND"; }
        @Override public String prompt() { return "Select the end to extend (all objects are boundaries; Enter to finish):"; }
        @Override public boolean picksObjects() { return true; }
        @Override public void point(Vec2 pt) {
            Entity e = p.pick(pt, p.pickTol);
            if (e == null) { p.say("No object found."); return; }
            Entity r = Ops.extend(p.drawing, e, pt);
            if (r == null) { p.say("No boundary found in that direction."); return; }
            p.perform(new Edit.Modify("EXTEND", Collections.singletonList(e), Collections.singletonList(r)));
        }
    }

    // ================================================================ FILLET / CHAMFER
    abstract static class CornerCmd extends Cmd {
        protected Entities.Line first;
        protected Vec2 firstPick;
        protected int setting;      // 0 none, 1 radius/dist1, 2 dist2
        @Override public boolean picksObjects() { return setting == 0; }
        protected abstract Ops.Corner make(Entities.Line l1, Vec2 p1, Entities.Line l2, Vec2 p2);
        @Override public void point(Vec2 pt) {
            if (setting != 0) return;
            Entity e = p.pick(pt, p.pickTol);
            if (!(e instanceof Entities.Line)) { p.say(e == null ? "No object found." : name() + " works on lines for now."); return; }
            if (first == null) { first = (Entities.Line) e; firstPick = pt; return; }
            if (e.id() == first.id()) { p.say("Pick a different line."); return; }
            Entities.Line second = (Entities.Line) e;
            Ops.Corner c = make(first, firstPick, second, pt);
            if (c == null) { p.say("The lines are parallel."); first = null; return; }
            Entities.Line s1 = (Entities.Line) first.snapshot(), s2 = (Entities.Line) second.snapshot();
            s1.a = c.l1.a; s1.b = c.l1.b; s2.a = c.l2.a; s2.b = c.l2.b;
            List<Edit> ed = new ArrayList<>();
            List<Entity> before = new ArrayList<>(); before.add(first); before.add(second);
            List<Entity> after = new ArrayList<>(); after.add(s1); after.add(s2);
            ed.add(new Edit.Modify(name(), before, after));
            if (c.join != null) ed.add(new Edit.Add(name(), Collections.singletonList(c.join)));
            p.perform(new Edit.Group(name(), ed));
            finish();
        }
    }

    static final class FilletCmd extends CornerCmd {
        @Override public String name() { return "FILLET"; }
        @Override public String prompt() {
            if (setting == 1) return "Specify fillet radius <" + fmt(p.filletRadius) + ">:";
            return first == null ? "Select first line or [Radius] (radius = " + fmt(p.filletRadius) + "):" : "Select second line:";
        }
        @Override public boolean option(String o) {
            if (first == null && (o.equals("R") || o.equals("RADIUS"))) { setting = 1; return true; }
            return false;
        }
        @Override public boolean number(double v) {
            if (setting != 1) return false;
            if (v < 0) { p.say("Radius cannot be negative."); return true; }
            p.filletRadius = v; setting = 0; return true;
        }
        @Override public void enter() { if (setting == 1) setting = 0; else finish(); }
        @Override protected Ops.Corner make(Entities.Line l1, Vec2 p1, Entities.Line l2, Vec2 p2) { return Ops.fillet(l1, p1, l2, p2, p.filletRadius); }
    }

    static final class ChamferCmd extends CornerCmd {
        @Override public String name() { return "CHAMFER"; }
        @Override public String prompt() {
            if (setting == 1) return "Specify first chamfer distance <" + fmt(p.chamferD1) + ">:";
            if (setting == 2) return "Specify second chamfer distance <" + fmt(p.chamferD2) + ">:";
            return first == null ? "Select first line or [Distance] (" + fmt(p.chamferD1) + ", " + fmt(p.chamferD2) + "):" : "Select second line:";
        }
        @Override public boolean option(String o) {
            if (first == null && (o.equals("D") || o.equals("DISTANCE"))) { setting = 1; return true; }
            return false;
        }
        @Override public boolean number(double v) {
            if (setting == 0) return false;
            if (v < 0) { p.say("Distance cannot be negative."); return true; }
            if (setting == 1) { p.chamferD1 = v; p.chamferD2 = v; setting = 2; } else { p.chamferD2 = v; setting = 0; }
            return true;
        }
        @Override public void enter() { if (setting == 1) setting = 2; else if (setting == 2) setting = 0; else finish(); }
        @Override protected Ops.Corner make(Entities.Line l1, Vec2 p1, Entities.Line l2, Vec2 p2) { return Ops.chamfer(l1, p1, l2, p2, p.chamferD1, p.chamferD2); }
    }

    // ================================================================ BREAK
    static final class BreakCmd extends Cmd {
        private Entity target;
        private Vec2 first;
        @Override public String name() { return "BREAK"; }
        @Override public String prompt() { return target == null ? "Select object (the pick point is the first break point):" : "Specify second break point (@ = same point):"; }
        @Override public boolean picksObjects() { return target == null; }
        @Override public void point(Vec2 pt) {
            if (target == null) {
                Entity e = p.pick(pt, p.pickTol);
                if (e == null) { p.say("No object found."); return; }
                target = e; first = e.prims().isEmpty() ? pt : nearestOn(e, pt);
                return;
            }
            List<Entity> r = Ops.breakAt(target, first, nearestOn(target, pt));
            if (r == null) { p.say("Cannot break " + target.type() + " there (a closed object needs two different points)."); finish(); return; }
            replace(p, "BREAK", target, r);
            finish();
        }
        private static Vec2 nearestOn(Entity e, Vec2 q) {
            Vec2 best = q; double bd = Double.POSITIVE_INFINITY;
            for (com.mycad.core.geom.Prim pr : e.prims()) { Vec2 n = pr.nearest(q); double d = n.dist(q); if (d < bd) { bd = d; best = n; } }
            return best;
        }
        @Override public Vec2 base() { return first; }
    }

    // ================================================================ JOIN / EXPLODE
    static final class JoinCmd extends Commands.SelCmd {
        @Override public String name() { return "JOIN"; }
        @Override protected String stagePrompt() { return ""; }
        @Override protected void onSelected() {
            List<Entity> src = new ArrayList<>();
            for (Entity e : sel) if (e instanceof Entities.Line || (e instanceof Entities.Polyline && !((Entities.Polyline) e).closed)) src.add(e);
            BBox b = new BBox();
            for (Entity e : src) b.add(e.bounds());
            double tol = Math.max(1e-9, 1e-7 * Math.max(b.width(), b.height()));
            List<Entity> joined = Ops.join(src, tol);
            if (src.size() < 2 || joined.size() == src.size()) { p.say("Nothing to join (select lines/polylines that touch end to end)."); finish(); return; }
            List<Edit> ed = new ArrayList<>();
            ed.add(new Edit.Remove("JOIN", src));
            ed.add(new Edit.Add("JOIN", joined));
            p.perform(new Edit.Group("JOIN", ed));
            p.say(src.size() + " objects joined into " + joined.size() + ".");
            finish();
        }
        @Override public void point(Vec2 pt) {}
    }

    static final class ExplodeCmd extends Commands.SelCmd {
        @Override public String name() { return "EXPLODE"; }
        @Override protected String stagePrompt() { return ""; }
        @Override protected void onSelected() {
            List<Edit> ed = new ArrayList<>();
            int n = 0;
            for (Entity e : sel) {
                List<Entity> parts = Ops.explode(e);
                if (parts == null) continue;
                ed.add(new Edit.Remove("EXPLODE", Collections.singletonList(e)));
                ed.add(new Edit.Add("EXPLODE", parts));
                n++;
            }
            if (n == 0) p.say("Nothing to explode.");
            else { p.perform(new Edit.Group("EXPLODE", ed)); p.say(n + " object(s) exploded."); }
            finish();
        }
        @Override public void point(Vec2 pt) {}
    }

    // ================================================================ STRETCH
    static final class StretchCmd extends Cmd {
        private Vec2 c1, c2, basePt;
        @Override public String name() { return "STRETCH"; }
        @Override public String prompt() {
            if (c1 == null) return "Crossing window — specify first corner:";
            if (c2 == null) return "Specify opposite corner:";
            if (basePt == null) return "Specify base point:";
            return "Specify second point:";
        }
        @Override public void point(Vec2 pt) {
            if (c1 == null) { c1 = pt; return; }
            if (c2 == null) { c2 = pt; return; }
            if (basePt == null) { basePt = pt; return; }
            List<Entity> before = new ArrayList<>(), after = new ArrayList<>();
            stretched(pt.sub(basePt), before, after);
            if (before.isEmpty()) p.say("No objects in the window.");
            else { p.perform(new Edit.Modify("STRETCH", before, after)); p.say(before.size() + " object(s) stretched."); }
            finish();
        }
        private static boolean movableGrip(Entity e, int i) {
            if (e instanceof Entities.Line) return i < 2;
            if (e instanceof Entities.Circle) return i == 0;
            if (e instanceof Entities.Arc) return i == 3;
            return true;
        }
        private void stretched(Vec2 delta, List<Entity> before, List<Entity> after) {
            BBox w = BBox.of(c1, c2);
            for (Entity e : p.drawing.query(w)) {
                if (!p.drawing.isEditable(e)) continue;
                Entity s = e.snapshot();
                if (w.contains(e.bounds())) s.transform(Transform.translate(delta));
                else {
                    List<Vec2> g = e.grips();
                    boolean any = false;
                    for (int i = 0; i < g.size(); i++) if (movableGrip(e, i) && w.contains(g.get(i))) { s.moveGrip(i, g.get(i).add(delta)); any = true; }
                    if (!any) continue;
                }
                before.add(e); after.add(s);
            }
        }
        @Override public Vec2 base() { return c2 == null ? c1 : basePt; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (c1 != null && c2 == null) out.add(Commands.RectCmd.rect(c1, c));
            if (basePt != null) {
                List<Entity> b = new ArrayList<>(), a = new ArrayList<>();
                stretched(c.sub(basePt), b, a);
                out.addAll(a.subList(0, Math.min(300, a.size())));
            }
        }
    }

    // ================================================================ ARRAY
    static final class ArrayRectCmd extends Commands.SelCmd {
        private int stage, rows, cols;
        private double dr;
        @Override public String name() { return "ARRAYRECT"; }
        @Override protected String stagePrompt() {
            switch (stage) {
                case 0: return "Number of rows (↑):";
                case 1: return "Number of columns (→):";
                case 2: return "Distance between rows (negative = downwards):";
                default: return "Distance between columns (negative = to the left):";
            }
        }
        @Override public boolean number(double v) {
            if (selecting()) return false;
            switch (stage) {
                case 0: case 1: {
                    int n = (int) Math.round(v);
                    if (n < 1 || n > 1000) { p.say("Enter 1 to 1000."); return true; }
                    if (stage == 0) rows = n; else cols = n;
                    stage++;
                    if (stage == 2 && rows == 1) { dr = 0; stage = 3; }
                    if (stage == 3 && cols == 1) make(0);
                    return true;
                }
                case 2: dr = v; stage = 3; if (cols == 1) make(0); return true;
                default: make(v); return true;
            }
        }
        private void make(double dc) {
            List<Entity> l = new ArrayList<>();
            for (int r = 0; r < rows; r++) for (int c = 0; c < cols; c++) {
                if (r == 0 && c == 0) continue;
                Transform t = Transform.translate(c * dc, r * dr);
                for (Entity e : sel) { Entity k = e.copy(); k.transform(t); l.add(k); }
            }
            if (!l.isEmpty()) p.perform(new Edit.Add("ARRAY", l));
            p.say(rows + " × " + cols + " array created.");
            finish();
        }
        @Override public void point(Vec2 pt) {}
    }

    static final class ArrayPolarCmd extends Commands.SelCmd {
        private Vec2 center;
        private int stage, items;
        @Override public String name() { return "ARRAYPOLAR"; }
        @Override protected String stagePrompt() {
            if (center == null) return "Specify center point of array:";
            return stage == 0 ? "Number of items (including the original):" : "Angle to fill (+ = counter-clockwise) <360>:";
        }
        @Override public void point(Vec2 pt) { if (center == null) center = pt; }
        @Override public boolean number(double v) {
            if (center == null || selecting()) return false;
            if (stage == 0) {
                int n = (int) Math.round(v);
                if (n < 2 || n > 1000) { p.say("Enter 2 to 1000."); return true; }
                items = n; stage = 1; return true;
            }
            make(v);
            return true;
        }
        @Override protected void stageEnter() { if (stage == 1) make(360); else finish(); }
        private void make(double fillDeg) {
            boolean full = Math.abs(Math.abs(fillDeg) - 360) < 1e-9;
            double step = Math.toRadians(fillDeg) / (full ? items : items - 1);
            List<Entity> l = new ArrayList<>();
            for (int k = 1; k < items; k++) {
                Transform t = Transform.rotate(center, step * k);
                for (Entity e : sel) { Entity c = e.copy(); c.transform(t); l.add(c); }
            }
            p.perform(new Edit.Add("ARRAY", l));
            p.say(items + " items arrayed.");
            finish();
        }
        @Override public Vec2 base() { return center; }
    }

    // ================================================================ DIMENSIONS
    static final class DimCmd extends Cmd {
        private final boolean aligned;
        private Vec2 a, b;
        DimCmd(boolean aligned) { this.aligned = aligned; }
        @Override public String name() { return aligned ? "DIMALIGNED" : "DIMLINEAR"; }
        @Override public String prompt() {
            if (a == null) return "Specify first extension line origin:";
            if (b == null) return "Specify second extension line origin:";
            return "Specify dimension line location:";
        }
        Entities.Dim build(Vec2 loc) {
            double ang = 0;
            Entities.Dim.Kind k = aligned ? Entities.Dim.Kind.ALIGNED : Entities.Dim.Kind.LINEAR;
            if (!aligned) {
                double outY = Math.max(loc.y - Math.max(a.y, b.y), Math.min(a.y, b.y) - loc.y);
                double outX = Math.max(loc.x - Math.max(a.x, b.x), Math.min(a.x, b.x) - loc.x);
                ang = outY >= outX ? 0 : Math.PI / 2;
            }
            return new Entities.Dim(k, a, b, loc, ang, p.dimHeight(), p.dimDecimals());
        }
        @Override public void point(Vec2 pt) {
            if (a == null) { a = pt; return; }
            if (b == null) { if (pt.dist(a) > Geom.EPS) b = pt; return; }
            Entities.Dim d = build(pt);
            p.perform(new Edit.Add(name(), Collections.singletonList(p.drawing.onCurrentLayer(d))));
            p.say("Dimension = " + d.text());
            finish();
        }
        @Override public Vec2 base() { return b == null ? a : null; }
        @Override public void preview(Vec2 c, List<Entity> out) {
            if (a != null && b == null) out.add(new Entities.Line(a, c));
            if (b != null) out.add(build(c));
        }
    }

    static final class DimRadialCmd extends Cmd {
        private final boolean diameter;
        private Vec2 center;
        private double r;
        DimRadialCmd(boolean diameter) { this.diameter = diameter; }
        @Override public String name() { return diameter ? "DIMDIAMETER" : "DIMRADIUS"; }
        @Override public String prompt() { return center == null ? "Select arc or circle:" : "Specify dimension text location:"; }
        @Override public boolean picksObjects() { return center == null; }
        Entities.Dim build(Vec2 loc) {
            Vec2 u = loc.sub(center);
            if (u.length() < Geom.EPS) u = new Vec2(1, 0);
            Vec2 onCurve = center.add(u.normalized().mul(r));
            return new Entities.Dim(diameter ? Entities.Dim.Kind.DIAMETER : Entities.Dim.Kind.RADIUS, center, onCurve, loc, 0, p.dimHeight(), p.dimDecimals());
        }
        @Override public void point(Vec2 pt) {
            if (center == null) {
                Entity e = p.pick(pt, p.pickTol);
                if (e instanceof Entities.Circle) { center = ((Entities.Circle) e).c; r = ((Entities.Circle) e).r; }
                else if (e instanceof Entities.Arc) { center = ((Entities.Arc) e).c; r = ((Entities.Arc) e).r; }
                else p.say(e == null ? "No object found." : "Select an arc or a circle.");
                return;
            }
            Entities.Dim d = build(pt);
            p.perform(new Edit.Add(name(), Collections.singletonList(p.drawing.onCurrentLayer(d))));
            p.say("Dimension = " + d.text());
            finish();
        }
        @Override public void preview(Vec2 c, List<Entity> out) { if (center != null) out.add(build(c)); }
    }
}

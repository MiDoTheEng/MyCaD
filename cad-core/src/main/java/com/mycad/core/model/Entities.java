package com.mycad.core.model;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;
import com.mycad.core.snap.SnapType;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** The concrete entity types of the CAD model. */
public final class Entities {
    private Entities() {}

    // ------------------------------------------------------------------ LINE
    public static final class Line extends Entity {
        public Vec2 a, b;
        public Line(Vec2 a, Vec2 b) { this.a = a; this.b = b; }
        @Override public String type() { return "LINE"; }
        @Override public BBox bounds() { return BBox.of(a, b); }
        @Override public List<Prim> prims() { return Collections.<Prim>singletonList(new Prim.Seg(a, b)); }
        @Override public void keyPoints(List<KeyPoint> out) {
            out.add(new KeyPoint(a, SnapType.ENDPOINT));
            out.add(new KeyPoint(b, SnapType.ENDPOINT));
            out.add(new KeyPoint(a.mid(b), SnapType.MIDPOINT));
        }
        @Override public void transform(Transform t) { a = t.apply(a); b = t.apply(b); }
        @Override protected Entity newCopy() { return new Line(a, b); }
        @Override public List<Vec2> grips() { List<Vec2> l = new ArrayList<>(3); l.add(a); l.add(b); l.add(a.mid(b)); return l; }
        @Override public void moveGrip(int i, Vec2 to) {
            if (i == 0) a = to; else if (i == 1) b = to; else super.moveGrip(i, to);
        }
        public double angle() { return a.angleTo(b); }
    }

    // -------------------------------------------------------------- POLYLINE
    public static final class Polyline extends Entity {
        public final List<Vec2> pts;
        public boolean closed;
        /** Solid fill (imported DWF fills, solids). Rendered filled; outline still used for snapping. */
        public boolean filled;
        public Polyline(List<Vec2> pts, boolean closed) { this.pts = new ArrayList<>(pts); this.closed = closed; }
        @Override public String type() { return "POLYLINE"; }
        @Override public BBox bounds() { BBox b = new BBox(); for (Vec2 p : pts) b.add(p); return b; }
        @Override public List<Prim> prims() {
            List<Prim> l = new ArrayList<>();
            for (int i = 0; i + 1 < pts.size(); i++) l.add(new Prim.Seg(pts.get(i), pts.get(i + 1)));
            if (closed && pts.size() > 2) l.add(new Prim.Seg(pts.get(pts.size() - 1), pts.get(0)));
            return l;
        }
        @Override public void keyPoints(List<KeyPoint> out) {
            for (Vec2 p : pts) out.add(new KeyPoint(p, SnapType.ENDPOINT));
            for (Prim p : prims()) {
                Prim.Seg s = (Prim.Seg) p;
                out.add(new KeyPoint(s.a.mid(s.b), SnapType.MIDPOINT));
            }
        }
        @Override public void transform(Transform t) { for (int i = 0; i < pts.size(); i++) pts.set(i, t.apply(pts.get(i))); }
        @Override protected Entity newCopy() { Polyline p = new Polyline(pts, closed); p.filled = filled; return p; }
        @Override public List<Vec2> grips() { return new ArrayList<>(pts); }
        @Override public void moveGrip(int i, Vec2 to) { if (i >= 0 && i < pts.size()) pts.set(i, to); }
        @Override public double area() { return closed && pts.size() > 2 ? Math.abs(Geom.polygonArea(pts)) : Double.NaN; }
    }

    // ---------------------------------------------------------------- CIRCLE
    public static final class Circle extends Entity {
        public Vec2 c;
        public double r;
        public Circle(Vec2 c, double r) { this.c = c; this.r = r; }
        @Override public String type() { return "CIRCLE"; }
        @Override public BBox bounds() { return new BBox(c.x - r, c.y - r, c.x + r, c.y + r); }
        @Override public List<Prim> prims() { return Collections.<Prim>singletonList(new Prim.Arc(c, r, 0, Geom.TWO_PI)); }
        @Override public void keyPoints(List<KeyPoint> out) {
            out.add(new KeyPoint(c, SnapType.CENTER));
            for (int q = 0; q < 4; q++) out.add(new KeyPoint(c.add(Vec2.polar(r, q * Math.PI / 2)), SnapType.QUADRANT));
        }
        @Override public void transform(Transform t) { c = t.apply(c); r *= t.scaleFactor(); }
        @Override protected Entity newCopy() { return new Circle(c, r); }
        @Override public List<Vec2> grips() {
            List<Vec2> l = new ArrayList<>(5);
            l.add(c);
            for (int q = 0; q < 4; q++) l.add(c.add(Vec2.polar(r, q * Math.PI / 2)));
            return l;
        }
        @Override public void moveGrip(int i, Vec2 to) {
            if (i == 0) c = to;
            else if (to.dist(c) > Geom.EPS) r = to.dist(c);
        }
        @Override public double area() { return Math.PI * r * r; }
    }

    // ------------------------------------------------------------------- ARC
    public static final class Arc extends Entity {
        public Vec2 c;
        public double r;
        /** Start / end angles in radians; the arc runs counter-clockwise from start to end. */
        public double start, end;
        public Arc(Vec2 c, double r, double start, double end) {
            this.c = c; this.r = r; this.start = Geom.normAngle(start); this.end = Geom.normAngle(end);
        }
        public double sweep() {
            double s = Geom.normAngle(end - start);
            return s < 1e-12 ? Geom.TWO_PI : s;
        }
        public Vec2 startPoint() { return c.add(Vec2.polar(r, start)); }
        public Vec2 endPoint() { return c.add(Vec2.polar(r, end)); }
        public Prim.Arc prim() { return new Prim.Arc(c, r, start, sweep()); }
        @Override public String type() { return "ARC"; }
        @Override public BBox bounds() { return prim().bounds(); }
        @Override public List<Prim> prims() { return Collections.<Prim>singletonList(prim()); }
        @Override public void keyPoints(List<KeyPoint> out) {
            out.add(new KeyPoint(startPoint(), SnapType.ENDPOINT));
            out.add(new KeyPoint(endPoint(), SnapType.ENDPOINT));
            out.add(new KeyPoint(c.add(Vec2.polar(r, start + sweep() / 2)), SnapType.MIDPOINT));
            out.add(new KeyPoint(c, SnapType.CENTER));
            for (int q = 0; q < 4; q++) {
                double a = q * Math.PI / 2;
                if (Geom.angleInSweep(a, start, sweep())) out.add(new KeyPoint(c.add(Vec2.polar(r, a)), SnapType.QUADRANT));
            }
        }
        @Override public void transform(Transform t) {
            Vec2 s = t.apply(startPoint()), e = t.apply(endPoint());
            c = t.apply(c);
            r *= t.scaleFactor();
            if (t.isMirroring()) { Vec2 tmp = s; s = e; e = tmp; }
            start = Geom.normAngle(c.angleTo(s));
            end = Geom.normAngle(c.angleTo(e));
        }
        @Override protected Entity newCopy() { return new Arc(c, r, start, end); }
        @Override public List<Vec2> grips() {
            List<Vec2> l = new ArrayList<>(4);
            l.add(startPoint()); l.add(endPoint()); l.add(c.add(Vec2.polar(r, start + sweep() / 2))); l.add(c);
            return l;
        }
        @Override public void moveGrip(int i, Vec2 to) {
            if (i == 3) { c = to; return; }
            if (to.dist(c) < Geom.EPS) return;
            if (i == 0) start = Geom.normAngle(c.angleTo(to));
            else if (i == 1) end = Geom.normAngle(c.angleTo(to));
            else r = to.dist(c);
        }
    }

    // ----------------------------------------------------------------- POINT
    public static final class Point extends Entity {
        public Vec2 p;
        public Point(Vec2 p) { this.p = p; }
        @Override public String type() { return "POINT"; }
        @Override public BBox bounds() { return BBox.of(p, p); }
        @Override public List<Prim> prims() { return Collections.<Prim>singletonList(new Prim.Seg(p, p)); }
        @Override public void keyPoints(List<KeyPoint> out) { out.add(new KeyPoint(p, SnapType.INSERTION)); }
        @Override public void transform(Transform t) { p = t.apply(p); }
        @Override protected Entity newCopy() { return new Point(p); }
        @Override public double length() { return Double.NaN; }
    }

    // ------------------------------------------------------------------ TEXT
    public static final class Text extends Entity {
        public Vec2 p;
        public double height;
        public double rotation;
        public String text;
        public Text(Vec2 p, double height, double rotation, String text) {
            this.p = p; this.height = height; this.rotation = rotation; this.text = text;
        }
        /** Approximate width; the renderer measures exactly, this is for picking and extents. */
        public double approxWidth() { return Math.max(1, text.length()) * height * 0.6; }
        private Vec2[] corners() {
            Vec2 u = Vec2.polar(1, rotation), v = u.perp();
            double w = approxWidth();
            return new Vec2[]{p, p.add(u.mul(w)), p.add(u.mul(w)).add(v.mul(height)), p.add(v.mul(height))};
        }
        @Override public String type() { return "TEXT"; }
        @Override public BBox bounds() { BBox b = new BBox(); for (Vec2 c : corners()) b.add(c); return b; }
        @Override public List<Prim> prims() {
            Vec2[] k = corners();
            List<Prim> l = new ArrayList<>(4);
            for (int i = 0; i < 4; i++) l.add(new Prim.Seg(k[i], k[(i + 1) % 4]));
            return l;
        }
        @Override public double distance(Vec2 q) {
            // inside the text box counts as a hit
            Vec2 d = q.sub(p).rotate(-rotation);
            if (d.x >= 0 && d.x <= approxWidth() && d.y >= 0 && d.y <= height) return 0;
            return super.distance(q);
        }
        @Override public void keyPoints(List<KeyPoint> out) { out.add(new KeyPoint(p, SnapType.INSERTION)); }
        @Override public void transform(Transform t) {
            p = t.apply(p);
            height *= t.scaleFactor();
            // Follow the transformed baseline; glyphs are never drawn mirrored (like MIRRTEXT = 0).
            rotation = t.applyVector(Vec2.polar(1, rotation)).angle();
        }
        @Override protected Entity newCopy() { return new Text(p, height, rotation, text); }
        @Override public double length() { return Double.NaN; }
    }

    // ----------------------------------------------------------------- CLOUD
    /** Revision cloud: a closed polygon drawn as a chain of outward-bulging arcs. */
    public static final class Cloud extends Entity {
        public final List<Vec2> pts;
        /** Approximate chord length of each arc. */
        public double arc;
        public Cloud(List<Vec2> pts, double arc) { this.pts = new ArrayList<>(pts); this.arc = arc; }
        @Override public String type() { return "CLOUD"; }
        @Override public BBox bounds() { BBox b = new BBox(); for (Prim p : prims()) b.add(p.bounds()); return b; }
        @Override public List<Prim> prims() {
            List<Prim> out = new ArrayList<>();
            int n = pts.size();
            if (n < 2 || arc <= 0) return out;
            double sign = Geom.polygonArea(pts) >= 0 ? 1 : -1;
            double theta = Math.toRadians(140);
            for (int i = 0; i < n; i++) {
                Vec2 a = pts.get(i), b = pts.get((i + 1) % n);
                double len = a.dist(b);
                if (len < Geom.EPS) continue;
                int k = Math.max(1, (int) Math.round(len / arc));
                Vec2 dir = b.sub(a).mul(1 / len);
                Vec2 inward = sign > 0 ? dir.perp() : dir.perp().mul(-1);
                double c = len / k;
                double r = c / (2 * Math.sin(theta / 2));
                double h = r * Math.cos(theta / 2);
                for (int j = 0; j < k; j++) {
                    Vec2 p0 = a.add(dir.mul(c * j)), p1 = a.add(dir.mul(c * (j + 1)));
                    Vec2 ctr = p0.mid(p1).add(inward.mul(h));
                    Vec2 s0 = sign > 0 ? p0 : p1, s1 = sign > 0 ? p1 : p0;
                    double st = ctr.angleTo(s0);
                    double sw = Geom.normAngle(ctr.angleTo(s1) - st);
                    out.add(new Prim.Arc(ctr, r, st, sw));
                }
            }
            return out;
        }
        @Override public void keyPoints(List<KeyPoint> out) { for (Vec2 p : pts) out.add(new KeyPoint(p, SnapType.ENDPOINT)); }
        @Override public void transform(Transform t) {
            for (int i = 0; i < pts.size(); i++) pts.set(i, t.apply(pts.get(i)));
            arc *= t.scaleFactor();
        }
        @Override protected Entity newCopy() { return new Cloud(pts, arc); }
        @Override public List<Vec2> grips() { return new ArrayList<>(pts); }
        @Override public void moveGrip(int i, Vec2 to) { if (i >= 0 && i < pts.size()) pts.set(i, to); }
        @Override public double area() { return pts.size() > 2 ? Math.abs(Geom.polygonArea(pts)) : Double.NaN; }
    }

    // ---------------------------------------------------------------- LEADER
    /** Leader line with an arrowhead at the first point (review comments). */
    public static final class Leader extends Entity {
        public final List<Vec2> pts;
        public double arrow;
        public Leader(List<Vec2> pts, double arrow) { this.pts = new ArrayList<>(pts); this.arrow = arrow; }
        @Override public String type() { return "LEADER"; }
        @Override public BBox bounds() { BBox b = new BBox(); for (Prim p : prims()) b.add(p.bounds()); return b; }
        @Override public List<Prim> prims() {
            List<Prim> out = new ArrayList<>();
            for (int i = 0; i + 1 < pts.size(); i++) out.add(new Prim.Seg(pts.get(i), pts.get(i + 1)));
            if (pts.size() >= 2 && arrow > 0) {
                Vec2 tip = pts.get(0);
                double ang = tip.angleTo(pts.get(1));
                out.add(new Prim.Seg(tip, tip.add(Vec2.polar(arrow, ang + Math.toRadians(15)))));
                out.add(new Prim.Seg(tip, tip.add(Vec2.polar(arrow, ang - Math.toRadians(15)))));
            }
            return out;
        }
        /** Arrowhead triangle for filled rendering. */
        public Vec2[] arrowHead() {
            if (pts.size() < 2) return null;
            Vec2 tip = pts.get(0);
            double ang = tip.angleTo(pts.get(1));
            return new Vec2[]{tip, tip.add(Vec2.polar(arrow, ang + Math.toRadians(15))), tip.add(Vec2.polar(arrow, ang - Math.toRadians(15)))};
        }
        @Override public double length() {
            double s = 0;
            for (int i = 0; i + 1 < pts.size(); i++) s += pts.get(i).dist(pts.get(i + 1));
            return s;
        }
        @Override public void keyPoints(List<KeyPoint> out) { for (Vec2 p : pts) out.add(new KeyPoint(p, SnapType.ENDPOINT)); }
        @Override public void transform(Transform t) {
            for (int i = 0; i < pts.size(); i++) pts.set(i, t.apply(pts.get(i)));
            arrow *= t.scaleFactor();
        }
        @Override protected Entity newCopy() { return new Leader(pts, arrow); }
        @Override public List<Vec2> grips() { return new ArrayList<>(pts); }
        @Override public void moveGrip(int i, Vec2 to) { if (i >= 0 && i < pts.size()) pts.set(i, to); }
    }

    // ------------------------------------------------------------- DIMENSION
    /**
     * Dimension. The value is measured live from the definition points, so it stays correct
     * when the dimension is stretched, moved or grip-edited.
     */
    public static final class Dim extends Entity {
        public enum Kind { LINEAR, ALIGNED, RADIUS, DIAMETER }
        public Kind kind;
        /** LINEAR/ALIGNED: the two measured points. RADIUS/DIAMETER: p1 = centre, p2 = point on the circle. */
        public Vec2 p1, p2;
        /** Location: a point on the dimension line (linear/aligned) or the text position (radial). */
        public Vec2 loc;
        /** LINEAR only: direction of measurement in radians (0 = horizontal, π/2 = vertical). */
        public double angle;
        public double textHeight, arrow;
        public int decimals;
        /** Replaces the measured text when not empty; "<>" inside it stands for the measurement. */
        public String override = "";

        public Dim(Kind kind, Vec2 p1, Vec2 p2, Vec2 loc, double angle, double textHeight, int decimals) {
            this.kind = kind; this.p1 = p1; this.p2 = p2; this.loc = loc; this.angle = angle;
            this.textHeight = textHeight; this.arrow = textHeight; this.decimals = decimals;
        }

        private Vec2 dir() {
            if (kind == Kind.ALIGNED) { Vec2 d = p2.sub(p1); return d.length() < Geom.EPS ? new Vec2(1, 0) : d.normalized(); }
            return Vec2.polar(1, angle);
        }

        public double measurement() {
            switch (kind) {
                case RADIUS: return p1.dist(p2);
                case DIAMETER: return 2 * p1.dist(p2);
                default: return Math.abs(p2.sub(p1).dot(dir()));
            }
        }

        public String text() {
            String v = String.format(java.util.Locale.US, "%." + Math.max(0, decimals) + "f", measurement());
            if (kind == Kind.RADIUS) v = "R" + v;
            if (kind == Kind.DIAMETER) v = "\u00D8" + v;
            if (override == null || override.isEmpty()) return v;
            return override.replace("<>", v);
        }

        /** Dimension-line end points (where the arrows are). */
        public Vec2[] dimLine() {
            if (kind == Kind.RADIUS) {
                Vec2 d = loc.sub(p1);
                Vec2 u = d.length() < Geom.EPS ? p2.sub(p1).normalized() : d.normalized();
                return new Vec2[]{p1, p1.add(u.mul(p1.dist(p2)))};
            }
            if (kind == Kind.DIAMETER) {
                Vec2 d = loc.sub(p1);
                Vec2 u = d.length() < Geom.EPS ? p2.sub(p1).normalized() : d.normalized();
                double r = p1.dist(p2);
                return new Vec2[]{p1.sub(u.mul(r)), p1.add(u.mul(r))};
            }
            Vec2 u = dir(), n = u.perp();
            Vec2 d1 = p1.add(n.mul(loc.sub(p1).dot(n)));
            Vec2 d2 = p2.add(n.mul(loc.sub(p2).dot(n)));
            return new Vec2[]{d1, d2};
        }

        /** Text anchor (centre of the text baseline) and reading angle. */
        public Vec2 textPos() {
            if (kind == Kind.RADIUS || kind == Kind.DIAMETER) return loc;
            Vec2[] dl = dimLine();
            return dl[0].mid(dl[1]).add(textUp().mul(textHeight * 0.4));
        }

        public double textAngle() {
            if (kind == Kind.RADIUS || kind == Kind.DIAMETER) return 0;
            double a = Geom.normAngle(dir().angle());
            if (a > Math.PI / 2 + 1e-9 && a <= 3 * Math.PI / 2 + 1e-9) a -= Math.PI;
            return a;
        }

        private Vec2 textUp() { return Vec2.polar(1, textAngle()).perp(); }

        @Override public String type() { return "DIMENSION"; }

        @Override public List<Prim> prims() {
            List<Prim> out = new ArrayList<>();
            Vec2[] dl = dimLine();
            out.add(new Prim.Seg(dl[0], dl[1]));
            if (kind == Kind.LINEAR || kind == Kind.ALIGNED) {
                Vec2 n = dir().perp();
                double gap = textHeight * 0.3, ext = textHeight * 0.5;
                for (Vec2[] pr : new Vec2[][]{{p1, dl[0]}, {p2, dl[1]}}) {
                    Vec2 v = pr[1].sub(pr[0]);
                    double len = v.length();
                    Vec2 s = len < Geom.EPS ? n : v.mul(1 / len);
                    if (len > gap) out.add(new Prim.Seg(pr[0].add(s.mul(gap)), pr[1].add(s.mul(ext))));
                }
                arrowHead(out, dl[0], dl[1]);
                arrowHead(out, dl[1], dl[0]);
            } else if (kind == Kind.RADIUS) {
                arrowHead(out, dl[1], dl[0]);
                if (loc.dist(p1) > dl[1].dist(p1)) out.add(new Prim.Seg(dl[1], loc));
            } else {
                arrowHead(out, dl[0], dl[1]);
                arrowHead(out, dl[1], dl[0]);
            }
            return out;
        }

        /** Arrow at `tip` pointing away from `from` (two short lines). */
        private void arrowHead(List<Prim> out, Vec2 tip, Vec2 from) {
            if (tip.dist(from) < Geom.EPS || arrow <= 0) return;
            double a = tip.angleTo(from);
            out.add(new Prim.Seg(tip, tip.add(Vec2.polar(arrow, a + Math.toRadians(15)))));
            out.add(new Prim.Seg(tip, tip.add(Vec2.polar(arrow, a - Math.toRadians(15)))));
        }

        /** Filled arrowhead triangles for rendering. */
        public List<Vec2[]> arrowHeads() {
            List<Vec2[]> l = new ArrayList<>();
            Vec2[] dl = dimLine();
            Vec2[][] pairs = kind == Kind.RADIUS ? new Vec2[][]{{dl[1], dl[0]}} : new Vec2[][]{{dl[0], dl[1]}, {dl[1], dl[0]}};
            for (Vec2[] pr : pairs) {
                if (pr[0].dist(pr[1]) < Geom.EPS) continue;
                double a = pr[0].angleTo(pr[1]);
                l.add(new Vec2[]{pr[0], pr[0].add(Vec2.polar(arrow, a + Math.toRadians(15))), pr[0].add(Vec2.polar(arrow, a - Math.toRadians(15)))});
            }
            return l;
        }

        @Override public BBox bounds() {
            BBox b = new BBox();
            for (Prim p : prims()) b.add(p.bounds());
            Vec2 tp = textPos();
            double w = text().length() * textHeight * 0.6;
            b.add(tp.add(new Vec2(-w / 2 - textHeight, -textHeight)));
            b.add(tp.add(new Vec2(w / 2 + textHeight, textHeight * 1.5)));
            return b;
        }

        @Override public double distance(Vec2 q) {
            Vec2 d = q.sub(textPos()).rotate(-textAngle());
            double w = text().length() * textHeight * 0.6;
            if (Math.abs(d.x) <= w / 2 && d.y >= 0 && d.y <= textHeight) return 0;
            return super.distance(q);
        }

        @Override public void keyPoints(List<KeyPoint> out) {
            out.add(new KeyPoint(p1, kind == Kind.RADIUS || kind == Kind.DIAMETER ? SnapType.CENTER : SnapType.ENDPOINT));
            out.add(new KeyPoint(p2, SnapType.ENDPOINT));
            Vec2[] dl = dimLine();
            out.add(new KeyPoint(dl[0], SnapType.ENDPOINT));
            out.add(new KeyPoint(dl[1], SnapType.ENDPOINT));
        }

        @Override public List<Vec2> grips() { List<Vec2> l = new ArrayList<>(3); l.add(p1); l.add(p2); l.add(loc); return l; }
        @Override public void moveGrip(int i, Vec2 to) { if (i == 0) p1 = to; else if (i == 1) p2 = to; else if (i == 2) loc = to; }

        @Override public void transform(Transform t) {
            p1 = t.apply(p1); p2 = t.apply(p2); loc = t.apply(loc);
            angle = t.applyVector(Vec2.polar(1, angle)).angle();
            textHeight *= t.scaleFactor();
            arrow *= t.scaleFactor();
        }

        @Override protected Entity newCopy() {
            Dim d = new Dim(kind, p1, p2, loc, angle, textHeight, decimals);
            d.arrow = arrow; d.override = override;
            return d;
        }

        @Override public double length() { return Double.NaN; }
    }
}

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
        public double angle() { return a.angleTo(b); }
    }

    // -------------------------------------------------------------- POLYLINE
    public static final class Polyline extends Entity {
        public final List<Vec2> pts;
        public boolean closed;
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
        @Override protected Entity newCopy() { return new Polyline(pts, closed); }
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
}

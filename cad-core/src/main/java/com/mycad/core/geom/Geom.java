package com.mycad.core.geom;

import java.util.ArrayList;
import java.util.List;

/** Computational geometry helpers. All angles in radians, counter-clockwise from +X. */
public final class Geom {
    private Geom() {}

    public static final double EPS = 1e-9;
    public static final double TWO_PI = Math.PI * 2;

    /** Normalises an angle into [0, 2π). */
    public static double normAngle(double a) {
        a = a % TWO_PI;
        if (a < 0) a += TWO_PI;
        if (a >= TWO_PI) a -= TWO_PI;
        return a;
    }

    /** True when angle `a` lies on the CCW sweep that starts at `start`. */
    public static boolean angleInSweep(double a, double start, double sweep) {
        if (sweep >= TWO_PI - 1e-12) return true;
        double d = normAngle(a - start);
        return d <= sweep + 1e-12 || d >= TWO_PI - 1e-12;
    }

    public static Vec2 nearestOnSegment(Vec2 a, Vec2 b, Vec2 p) {
        Vec2 ab = b.sub(a);
        double len2 = ab.lengthSq();
        if (len2 < EPS * EPS) return a;
        double t = p.sub(a).dot(ab) / len2;
        if (t <= 0) return a;
        if (t >= 1) return b;
        return a.add(ab.mul(t));
    }

    /** Foot of the perpendicular from p onto the infinite line through a and b. */
    public static Vec2 perpendicularFoot(Vec2 a, Vec2 b, Vec2 p) {
        Vec2 ab = b.sub(a);
        double len2 = ab.lengthSq();
        if (len2 < EPS * EPS) return a;
        double t = p.sub(a).dot(ab) / len2;
        return a.add(ab.mul(t));
    }

    public static Vec2 nearestOnArc(Prim.Arc arc, Vec2 p) {
        Vec2 d = p.sub(arc.c);
        double ang = d.length() < EPS ? arc.start : d.angle();
        if (arc.containsAngle(ang)) return arc.pointAt(ang);
        Vec2 s = arc.pointAt(arc.start), e = arc.pointAt(arc.end());
        return s.dist(p) <= e.dist(p) ? s : e;
    }

    public static BBox arcBounds(Vec2 c, double r, double start, double sweep) {
        BBox b = new BBox();
        if (sweep >= TWO_PI - 1e-12) {
            return new BBox(c.x - r, c.y - r, c.x + r, c.y + r);
        }
        b.add(c.add(Vec2.polar(r, start)));
        b.add(c.add(Vec2.polar(r, start + sweep)));
        for (int q = 0; q < 4; q++) {
            double a = q * Math.PI / 2;
            if (angleInSweep(a, start, sweep)) b.add(c.add(Vec2.polar(r, a)));
        }
        return b;
    }

    /** Intersection of two infinite lines (p1,p2) and (p3,p4); null if parallel. */
    public static Vec2 lineLine(Vec2 p1, Vec2 p2, Vec2 p3, Vec2 p4) {
        Vec2 r = p2.sub(p1), s = p4.sub(p3);
        double den = r.cross(s);
        if (Math.abs(den) < EPS * Math.max(1, r.length() * s.length())) return null;
        double t = p3.sub(p1).cross(s) / den;
        return p1.add(r.mul(t));
    }

    /** Parameter t (0..1) of the intersection along segment 1, or NaN. Used for trimming later. */
    public static double segSegParam(Vec2 p1, Vec2 p2, Vec2 p3, Vec2 p4) {
        Vec2 r = p2.sub(p1), s = p4.sub(p3);
        double den = r.cross(s);
        if (Math.abs(den) < EPS * Math.max(1, r.length() * s.length())) return Double.NaN;
        double t = p3.sub(p1).cross(s) / den;
        double u = p3.sub(p1).cross(r) / den;
        double tol = 1e-9;
        if (t < -tol || t > 1 + tol || u < -tol || u > 1 + tol) return Double.NaN;
        return t;
    }

    /** Intersections of infinite line (a,b) with circle (c,r). */
    public static List<Vec2> lineCircle(Vec2 a, Vec2 b, Vec2 c, double r) {
        List<Vec2> out = new ArrayList<>(2);
        Vec2 foot = perpendicularFoot(a, b, c);
        double h = foot.dist(c);
        if (h > r + EPS * Math.max(1, r)) return out;
        Vec2 dir = b.sub(a).normalized();
        double k = h >= r ? 0 : Math.sqrt(r * r - h * h);
        if (k < EPS * Math.max(1, r)) { out.add(foot); return out; }
        out.add(foot.sub(dir.mul(k)));
        out.add(foot.add(dir.mul(k)));
        return out;
    }

    public static List<Vec2> circleCircle(Vec2 c1, double r1, Vec2 c2, double r2) {
        List<Vec2> out = new ArrayList<>(2);
        double d = c1.dist(c2);
        double tol = EPS * Math.max(1, Math.max(r1, r2));
        if (d < tol) return out; // concentric
        if (d > r1 + r2 + tol || d < Math.abs(r1 - r2) - tol) return out;
        double a = (r1 * r1 - r2 * r2 + d * d) / (2 * d);
        double h2 = r1 * r1 - a * a;
        Vec2 dir = c2.sub(c1).mul(1 / d);
        Vec2 p = c1.add(dir.mul(a));
        if (h2 <= tol * tol) { out.add(p); return out; }
        double h = Math.sqrt(h2);
        out.add(p.add(dir.perp().mul(h)));
        out.add(p.sub(dir.perp().mul(h)));
        return out;
    }

    private static boolean onSeg(Prim.Seg s, Vec2 p) {
        double tol = 1e-7 * Math.max(1, s.length());
        return nearestOnSegment(s.a, s.b, p).dist(p) <= tol;
    }

    private static boolean onArc(Prim.Arc a, Vec2 p) {
        return a.containsAngle(p.sub(a.c).angle());
    }

    /** Real (bounded) intersection points of two primitives. */
    public static List<Vec2> intersect(Prim p, Prim q) {
        List<Vec2> out = new ArrayList<>(2);
        if (!p.bounds().inflate(1e-7).intersects(q.bounds().inflate(1e-7))) return out;
        if (p instanceof Prim.Seg && q instanceof Prim.Seg) {
            Prim.Seg s = (Prim.Seg) p, t = (Prim.Seg) q;
            double k = segSegParam(s.a, s.b, t.a, t.b);
            if (!Double.isNaN(k)) out.add(s.a.lerp(s.b, k));
        } else if (p instanceof Prim.Seg && q instanceof Prim.Arc) {
            Prim.Seg s = (Prim.Seg) p; Prim.Arc a = (Prim.Arc) q;
            for (Vec2 v : lineCircle(s.a, s.b, a.c, a.r)) if (onSeg(s, v) && onArc(a, v)) out.add(v);
        } else if (p instanceof Prim.Arc && q instanceof Prim.Seg) {
            return intersect(q, p);
        } else {
            Prim.Arc a = (Prim.Arc) p, b = (Prim.Arc) q;
            for (Vec2 v : circleCircle(a.c, a.r, b.c, b.r)) if (onArc(a, v) && onArc(b, v)) out.add(v);
        }
        return out;
    }

    /** Circle through three points: returns {cx, cy, r} or null if collinear. */
    public static double[] circleFrom3(Vec2 p1, Vec2 p2, Vec2 p3) {
        double ax = p1.x, ay = p1.y, bx = p2.x, by = p2.y, cx = p3.x, cy = p3.y;
        double d = 2 * (ax * (by - cy) + bx * (cy - ay) + cx * (ay - by));
        double scale = Math.max(1, Math.max(p1.dist(p2), p2.dist(p3)));
        if (Math.abs(d) < EPS * scale * scale) return null;
        double a2 = ax * ax + ay * ay, b2 = bx * bx + by * by, c2 = cx * cx + cy * cy;
        double ux = (a2 * (by - cy) + b2 * (cy - ay) + c2 * (ay - by)) / d;
        double uy = (a2 * (cx - bx) + b2 * (ax - cx) + c2 * (bx - ax)) / d;
        return new double[]{ux, uy, Math.hypot(ax - ux, ay - uy)};
    }

    /** Signed area of a closed polygon (CCW positive). */
    public static double polygonArea(List<Vec2> pts) {
        double s = 0;
        for (int i = 0, n = pts.size(); i < n; i++) {
            Vec2 a = pts.get(i), b = pts.get((i + 1) % n);
            s += a.x * b.y - b.x * a.y;
        }
        return s / 2;
    }

    /** Distance from a point to a segment. */
    public static double distToSegment(Vec2 a, Vec2 b, Vec2 p) { return nearestOnSegment(a, b, p).dist(p); }

    /** True when segment (a,b) touches or crosses the box. */
    public static boolean segmentIntersectsBox(Vec2 a, Vec2 b, BBox box) {
        if (box.contains(a) || box.contains(b)) return true;
        if (!BBox.of(a, b).intersects(box)) return false;
        Vec2 c1 = new Vec2(box.minX, box.minY), c2 = new Vec2(box.maxX, box.minY),
             c3 = new Vec2(box.maxX, box.maxY), c4 = new Vec2(box.minX, box.maxY);
        return !Double.isNaN(segSegParam(a, b, c1, c2)) || !Double.isNaN(segSegParam(a, b, c2, c3))
                || !Double.isNaN(segSegParam(a, b, c3, c4)) || !Double.isNaN(segSegParam(a, b, c4, c1));
    }
}

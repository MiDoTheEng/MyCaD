package com.mycad.core.cmd;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Pure geometric editing operations (TRIM, EXTEND, OFFSET, FILLET, CHAMFER, BREAK, JOIN, EXPLODE).
 * They return new entities and never touch the drawing, so commands can wrap them in undoable
 * edits and tests can check them directly. Results inherit layer/colour from the source.
 */
public final class Ops {
    private Ops() {}

    static final double TOL = 1e-9;

    private static <T extends Entity> T like(T n, Entity src) {
        n.layer = src.layer; n.color = src.color; n.lineweight = src.lineweight; n.linetype = src.linetype;
        return n;
    }

    // ================================================================= params
    /** Parameter of point p along e: LINE t∈[0,1]; ARC angle offset; CIRCLE angle; POLYLINE distance. */
    static double param(Entity e, Vec2 p) {
        if (e instanceof Entities.Line) {
            Entities.Line l = (Entities.Line) e;
            Vec2 ab = l.b.sub(l.a);
            double len2 = ab.lengthSq();
            return len2 < TOL ? 0 : p.sub(l.a).dot(ab) / len2;
        }
        if (e instanceof Entities.Arc) {
            Entities.Arc a = (Entities.Arc) e;
            return Geom.normAngle(a.c.angleTo(p) - a.start);
        }
        if (e instanceof Entities.Circle) return Geom.normAngle(((Entities.Circle) e).c.angleTo(p));
        if (e instanceof Entities.Polyline) {
            Entities.Polyline pl = (Entities.Polyline) e;
            double s = 0, best = Double.POSITIVE_INFINITY, bs = 0;
            for (Prim pr : pl.prims()) {
                Prim.Seg sg = (Prim.Seg) pr;
                Vec2 n = sg.nearest(p);
                double d = n.dist(p);
                if (d < best) { best = d; bs = s + sg.a.dist(n); }
                s += sg.length();
            }
            return bs;
        }
        return Double.NaN;
    }

    static double paramLength(Entity e) {
        if (e instanceof Entities.Line) return 1;
        if (e instanceof Entities.Arc) return ((Entities.Arc) e).sweep();
        if (e instanceof Entities.Circle) return Geom.TWO_PI;
        if (e instanceof Entities.Polyline) return e.length();
        return Double.NaN;
    }

    static boolean isClosed(Entity e) {
        return e instanceof Entities.Circle || (e instanceof Entities.Polyline && ((Entities.Polyline) e).closed);
    }

    /** Sub-piece of e between parameters [p0, p1] (for closed curves p1 may exceed the length: wraps). */
    static Entity piece(Entity e, double p0, double p1) {
        if (p1 - p0 < 1e-9 * Math.max(1, paramLength(e))) return null;
        if (e instanceof Entities.Line) {
            Entities.Line l = (Entities.Line) e;
            return like(new Entities.Line(l.a.lerp(l.b, p0), l.a.lerp(l.b, p1)), e);
        }
        if (e instanceof Entities.Arc) {
            Entities.Arc a = (Entities.Arc) e;
            return like(new Entities.Arc(a.c, a.r, a.start + p0, a.start + p1), e);
        }
        if (e instanceof Entities.Circle) {
            Entities.Circle c = (Entities.Circle) e;
            return like(new Entities.Arc(c.c, c.r, p0, p1), e);
        }
        if (e instanceof Entities.Polyline) {
            Entities.Polyline pl = (Entities.Polyline) e;
            List<Vec2> pts = sub(pl, p0, p1);
            if (pts.size() < 2) return null;
            if (pts.size() == 2) return like(new Entities.Line(pts.get(0), pts.get(1)), e);
            return like(new Entities.Polyline(pts, false), e);
        }
        return null;
    }

    /** Points of a polyline between distances s0 and s1 (wrapping for closed polylines). */
    static List<Vec2> sub(Entities.Polyline pl, double s0, double s1) {
        List<Prim> segs = pl.prims();
        double total = pl.length();
        List<Vec2> out = new ArrayList<>();
        out.add(at(segs, s0, total));
        double s = 0;
        int n = segs.size();
        for (int pass = 0; pass < 2; pass++) {
            for (int k = 0; k < n; k++) {
                double end = s + ((Prim.Seg) segs.get(k)).length();
                if (end > s0 + 1e-12 && end < s1 - 1e-12) out.add(((Prim.Seg) segs.get(k)).b);
                s = end;
            }
            if (!pl.closed) break;
        }
        out.add(at(segs, s1, total));
        return out;
    }

    private static Vec2 at(List<Prim> segs, double s, double total) {
        if (total > 0 && s > total) s -= total;
        double acc = 0;
        for (Prim p : segs) {
            Prim.Seg sg = (Prim.Seg) p;
            double len = sg.length();
            if (s <= acc + len + 1e-12) return len < TOL ? sg.a : sg.a.lerp(sg.b, (s - acc) / len);
            acc += len;
        }
        Prim.Seg last = (Prim.Seg) segs.get(segs.size() - 1);
        return last.b;
    }

    /** Parameters where e is cut by the other visible entities. */
    static List<Double> cuts(Drawing d, Entity e) {
        List<Double> out = new ArrayList<>();
        BBox box = e.bounds().inflate(1e-6);
        List<Prim> mine = e.prims();
        for (Entity o : d.query(box)) {
            if (o.id() == e.id() || !d.isVisible(o)) continue;
            for (Prim a : mine) for (Prim b : o.prims())
                for (Vec2 v : Geom.intersect(a, b)) out.add(param(e, v));
        }
        Collections.sort(out);
        return out;
    }

    // ================================================================= TRIM
    /**
     * Removes the part of e around `pick` bounded by its nearest cutting edges (all other visible
     * objects act as cutting edges). Returns the remaining pieces (empty = object removed entirely),
     * or null when e cannot be trimmed.
     */
    public static List<Entity> trim(Drawing d, Entity e, Vec2 pick) {
        double len = paramLength(e);
        if (Double.isNaN(len)) return null;
        List<Double> cs = new ArrayList<>();
        for (double c : cuts(d, e)) if (c > 1e-9 * Math.max(1, len) && c < len - 1e-9 * Math.max(1, len)) cs.add(c);
        double pp = param(e, pick);
        List<Entity> out = new ArrayList<>();
        if (isClosed(e)) {
            // closed curve: a cut at the seam counts too
            for (double c : cuts(d, e)) if (c <= 1e-9 * Math.max(1, len) || c >= len - 1e-9 * Math.max(1, len)) { cs.add(0.0); break; }
            Collections.sort(cs);
            if (cs.size() < 2) return null;
            double lo = cs.get(cs.size() - 1) - len, hi = cs.get(0) + len;
            for (int k = 0; k < cs.size(); k++) if (cs.get(k) <= pp) lo = cs.get(k);
            for (int k = cs.size() - 1; k >= 0; k--) if (cs.get(k) >= pp) hi = cs.get(k);
            // keep the rest of the loop: from hi round to lo (+len)
            double from = hi, to = lo + len;
            if (from >= len) { from -= len; to -= len; }
            Entity r = piece(e, from, to);
            if (r != null) out.add(r);
            return out;
        }
        double lo = 0, hi = len;
        for (double c : cs) { if (c <= pp) lo = c; }
        for (int k = cs.size() - 1; k >= 0; k--) if (cs.get(k) >= pp) hi = cs.get(k);
        Entity a = piece(e, 0, lo), b = piece(e, hi, len);
        if (a != null) out.add(a);
        if (b != null) out.add(b);
        return out;
    }

    // ================================================================= EXTEND
    /** Extends the end of e nearest to `pick` to the nearest boundary. Returns null if nothing is hit. */
    public static Entity extend(Drawing d, Entity e, Vec2 pick) {
        if (e instanceof Entities.Line || (e instanceof Entities.Polyline && !((Entities.Polyline) e).closed)) {
            Vec2 a, b; // ray from b in direction a→b
            boolean atEnd;
            Entities.Polyline pl = e instanceof Entities.Polyline ? (Entities.Polyline) e : null;
            if (pl == null) {
                Entities.Line l = (Entities.Line) e;
                atEnd = pick.dist(l.b) <= pick.dist(l.a);
                a = atEnd ? l.a : l.b; b = atEnd ? l.b : l.a;
            } else {
                int n = pl.pts.size();
                atEnd = pick.dist(pl.pts.get(n - 1)) <= pick.dist(pl.pts.get(0));
                a = atEnd ? pl.pts.get(n - 2) : pl.pts.get(1);
                b = atEnd ? pl.pts.get(n - 1) : pl.pts.get(0);
            }
            Vec2 dir = b.sub(a).normalized();
            if (dir.length() < 0.5) return null;
            double best = Double.POSITIVE_INFINITY;
            Vec2 far = b.add(dir.mul(1e9));
            for (Entity o : d.all()) {
                if (o.id() == e.id() || !d.isVisible(o)) continue;
                for (Prim pr : o.prims()) {
                    List<Vec2> hits = new ArrayList<>();
                    if (pr instanceof Prim.Seg) {
                        Prim.Seg s = (Prim.Seg) pr;
                        double t = Geom.segSegParam(b, far, s.a, s.b);
                        if (!Double.isNaN(t)) hits.add(b.lerp(far, t));
                    } else {
                        Prim.Arc ar = (Prim.Arc) pr;
                        for (Vec2 v : Geom.lineCircle(b, far, ar.c, ar.r)) if (ar.containsAngle(ar.c.angleTo(v))) hits.add(v);
                    }
                    for (Vec2 v : hits) {
                        double dist = v.sub(b).dot(dir);
                        if (dist > 1e-9 && dist < best) best = dist;
                    }
                }
            }
            if (Double.isInfinite(best)) return null;
            Vec2 nb = b.add(dir.mul(best));
            Entity r = e.snapshot();
            if (pl == null) {
                Entities.Line l = (Entities.Line) r;
                if (atEnd) l.b = nb; else l.a = nb;
            } else {
                Entities.Polyline q = (Entities.Polyline) r;
                q.pts.set(atEnd ? q.pts.size() - 1 : 0, nb);
            }
            return r;
        }
        if (e instanceof Entities.Arc) {
            Entities.Arc a = (Entities.Arc) e;
            boolean atEnd = pick.dist(a.endPoint()) <= pick.dist(a.startPoint());
            double best = Double.POSITIVE_INFINITY;
            for (Entity o : d.all()) {
                if (o.id() == e.id() || !d.isVisible(o)) continue;
                for (Prim pr : o.prims()) {
                    List<Vec2> hits = new ArrayList<>();
                    if (pr instanceof Prim.Seg) {
                        Prim.Seg s = (Prim.Seg) pr;
                        for (Vec2 v : Geom.lineCircle(s.a, s.b, a.c, a.r)) if (Geom.distToSegment(s.a, s.b, v) < 1e-7 * Math.max(1, s.length())) hits.add(v);
                    } else {
                        Prim.Arc ar = (Prim.Arc) pr;
                        for (Vec2 v : Geom.circleCircle(a.c, a.r, ar.c, ar.r)) if (ar.containsAngle(ar.c.angleTo(v))) hits.add(v);
                    }
                    for (Vec2 v : hits) {
                        double ang = a.c.angleTo(v);
                        double delta = atEnd ? Geom.normAngle(ang - a.end) : Geom.normAngle(a.start - ang);
                        if (delta > 1e-9 && delta < Geom.TWO_PI - a.sweep() + 1e-9 && delta < best) best = delta;
                    }
                }
            }
            if (Double.isInfinite(best)) return null;
            Entities.Arc r = (Entities.Arc) e.snapshot();
            if (atEnd) r.end = Geom.normAngle(a.end + best); else r.start = Geom.normAngle(a.start - best);
            return r;
        }
        return null;
    }

    // ================================================================= OFFSET
    /** Offsets e by distance d towards `side`. Returns null when not possible. */
    public static Entity offset(Entity e, double dist, Vec2 side) {
        if (dist <= 0) return null;
        if (e instanceof Entities.Line) {
            Entities.Line l = (Entities.Line) e;
            Vec2 n = l.b.sub(l.a).normalized().perp();
            if (side.sub(l.a).dot(n) < 0) n = n.mul(-1);
            return like(new Entities.Line(l.a.add(n.mul(dist)), l.b.add(n.mul(dist))), e);
        }
        if (e instanceof Entities.Circle || e instanceof Entities.Arc) {
            Vec2 c = e instanceof Entities.Circle ? ((Entities.Circle) e).c : ((Entities.Arc) e).c;
            double r = e instanceof Entities.Circle ? ((Entities.Circle) e).r : ((Entities.Arc) e).r;
            double nr = side.dist(c) < r ? r - dist : r + dist;
            if (nr <= TOL) return null;
            if (e instanceof Entities.Circle) return like(new Entities.Circle(c, nr), e);
            Entities.Arc a = (Entities.Arc) e;
            return like(new Entities.Arc(c, nr, a.start, a.end), e);
        }
        if (e instanceof Entities.Polyline) {
            Entities.Polyline pl = (Entities.Polyline) e;
            List<Prim> segs = pl.prims();
            if (segs.isEmpty()) return null;
            // side decided on the segment nearest to the side point
            int k = 0;
            double best = Double.POSITIVE_INFINITY;
            for (int j = 0; j < segs.size(); j++) { double dd = segs.get(j).distance(side); if (dd < best) { best = dd; k = j; } }
            Prim.Seg ks = (Prim.Seg) segs.get(k);
            double sign = ks.b.sub(ks.a).cross(side.sub(ks.a)) > 0 ? 1 : -1;   // + = left
            List<Vec2[]> lines = new ArrayList<>();
            for (Prim p : segs) {
                Prim.Seg s = (Prim.Seg) p;
                if (s.length() < TOL) continue;
                Vec2 n = s.b.sub(s.a).normalized().perp().mul(sign * dist);
                lines.add(new Vec2[]{s.a.add(n), s.b.add(n)});
            }
            int m = lines.size();
            if (m == 0) return null;
            List<Vec2> pts = new ArrayList<>();
            for (int j = 0; j < m; j++) {
                if (j == 0 && !pl.closed) { pts.add(lines.get(0)[0]); continue; }
                Vec2[] prev = lines.get((j - 1 + m) % m), cur = lines.get(j);
                Vec2 x = Geom.lineLine(prev[0], prev[1], cur[0], cur[1]);
                pts.add(x != null ? x : cur[0]);
            }
            if (!pl.closed) pts.add(lines.get(m - 1)[1]);
            return like(new Entities.Polyline(pts, pl.closed), e);
        }
        return null;
    }

    // ================================================================= FILLET / CHAMFER
    /** Result of FILLET/CHAMFER: the two trimmed lines and the joining arc or line (may be null for radius 0). */
    public static final class Corner {
        public final Entities.Line l1, l2;
        public final Entity join;
        Corner(Entities.Line l1, Entities.Line l2, Entity join) { this.l1 = l1; this.l2 = l2; this.join = join; }
    }

    private static Vec2 keepDir(Entities.Line l, Vec2 x, Vec2 pick) {
        Vec2 u = l.b.sub(l.a).normalized();
        return pick.sub(x).dot(u) >= 0 ? u : u.mul(-1);
    }

    private static Entities.Line cutTo(Entities.Line l, Vec2 x, Vec2 u, Vec2 newEnd) {
        // keep the endpoint lying on the kept side (farthest along u from x)
        Vec2 far = l.a.sub(x).dot(u) >= l.b.sub(x).dot(u) ? l.a : l.b;
        return like(new Entities.Line(far, newEnd), l);
    }

    /** FILLET of two lines with radius r (0 = sharp corner). Picks say which parts to keep. */
    public static Corner fillet(Entities.Line l1, Vec2 pick1, Entities.Line l2, Vec2 pick2, double r) {
        Vec2 x = Geom.lineLine(l1.a, l1.b, l2.a, l2.b);
        if (x == null) return null;
        Vec2 u1 = keepDir(l1, x, pick1), u2 = keepDir(l2, x, pick2);
        double theta = Math.acos(Math.max(-1, Math.min(1, u1.dot(u2))));
        if (theta < 1e-9 || Math.PI - theta < 1e-9) return null;
        if (r <= 0) return new Corner(cutTo(l1, x, u1, x), cutTo(l2, x, u2, x), null);
        double t = r / Math.tan(theta / 2);
        Vec2 t1 = x.add(u1.mul(t)), t2 = x.add(u2.mul(t));
        Vec2 bis = u1.add(u2).normalized();
        Vec2 c = x.add(bis.mul(r / Math.sin(theta / 2)));
        double a1 = c.angleTo(t1), a2 = c.angleTo(t2);
        Entities.Arc arc = Geom.normAngle(a2 - a1) < Math.PI ? new Entities.Arc(c, r, a1, a2) : new Entities.Arc(c, r, a2, a1);
        return new Corner(cutTo(l1, x, u1, t1), cutTo(l2, x, u2, t2), like(arc, l1));
    }

    /** CHAMFER of two lines with distances d1 (first line) and d2 (second line). */
    public static Corner chamfer(Entities.Line l1, Vec2 pick1, Entities.Line l2, Vec2 pick2, double d1, double d2) {
        Vec2 x = Geom.lineLine(l1.a, l1.b, l2.a, l2.b);
        if (x == null) return null;
        Vec2 u1 = keepDir(l1, x, pick1), u2 = keepDir(l2, x, pick2);
        if (d1 <= 0 && d2 <= 0) return new Corner(cutTo(l1, x, u1, x), cutTo(l2, x, u2, x), null);
        Vec2 t1 = x.add(u1.mul(d1)), t2 = x.add(u2.mul(d2));
        return new Corner(cutTo(l1, x, u1, t1), cutTo(l2, x, u2, t2), like(new Entities.Line(t1, t2), l1));
    }

    // ================================================================= BREAK
    /** Removes the part of e between p1 and p2 (same point = split in two). */
    public static List<Entity> breakAt(Entity e, Vec2 p1, Vec2 p2) {
        double len = paramLength(e);
        if (Double.isNaN(len)) return null;
        double a = param(e, p1), b = param(e, p2);
        List<Entity> out = new ArrayList<>();
        if (isClosed(e)) {
            if (Math.abs(a - b) < 1e-9 * Math.max(1, len)) return null;   // a closed curve cannot be split at one point
            // removed: from a CCW to b; kept: from b to a (+len)
            double from = b, to = a < b ? a + len : a;
            Entity r = piece(e, from, to);
            if (r != null) out.add(r);
            return out;
        }
        a = Math.max(0, Math.min(len, a));
        b = Math.max(0, Math.min(len, b));
        double lo = Math.min(a, b), hi = Math.max(a, b);
        Entity x = piece(e, 0, lo), y = piece(e, hi, len);
        if (x != null) out.add(x);
        if (y != null) out.add(y);
        return out;
    }

    // ================================================================= JOIN
    /** Joins connected lines / open polylines (end to end within tol) into polylines. */
    public static List<Entity> join(List<Entity> items, double tol) {
        List<List<Vec2>> chains = new ArrayList<>();
        List<Entity> sources = new ArrayList<>();
        for (Entity e : items) {
            if (e instanceof Entities.Line) { List<Vec2> l = new ArrayList<>(); l.add(((Entities.Line) e).a); l.add(((Entities.Line) e).b); chains.add(l); sources.add(e); }
            else if (e instanceof Entities.Polyline && !((Entities.Polyline) e).closed) { chains.add(new ArrayList<>(((Entities.Polyline) e).pts)); sources.add(e); }
        }
        if (chains.isEmpty()) return Collections.emptyList();
        Entity style = sources.get(0);
        boolean merged = true;
        while (merged) {
            merged = false;
            outer:
            for (int i = 0; i < chains.size(); i++) for (int j = 0; j < chains.size(); j++) {
                if (i == j) continue;
                List<Vec2> a = chains.get(i), b = chains.get(j);
                Vec2 aEnd = a.get(a.size() - 1), aStart = a.get(0), bStart = b.get(0), bEnd = b.get(b.size() - 1);
                List<Vec2> nb = null;
                if (aEnd.dist(bStart) <= tol) { nb = new ArrayList<>(a); nb.addAll(b.subList(1, b.size())); }
                else if (aEnd.dist(bEnd) <= tol) { nb = new ArrayList<>(a); List<Vec2> r = new ArrayList<>(b); Collections.reverse(r); nb.addAll(r.subList(1, r.size())); }
                else if (aStart.dist(bEnd) <= tol) { nb = new ArrayList<>(b); nb.addAll(a.subList(1, a.size())); }
                else if (aStart.dist(bStart) <= tol) { List<Vec2> r = new ArrayList<>(a); Collections.reverse(r); nb = r; nb.addAll(b.subList(1, b.size())); }
                if (nb != null) {
                    chains.set(i, nb);
                    chains.remove(j);
                    merged = true;
                    break outer;
                }
            }
        }
        List<Entity> out = new ArrayList<>();
        for (List<Vec2> c : chains) {
            boolean closed = c.size() > 3 && c.get(0).dist(c.get(c.size() - 1)) <= tol;
            if (closed) c = c.subList(0, c.size() - 1);
            out.add(like(new Entities.Polyline(c, closed), style));
        }
        return out;
    }

    // ================================================================= EXPLODE
    /** Breaks compound objects into simple ones; returns null when e is already simple. */
    public static List<Entity> explode(Entity e) {
        List<Entity> out = new ArrayList<>();
        if (e instanceof Entities.Polyline || e instanceof Entities.Cloud || e instanceof Entities.Leader || e instanceof Entities.Dim) {
            for (Prim p : e.prims()) {
                if (p instanceof Prim.Seg) {
                    Prim.Seg s = (Prim.Seg) p;
                    if (s.length() > TOL) out.add(like(new Entities.Line(s.a, s.b), e));
                } else {
                    Prim.Arc a = (Prim.Arc) p;
                    out.add(like(new Entities.Arc(a.c, a.r, a.start, a.start + a.sweep), e));
                }
            }
            if (e instanceof Entities.Dim) {
                Entities.Dim dm = (Entities.Dim) e;
                String txt = dm.text();
                double w = txt.length() * dm.textHeight * 0.6;
                Vec2 at = dm.textPos().add(Vec2.polar(-w / 2, dm.textAngle()));
                out.add(like(new Entities.Text(at, dm.textHeight, dm.textAngle(), txt), e));
            }
            return out;
        }
        return null;
    }
}

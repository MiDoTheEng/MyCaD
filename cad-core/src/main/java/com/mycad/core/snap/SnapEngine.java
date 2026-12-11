package com.mycad.core.snap;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entity;

import java.util.ArrayList;
import java.util.List;

/**
 * Finds the best object-snap point near the cursor. Pure geometry: the UI passes the cursor in
 * world units and the pick tolerance in world units (aperture pixels / zoom).
 */
public final class SnapEngine {
    private SnapEngine() {}

    /** Result of a snap / constraint step. `type` null means a free point. */
    public static final class Result {
        public final Vec2 p;
        public final SnapType type;
        /** Non-null when ortho or polar tracking constrained the point: the tracking angle. */
        public final Double trackingAngle;
        public Result(Vec2 p, SnapType type, Double trackingAngle) { this.p = p; this.type = type; this.trackingAngle = trackingAngle; }
        public static Result free(Vec2 p) { return new Result(p, null, null); }
    }

    private static final int MAX_INTERSECTION_ENTITIES = 60;

    /**
     * Full pipeline used by the editor: object snap first (it wins over ortho, as in AutoCAD), then
     * ortho / polar tracking relative to the base point, then grid snap.
     */
    public static Result resolve(Drawing d, Vec2 cursor, double tol, Vec2 base, SnapSettings s) {
        if (s.osnap) {
            Result r = objectSnap(d, cursor, tol, base, s);
            if (r != null) return r;
        }
        if (base != null && (s.ortho || s.polar)) {
            Result r = constrain(base, cursor, s);
            if (r != null) return r;
        }
        if (s.gridSnap && s.gridSpacing > 0) {
            double g = s.gridSpacing;
            return new Result(new Vec2(Math.round(cursor.x / g) * g, Math.round(cursor.y / g) * g), SnapType.GRID, null);
        }
        return Result.free(cursor);
    }

    /** Ortho or polar constraint of p around base; null when nothing applies. */
    public static Result constrain(Vec2 base, Vec2 p, SnapSettings s) {
        Vec2 d = p.sub(base);
        double len = d.length();
        if (len < Geom.EPS) return null;
        double ang = d.angle();
        if (s.ortho) {
            double a = Math.round(ang / (Math.PI / 2)) * (Math.PI / 2);
            // project the cursor onto the chosen axis (keeps the distance the user is pointing at)
            Vec2 dir = Vec2.polar(1, a);
            return new Result(base.add(dir.mul(d.dot(dir))), null, a);
        }
        if (s.polar && s.polarIncrementDeg > 0) {
            double inc = Math.toRadians(s.polarIncrementDeg);
            double a = Math.round(ang / inc) * inc;
            if (Math.abs(Geom.normAngle(ang - a + Math.PI) - Math.PI) <= Math.toRadians(s.polarToleranceDeg)) {
                Vec2 dir = Vec2.polar(1, a);
                return new Result(base.add(dir.mul(d.dot(dir))), null, a);
            }
        }
        return null;
    }

    public static Result objectSnap(Drawing d, Vec2 cursor, double tol, Vec2 base, SnapSettings s) {
        BBox box = new BBox(cursor.x - tol, cursor.y - tol, cursor.x + tol, cursor.y + tol);
        List<Entity> near = new ArrayList<>();
        for (Entity e : d.query(box)) if (d.isVisible(e)) near.add(e);
        if (near.isEmpty()) return null;

        Best best = new Best(cursor, tol);

        for (Entity e : near) {
            for (Entity.KeyPoint k : e.keyPoints()) {
                if (s.modes.contains(k.type)) best.offer(k.p, k.type);
            }
        }

        if (s.modes.contains(SnapType.INTERSECTION)) {
            List<Prim> prims = new ArrayList<>();
            int n = 0;
            for (Entity e : near) {
                if (n++ >= MAX_INTERSECTION_ENTITIES) break;
                for (Prim p : e.prims()) if (p.bounds().inflate(tol).contains(cursor)) prims.add(p);
            }
            for (int i = 0; i < prims.size(); i++)
                for (int j = i + 1; j < prims.size(); j++)
                    for (Vec2 v : Geom.intersect(prims.get(i), prims.get(j))) best.offer(v, SnapType.INTERSECTION);
        }

        if (base != null && (s.modes.contains(SnapType.PERPENDICULAR) || s.modes.contains(SnapType.TANGENT))) {
            for (Entity e : near) for (Prim p : e.prims()) {
                if (p instanceof Prim.Seg) {
                    Prim.Seg sg = (Prim.Seg) p;
                    if (!s.modes.contains(SnapType.PERPENDICULAR) || sg.length() < Geom.EPS) continue;
                    Vec2 f = Geom.perpendicularFoot(sg.a, sg.b, base);
                    if (Geom.distToSegment(sg.a, sg.b, f) < 1e-9 * Math.max(1, sg.length())) best.offer(f, SnapType.PERPENDICULAR);
                } else {
                    Prim.Arc a = (Prim.Arc) p;
                    double dc = base.dist(a.c);
                    if (s.modes.contains(SnapType.PERPENDICULAR) && dc > Geom.EPS) {
                        double ang = a.c.angleTo(base);
                        for (double t : new double[]{ang, ang + Math.PI})
                            if (a.containsAngle(t)) best.offer(a.pointAt(t), SnapType.PERPENDICULAR);
                    }
                    if (s.modes.contains(SnapType.TANGENT) && dc > a.r) {
                        double ang = a.c.angleTo(base), off = Math.acos(a.r / dc);
                        for (double t : new double[]{ang + off, ang - off})
                            if (a.containsAngle(t)) best.offer(a.pointAt(t), SnapType.TANGENT);
                    }
                }
            }
        }

        if (best.p == null && s.modes.contains(SnapType.NEAREST)) {
            for (Entity e : near) for (Prim p : e.prims()) best.offer(p.nearest(cursor), SnapType.NEAREST);
        }

        return best.p == null ? null : new Result(best.p, best.type, null);
    }

    private static final class Best {
        final Vec2 cursor; final double tol;
        Vec2 p; SnapType type; double score = Double.POSITIVE_INFINITY;
        Best(Vec2 cursor, double tol) { this.cursor = cursor; this.tol = tol; }
        void offer(Vec2 v, SnapType t) {
            double dist = v.dist(cursor);
            if (dist > tol) return;
            double sc = dist + t.priority * tol * 0.12;
            if (sc < score) { score = sc; p = v; type = t; }
        }
    }
}

package com.mycad.core.model;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;
import com.mycad.core.snap.SnapType;

import java.util.ArrayList;
import java.util.List;

/**
 * Base class of every drawing object. Geometry is stored in world units with double precision.
 * Display properties follow AutoCAD conventions: null colour / linetype and negative lineweight
 * mean "ByLayer".
 */
public abstract class Entity {
    long id;
    public String layer = Layer.DEFAULT;
    /** ARGB colour, or null for ByLayer. */
    public Integer color;
    /** Lineweight in mm, or a negative value for ByLayer. */
    public double lineweight = -1;
    /** Linetype name, or null for ByLayer. */
    public String linetype;

    public long id() { return id; }

    /** Short upper-case type name, e.g. LINE. */
    public abstract String type();
    public abstract BBox bounds();
    /** Breaks the entity down into segments and arcs for picking, snapping and intersections. */
    public abstract List<Prim> prims();
    /** Characteristic points: endpoints, midpoints, centres, quadrants, insertion points. */
    public abstract void keyPoints(List<KeyPoint> out);
    public abstract void transform(Transform t);
    protected abstract Entity newCopy();

    /** Length along the geometry (NaN when not meaningful). */
    public double length() {
        double s = 0;
        for (Prim p : prims()) {
            if (p instanceof Prim.Seg) s += ((Prim.Seg) p).length();
            else s += ((Prim.Arc) p).length();
        }
        return s;
    }

    /** Enclosed area for closed shapes, NaN otherwise. */
    public double area() { return Double.NaN; }

    /** Copies geometry and display properties; the copy has no id until added to a drawing. */
    public final Entity copy() {
        Entity e = newCopy();
        e.layer = layer;
        e.color = color;
        e.lineweight = lineweight;
        e.linetype = linetype;
        e.id = 0;
        return e;
    }

    /** Same as copy() but keeps the id: used by undo snapshots. */
    public final Entity snapshot() {
        Entity e = copy();
        e.id = id;
        return e;
    }

    public double distance(Vec2 p) {
        double best = Double.POSITIVE_INFINITY;
        for (Prim pr : prims()) best = Math.min(best, pr.distance(p));
        return best;
    }

    /** True when any part of the entity lies inside or crosses the box (crossing selection). */
    public boolean crosses(BBox box) {
        if (!bounds().intersects(box)) return false;
        if (box.contains(bounds())) return true;
        for (Prim p : prims()) {
            if (p instanceof Prim.Seg) {
                Prim.Seg s = (Prim.Seg) p;
                if (Geom.segmentIntersectsBox(s.a, s.b, box)) return true;
            } else {
                Prim.Arc a = (Prim.Arc) p;
                int n = Math.max(8, (int) Math.ceil(a.sweep / (Math.PI / 32)));
                Vec2 prev = a.pointAt(a.start);
                for (int i = 1; i <= n; i++) {
                    Vec2 cur = a.pointAt(a.start + a.sweep * i / n);
                    if (Geom.segmentIntersectsBox(prev, cur, box)) return true;
                    prev = cur;
                }
            }
        }
        return false;
    }

    /** Grip points shown when selected; dragging one calls {@link #moveGrip}. */
    public List<Vec2> grips() {
        List<Vec2> l = new ArrayList<>();
        for (KeyPoint k : keyPoints()) l.add(k.p);
        return l;
    }

    /** Moves grip i to `to`. Default: moves the whole entity. Mutates this entity (use on a snapshot). */
    public void moveGrip(int i, Vec2 to) {
        List<Vec2> g = grips();
        if (i < 0 || i >= g.size()) return;
        transform(com.mycad.core.geom.Transform.translate(to.sub(g.get(i))));
    }

    public List<KeyPoint> keyPoints() {
        List<KeyPoint> l = new ArrayList<>();
        keyPoints(l);
        return l;
    }

    /** A characteristic point with its snap category. */
    public static final class KeyPoint {
        public final Vec2 p;
        public final SnapType type;
        public KeyPoint(Vec2 p, SnapType type) { this.p = p; this.type = type; }
    }
}

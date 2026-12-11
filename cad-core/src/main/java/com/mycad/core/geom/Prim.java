package com.mycad.core.geom;

/**
 * Elementary geometric primitive used by snapping, picking and intersection:
 * every entity breaks down into straight segments and circular arcs.
 */
public abstract class Prim {
    public abstract BBox bounds();
    public abstract Vec2 nearest(Vec2 p);
    public double distance(Vec2 p) { return nearest(p).dist(p); }

    /** Straight segment a→b. */
    public static final class Seg extends Prim {
        public final Vec2 a, b;
        public Seg(Vec2 a, Vec2 b) { this.a = a; this.b = b; }
        @Override public BBox bounds() { return BBox.of(a, b); }
        @Override public Vec2 nearest(Vec2 p) { return Geom.nearestOnSegment(a, b, p); }
        public double length() { return a.dist(b); }
    }

    /** Circular arc, counter-clockwise from start, sweeping `sweep` radians (2π = full circle). */
    public static final class Arc extends Prim {
        public final Vec2 c;
        public final double r, start, sweep;
        public Arc(Vec2 c, double r, double start, double sweep) {
            this.c = c; this.r = r; this.start = Geom.normAngle(start); this.sweep = sweep;
        }
        public boolean isFull() { return sweep >= Geom.TWO_PI - 1e-12; }
        public double end() { return start + sweep; }
        public Vec2 pointAt(double ang) { return c.add(Vec2.polar(r, ang)); }
        public boolean containsAngle(double ang) { return isFull() || Geom.angleInSweep(ang, start, sweep); }
        @Override public BBox bounds() { return Geom.arcBounds(c, r, start, sweep); }
        @Override public Vec2 nearest(Vec2 p) { return Geom.nearestOnArc(this, p); }
        public double length() { return r * sweep; }
    }
}

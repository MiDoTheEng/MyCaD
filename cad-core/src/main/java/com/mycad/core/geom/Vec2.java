package com.mycad.core.geom;

/** Immutable 2D point / vector in world (drawing) units. Always double precision. */
public final class Vec2 {
    public static final Vec2 ZERO = new Vec2(0, 0);

    public final double x;
    public final double y;

    public Vec2(double x, double y) {
        this.x = x;
        this.y = y;
    }

    public static Vec2 polar(double length, double angleRad) {
        return new Vec2(length * Math.cos(angleRad), length * Math.sin(angleRad));
    }

    public Vec2 add(Vec2 o) { return new Vec2(x + o.x, y + o.y); }
    public Vec2 sub(Vec2 o) { return new Vec2(x - o.x, y - o.y); }
    public Vec2 mul(double k) { return new Vec2(x * k, y * k); }
    public double dot(Vec2 o) { return x * o.x + y * o.y; }
    public double cross(Vec2 o) { return x * o.y - y * o.x; }
    public double length() { return Math.hypot(x, y); }
    public double lengthSq() { return x * x + y * y; }
    public double dist(Vec2 o) { return Math.hypot(x - o.x, y - o.y); }
    /** Angle of this vector, radians in (-PI, PI]. */
    public double angle() { return Math.atan2(y, x); }
    /** Angle from this point to another point, radians. */
    public double angleTo(Vec2 o) { return Math.atan2(o.y - y, o.x - x); }

    public Vec2 normalized() {
        double l = length();
        return l < Geom.EPS ? ZERO : new Vec2(x / l, y / l);
    }

    public Vec2 perp() { return new Vec2(-y, x); }

    public Vec2 rotate(double angleRad) {
        double c = Math.cos(angleRad), s = Math.sin(angleRad);
        return new Vec2(x * c - y * s, x * s + y * c);
    }

    public Vec2 rotateAround(Vec2 center, double angleRad) {
        return sub(center).rotate(angleRad).add(center);
    }

    public Vec2 lerp(Vec2 o, double t) { return new Vec2(x + (o.x - x) * t, y + (o.y - y) * t); }
    public Vec2 mid(Vec2 o) { return lerp(o, 0.5); }

    public boolean near(Vec2 o, double tol) { return dist(o) <= tol; }

    @Override public boolean equals(Object o) {
        if (!(o instanceof Vec2)) return false;
        Vec2 v = (Vec2) o;
        return Double.compare(x, v.x) == 0 && Double.compare(y, v.y) == 0;
    }

    @Override public int hashCode() { return Double.hashCode(x) * 31 + Double.hashCode(y); }

    @Override public String toString() { return "(" + x + ", " + y + ")"; }
}

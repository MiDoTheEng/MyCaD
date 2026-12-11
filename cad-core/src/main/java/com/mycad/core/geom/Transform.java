package com.mycad.core.geom;

/**
 * 2D affine transform  x' = a*x + c*y + e ;  y' = b*x + d*y + f.
 * Editing commands only build similarity transforms (move, rotate, uniform scale, mirror),
 * so circles and arcs stay circles and arcs.
 */
public final class Transform {
    public final double a, b, c, d, e, f;

    public Transform(double a, double b, double c, double d, double e, double f) {
        this.a = a; this.b = b; this.c = c; this.d = d; this.e = e; this.f = f;
    }

    public static final Transform IDENTITY = new Transform(1, 0, 0, 1, 0, 0);

    public static Transform translate(double dx, double dy) { return new Transform(1, 0, 0, 1, dx, dy); }
    public static Transform translate(Vec2 v) { return translate(v.x, v.y); }

    public static Transform rotate(Vec2 center, double angleRad) {
        double cs = Math.cos(angleRad), sn = Math.sin(angleRad);
        // T(center) * R * T(-center)
        double e = center.x - cs * center.x + sn * center.y;
        double f = center.y - sn * center.x - cs * center.y;
        return new Transform(cs, sn, -sn, cs, e, f);
    }

    public static Transform scale(Vec2 base, double k) {
        return new Transform(k, 0, 0, k, base.x - k * base.x, base.y - k * base.y);
    }

    /** Mirror about the line through p1 and p2. */
    public static Transform mirror(Vec2 p1, Vec2 p2) {
        double ang = p1.angleTo(p2);
        double c2 = Math.cos(2 * ang), s2 = Math.sin(2 * ang);
        // reflection matrix [c2 s2; s2 -c2] about a line through the origin, then shift
        double e = p1.x - (c2 * p1.x + s2 * p1.y);
        double f = p1.y - (s2 * p1.x - c2 * p1.y);
        return new Transform(c2, s2, s2, -c2, e, f);
    }

    public Vec2 apply(Vec2 p) { return new Vec2(a * p.x + c * p.y + e, b * p.x + d * p.y + f); }

    /** Applies only the linear part (no translation). */
    public Vec2 applyVector(Vec2 v) { return new Vec2(a * v.x + c * v.y, b * v.x + d * v.y); }

    public double determinant() { return a * d - b * c; }

    /** Uniform scale factor (valid for similarity transforms). */
    public double scaleFactor() { return Math.sqrt(Math.abs(determinant())); }

    public boolean isMirroring() { return determinant() < 0; }

    /** Rotation angle of the linear part. */
    public double rotationAngle() { return Math.atan2(b, a); }

    /** this ∘ other : apply other first, then this. */
    public Transform compose(Transform o) {
        return new Transform(
                a * o.a + c * o.b, b * o.a + d * o.b,
                a * o.c + c * o.d, b * o.c + d * o.d,
                a * o.e + c * o.f + e, b * o.e + d * o.f + f);
    }
}

package com.mycad.core.geom;

/** Axis-aligned bounding box. Empty when minX > maxX. Mutable for fast accumulation. */
public final class BBox {
    public double minX = Double.POSITIVE_INFINITY, minY = Double.POSITIVE_INFINITY;
    public double maxX = Double.NEGATIVE_INFINITY, maxY = Double.NEGATIVE_INFINITY;

    public BBox() {}

    public BBox(double minX, double minY, double maxX, double maxY) {
        this.minX = Math.min(minX, maxX);
        this.minY = Math.min(minY, maxY);
        this.maxX = Math.max(minX, maxX);
        this.maxY = Math.max(minY, maxY);
    }

    public static BBox of(Vec2 a, Vec2 b) { return new BBox(a.x, a.y, b.x, b.y); }

    public boolean isEmpty() { return minX > maxX || minY > maxY; }

    public BBox add(Vec2 p) { return add(p.x, p.y); }

    public BBox add(double x, double y) {
        if (x < minX) minX = x;
        if (y < minY) minY = y;
        if (x > maxX) maxX = x;
        if (y > maxY) maxY = y;
        return this;
    }

    public BBox add(BBox o) {
        if (o.isEmpty()) return this;
        add(o.minX, o.minY);
        return add(o.maxX, o.maxY);
    }

    public BBox inflate(double d) {
        if (isEmpty()) return this;
        return new BBox(minX - d, minY - d, maxX + d, maxY + d);
    }

    public double width() { return isEmpty() ? 0 : maxX - minX; }
    public double height() { return isEmpty() ? 0 : maxY - minY; }
    public Vec2 center() { return new Vec2((minX + maxX) / 2, (minY + maxY) / 2); }

    public boolean intersects(BBox o) {
        return !isEmpty() && !o.isEmpty()
                && minX <= o.maxX && maxX >= o.minX && minY <= o.maxY && maxY >= o.minY;
    }

    /** True when o lies completely inside this box. */
    public boolean contains(BBox o) {
        return !isEmpty() && !o.isEmpty()
                && o.minX >= minX && o.maxX <= maxX && o.minY >= minY && o.maxY <= maxY;
    }

    public boolean contains(Vec2 p) {
        return p.x >= minX && p.x <= maxX && p.y >= minY && p.y <= maxY;
    }

    public BBox copy() { BBox b = new BBox(); b.add(this); return b; }

    @Override public String toString() { return "BBox[" + minX + "," + minY + " .. " + maxX + "," + maxY + "]"; }
}

package com.mycad.core.cmd;

import com.mycad.core.geom.Vec2;

/**
 * Parses typed coordinates, AutoCAD style:
 * <pre>
 *   x,y        absolute cartesian (# prefix also accepted: #x,y)
 *   @dx,dy     relative to the last point
 *   d&lt;a       absolute polar  (distance, angle in degrees from +X, CCW)
 *   @d&lt;a      relative polar
 * </pre>
 * Plain numbers are not coordinates (they are distances/values handled by the command).
 */
public final class CoordInput {
    private CoordInput() {}

    /** Returns the point, or null when the text is not a coordinate. */
    public static Vec2 parse(String text, Vec2 last) {
        if (text == null) return null;
        String s = text.trim().replace(" ", "");
        if (s.isEmpty()) return null;
        boolean rel = false;
        if (s.startsWith("@")) { rel = true; s = s.substring(1); }
        else if (s.startsWith("#")) s = s.substring(1);
        if (rel && s.isEmpty()) return last; // "@" alone = last point
        Vec2 v;
        int lt = s.indexOf('<');
        int comma = s.indexOf(',');
        try {
            if (lt > 0 && comma < 0) {
                double d = Double.parseDouble(s.substring(0, lt));
                double a = Math.toRadians(Double.parseDouble(s.substring(lt + 1)));
                v = Vec2.polar(d, a);
            } else if (comma > 0 && lt < 0) {
                String[] parts = s.split(",");
                if (parts.length < 2 || parts.length > 3) return null; // optional z ignored
                v = new Vec2(Double.parseDouble(parts[0]), Double.parseDouble(parts[1]));
            } else {
                return null;
            }
        } catch (NumberFormatException e) {
            return null;
        }
        if (rel) {
            if (last == null) return null;
            return last.add(v);
        }
        return v;
    }

    /** Parses a plain number, or returns NaN. */
    public static double number(String text) {
        try {
            String s = text.trim();
            if (s.isEmpty()) return Double.NaN;
            return Double.parseDouble(s);
        } catch (NumberFormatException e) {
            return Double.NaN;
        }
    }
}

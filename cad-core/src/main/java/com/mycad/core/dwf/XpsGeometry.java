package com.mycad.core.dwf;

import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;

import java.util.ArrayList;
import java.util.List;

/**
 * XPS path geometry: the abbreviated "mini-language" (M L H V C Q S A Z F, absolute and relative)
 * and the element form (PathFigure + segments) both build {@link Figure}s. Figures are emitted as
 * CAD entities: straight runs → polylines/lines, circular arcs → exact ARC entities (when the
 * transform keeps them circular), Béziers → flattened polylines.
 */
final class XpsGeometry {
    private XpsGeometry() {}

    static final class Seg {
        final char kind;        // 'L' line, 'C' cubic, 'Q' quad, 'A' arc
        final Vec2 p1, p2, end;
        final double rx, ry, rot;
        final boolean large, sweepCw;
        Seg(char kind, Vec2 p1, Vec2 p2, Vec2 end, double rx, double ry, double rot, boolean large, boolean sweepCw) {
            this.kind = kind; this.p1 = p1; this.p2 = p2; this.end = end;
            this.rx = rx; this.ry = ry; this.rot = rot; this.large = large; this.sweepCw = sweepCw;
        }
        static Seg line(Vec2 e) { return new Seg('L', null, null, e, 0, 0, 0, false, false); }
    }

    static final class Figure {
        Vec2 start;
        final List<Seg> segs = new ArrayList<>();
        boolean closed;
        boolean filled = true;
    }

    // ------------------------------------------------------------------ mini-language
    static List<Figure> parse(String data) {
        List<Figure> figs = new ArrayList<>();
        if (data == null) return figs;
        Tok t = new Tok(data);
        Figure f = null;
        Vec2 cur = Vec2.ZERO, lastCtrl = null;
        char cmd = 0;
        while (t.more()) {
            char c = t.peekCmd();
            if (c != 0) { cmd = c; t.i++; }
            else if (cmd == 0) throw new IllegalArgumentException("path data must start with a command");
            boolean rel = Character.isLowerCase(cmd);
            Vec2 base = rel ? cur : Vec2.ZERO;
            switch (Character.toUpperCase(cmd)) {
                case 'F': t.num(); break;                          // fill rule
                case 'M': {
                    cur = rel ? cur.add(t.pt()) : t.pt();
                    f = new Figure(); f.start = cur; figs.add(f);
                    cmd = rel ? 'l' : 'L';                        // implicit lineto after moveto
                    lastCtrl = null;
                    break;
                }
                case 'L': cur = base.add(t.pt()); f = ensure(f, figs, cur); f.segs.add(Seg.line(cur)); lastCtrl = null; break;
                case 'H': cur = new Vec2(rel ? cur.x + t.num() : t.num(), cur.y); f = ensure(f, figs, cur); f.segs.add(Seg.line(cur)); lastCtrl = null; break;
                case 'V': cur = new Vec2(cur.x, rel ? cur.y + t.num() : t.num()); f = ensure(f, figs, cur); f.segs.add(Seg.line(cur)); lastCtrl = null; break;
                case 'C': {
                    Vec2 a = base.add(t.pt()), b2 = base.add(t.pt()), e = base.add(t.pt());
                    f = ensure(f, figs, cur); f.segs.add(new Seg('C', a, b2, e, 0, 0, 0, false, false));
                    lastCtrl = b2; cur = e; break;
                }
                case 'S': {
                    Vec2 a = lastCtrl == null ? cur : cur.add(cur.sub(lastCtrl));
                    Vec2 b2 = base.add(t.pt()), e = base.add(t.pt());
                    f = ensure(f, figs, cur); f.segs.add(new Seg('C', a, b2, e, 0, 0, 0, false, false));
                    lastCtrl = b2; cur = e; break;
                }
                case 'Q': {
                    Vec2 a = base.add(t.pt()), e = base.add(t.pt());
                    f = ensure(f, figs, cur); f.segs.add(new Seg('Q', a, null, e, 0, 0, 0, false, false));
                    lastCtrl = null; cur = e; break;
                }
                case 'A': {
                    double rx = t.num(), ry = t.num(), rot = t.num();
                    boolean large = t.num() != 0, sweep = t.num() != 0;
                    Vec2 e = base.add(t.pt());
                    f = ensure(f, figs, cur); f.segs.add(new Seg('A', null, null, e, rx, ry, rot, large, sweep));
                    lastCtrl = null; cur = e; break;
                }
                case 'Z':
                    if (f != null) { f.closed = true; cur = f.start; f = null; }
                    lastCtrl = null;
                    break;
                default: throw new IllegalArgumentException("unknown path command " + cmd);
            }
        }
        return figs;
    }

    private static Figure ensure(Figure f, List<Figure> figs, Vec2 cur) {
        if (f != null) return f;
        Figure n = new Figure();
        n.start = cur;
        figs.add(n);
        return n;
    }

    private static final class Tok {
        final String s; int i;
        Tok(String s) { this.s = s; }
        void ws() { while (i < s.length() && (Character.isWhitespace(s.charAt(i)) || s.charAt(i) == ',')) i++; }
        boolean more() { ws(); return i < s.length(); }
        char peekCmd() {
            ws();
            char c = s.charAt(i);
            return "MLHVCQSAZFmlhvcqsazf".indexOf(c) >= 0 ? c : 0;
        }
        double num() {
            ws();
            int st = i;
            if (i < s.length() && (s.charAt(i) == '-' || s.charAt(i) == '+')) i++;
            while (i < s.length()) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '.') i++;
                else if ((c == 'e' || c == 'E') && i + 1 < s.length() && "+-0123456789".indexOf(s.charAt(i + 1)) >= 0) i += 2;
                else break;
            }
            if (st == i) throw new IllegalArgumentException("number expected at " + i);
            return Double.parseDouble(s.substring(st, i));
        }
        Vec2 pt() { double x = num(); double y = num(); return new Vec2(x, y); }
    }

    static List<Vec2> points(String s) {
        List<Vec2> l = new ArrayList<>();
        if (s == null) return l;
        Tok t = new Tok(s);
        while (t.more()) l.add(t.pt());
        return l;
    }

    static Vec2 point(String s) { List<Vec2> l = points(s); return l.isEmpty() ? Vec2.ZERO : l.get(0); }

    // ------------------------------------------------------------------ emission
    /**
     * Emits figures. `m` maps XPS page units to paper mm (with Y flipped), so it mirrors:
     * circular arcs are converted with that in mind.
     */
    static void emit(List<Figure> figs, Transform m, boolean filled, int color, Sink out, String layer) {
        double k = m.scaleFactor();
        boolean uniform = Math.abs(Math.hypot(m.a, m.b) - Math.hypot(m.c, m.d)) < 1e-9 * Math.max(1, k)
                && Math.abs(m.a * m.c + m.b * m.d) < 1e-9 * Math.max(1, k * k);
        for (Figure f : figs) {
            boolean fill = filled && f.filled;
            List<Vec2> run = new ArrayList<>();
            run.add(m.apply(f.start));
            Vec2 cur = f.start;
            boolean allStraight = true, split = false;
            for (Seg s : f.segs) if (s.kind != 'L') { allStraight = false; break; }
            for (Seg s : f.segs) {
                switch (s.kind) {
                    case 'L': run.add(m.apply(s.end)); break;
                    case 'C': for (int j = 1; j <= 16; j++) run.add(m.apply(cubic(cur, s.p1, s.p2, s.end, j / 16.0))); break;
                    case 'Q': for (int j = 1; j <= 12; j++) run.add(m.apply(quad(cur, s.p1, s.end, j / 12.0))); break;
                    case 'A': {
                        if (!fill && uniform && Math.abs(s.rx - s.ry) < 1e-9 * Math.max(1, s.rx) && s.rx > 0) {
                            // flush the straight run, emit an exact arc
                            flush(run, false, false, color, out, layer);
                            exactArc(cur, s, m, color, out, layer);
                            split = true;
                            run = new ArrayList<>();
                            run.add(m.apply(s.end));
                        } else {
                            for (Vec2 v : flattenArc(cur, s)) run.add(m.apply(v));
                        }
                        break;
                    }
                    default: break;
                }
                cur = s.end;
            }
            if (split) {
                if (f.closed && cur.dist(f.start) > 1e-12) run.add(m.apply(f.start));
                flush(run, false, false, color, out, layer);
                continue;
            }
            boolean closed = f.closed || fill;
            flush(run, closed && run.size() > 2, fill, color, out, layer);
        }
    }

    private static void flush(List<Vec2> run, boolean closed, boolean fill, int color, Sink out, String layer) {
        if (run.size() < 2) return;
        out.polyline(run, closed, fill, color, layer);
    }

    private static Vec2 cubic(Vec2 p0, Vec2 p1, Vec2 p2, Vec2 p3, double t) {
        double u = 1 - t;
        return p0.mul(u * u * u).add(p1.mul(3 * u * u * t)).add(p2.mul(3 * u * t * t)).add(p3.mul(t * t * t));
    }

    private static Vec2 quad(Vec2 p0, Vec2 p1, Vec2 p2, double t) {
        double u = 1 - t;
        return p0.mul(u * u).add(p1.mul(2 * u * t)).add(p2.mul(t * t));
    }

    /** SVG/XPS endpoint arc → centre form. Returns {cx, cy, rx, ry, theta1, dtheta, phi} or null. */
    static double[] centre(Vec2 p0, Seg s) {
        double rx = Math.abs(s.rx), ry = Math.abs(s.ry);
        if (rx < 1e-12 || ry < 1e-12 || p0.dist(s.end) < 1e-12) return null;
        double phi = Math.toRadians(s.rot);
        double cs = Math.cos(phi), sn = Math.sin(phi);
        double dx = (p0.x - s.end.x) / 2, dy = (p0.y - s.end.y) / 2;
        double x1 = cs * dx + sn * dy, y1 = -sn * dx + cs * dy;
        double lam = (x1 * x1) / (rx * rx) + (y1 * y1) / (ry * ry);
        if (lam > 1) { double r = Math.sqrt(lam); rx *= r; ry *= r; }
        double num = rx * rx * ry * ry - rx * rx * y1 * y1 - ry * ry * x1 * x1;
        double den = rx * rx * y1 * y1 + ry * ry * x1 * x1;
        double co = den == 0 ? 0 : Math.sqrt(Math.max(0, num / den));
        // XPS: SweepDirection Clockwise (y-down) corresponds to SVG sweep-flag = 1
        if (s.large == s.sweepCw) co = -co;
        double cxp = co * rx * y1 / ry, cyp = -co * ry * x1 / rx;
        double cx = cs * cxp - sn * cyp + (p0.x + s.end.x) / 2;
        double cy = sn * cxp + cs * cyp + (p0.y + s.end.y) / 2;
        double t1 = Math.atan2((y1 - cyp) / ry, (x1 - cxp) / rx);
        double t2 = Math.atan2((-y1 - cyp) / ry, (-x1 - cxp) / rx);
        double dt = t2 - t1;
        if (s.sweepCw && dt < 0) dt += 2 * Math.PI;
        if (!s.sweepCw && dt > 0) dt -= 2 * Math.PI;
        return new double[]{cx, cy, rx, ry, t1, dt, phi};
    }

    static List<Vec2> flattenArc(Vec2 p0, Seg s) {
        List<Vec2> l = new ArrayList<>();
        double[] c = centre(p0, s);
        if (c == null) { l.add(s.end); return l; }
        int n = Math.max(4, (int) Math.ceil(Math.abs(c[5]) / (Math.PI / 24)));
        double cs = Math.cos(c[6]), sn = Math.sin(c[6]);
        for (int j = 1; j <= n; j++) {
            double a = c[4] + c[5] * j / n;
            double x = c[2] * Math.cos(a), y = c[3] * Math.sin(a);
            l.add(new Vec2(c[0] + cs * x - sn * y, c[1] + sn * x + cs * y));
        }
        l.set(l.size() - 1, s.end);
        return l;
    }

    private static void exactArc(Vec2 p0, Seg s, Transform m, int color, Sink out, String layer) {
        double[] c = centre(p0, s);
        if (c == null) return;
        Vec2 ctr = m.apply(new Vec2(c[0], c[1]));
        double r = c[2] * m.scaleFactor();
        Vec2 a = m.apply(p0), b = m.apply(s.end);
        // decide CCW order in the (possibly mirrored) output space using the arc midpoint
        double mid = c[4] + c[5] / 2;
        double cs = Math.cos(c[6]), sn = Math.sin(c[6]);
        Vec2 mp = m.apply(new Vec2(c[0] + cs * c[2] * Math.cos(mid) - sn * c[3] * Math.sin(mid),
                c[1] + sn * c[2] * Math.cos(mid) + cs * c[3] * Math.sin(mid)));
        double sa = ctr.angleTo(a), ea = ctr.angleTo(b), ma = ctr.angleTo(mp);
        boolean ccwContainsMid = Geom.angleInSweep(ma, sa, Geom.normAngle(ea - sa));
        if (Math.abs(Math.abs(c[5]) - 2 * Math.PI) < 1e-9) { out.circle(ctr, r, color, layer); return; }
        if (ccwContainsMid) out.arc(ctr, r, sa, ea, color, layer);
        else out.arc(ctr, r, ea, sa, color, layer);
    }
}

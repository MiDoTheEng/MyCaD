package com.mycad.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;

/**
 * Draws drawing entities on any Android Canvas: the screen workspace and PDF pages share it.
 * World → canvas: x * scale + offX, -y * scale + offY (double precision until the last step).
 */
final class Renderer {
    double scale = 1, offX, offY;
    /** Screen density (px per dp) or, for print, canvas units per mm-of-lineweight base. */
    float unit = 1;
    boolean lineweights = true;
    /** Print mode: white/near-white objects are drawn black, lineweights are true to paper. */
    boolean print;

    final Paint ent = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    /** Cap height → font em size (Android text size is the em). */
    static final float CAP_TO_EM = 1f / 0.72f;

    Renderer() {
        ent.setStyle(Paint.Style.STROKE);
        ent.setStrokeCap(Paint.Cap.ROUND);
        ent.setStrokeJoin(Paint.Join.ROUND);
        fill.setStyle(Paint.Style.FILL);
        text.setStyle(Paint.Style.FILL);
    }

    float sx(double x) { return (float) (x * scale + offX); }
    float sy(double y) { return (float) (-y * scale + offY); }

    private int printColor(int c) {
        if (!print) return c;
        int r = (c >> 16) & 0xFF, g = (c >> 8) & 0xFF, b = c & 0xFF;
        if (r > 200 && g > 200 && b > 200) return (c & 0xFF000000) | 0x000000; // white on paper → black
        return c;
    }

    float strokeFor(double lwMm) {
        if (print) return (float) Math.max(0.1, (lwMm <= 0 ? 0.18 : lwMm) * unit);
        if (!lineweights || lwMm <= 0.25) return 0.9f * unit;
        return (float) Math.min(6 * unit, lwMm / 0.25 * 0.9 * unit);
    }

    /** Draws all visible entities intersecting `vis`. */
    void drawAll(Canvas c, Drawing d, BBox vis) {
        double tiny = 0.6 / scale;
        for (Entity e : d.query(vis)) {
            if (!d.isVisible(e)) continue;
            BBox bb = e.bounds();
            if (!(e instanceof Entities.Text) && bb.width() < tiny && bb.height() < tiny) continue; // sub-pixel
            Layer l = d.layer(e.layer);
            int color = printColor(d.effectiveColor(e));
            int alpha = l == null ? 255 : Math.round(255 * (100 - Math.min(90, l.transparency)) / 100f);
            int argb = (color & 0x00FFFFFF) | (alpha << 24);
            ent.setColor(argb);
            fill.setColor(argb);
            text.setColor(argb);
            ent.setStrokeWidth(strokeFor(d.effectiveLineweight(e)));
            draw(c, e, ent);
        }
    }

    /** Draws one entity with a stroke paint (fills and text use matching fill paints). */
    void draw(Canvas c, Entity e, Paint p) {
        if (e instanceof Entities.Line) {
            Entities.Line l = (Entities.Line) e;
            c.drawLine(sx(l.a.x), sy(l.a.y), sx(l.b.x), sy(l.b.y), p);
        } else if (e instanceof Entities.Polyline) {
            Entities.Polyline pl = (Entities.Polyline) e;
            if (pl.pts.isEmpty()) return;
            path.reset();
            Vec2 f = pl.pts.get(0);
            path.moveTo(sx(f.x), sy(f.y));
            for (int i = 1; i < pl.pts.size(); i++) { Vec2 v = pl.pts.get(i); path.lineTo(sx(v.x), sy(v.y)); }
            if (pl.closed) path.close();
            if (pl.filled && p == ent) c.drawPath(path, fill);
            else c.drawPath(path, p);
        } else if (e instanceof Entities.Circle) {
            Entities.Circle ci = (Entities.Circle) e;
            float r = (float) (ci.r * scale);
            if (r < 0.5f) { c.drawPoint(sx(ci.c.x), sy(ci.c.y), p); return; }
            c.drawCircle(sx(ci.c.x), sy(ci.c.y), r, p);
        } else if (e instanceof Entities.Arc) {
            Entities.Arc a = (Entities.Arc) e;
            arc(c, a.c, a.r, a.start, a.sweep(), p);
        } else if (e instanceof Entities.Point) {
            Entities.Point pt = (Entities.Point) e;
            float x = sx(pt.p.x), y = sy(pt.p.y), s = 4 * (print ? unit * 0.5f : unit);
            c.drawLine(x - s, y, x + s, y, p);
            c.drawLine(x, y - s, x, y + s, p);
        } else if (e instanceof Entities.Text) {
            drawText(c, (Entities.Text) e, p);
        } else if (e instanceof Entities.Dim) {
            drawDim(c, (Entities.Dim) e, p);
        } else {
            // generic: CLOUD, LEADER and future types draw their primitives
            for (Prim pr : e.prims()) {
                if (pr instanceof Prim.Seg) {
                    Prim.Seg s = (Prim.Seg) pr;
                    c.drawLine(sx(s.a.x), sy(s.a.y), sx(s.b.x), sy(s.b.y), p);
                } else {
                    Prim.Arc a = (Prim.Arc) pr;
                    arc(c, a.c, a.r, a.start, a.sweep, p);
                }
            }
            if (e instanceof Entities.Leader && p == ent) {
                Vec2[] h = ((Entities.Leader) e).arrowHead();
                if (h != null) {
                    path.reset();
                    path.moveTo(sx(h[0].x), sy(h[0].y));
                    path.lineTo(sx(h[1].x), sy(h[1].y));
                    path.lineTo(sx(h[2].x), sy(h[2].y));
                    path.close();
                    c.drawPath(path, fill);
                }
            }
        }
    }

    private void drawDim(Canvas c, Entities.Dim d, Paint p) {
        for (Prim pr : d.prims()) {
            Prim.Seg s = (Prim.Seg) pr;
            c.drawLine(sx(s.a.x), sy(s.a.y), sx(s.b.x), sy(s.b.y), p);
        }
        Paint fp = p == ent ? fill : p;
        Paint.Style old = fp.getStyle();
        fp.setStyle(Paint.Style.FILL);
        for (Vec2[] h : d.arrowHeads()) {
            path.reset();
            path.moveTo(sx(h[0].x), sy(h[0].y));
            path.lineTo(sx(h[1].x), sy(h[1].y));
            path.lineTo(sx(h[2].x), sy(h[2].y));
            path.close();
            c.drawPath(path, fp);
        }
        float size = (float) (d.textHeight * scale * CAP_TO_EM);
        if (size >= 2f && size < 4000) {
            Paint tp = p == ent ? text : p;
            float oldSize = tp.getTextSize();
            tp.setTextSize(size);
            String s = d.text();
            float w = tp.measureText(s);
            Vec2 at = d.textPos();
            float x = sx(at.x), y = sy(at.y);
            c.save();
            c.rotate((float) -Math.toDegrees(d.textAngle()), x, y);
            c.drawText(s, x - w / 2, y, tp);
            c.restore();
            tp.setTextSize(oldSize);
        }
        fp.setStyle(old);
    }

    private void arc(Canvas c, Vec2 center, double radius, double start, double sweep, Paint p) {
        float cx = sx(center.x), cy = sy(center.y), r = (float) (radius * scale);
        rect.set(cx - r, cy - r, cx + r, cy + r);
        // world CCW from start becomes a clockwise screen sweep starting at -(start+sweep)
        c.drawArc(rect, (float) -Math.toDegrees(start + sweep), (float) Math.toDegrees(sweep), false, p);
    }

    private void drawText(Canvas c, Entities.Text t, Paint p) {
        float size = (float) (t.height * scale * CAP_TO_EM);
        float x = sx(t.p.x), y = sy(t.p.y);
        if (size < 2f && !print) {
            float w = (float) (t.approxWidth() * scale);
            c.save();
            c.rotate((float) -Math.toDegrees(t.rotation), x, y);
            c.drawLine(x, y, x + Math.max(1, w), y, p);
            c.restore();
            return;
        }
        if (size > 4000) return;
        Paint tp = p == ent ? text : p;
        Paint.Style old = tp.getStyle();
        if (tp != text) tp.setStyle(Paint.Style.FILL);
        float oldSize = tp.getTextSize();
        tp.setTextSize(size);
        c.save();
        c.rotate((float) -Math.toDegrees(t.rotation), x, y);
        c.drawText(t.text, x, y, tp);
        c.restore();
        tp.setTextSize(oldSize);
        tp.setStyle(old);
    }
}

package com.mycad.core.dwf;

import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;

import java.util.List;

/** Receives decoded DWF primitives (already in paper millimetres) and adds them to a drawing. */
final class Sink {
    final Drawing d;
    final DwfReport rep;
    private final String layerPrefix;

    Sink(Drawing d, DwfReport rep, String layerPrefix) {
        this.d = d;
        this.rep = rep;
        this.layerPrefix = layerPrefix;
    }

    String layer(String name) {
        String n = layerPrefix + (name == null || name.isEmpty() ? "" : "-" + name);
        if (d.layer(n) == null) {
            Layer l = new Layer(n, 0xFFFFFFFF);
            l.locked = true;      // reference content: snap and measure, unlock to edit
            l.lineweight = 0.18;
            d.addLayer(l);
        }
        return n;
    }

    private void put(Entity e, String layer, int color, String kind) {
        e.layer = layer(layer);
        e.color = color | 0xFF000000;
        d.add(e);
        rep.conv(kind);
    }

    void line(Vec2 a, Vec2 b, int color, String layer) {
        if (a.dist(b) < 1e-9) return;
        put(new Entities.Line(a, b), layer, color, "Lines");
    }

    void polyline(List<Vec2> pts, boolean closed, boolean filled, int color, String layer) {
        if (pts.size() < 2) return;
        if (pts.size() == 2 && !closed && !filled) { line(pts.get(0), pts.get(1), color, layer); return; }
        // drop a duplicated closing point
        if (pts.size() > 2 && pts.get(0).dist(pts.get(pts.size() - 1)) < 1e-9) { pts = pts.subList(0, pts.size() - 1); closed = true; }
        Entities.Polyline p = new Entities.Polyline(pts, closed || filled);
        p.filled = filled;
        put(p, layer, color, filled ? "Filled areas" : "Polylines");
    }

    void circle(Vec2 c, double r, int color, String layer) {
        if (r <= 0) return;
        put(new Entities.Circle(c, r), layer, color, "Circles");
    }

    void arc(Vec2 c, double r, double start, double end, int color, String layer) {
        if (r <= 0) return;
        if (Math.abs(Geom.normAngle(end - start)) < 1e-9) { circle(c, r, color, layer); return; }
        put(new Entities.Arc(c, r, start, end), layer, color, "Arcs");
    }

    void point(Vec2 p, int color, String layer) {
        put(new Entities.Point(p), layer, color, "Markers (as points)");
    }

    void text(Vec2 p, double height, double rotation, String s, int color, String layer) {
        if (s == null || s.trim().isEmpty() || height <= 0) return;
        put(new Entities.Text(p, height, rotation, s), layer, color, "Texts");
    }
}

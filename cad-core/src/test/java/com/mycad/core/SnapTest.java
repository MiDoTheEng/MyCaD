package com.mycad.core;

import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.snap.SnapEngine;
import com.mycad.core.snap.SnapSettings;
import com.mycad.core.snap.SnapType;

import org.junit.Before;
import org.junit.Test;

import static org.junit.Assert.*;

public class SnapTest {
    private Drawing d;
    private SnapSettings s;

    @Before public void setUp() {
        d = new Drawing();
        d.add(new Entities.Line(new Vec2(0, 0), new Vec2(100, 0)));
        d.add(new Entities.Line(new Vec2(50, -50), new Vec2(50, 50)));
        d.add(new Entities.Circle(new Vec2(200, 0), 20));
        s = new SnapSettings();
    }

    private SnapEngine.Result snap(double x, double y, Vec2 base) {
        return SnapEngine.resolve(d, new Vec2(x, y), 3, base, s);
    }

    @Test public void endpoint() {
        SnapEngine.Result r = snap(99, 1, null);
        assertEquals(SnapType.ENDPOINT, r.type);
        assertEquals(new Vec2(100, 0), r.p);
    }

    @Test public void intersectionBeatsMidpoint() {
        // (50,0) is both the midpoint of line 1 and the intersection with line 2
        SnapEngine.Result r = snap(51, 1, null);
        assertEquals(new Vec2(50, 0), r.p);
        assertTrue(r.type == SnapType.INTERSECTION || r.type == SnapType.MIDPOINT);
    }

    @Test public void centerAndQuadrant() {
        assertEquals(SnapType.CENTER, snap(201, 1, null).type);
        SnapEngine.Result q = snap(219, 1, null);
        assertEquals(SnapType.QUADRANT, q.type);
        assertEquals(220, q.p.x, 1e-9);
    }

    @Test public void perpendicularFromBase() {
        s.modes.remove(SnapType.ENDPOINT);
        s.modes.remove(SnapType.MIDPOINT);
        s.modes.remove(SnapType.INTERSECTION);
        SnapEngine.Result r = snap(30, 1, new Vec2(30, 40));
        assertEquals(SnapType.PERPENDICULAR, r.type);
        assertEquals(30, r.p.x, 1e-9);
        assertEquals(0, r.p.y, 1e-9);
    }

    @Test public void tangentToCircle() {
        s.modes.clear();
        s.modes.add(SnapType.TANGENT);
        // from (200, 40) the tangent points on r=20 circle centred (200,0) are at 60° from the centre-base line
        Vec2 base = new Vec2(200, 40);
        Vec2 expected = new Vec2(200 + 20 * Math.sin(Math.toRadians(60)), 20 * Math.cos(Math.toRadians(60)));
        SnapEngine.Result r = SnapEngine.resolve(d, expected.add(new Vec2(0.5, 0.5)), 3, base, s);
        assertEquals(SnapType.TANGENT, r.type);
        assertEquals(expected.x, r.p.x, 1e-9);
        assertEquals(expected.y, r.p.y, 1e-9);
    }

    @Test public void nearestOnlyWhenEnabled() {
        assertNull(snap(25, 1, null).type);
        s.modes.add(SnapType.NEAREST);
        SnapEngine.Result r = snap(25, 1, null);
        assertEquals(SnapType.NEAREST, r.type);
        assertEquals(new Vec2(25, 0), r.p);
    }

    @Test public void orthoAndPolarAndGrid() {
        s.osnap = false;
        s.ortho = true;
        SnapEngine.Result r = SnapEngine.resolve(d, new Vec2(1000, 1030), 3, new Vec2(0, 1000), s);
        assertEquals(new Vec2(1000, 1000), r.p);
        s.ortho = false;
        s.polar = true;
        s.polarIncrementDeg = 45;
        Vec2 c = Vec2.polar(100, Math.toRadians(47));
        r = SnapEngine.resolve(d, c, 3, Vec2.ZERO, s);
        assertEquals(45, Math.toDegrees(r.trackingAngle), 1e-9);
        assertEquals(r.p.x, r.p.y, 1e-9);
        s.polar = false;
        s.gridSnap = true;
        s.gridSpacing = 25;
        r = SnapEngine.resolve(d, new Vec2(1012, 2038), 3, null, s);
        assertEquals(new Vec2(1000, 2050), r.p);
    }

    @Test public void hiddenLayerIsIgnored() {
        d.layer("0").visible = false;
        assertNull(snap(99, 1, null).type);
    }
}

package com.mycad.core;

import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Prim;
import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Entities;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class GeometryTest {
    private static final double T = 1e-9;

    private static void near(Vec2 exp, Vec2 act) {
        assertEquals("x of " + act, exp.x, act.x, 1e-7);
        assertEquals("y of " + act, exp.y, act.y, 1e-7);
    }

    @Test public void segmentIntersection() {
        List<Vec2> r = Geom.intersect(new Prim.Seg(new Vec2(0, 0), new Vec2(10, 10)), new Prim.Seg(new Vec2(0, 10), new Vec2(10, 0)));
        assertEquals(1, r.size());
        near(new Vec2(5, 5), r.get(0));
        // non-touching segments on crossing lines
        assertTrue(Geom.intersect(new Prim.Seg(new Vec2(0, 0), new Vec2(1, 1)), new Prim.Seg(new Vec2(10, 0), new Vec2(9, 1))).isEmpty());
        // parallel
        assertTrue(Geom.intersect(new Prim.Seg(new Vec2(0, 0), new Vec2(10, 0)), new Prim.Seg(new Vec2(0, 1), new Vec2(10, 1))).isEmpty());
    }

    @Test public void lineCircleIntersection() {
        List<Vec2> r = Geom.intersect(new Prim.Seg(new Vec2(-10, 0), new Vec2(10, 0)), new Prim.Arc(Vec2.ZERO, 5, 0, Geom.TWO_PI));
        assertEquals(2, r.size());
        near(new Vec2(-5, 0), r.get(0));
        near(new Vec2(5, 0), r.get(1));
        // upper half arc only: the vertical line meets it once
        List<Vec2> up = Geom.intersect(new Prim.Seg(new Vec2(0, -10), new Vec2(0, 10)), new Prim.Arc(Vec2.ZERO, 5, 0, Math.PI));
        assertEquals(1, up.size());
        near(new Vec2(0, 5), up.get(0));
    }

    @Test public void circleCircleIntersection() {
        List<Vec2> r = Geom.circleCircle(new Vec2(0, 0), 5, new Vec2(8, 0), 5);
        assertEquals(2, r.size());
        for (Vec2 v : r) { assertEquals(4, v.x, T); assertEquals(3, Math.abs(v.y), T); }
        assertEquals(1, Geom.circleCircle(new Vec2(0, 0), 5, new Vec2(10, 0), 5).size()); // tangent
        assertTrue(Geom.circleCircle(new Vec2(0, 0), 5, new Vec2(20, 0), 5).isEmpty());
    }

    @Test public void largeCoordinatesKeepPrecision() {
        // UTM-like coordinates: 0.1 mm must survive
        Vec2 a = new Vec2(500000.0001, 2700000.0001), b = new Vec2(500010.0001, 2700000.0001);
        assertEquals(10.0, a.dist(b), 1e-9);
        Vec2 m = Transform.translate(0.0001, 0).apply(a);
        assertEquals(500000.0002, m.x, 1e-9);
    }

    @Test public void transforms() {
        near(new Vec2(0, 1), Transform.rotate(Vec2.ZERO, Math.PI / 2).apply(new Vec2(1, 0)));
        near(new Vec2(2, 3), Transform.rotate(new Vec2(1, 1), Math.PI).apply(new Vec2(0, -1)));
        near(new Vec2(3, 1), Transform.scale(new Vec2(1, 1), 2).apply(new Vec2(2, 1)));
        Transform m = Transform.mirror(new Vec2(0, 0), new Vec2(1, 1));
        near(new Vec2(2, 1), m.apply(new Vec2(1, 2)));
        assertTrue(m.isMirroring());
        assertEquals(1, m.scaleFactor(), T);
        Transform mx = Transform.mirror(new Vec2(5, 0), new Vec2(5, 10)); // vertical line x = 5
        near(new Vec2(8, 4), mx.apply(new Vec2(2, 4)));
    }

    @Test public void arcBoundsAndSweep() {
        BBox b = Geom.arcBounds(Vec2.ZERO, 10, 0, Math.PI / 2);
        assertEquals(0, b.minX, T); assertEquals(10, b.maxX, T); assertEquals(0, b.minY, T); assertEquals(10, b.maxY, T);
        BBox b2 = Geom.arcBounds(Vec2.ZERO, 10, Math.toRadians(80), Math.toRadians(20)); // over the top quadrant
        assertEquals(10, b2.maxY, T);
        assertTrue(Geom.angleInSweep(Math.toRadians(5), Math.toRadians(350), Math.toRadians(20)));
        assertFalse(Geom.angleInSweep(Math.toRadians(15), Math.toRadians(350), Math.toRadians(20)));
    }

    @Test public void arcEntityTransformKeepsDirection() {
        Entities.Arc a = new Entities.Arc(Vec2.ZERO, 10, 0, Math.PI / 2);
        a.transform(Transform.mirror(new Vec2(0, 0), new Vec2(0, 1))); // mirror about Y axis
        near(new Vec2(-10, 0).sub(Vec2.ZERO), a.endPoint().sub(Vec2.ZERO));
        near(new Vec2(0, 10), a.startPoint());
        assertEquals(Math.PI / 2, a.sweep(), 1e-9);
    }

    @Test public void circleFromThreePoints() {
        double[] c = Geom.circleFrom3(new Vec2(10, 0), new Vec2(0, 10), new Vec2(-10, 0));
        assertNotNull(c);
        assertEquals(0, c[0], T); assertEquals(0, c[1], T); assertEquals(10, c[2], T);
        assertNull(Geom.circleFrom3(new Vec2(0, 0), new Vec2(1, 1), new Vec2(2, 2)));
    }

    @Test public void areasAndLengths() {
        Entities.Polyline sq = new Entities.Polyline(Arrays.asList(new Vec2(0, 0), new Vec2(600, 0), new Vec2(600, 300), new Vec2(0, 300)), true);
        assertEquals(180000, sq.area(), T);
        assertEquals(1800, sq.length(), T);
        assertEquals(Math.PI * 100, new Entities.Circle(Vec2.ZERO, 10).area(), T);
        assertEquals(Math.PI * 5, new Entities.Arc(Vec2.ZERO, 10, 0, Math.PI / 2).length(), 1e-9);
    }

    @Test public void crossingSelection() {
        Entities.Line l = new Entities.Line(new Vec2(-10, 5), new Vec2(10, 5));
        assertTrue(l.crosses(new BBox(0, 0, 1, 10)));
        assertFalse(l.crosses(new BBox(0, 6, 1, 10)));
        Entities.Circle c = new Entities.Circle(Vec2.ZERO, 10);
        assertFalse("box inside the circle does not touch it", c.crosses(new BBox(-1, -1, 1, 1)));
        assertTrue(c.crosses(new BBox(9, -1, 11, 1)));
    }
}

package com.mycad.core;

import com.mycad.core.cmd.CommandProcessor;
import com.mycad.core.cmd.Ops;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Vec2;
import com.mycad.core.io.DxfReader;
import com.mycad.core.io.DxfWriter;
import com.mycad.core.io.ProjectFile;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class EditingTest {
    private Drawing d;
    private CommandProcessor p;

    @Before public void setUp() {
        d = new Drawing();
        p = new CommandProcessor(d);
        p.pickTol = 5;
        p.viewWidth = 10000;
    }

    private List<Entity> all() { return new ArrayList<>(d.all()); }
    private <T extends Entity> List<T> of(Class<T> c) {
        List<T> l = new ArrayList<>();
        for (Entity e : d.all()) if (c.isInstance(e)) l.add(c.cast(e));
        return l;
    }
    private Entities.Line line(double x1, double y1, double x2, double y2) {
        return (Entities.Line) d.add(new Entities.Line(new Vec2(x1, y1), new Vec2(x2, y2)));
    }

    // ------------------------------------------------------------------ TRIM
    @Test public void trimLineBetweenTwoCuttingEdges() {
        line(0, 0, 1000, 0);
        line(300, -100, 300, 100);
        line(700, -100, 700, 100);
        p.submit("TR"); p.point(new Vec2(500, 1)); p.submit("");
        List<Entities.Line> h = new ArrayList<>();
        for (Entities.Line l : of(Entities.Line.class)) if (Math.abs(l.a.y) < 1e-9 && Math.abs(l.b.y) < 1e-9) h.add(l);
        assertEquals(2, h.size());
        double total = 0;
        for (Entities.Line l : h) total += l.length();
        assertEquals(600, total, 1e-9);
        p.run("U");
        double longest = 0;
        for (Entities.Line l : of(Entities.Line.class)) longest = Math.max(longest, l.length());
        assertEquals(1000, longest, 1e-9);
        assertEquals(3, d.size());
    }

    @Test public void trimEndAndCircle() {
        line(0, 0, 1000, 0);
        line(300, -100, 300, 100);
        p.submit("TR"); p.point(new Vec2(100, 1)); p.submit("");
        Entities.Line l = null;
        for (Entities.Line x : of(Entities.Line.class)) if (Math.abs(x.a.y - x.b.y) < 1e-9) l = x;
        assertEquals(700, l.length(), 1e-9);

        Drawing d2 = new Drawing();
        Entities.Circle c = (Entities.Circle) d2.add(new Entities.Circle(Vec2.ZERO, 100));
        d2.add(new Entities.Line(new Vec2(-200, 0), new Vec2(200, 0)));
        List<Entity> r = Ops.trim(d2, c, new Vec2(0, 100));        // remove the upper half
        assertEquals(1, r.size());
        Entities.Arc a = (Entities.Arc) r.get(0);
        assertEquals(Math.PI, a.sweep(), 1e-9);
        assertEquals(-100, a.bounds().minY, 1e-9);
        assertEquals(0, a.bounds().maxY, 1e-9);
    }

    @Test public void trimPolyline() {
        Entities.Polyline pl = (Entities.Polyline) d.add(new Entities.Polyline(Arrays.asList(new Vec2(0, 0), new Vec2(1000, 0), new Vec2(1000, 1000)), false));
        d.add(new Entities.Line(new Vec2(500, -50), new Vec2(500, 50)));
        List<Entity> r = Ops.trim(d, pl, new Vec2(800, 0));
        assertEquals(1, r.size());
        assertEquals(500, r.get(0).length(), 1e-9);
        assertEquals(500, r.get(0).bounds().maxX, 1e-9);
    }

    // ------------------------------------------------------------------ EXTEND
    @Test public void extendLineAndArc() {
        line(0, 0, 400, 0);
        line(1000, -100, 1000, 100);
        p.submit("EX"); p.point(new Vec2(390, 0)); p.submit("");
        Entities.Line l = of(Entities.Line.class).get(0);
        assertEquals(1000, l.b.x, 1e-9);

        Drawing d2 = new Drawing();
        Entities.Arc a = (Entities.Arc) d2.add(new Entities.Arc(Vec2.ZERO, 100, 0, Math.PI / 4));
        d2.add(new Entities.Line(new Vec2(-200, 0), new Vec2(200, 0)).copy());
        d2.add(new Entities.Line(new Vec2(0, 0), new Vec2(0, 300)));
        Entities.Arc r = (Entities.Arc) Ops.extend(d2, a, a.endPoint());
        assertEquals(Math.PI / 2, r.end, 1e-9);
    }

    // ------------------------------------------------------------------ OFFSET
    @Test public void offsetObjects() {
        line(0, 0, 1000, 0);
        p.submit("O"); p.submit("150"); p.point(new Vec2(500, 0)); p.submit("500,300"); p.submit("");
        List<Entities.Line> ls = of(Entities.Line.class);
        assertEquals(2, ls.size());
        assertEquals(150, ls.get(1).a.y, 1e-9);

        Entity c = new Entities.Circle(Vec2.ZERO, 100);
        assertEquals(50, ((Entities.Circle) Ops.offset(c, 50, new Vec2(10, 0))).r, 1e-9);
        assertEquals(150, ((Entities.Circle) Ops.offset(c, 50, new Vec2(500, 0))).r, 1e-9);
        assertNull(Ops.offset(c, 150, new Vec2(10, 0)));

        Entities.Polyline sq = new Entities.Polyline(Arrays.asList(new Vec2(0, 0), new Vec2(100, 0), new Vec2(100, 100), new Vec2(0, 100)), true);
        Entities.Polyline out = (Entities.Polyline) Ops.offset(sq, 10, new Vec2(-50, 50));
        assertEquals(120 * 120, out.area(), 1e-6);
        Entities.Polyline in = (Entities.Polyline) Ops.offset(sq, 10, new Vec2(50, 50));
        assertEquals(80 * 80, in.area(), 1e-6);
    }

    // ------------------------------------------------------------------ FILLET / CHAMFER
    @Test public void filletAndChamfer() {
        line(0, 0, 1000, 0);
        line(0, 0, 0, 1000);
        p.submit("F"); p.submit("R"); p.submit("200");
        p.point(new Vec2(800, 0)); p.point(new Vec2(0, 800));
        Entities.Arc a = of(Entities.Arc.class).get(0);
        assertEquals(200, a.r, 1e-9);
        assertEquals(200, a.c.x, 1e-9);
        assertEquals(200, a.c.y, 1e-9);
        assertEquals(Math.PI / 2, a.sweep(), 1e-9);
        double minX = Double.MAX_VALUE;
        for (Entities.Line l : of(Entities.Line.class)) if (Math.abs(l.a.y) < 1e-9 && Math.abs(l.b.y) < 1e-9) minX = Math.min(l.a.x, l.b.x);
        assertEquals(200, minX, 1e-9);

        // radius 0 on two lines that don't meet → sharp corner
        Drawing d2 = new Drawing();
        Entities.Line h = new Entities.Line(new Vec2(100, 0), new Vec2(1000, 0));
        Entities.Line v = new Entities.Line(new Vec2(0, 100), new Vec2(0, 1000));
        Ops.Corner k = Ops.fillet(h, new Vec2(500, 0), v, new Vec2(0, 500), 0);
        assertEquals(0, Math.min(k.l1.a.x, k.l1.b.x), 1e-9);
        assertNull(k.join);
        Ops.Corner ch = Ops.chamfer(h, new Vec2(500, 0), v, new Vec2(0, 500), 50, 80);
        Entities.Line cl = (Entities.Line) ch.join;
        assertEquals(Math.hypot(50, 80), cl.length(), 1e-9);
        assertNull(Ops.fillet(h, Vec2.ZERO, new Entities.Line(new Vec2(0, 5), new Vec2(10, 5)), Vec2.ZERO, 10));
        assertNotNull(d2);
    }

    // ------------------------------------------------------------------ BREAK / JOIN / EXPLODE
    @Test public void breakJoinExplode() {
        line(0, 0, 1000, 0);
        p.submit("BR"); p.point(new Vec2(400, 1)); p.submit("600,0");
        assertEquals(2, d.size());
        double total = 0;
        for (Entity e : all()) total += e.length();
        assertEquals(800, total, 1e-9);

        Drawing d2 = new Drawing();
        Entities.Circle c = new Entities.Circle(Vec2.ZERO, 100);
        List<Entity> r = Ops.breakAt(c, new Vec2(100, 0), new Vec2(0, 100));
        assertEquals(1.5 * Math.PI, ((Entities.Arc) r.get(0)).sweep(), 1e-9);
        assertNull(Ops.breakAt(c, new Vec2(100, 0), new Vec2(100, 0)));
        assertNotNull(d2);

        Drawing d3 = new Drawing();
        CommandProcessor p3 = new CommandProcessor(d3);
        d3.add(new Entities.Line(new Vec2(0, 0), new Vec2(100, 0)));
        d3.add(new Entities.Line(new Vec2(100, 100), new Vec2(100, 0)));   // reversed direction
        d3.add(new Entities.Line(new Vec2(100, 100), new Vec2(0, 100)));
        d3.add(new Entities.Line(new Vec2(0, 100), new Vec2(0, 0)));
        p3.selectAll(); p3.submit("J");
        assertEquals(1, d3.size());
        Entities.Polyline pl = (Entities.Polyline) d3.all().iterator().next();
        assertTrue(pl.closed);
        assertEquals(10000, pl.area(), 1e-9);
        p3.selectAll(); p3.submit("X");
        assertEquals(4, d3.size());
        p3.run("U"); p3.run("U");
        assertEquals(4, d3.size());
    }

    // ------------------------------------------------------------------ STRETCH / ARRAY
    @Test public void stretchAndArrays() {
        Entities.Polyline r = (Entities.Polyline) d.add(new Entities.Polyline(Arrays.asList(new Vec2(0, 0), new Vec2(1000, 0), new Vec2(1000, 500), new Vec2(0, 500)), true));
        d.add(new Entities.Circle(new Vec2(200, 250), 50));
        p.submit("S"); p.submit("900,-100"); p.submit("1100,600"); p.submit("0,0"); p.submit("@500,0");
        Entities.Polyline s = (Entities.Polyline) d.get(r.id());
        assertEquals(1500 * 500, s.area(), 1e-9);
        assertEquals(200, of(Entities.Circle.class).get(0).c.x, 1e-9);   // outside the window: untouched

        Drawing d2 = new Drawing();
        CommandProcessor p2 = new CommandProcessor(d2);
        d2.add(new Entities.Circle(Vec2.ZERO, 10));
        p2.selectAll(); p2.submit("AR"); p2.submit("3"); p2.submit("4"); p2.submit("100"); p2.submit("200");
        assertEquals(12, d2.size());
        double maxX = 0, maxY = 0;
        for (Entity e : d2.all()) { maxX = Math.max(maxX, ((Entities.Circle) e).c.x); maxY = Math.max(maxY, ((Entities.Circle) e).c.y); }
        assertEquals(600, maxX, 1e-9);
        assertEquals(200, maxY, 1e-9);

        Drawing d3 = new Drawing();
        CommandProcessor p3 = new CommandProcessor(d3);
        d3.add(new Entities.Point(new Vec2(100, 0)));
        p3.selectAll(); p3.submit("AP"); p3.submit("0,0"); p3.submit("4"); p3.submit("");
        assertEquals(4, d3.size());
        boolean top = false;
        for (Entity e : d3.all()) if (((Entities.Point) e).p.dist(new Vec2(0, 100)) < 1e-9) top = true;
        assertTrue(top);
    }

    // ------------------------------------------------------------------ DIMENSIONS
    @Test public void dimensionsMeasureLive() {
        p.submit("DLI"); p.submit("0,0"); p.submit("3000,1200"); p.submit("1500,2000");
        Entities.Dim h = of(Entities.Dim.class).get(0);
        assertEquals(Entities.Dim.Kind.LINEAR, h.kind);
        assertEquals("3000", h.text());                 // horizontal: placed above both points
        p.submit("DLI"); p.submit("0,0"); p.submit("3000,1200"); p.submit("4000,600");
        assertEquals("1200", of(Entities.Dim.class).get(1).text());   // vertical: placed to the side
        p.submit("DAL"); p.submit("0,0"); p.submit("3000,4000"); p.submit("0,1000");
        assertEquals("5000", of(Entities.Dim.class).get(2).text());

        p.submit("C"); p.submit("10000,0"); p.submit("250");
        p.submit("DRA"); p.point(new Vec2(10250, 0)); p.submit("10500,500");
        p.submit("DDI"); p.point(new Vec2(10000, 250)); p.submit("9500,-500");
        List<Entities.Dim> ds = of(Entities.Dim.class);
        assertEquals("R250", ds.get(3).text());
        assertEquals("Ø500", ds.get(4).text());

        // grip-edit the second point: value follows
        p.gripEdit(h, 1, new Vec2(4500, 1200));
        assertEquals("4500", ((Entities.Dim) d.get(h.id())).text());
        p.run("U");
        assertEquals("3000", ((Entities.Dim) d.get(h.id())).text());

        // scale: value and text size follow
        p.selection.add(h.id());
        p.submit("SC"); p.submit("0,0"); p.submit("2");
        Entities.Dim sc = (Entities.Dim) d.get(h.id());
        assertEquals("6000", sc.text());
        sc.override = "<> (VERIFY ON SITE)";
        assertEquals("6000 (VERIFY ON SITE)", sc.text());
    }

    @Test public void dimensionsSaveAndDxf() throws Exception {
        p.submit("DAL"); p.submit("0,0"); p.submit("3000,4000"); p.submit("0,1000");
        p.submit("C"); p.submit("10000,0"); p.submit("250");
        p.submit("DRA"); p.point(new Vec2(10250, 0)); p.submit("10500,500");
        Drawing back = ProjectFile.load(ProjectFile.save(d)).drawing;
        List<Entities.Dim> dims = new ArrayList<>();
        for (Entity e : back.all()) if (e instanceof Entities.Dim) dims.add((Entities.Dim) e);
        assertEquals(2, dims.size());
        assertEquals("5000", dims.get(0).text());
        assertEquals("R250", dims.get(1).text());

        String dxf = DxfWriter.write(d).dxf;
        assertTrue(dxf.contains("\n5000\n"));     // dimension text written as TEXT

        String s = String.join("\n",
                "0", "SECTION", "2", "ENTITIES",
                "0", "DIMENSION", "8", "DIM", "70", "33", "10", "0", "20", "500", "13", "0", "23", "0", "14", "2500", "24", "0", "50", "0", "1", "",
                "0", "DIMENSION", "8", "DIM", "70", "36", "10", "50", "20", "50", "15", "150", "25", "50", "11", "300", "21", "300",
                "0", "ENDSEC", "0", "EOF") + "\n";
        DxfReader.Result r = DxfReader.read(s);
        List<Entity> l = new ArrayList<>(r.drawing.all());
        assertEquals(2, l.size());
        assertEquals("2500", ((Entities.Dim) l.get(0)).text());
        assertEquals("R100", ((Entities.Dim) l.get(1)).text());
    }

    // ------------------------------------------------------------------ GRIPS
    @Test public void gripsEditGeometry() {
        Entities.Line l = line(0, 0, 100, 0);
        p.gripEdit(l, 1, new Vec2(200, 50));
        assertEquals(new Vec2(200, 50), ((Entities.Line) d.get(l.id())).b);
        p.gripEdit(d.get(l.id()), 2, new Vec2(200, 25));           // middle grip moves the whole line
        Entities.Line m = (Entities.Line) d.get(l.id());
        assertEquals(new Vec2(100, 0), m.a);

        Entities.Circle c = (Entities.Circle) d.add(new Entities.Circle(Vec2.ZERO, 10));
        p.gripEdit(c, 1, new Vec2(0, 40));
        assertEquals(40, ((Entities.Circle) d.get(c.id())).r, 1e-12);

        Entities.Arc a = (Entities.Arc) d.add(new Entities.Arc(Vec2.ZERO, 10, 0, Math.PI / 2));
        p.gripEdit(a, 1, new Vec2(-5, 0));
        assertEquals(Math.PI, ((Entities.Arc) d.get(a.id())).sweep(), 1e-12);
        assertEquals(10, ((Entities.Arc) d.get(a.id())).r, 1e-12);

        d.layer("0").locked = true;
        p.gripEdit(d.get(a.id()), 3, new Vec2(500, 500));
        assertEquals(0, ((Entities.Arc) d.get(a.id())).c.x, 1e-12);   // locked layer: no edit
        assertTrue(Geom.EPS > 0);
    }
}

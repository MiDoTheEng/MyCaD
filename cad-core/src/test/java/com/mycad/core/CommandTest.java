package com.mycad.core;

import com.mycad.core.cmd.CommandProcessor;
import com.mycad.core.cmd.CoordInput;
import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;

import org.junit.Before;
import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

public class CommandTest {
    private Drawing d;
    private CommandProcessor p;

    @Before public void setUp() {
        d = new Drawing();
        p = new CommandProcessor(d);
    }

    private List<Entity> all() { return new ArrayList<>(d.all()); }

    @Test public void coordinateParsing() {
        Vec2 last = new Vec2(100, 100);
        assertEquals(new Vec2(10, 20), CoordInput.parse("10,20", last));
        assertEquals(new Vec2(110, 120), CoordInput.parse("@10,20", last));
        Vec2 pol = CoordInput.parse("@100<90", last);
        assertEquals(100, pol.x, 1e-9);
        assertEquals(200, pol.y, 1e-9);
        Vec2 abs = CoordInput.parse("50<0", last);
        assertEquals(new Vec2(50, 0), abs);
        assertNull(CoordInput.parse("abc", last));
        assertNull(CoordInput.parse("25", last));
        assertEquals(new Vec2(-1.5, 2e3), CoordInput.parse("-1.5, 2e3", last));
    }

    @Test public void lineWithTypedCoordinatesAndClose() {
        p.submit("L");
        p.submit("0,0");
        p.submit("@600,0");
        p.submit("@0,300");
        p.submit("@-600,0");
        p.submit("C");
        assertTrue(p.isIdle());
        assertEquals(4, d.size());
        double len = 0;
        for (Entity e : all()) len += e.length();
        assertEquals(1800, len, 1e-9);
    }

    @Test public void lineUndoOptionAndGlobalUndoRedo() {
        p.run("LINE");
        p.point(new Vec2(0, 0));
        p.point(new Vec2(10, 0));
        p.point(new Vec2(10, 10));
        p.submit("U");
        assertEquals(1, d.size());
        p.submit("");
        assertTrue(p.isIdle());
        p.run("U");
        assertEquals(0, d.size());
        p.run("REDO");
        assertEquals(1, d.size());
    }

    @Test public void directDistanceEntry() {
        p.run("LINE");
        p.point(new Vec2(0, 0));
        p.cursor = new Vec2(0, 50); // pointing up
        p.submit("250");
        p.submit("");
        Entities.Line l = (Entities.Line) all().get(0);
        assertEquals(0, l.b.x, 1e-12);
        assertEquals(250, l.b.y, 1e-12);
    }

    @Test public void circleRadiusAndDiameter() {
        p.submit("C"); p.submit("0,0"); p.submit("50");
        p.submit("C"); p.submit("100,0"); p.submit("D"); p.submit("50");
        List<Entity> l = all();
        assertEquals(50, ((Entities.Circle) l.get(0)).r, 1e-12);
        assertEquals(25, ((Entities.Circle) l.get(1)).r, 1e-12);
    }

    @Test public void threePointArc() {
        p.run("ARC");
        p.point(new Vec2(10, 0));
        p.point(new Vec2(0, 10));
        p.point(new Vec2(-10, 0));
        Entities.Arc a = (Entities.Arc) all().get(0);
        assertEquals(10, a.r, 1e-9);
        assertEquals(Math.PI, a.sweep(), 1e-9);
        assertEquals(10, a.startPoint().x, 1e-9);
        // clockwise pick order gives the same arc geometry
        p.run("ARC");
        p.point(new Vec2(-10, 0));
        p.point(new Vec2(0, 10));
        p.point(new Vec2(10, 0));
        Entities.Arc b = (Entities.Arc) all().get(1);
        assertEquals(Math.PI, b.sweep(), 1e-9);
        assertEquals(10, b.bounds().maxY, 1e-9);
    }

    @Test public void rectangleAndPolygon() {
        p.submit("REC"); p.submit("0,0"); p.submit("@600,300");
        assertEquals(180000, all().get(0).area(), 1e-9);
        p.submit("POL"); p.submit("6"); p.submit("0,0"); p.submit("100");
        Entities.Polyline hex = (Entities.Polyline) all().get(1);
        assertEquals(6, hex.pts.size());
        assertEquals(100, hex.pts.get(0).length(), 1e-9);
    }

    @Test public void moveCopyRotateScaleMirrorErase() {
        p.submit("L"); p.submit("0,0"); p.submit("100,0"); p.submit("");
        Entity line = all().get(0);
        long id = line.id();

        p.selection.add(id);
        p.submit("M"); p.submit("0,0"); p.submit("10,10");
        Entities.Line moved = (Entities.Line) d.get(id);
        assertEquals(new Vec2(10, 10), moved.a);
        assertEquals(new Vec2(110, 10), moved.b);
        assertTrue("selection cleared after command", p.selection.isEmpty());

        p.run("U");
        assertEquals(new Vec2(0, 0), ((Entities.Line) d.get(id)).a);

        p.selection.add(id);
        p.submit("RO"); p.submit("0,0"); p.submit("90");
        Entities.Line rot = (Entities.Line) d.get(id);
        assertEquals(0, rot.b.x, 1e-9);
        assertEquals(100, rot.b.y, 1e-9);

        p.selection.add(id);
        p.submit("SC"); p.submit("0,0"); p.submit("2.5");
        assertEquals(250, ((Entities.Line) d.get(id)).b.y, 1e-9);

        p.selection.add(id);
        p.submit("CO"); p.submit("0,0"); p.submit("100,0"); p.submit("200,0"); p.submit("");
        assertEquals(3, d.size());

        p.selection.add(id);
        p.submit("MI"); p.submit("-50,0"); p.submit("-50,10"); p.submit("N");
        assertEquals(4, d.size());
        Entities.Line mir = (Entities.Line) all().get(3);
        assertEquals(-100, mir.a.x, 1e-9);

        p.selectAll();
        p.submit("E");
        assertEquals(0, d.size());
        p.run("U");
        assertEquals(4, d.size());
        assertEquals(250, ((Entities.Line) d.get(id)).b.y, 1e-9); // ids preserved through undo
    }

    @Test public void selectAfterCommandStarts() {
        p.submit("L"); p.submit("0,0"); p.submit("100,0"); p.submit("");
        p.submit("M");
        assertTrue(p.active().selecting());
        p.pickTol = 2;
        p.point(new Vec2(50, 1)); // picks the line
        assertEquals(1, p.selection.size());
        p.submit(""); // done selecting
        p.submit("0,0"); p.submit("0,-5");
        assertEquals(-5, ((Entities.Line) all().get(0)).a.y, 1e-12);
    }

    @Test public void windowVsCrossingSelection() {
        p.submit("L"); p.submit("0,0"); p.submit("100,0"); p.submit("");
        p.submit("C"); p.submit("500,500"); p.submit("10");
        assertEquals(0, p.selectBox(new BBox(-10, -10, 50, 10), false)); // window: line not fully inside
        assertEquals(1, p.selectBox(new BBox(-10, -10, 50, 10), true));  // crossing: touches
        p.selection.clear();
        assertEquals(2, p.selectBox(new BBox(-10, -10, 600, 600), false));
    }

    @Test public void lockedLayerCannotBeSelected() {
        Layer l = new Layer("PIPE", 0xFF00FF00);
        d.addLayer(l);
        d.currentLayer = "PIPE";
        p.submit("L"); p.submit("0,0"); p.submit("100,0"); p.submit("");
        l.locked = true;
        assertNull(p.pick(new Vec2(50, 0), 1));
        p.selectAll();
        assertTrue(p.selection.isEmpty());
        assertEquals("PIPE", all().get(0).layer);
    }

    @Test public void textCommand() {
        p.submit("TEXT"); p.submit("0,0"); p.submit("250"); p.submit(""); p.submit("SUPPLY AIR DUCT 600x300");
        p.submit("");
        Entities.Text t = (Entities.Text) all().get(0);
        assertEquals("SUPPLY AIR DUCT 600x300", t.text);
        assertEquals(250, t.height, 1e-12);
        assertTrue(p.isIdle());
    }

    @Test public void enterRepeatsLastCommandAndUnknownIsReported() {
        p.submit("C"); p.submit("0,0"); p.submit("5");
        p.submit("");
        assertFalse(p.isIdle());
        assertEquals("CIRCLE", p.active().name());
        p.escape();
        assertFalse(p.run("FOO"));
        assertTrue(p.log().get(p.log().size() - 1).contains("Unknown command"));
    }

    @Test public void repeatModeKeepsDrawingUntilStopped() {
        p.repeatDraw = true;
        p.submit("C"); p.submit("0,0"); p.submit("5");
        assertFalse(p.isIdle());
        assertEquals("CIRCLE", p.active().name());
        p.submit("10,0"); p.submit("5");
        assertEquals(2, d.size());
        p.submit("REC"); p.submit("0,0"); p.submit("@10,10");
        assertEquals("RECTANGLE", p.active().name());
        p.stop();
        assertTrue(p.isIdle());
        p.submit("M");                      // modify commands do not repeat
        p.selectAll(); p.submit(""); p.submit("0,0"); p.submit("1,0");
        assertTrue(p.isIdle());
    }

    @Test public void distReportsMeasurement() {
        p.run("DI"); p.submit("0,0"); p.submit("3,4");
        boolean found = false;
        for (String s : p.log()) if (s.startsWith("Distance = 5.0000")) found = true;
        assertTrue(found);
    }
}

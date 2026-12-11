package com.mycad.core;

import com.mycad.core.cmd.CommandProcessor;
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
import java.util.List;

import static org.junit.Assert.*;

public class ReviewCommandTest {
    private Drawing d;
    private CommandProcessor p;

    @Before public void setUp() {
        d = new Drawing();
        p = new CommandProcessor(d);
        p.viewWidth = 7000;
    }

    private List<Entity> all() { return new ArrayList<>(d.all()); }

    private String lastLog() { return p.log().get(p.log().size() - 1); }

    @Test public void areaByPointsAndObject() {
        p.submit("AREA"); p.submit("0,0"); p.submit("6000,0"); p.submit("6000,4000"); p.submit("0,4000"); p.submit("");
        assertTrue(lastLog(), lastLog().contains("Area = 24000000.0000 mm²"));
        assertTrue(lastLog().contains("(24.0000 m²)"));
        assertTrue(lastLog().contains("Perimeter = 20000.0000"));
        p.submit("C"); p.submit("0,0"); p.submit("1000");
        p.pickTol = 10;
        p.submit("AREA"); p.submit("O"); p.point(new Vec2(1000, 0));
        assertTrue(lastLog(), lastLog().contains(String.format(java.util.Locale.US, "%.4f", Math.PI * 1e6)));
    }

    @Test public void calibrateScalesWholeDrawing() {
        p.submit("L"); p.submit("0,0"); p.submit("25,0"); p.submit("");          // 25 mm on paper
        p.submit("C"); p.submit("10,10"); p.submit("2");
        p.submit("CAL"); p.submit("0,0"); p.submit("25,0"); p.submit("5000");    // is really 5000 mm
        Entities.Line l = (Entities.Line) all().get(0);
        assertEquals(5000, l.length(), 1e-9);
        Entities.Circle c = (Entities.Circle) all().get(1);
        assertEquals(400, c.r, 1e-9);
        assertEquals(2000, c.c.x, 1e-9);
        p.run("U");
        assertEquals(25, ((Entities.Line) all().get(0)).length(), 1e-9);
    }

    @Test public void revcloudOnMarkupLayer() {
        p.submit("REVCLOUD"); p.submit("0,0"); p.submit("1000,500");
        Entities.Cloud c = (Entities.Cloud) all().get(0);
        assertEquals(CommandProcessor.MARKUP_LAYER, c.layer);
        assertEquals(0xFFFF3B30, d.layer(CommandProcessor.MARKUP_LAYER).color);
        assertEquals(500000, c.area(), 1e-9);
        // arcs bulge outward: cloud extents exceed the rectangle on every side
        assertTrue(c.bounds().minX < 0 && c.bounds().minY < 0 && c.bounds().maxX > 1000 && c.bounds().maxY > 500);
        assertTrue(c.prims().size() >= 10);
        // polygonal, clockwise input still bulges outward
        p.submit("RC"); p.submit("P"); p.submit("0,0"); p.submit("0,1000"); p.submit("1000,1000"); p.submit("");
        Entities.Cloud c2 = (Entities.Cloud) all().get(1);
        assertTrue(c2.bounds().minX < 0 && c2.bounds().maxY > 1000);
    }

    @Test public void leaderWithComment() {
        p.submit("LEADER"); p.submit("100,100"); p.submit("600,400"); p.submit("900,400"); p.submit("");
        p.submit("CHECK DUCT SIZE");
        List<Entity> l = all();
        assertEquals(2, l.size());
        Entities.Leader ld = (Entities.Leader) l.get(0);
        assertEquals(3, ld.pts.size());
        assertEquals(new Vec2(100, 100), ld.pts.get(0));
        Entities.Text t = (Entities.Text) l.get(1);
        assertEquals("CHECK DUCT SIZE", t.text);
        assertEquals(CommandProcessor.MARKUP_LAYER, t.layer);
        assertTrue(p.isIdle());
    }

    @Test public void newEntitiesRoundTripAndExport() throws Exception {
        p.submit("REVCLOUD"); p.submit("0,0"); p.submit("1000,500");
        p.submit("LEADER"); p.submit("0,0"); p.submit("100,100"); p.submit(""); p.submit("");
        Entities.Polyline f = new Entities.Polyline(java.util.Arrays.asList(new Vec2(0, 0), new Vec2(1, 0), new Vec2(0, 1)), true);
        f.filled = true;
        d.add(f);
        Drawing e = ProjectFile.load(ProjectFile.save(d)).drawing;
        assertEquals(3, e.size());
        List<Entity> l = new ArrayList<>(e.all());
        assertEquals("CLOUD", l.get(0).type());
        assertEquals(d.all().iterator().next().bounds().minX, l.get(0).bounds().minX, 1e-12);
        assertTrue(((Entities.Polyline) l.get(2)).filled);
        DxfWriter.Result w = DxfWriter.write(d);
        assertTrue(String.join("\n", w.notes), String.join("\n", w.notes).contains("CLOUD"));
        DxfReader.Result r = DxfReader.read(w.dxf);
        assertTrue(r.drawing.size() > 10);   // cloud exploded into arcs, leader into lines
    }
}

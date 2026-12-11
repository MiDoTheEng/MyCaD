package com.mycad.core;

import com.mycad.core.edit.Edit;
import com.mycad.core.edit.UndoManager;
import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.model.Units;

import org.junit.Test;

import java.util.Collections;
import java.util.Random;

import static org.junit.Assert.*;

public class DrawingTest {

    @Test public void spatialIndexMatchesBruteForce() {
        Drawing d = new Drawing();
        Random rnd = new Random(42);
        for (int i = 0; i < 5000; i++) {
            Vec2 a = new Vec2(rnd.nextDouble() * 100000, rnd.nextDouble() * 100000);
            Vec2 b = a.add(new Vec2(rnd.nextDouble() * 3000 - 1500, rnd.nextDouble() * 3000 - 1500));
            d.add(new Entities.Line(a, b));
        }
        d.add(new Entities.Line(new Vec2(-1e6, -1e6), new Vec2(1e6, 1e6))); // a "big" entity
        d.reindex();
        for (int q = 0; q < 50; q++) {
            double x = rnd.nextDouble() * 100000, y = rnd.nextDouble() * 100000, w = rnd.nextDouble() * 20000;
            BBox box = new BBox(x, y, x + w, y + w);
            int brute = 0;
            for (Entity e : d.all()) if (e.bounds().intersects(box)) brute++;
            assertEquals(brute, d.query(box).size());
        }
    }

    @Test public void indexFollowsEditsAndUndo() {
        Drawing d = new Drawing();
        UndoManager u = new UndoManager(d, 10);
        Entity l = new Entities.Line(new Vec2(0, 0), new Vec2(10, 0));
        u.perform(new Edit.Add("LINE", Collections.singletonList(l)));
        Entity moved = l.snapshot();
        moved.transform(com.mycad.core.geom.Transform.translate(1000, 1000));
        u.perform(new Edit.Modify("MOVE", Collections.singletonList(l), Collections.singletonList(moved)));
        assertTrue(d.query(new BBox(-1, -1, 11, 1)).isEmpty());
        assertEquals(1, d.query(new BBox(999, 999, 1011, 1001)).size());
        u.undo();
        assertEquals(1, d.query(new BBox(-1, -1, 11, 1)).size());
        assertTrue(d.query(new BBox(999, 999, 1011, 1001)).isEmpty());
        u.undo();
        assertEquals(0, d.size());
        u.redo(); u.redo();
        assertEquals(1, d.query(new BBox(999, 999, 1011, 1001)).size());
        assertFalse(u.canRedo());
    }

    @Test public void layersAndByLayerProperties() {
        Drawing d = new Drawing();
        Layer duct = new Layer("M-DUCT-SA", 0xFF0000FF);
        duct.lineweight = 0.5;
        d.addLayer(duct);
        Entity e = new Entities.Circle(Vec2.ZERO, 1);
        e.layer = "M-DUCT-SA";
        d.add(e);
        assertEquals(0xFF0000FF, d.effectiveColor(e));
        assertEquals(0.5, d.effectiveLineweight(e), 0);
        e.color = 0xFFFF0000;
        assertEquals(0xFFFF0000, d.effectiveColor(e));
        assertFalse("layer with objects cannot be deleted", d.removeLayer("M-DUCT-SA"));
        assertFalse(d.removeLayer("0"));
        Entity onMissing = new Entities.Point(Vec2.ZERO);
        onMissing.layer = "NEW";
        d.add(onMissing);
        assertNotNull("missing layer auto-created", d.layer("NEW"));
    }

    @Test public void layerChangeUndo() {
        Drawing d = new Drawing();
        UndoManager u = new UndoManager(d, 10);
        Layer l = new Layer("P-CW", 0xFF00FF00);
        u.perform(new Edit.LayerChange("LAYER", null, l, "0", "P-CW"));
        assertEquals("P-CW", d.currentLayer);
        u.undo();
        assertNull(d.layer("P-CW"));
        assertEquals("0", d.currentLayer);
    }

    @Test public void unitConversion() {
        assertEquals(25.4, Units.INCHES.convert(1, Units.MILLIMETERS), 1e-12);
        assertEquals(1, Units.FEET.convert(12, Units.FEET) / 12, 1e-12);
        assertEquals(12, Units.FEET.convert(1, Units.INCHES), 1e-12);
        assertEquals(1000, Units.METERS.convert(1, Units.MILLIMETERS), 1e-12);
    }
}

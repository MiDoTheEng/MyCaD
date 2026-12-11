package com.mycad.core;

import com.mycad.core.geom.Vec2;
import com.mycad.core.io.DxfReader;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;

import org.junit.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.Assert.*;

/** Block expansion, attributes, MTEXT, ellipse, spline, hatch and solid import from DXF. */
public class DxfBlocksTest {

    private static String dxf(String... l) { return String.join("\n", l) + "\n"; }

    private static final String BLOCKS = String.join("\n",
            "0", "SECTION", "2", "BLOCKS",
            // FCU: a 100 x 50 rectangle (layer 0, ByBlock colour) with base point at its centre
            "0", "BLOCK", "8", "0", "2", "FCU", "70", "0", "10", "50", "20", "25",
            "0", "LWPOLYLINE", "8", "0", "62", "0", "90", "4", "70", "1", "10", "0", "20", "0", "10", "100", "20", "0", "10", "100", "20", "50", "10", "0", "20", "50",
            "0", "CIRCLE", "8", "M-EQPM", "10", "50", "20", "25", "40", "10",
            "0", "ENDBLK", "8", "0",
            // ROOM: nests two FCUs
            "0", "BLOCK", "8", "0", "2", "ROOM", "70", "0", "10", "0", "20", "0",
            "0", "INSERT", "8", "0", "2", "FCU", "10", "0", "20", "0",
            "0", "INSERT", "8", "0", "2", "FCU", "10", "1000", "20", "0",
            "0", "ENDBLK", "8", "0",
            "0", "ENDSEC");

    private static List<Entity> read(String entities) throws Exception {
        String s = dxf(BLOCKS, "0", "SECTION", "2", "ENTITIES") + entities + dxf("0", "ENDSEC", "0", "EOF");
        return new ArrayList<>(DxfReader.read(s).drawing.all());
    }

    @Test public void insertWithRotationScaleLayerAndByBlock() throws Exception {
        List<Entity> l = read(dxf("0", "INSERT", "8", "M-HVAC", "62", "1", "2", "FCU", "10", "5000", "20", "3000", "41", "2", "42", "2", "50", "90"));
        assertEquals(2, l.size());
        Entities.Polyline r = (Entities.Polyline) l.get(0);
        assertEquals("M-HVAC", r.layer);                   // layer 0 → insert's layer
        assertEquals(Integer.valueOf(0xFFFF0000), r.color);  // ByBlock → insert colour (red)
        assertEquals(200 * 100, r.area(), 1e-6);            // scaled ×2
        // rotated 90°: width becomes height, centred on the insertion point
        assertEquals(4950, r.bounds().minX, 1e-6);
        assertEquals(5050, r.bounds().maxX, 1e-6);
        assertEquals(2900, r.bounds().minY, 1e-6);
        assertEquals(3100, r.bounds().maxY, 1e-6);
        Entities.Circle c = (Entities.Circle) l.get(1);
        assertEquals("M-EQPM", c.layer);                    // explicit layer kept
        assertEquals(20, c.r, 1e-9);
        assertEquals(new Vec2(5000, 3000).dist(c.c), 0, 1e-6);
    }

    @Test public void nestedBlocksArraysAndMirror() throws Exception {
        List<Entity> l = read(dxf(
                "0", "INSERT", "8", "0", "2", "ROOM", "10", "0", "20", "0", "70", "3", "71", "2", "44", "5000", "45", "4000",
                "0", "INSERT", "8", "0", "2", "FCU", "10", "-1000", "20", "0", "41", "-1", "42", "1"));
        // 3 columns × 2 rows × 2 FCUs × 2 objects + mirrored FCU (2 objects)
        assertEquals(26, l.size());
        int circles = 0;
        double maxX = -1e9, maxY = -1e9;
        for (Entity e : l) if (e instanceof Entities.Circle) { circles++; maxX = Math.max(maxX, ((Entities.Circle) e).c.x); maxY = Math.max(maxY, ((Entities.Circle) e).c.y); }
        assertEquals(13, circles);
        assertEquals(2 * 5000 + 1000, maxX, 1e-6);
        assertEquals(4000, maxY, 1e-6);
        Entities.Polyline mirrored = (Entities.Polyline) l.get(24);
        assertEquals(-1050, mirrored.bounds().minX, 1e-6);
        assertEquals(-950, mirrored.bounds().maxX, 1e-6);
    }

    @Test public void attributesAndText() throws Exception {
        List<Entity> l = read(dxf(
                "0", "INSERT", "8", "M-HVAC", "66", "1", "2", "FCU", "10", "0", "20", "0",
                "0", "ATTRIB", "8", "M-TAG", "10", "-40", "20", "40", "40", "10", "1", "FCU-01", "2", "TAG", "70", "0",
                "0", "ATTRIB", "8", "M-TAG", "10", "-40", "20", "60", "40", "10", "1", "HIDDEN", "2", "X", "70", "1",
                "0", "SEQEND", "8", "M-HVAC",
                "0", "TEXT", "8", "A", "10", "0", "20", "0", "11", "500", "21", "100", "40", "20", "72", "1", "73", "0", "1", "%%c150 CHW",
                "0", "MTEXT", "8", "A", "10", "0", "20", "1000", "40", "25", "71", "1", "1", "{\\fArial|b1;LINE 1}\\PLINE 2 \\U+00B0C"));
        List<Entities.Text> t = new ArrayList<>();
        for (Entity e : l) if (e instanceof Entities.Text) t.add((Entities.Text) e);
        assertEquals(4, t.size());
        assertEquals("FCU-01", t.get(0).text);               // invisible attribute skipped
        assertEquals("Ø150 CHW", t.get(1).text);
        double w = t.get(1).text.length() * 20 * 0.6;
        assertEquals(500 - w / 2, t.get(1).p.x, 1e-9);         // centred on the alignment point
        assertEquals("LINE 1", t.get(2).text);
        assertEquals("LINE 2 °C", t.get(3).text);
        assertEquals(1000 - 25, t.get(2).p.y, 1e-9);           // top-left attachment: first baseline one height below
    }

    @Test public void ellipseSplineSolidHatch() throws Exception {
        List<Entity> l = read(dxf(
                "0", "ELLIPSE", "8", "0", "10", "0", "20", "0", "11", "100", "21", "0", "40", "0.5", "41", "0", "42", "6.283185307179586",
                "0", "SPLINE", "8", "0", "70", "8", "71", "2", "72", "6", "73", "3",
                "40", "0", "40", "0", "40", "0", "40", "1", "40", "1", "40", "1",
                "10", "0", "20", "0", "10", "50", "20", "100", "10", "100", "20", "0",
                "0", "SOLID", "8", "0", "10", "0", "20", "0", "11", "10", "21", "0", "12", "0", "22", "10", "13", "10", "23", "10",
                "0", "HATCH", "8", "0", "70", "1", "91", "1", "92", "2", "72", "0", "73", "1", "93", "4",
                "10", "0", "20", "0", "10", "20", "20", "0", "10", "20", "20", "20", "10", "0", "20", "20",
                "75", "0", "76", "1", "98", "0"));
        Entities.Polyline el = (Entities.Polyline) l.get(0);
        assertEquals(Math.PI * 100 * 50, el.area(), 50);       // polygon approximation of the ellipse
        Entities.Polyline sp = (Entities.Polyline) l.get(1);
        assertEquals(0, sp.pts.get(0).dist(new Vec2(0, 0)), 1e-9);
        assertEquals(0, sp.pts.get(sp.pts.size() - 1).dist(new Vec2(100, 0)), 1e-6);
        double peak = 0;
        for (Vec2 v : sp.pts) peak = Math.max(peak, v.y);
        assertEquals(50, peak, 0.5);                           // quadratic Bézier apex = half the control height
        Entities.Polyline so = (Entities.Polyline) l.get(2);
        assertTrue(so.filled);
        assertEquals(100, so.area(), 1e-9);                    // SOLID 1,2,4,3 order → square, not a bow-tie
        Entities.Polyline h = (Entities.Polyline) l.get(3);
        assertTrue(h.filled);
        assertEquals(400, h.area(), 1e-9);
    }
}

package com.mycad.core;

import com.mycad.core.geom.Vec2;
import com.mycad.core.io.Aci;
import com.mycad.core.io.DxfReader;
import com.mycad.core.io.DxfWriter;
import com.mycad.core.io.ProjectFile;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.model.Units;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.Assert.*;

public class FileFormatTest {

    private static Drawing sample() {
        Drawing d = new Drawing();
        d.units = Units.MILLIMETERS;
        Layer pipe = new Layer("M-PIPE-CW", 0xFF00FFFF);
        pipe.lineweight = 0.35;
        d.addLayer(pipe);
        Entity l = new Entities.Line(new Vec2(500000.123456789, 2700000.987654321), new Vec2(500600.5, 2700000.25));
        l.layer = "M-PIPE-CW";
        d.add(l);
        d.add(new Entities.Circle(new Vec2(10, 20), 7.25));
        d.add(new Entities.Arc(new Vec2(0, 0), 100, Math.toRadians(30), Math.toRadians(120)));
        d.add(new Entities.Polyline(Arrays.asList(new Vec2(0, 0), new Vec2(600, 0), new Vec2(600, 300)), true));
        d.add(new Entities.Point(new Vec2(1, 2)));
        Entity t = new Entities.Text(new Vec2(5, 5), 250, Math.toRadians(45), "FCU-01 \"Ø20\"");
        t.color = 0xFFFF0000;
        d.add(t);
        return d;
    }

    @Test public void nativeRoundTripIsExact() {
        Drawing d = sample();
        String json = ProjectFile.save(d);
        ProjectFile.LoadResult r = ProjectFile.load(json);
        assertTrue(r.warnings.isEmpty());
        Drawing e = r.drawing;
        assertEquals(d.size(), e.size());
        assertEquals(0.35, e.layer("M-PIPE-CW").lineweight, 0);
        List<Entity> a = new ArrayList<>(d.all()), b = new ArrayList<>(e.all());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i).type(), b.get(i).type());
            assertEquals(a.get(i).id(), b.get(i).id());
            assertEquals(a.get(i).layer, b.get(i).layer);
            assertEquals(a.get(i).bounds().minX, b.get(i).bounds().minX, 0); // bit-exact
            assertEquals(a.get(i).bounds().maxY, b.get(i).bounds().maxY, 0);
        }
        assertEquals("FCU-01 \"Ø20\"", ((Entities.Text) b.get(5)).text);
        assertEquals(Integer.valueOf(0xFFFF0000), b.get(5).color);
        // a second save is identical (stable format)
        assertEquals(json, ProjectFile.save(e));
    }

    @Test public void unknownEntityIsReportedNotDropped() {
        String json = "{\"format\":\"MyCaD\",\"version\":1,\"units\":\"mm\",\"layers\":[{\"name\":\"0\",\"color\":\"#FFFFFFFF\",\"visible\":true}],"
                + "\"entities\":[{\"id\":1,\"type\":\"DUCT\",\"layer\":\"0\"},{\"id\":2,\"type\":\"POINT\",\"layer\":\"0\",\"p\":[1,2]}]}";
        ProjectFile.LoadResult r = ProjectFile.load(json);
        assertEquals(1, r.drawing.size());
        assertEquals(1, r.warnings.size());
        assertTrue(r.warnings.get(0).contains("DUCT"));
    }

    @Test public void dxfRoundTrip() throws Exception {
        Drawing d = sample();
        DxfWriter.Result w = DxfWriter.write(d);
        assertTrue(w.dxf.contains("AC1009"));
        DxfReader.Result r = DxfReader.read(w.dxf);
        assertEquals(d.size(), r.drawing.size());
        assertTrue(r.report.skipped.isEmpty());
        assertEquals(Units.MILLIMETERS, r.drawing.units);
        List<Entity> a = new ArrayList<>(d.all()), b = new ArrayList<>(r.drawing.all());
        for (int i = 0; i < a.size(); i++) {
            assertEquals(a.get(i).type(), b.get(i).type());
            assertEquals(a.get(i).bounds().minX, b.get(i).bounds().minX, 1e-9);
            assertEquals(a.get(i).bounds().maxY, b.get(i).bounds().maxY, 1e-9);
            assertEquals(a.get(i).length(), b.get(i).length(), 1e-9);
        }
        assertEquals("M-PIPE-CW", b.get(0).layer);
        assertEquals(0xFF00FFFF, r.drawing.layer("M-PIPE-CW").color);
        assertTrue(w.notes.get(0).startsWith("6 of 6"));
    }

    private static String dxf(String... lines) { return String.join("\n", lines) + "\n"; }

    @Test public void dxfReaderReportsUnsupportedAndHandlesLwpolylineAndBulges() throws Exception {
        String s = dxf(
                "0", "SECTION", "2", "HEADER", "9", "$INSUNITS", "70", "6", "0", "ENDSEC",
                "0", "SECTION", "2", "TABLES", "0", "TABLE", "2", "LAYER", "70", "1",
                "0", "LAYER", "2", "HVAC", "70", "4", "62", "-3", "6", "CONTINUOUS", "370", "50",
                "0", "ENDTAB", "0", "ENDSEC",
                "0", "SECTION", "2", "ENTITIES",
                "0", "LWPOLYLINE", "8", "HVAC", "90", "3", "70", "1", "10", "0", "20", "0", "10", "10", "20", "0", "10", "10", "20", "5",
                // half circle from (0,0) to (20,0), bulge 1 = CCW 180°
                "0", "LWPOLYLINE", "8", "0", "90", "2", "70", "0", "10", "0", "20", "0", "42", "1", "10", "20", "20", "0",
                "0", "HATCH", "8", "0",
                "0", "INSERT", "8", "0", "2", "FCU",
                "0", "INSERT", "8", "0", "2", "FCU",
                "0", "MTEXT", "8", "0", "10", "1", "20", "1", "40", "2.5", "1", "{\\fArial;CHW\\PSUPPLY}",
                "0", "ENDSEC", "0", "EOF");
        DxfReader.Result r = DxfReader.read(s);
        Drawing d = r.drawing;
        assertEquals(Units.METERS, d.units);
        Layer h = d.layer("HVAC");
        assertFalse(h.visible);
        assertTrue(h.locked);
        assertEquals(0.5, h.lineweight, 1e-12);
        assertEquals(Integer.valueOf(1), r.report.skipped.get("HATCH (no boundary)"));
        assertEquals(Integer.valueOf(2), r.report.skipped.get("INSERT of missing block"));
        assertTrue(r.report.summary().contains("INSERT of missing block: 2"));
        List<Entity> l = new ArrayList<>(d.all());
        assertEquals(4, l.size());
        assertEquals(25, l.get(0).area(), 1e-12); // triangle 10 x 5
        Entities.Arc arc = (Entities.Arc) l.get(1);
        assertEquals(10, arc.r, 1e-9);
        assertEquals(10, arc.c.x, 1e-9);
        assertEquals(0, arc.c.y, 1e-9);
        assertEquals(-10, arc.bounds().minY, 1e-9); // CCW from (0,0) to (20,0) goes below
        assertEquals("CHW", ((Entities.Text) l.get(2)).text);       // MTEXT \P → two lines
        assertEquals("SUPPLY", ((Entities.Text) l.get(3)).text);
        assertTrue(((Entities.Text) l.get(3)).p.y < ((Entities.Text) l.get(2)).p.y);
    }

    @Test public void binaryDxfIsRefusedClearly() {
        try {
            DxfReader.read("AutoCAD Binary DXF\r\n\u001a\u0000....");
            fail();
        } catch (Exception e) {
            assertTrue(e.getMessage().contains("Binary DXF"));
        }
    }

    @Test public void aciColours() {
        assertEquals(0xFFFF0000, Aci.toArgb(1));
        assertEquals(0xFFFFFFFF, Aci.toArgb(7));
        assertEquals(1, Aci.fromArgb(0xFFFF0000));
        assertEquals(4, Aci.fromArgb(0xFF00FFFF));
        int c11 = Aci.toArgb(11); // standard table: 255,127,127
        assertEquals(255, (c11 >> 16) & 0xFF);
        assertEquals(127, (c11 >> 8) & 0xFF, 1);
        assertEquals(127, c11 & 0xFF, 1);
    }
}

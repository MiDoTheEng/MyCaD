package com.mycad.core;

import com.mycad.core.cmd.CommandProcessor;
import com.mycad.core.io.DxfReader;
import com.mycad.core.io.DxfWriter2000;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;

import org.junit.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.*;

/** AutoCAD 2000 DXF output: the input LibreDWG needs to write DWG. */
public class DxfWriter2000Test {

    private static Drawing sample() {
        Drawing d = new Drawing();
        CommandProcessor p = new CommandProcessor(d);
        Layer l = new Layer("M-DUCT", 0xFF3FA9F5);       // not an ACI colour → true colour
        l.lineweight = 0.35;
        d.addLayer(l);
        d.currentLayer = "M-DUCT";
        p.submit("REC"); p.submit("0,0"); p.submit("@6000,4000");
        p.submit("L"); p.submit("0,0"); p.submit("6000,4000"); p.submit("");
        p.submit("C"); p.submit("3000,2000"); p.submit("500");
        p.submit("A"); p.submit("1000,0"); p.submit("1500,500"); p.submit("2000,0");
        d.currentLayer = "0";
        p.submit("TEXT"); p.submit("100,4500"); p.submit("250"); p.submit("-30"); p.submit("SUPPLY AIR 600x300"); p.submit("");
        p.submit("DAL"); p.submit("0,0"); p.submit("6000,0"); p.submit("3000,-800");
        return d;
    }

    @Test public void structureAndHandles() {
        String s = DxfWriter2000.write(sample()).dxf;
        assertTrue(s.contains("\nAC1015\n"));
        for (String t : new String[]{"BLOCK_RECORD", "*Model_Space", "*Paper_Space", "AcDbLine", "AcDbArc", "AcDbPolyline", "ACAD_GROUP", "$HANDSEED"})
            assertTrue(t, s.contains(t));
        assertFalse("LibreDWG rejects an empty CLASSES section", s.contains("CLASSES"));
        String[] l = s.split("\n");
        Set<String> handles = new HashSet<>();
        int max = 0;
        String seed = null;
        boolean inHeader = true;
        for (int i = 0; i + 1 < l.length; i += 2) {
            String c = l[i].trim();
            if (c.equals("2") && l[i + 1].equals("TABLES")) inHeader = false;
            if (!inHeader && (c.equals("5") || c.equals("105"))) {
                assertTrue("duplicate handle " + l[i + 1], handles.add(l[i + 1]));
                max = Math.max(max, Integer.parseInt(l[i + 1], 16));
            }
            if (c.equals("9") && l[i + 1].equals("$HANDSEED")) seed = l[i + 3];
        }
        assertTrue("HANDSEED above every handle", Integer.parseInt(seed, 16) > max);
        assertTrue(s.contains("\n420\n"));             // true colour kept
        assertTrue(s.contains("\n370\n35\n"));         // lineweight 0.35 mm
    }

    @Test public void readsBackExactly() throws Exception {
        Drawing d = sample();
        Drawing back = DxfReader.read(DxfWriter2000.write(d).dxf).drawing;
        List<Entity> a = new ArrayList<>(d.all()), b = new ArrayList<>(back.all());
        assertEquals("M-DUCT", b.get(0).layer);
        assertEquals(0.35, back.layer("M-DUCT").lineweight, 1e-12);
        assertEquals(0xFF3FA9F5, back.layer("M-DUCT").color);
        for (int i = 0; i < 4; i++) {
            assertEquals(a.get(i).type(), b.get(i).type());
            assertEquals(a.get(i).bounds().minX, b.get(i).bounds().minX, 1e-9);
            assertEquals(a.get(i).bounds().maxY, b.get(i).bounds().maxY, 1e-9);
        }
        Entities.Text t = null;
        for (Entity e : b) if (e instanceof Entities.Text && ((Entities.Text) e).text.startsWith("SUPPLY")) t = (Entities.Text) e;
        assertNotNull(t);
        assertEquals(Math.toRadians(330), com.mycad.core.geom.Geom.normAngle(t.rotation), 1e-9);    // -30° written as 330°
        boolean dimText = false;
        for (Entity e : b) if (e instanceof Entities.Text && ((Entities.Text) e).text.equals("6000")) dimText = true;
        assertTrue("dimension written as lines + text", dimText);
    }
}

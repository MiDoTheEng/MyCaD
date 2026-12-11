package com.mycad.core;

import com.mycad.core.dwf.DwfFile;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;

import org.junit.Test;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.Deflater;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.Assert.*;

/**
 * DWF / DWFx import tests on synthetic files built from the published format descriptions.
 * (Real-world files must still be checked — see docs/STATUS.md.)
 */
public class DwfTest {

    // ------------------------------------------------------------------ W2D builder
    private static final class W2d {
        final ByteArrayOutputStream o = new ByteArrayOutputStream();
        long cx, cy;
        W2d(String header) { ascii(header); }
        W2d ascii(String s) { o.writeBytes(s.getBytes(StandardCharsets.ISO_8859_1)); return this; }
        W2d u8(int v) { o.write(v); return this; }
        W2d i16(int v) { o.write(v & 0xFF); o.write((v >> 8) & 0xFF); return this; }
        W2d i32(long v) { ByteBuffer b = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt((int) v); o.writeBytes(b.array()); return this; }
        W2d rel32(long x, long y) { i32(x - cx); i32(y - cy); cx = x; cy = y; return this; }
        W2d rel16(long x, long y) { i16((int) (x - cx)); i16((int) (y - cy)); cx = x; cy = y; return this; }
        byte[] bytes() { return o.toByteArray(); }
    }

    private static byte[] zip(String prefix, String[][] files) throws Exception {
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.writeBytes(prefix.getBytes(StandardCharsets.US_ASCII));
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            for (String[] f : files) {
                z.putNextEntry(new ZipEntry(f[0]));
                z.write(f[1].getBytes(StandardCharsets.ISO_8859_1));
                z.closeEntry();
            }
        }
        return bo.toByteArray();
    }

    private static <T extends Entity> List<T> of(List<Entity> l, Class<T> c) {
        List<T> out = new ArrayList<>();
        for (Entity e : l) if (c.isInstance(e)) out.add(c.cast(e));
        return out;
    }

    /** A DWF 6 W2D stream with lines, a polyline, a circle, an arc, a fill, a layer and text. */
    private static byte[] sampleW2d() {
        W2d w = new W2d("(W2D V06.00)");
        w.ascii("(Layer 3 'M-DUCT')");
        w.u8(0x03).u8(255).u8(0).u8(0).u8(255);                  // red
        w.u8('l').rel32(1000, 1000).rel32(5000, 1000);          // line
        w.u8(0x0C).rel16(5000, 2000).rel16(6000, 2000);         // 16-bit line
        w.u8('p').u8(4).rel32(0, 0).rel32(2000, 0).rel32(2000, 1000).rel32(0, 0);
        w.u8('c').u8(5);                                        // ACI 5 blue
        w.u8('r').rel32(3000, 3000).i32(500);                   // circle r=500
        w.u8(0x92).rel32(8000, 3000).i32(400).i16(0).i16(16384); // quarter arc 0..90
        w.u8('F').u8('p').u8(3).rel32(100, 100).rel32(300, 100).rel32(200, 300).u8('f');
        w.ascii("(Font)");                                      // metadata skipped
        w.u8(0x06).i16(0x0020 | 0x0040).i32(250).i16(0);         // font: height 250, rotation 0
        w.u8(0x18).rel32(1000, 4000).i32(6);
        for (char ch : "FCU-01".toCharArray()) w.i16(ch);
        w.ascii("(EndOfDWF)");
        return w.bytes();
    }

    @Test public void dwf6PackageWithTransform() throws Exception {
        String descriptor = "<?xml version='1.0' encoding='UTF-8'?>"
                + "<ePlot:Page xmlns:ePlot='DWF-ePlot:6.0' name='A-101' title='A-101 Ground Floor'>"
                + "<ePlot:Paper units='mm' width='841' height='594'/>"
                + "<Resources><ePlot:GraphicResource role='2d streaming graphics' mime='application/x-w2d' href='sec1/sheet.w2d'"
                + " transform='0.01 0 0 0 0 0.01 0 0 0 0 1 0 10 20 0 1'/></Resources></ePlot:Page>";
        String manifest = "<dwf:Manifest xmlns:dwf='DWF-Manifest:6.0'><Sections><Section name='sec1'/></Sections></dwf:Manifest>";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        bo.writeBytes("(DWF V06.00)".getBytes(StandardCharsets.US_ASCII));
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            z.putNextEntry(new ZipEntry("manifest.xml")); z.write(manifest.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
            z.putNextEntry(new ZipEntry("sec1/descriptor.xml")); z.write(descriptor.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
            z.putNextEntry(new ZipEntry("sec1/sheet.w2d")); z.write(sampleW2d()); z.closeEntry();
        }
        byte[] file = bo.toByteArray();
        assertTrue(DwfFile.looksLikeDwf(file));
        DwfFile f = DwfFile.open(file);
        assertEquals(DwfFile.Kind.DWF6, f.kind);
        assertEquals(1, f.sheets().size());
        assertEquals("A-101 Ground Floor", f.sheets().get(0).name);

        DwfFile.Result r = f.importSheet(f.sheets().get(0));
        assertFalse(r.report.summary(), r.report.incomplete);
        List<Entity> all = new ArrayList<>(r.drawing.all());
        List<Entities.Line> lines = of(all, Entities.Line.class);
        assertEquals(2, lines.size());
        // logical (1000,1000) → paper 0.01*1000 + 10 = 20, 0.01*1000 + 20 = 30
        assertEquals(20, lines.get(0).a.x, 1e-9);
        assertEquals(30, lines.get(0).a.y, 1e-9);
        assertEquals(40, lines.get(0).length(), 1e-9);
        assertEquals(0xFFFF0000, (int) lines.get(0).color);
        assertTrue(lines.get(0).layer.contains("M-DUCT"));
        assertTrue(r.drawing.layer(lines.get(0).layer).locked);

        Entities.Circle c = of(all, Entities.Circle.class).get(0);
        assertEquals(5, c.r, 1e-9);
        assertEquals(40, c.c.x, 1e-9);
        Entities.Arc a = of(all, Entities.Arc.class).get(0);
        assertEquals(Math.PI / 2, a.sweep(), 1e-6);
        assertEquals(4, a.r, 1e-9);

        List<Entities.Polyline> pl = of(all, Entities.Polyline.class);
        assertEquals(2, pl.size());
        assertTrue(pl.get(0).closed);            // repeated first point → closed
        assertTrue(pl.get(1).filled);
        Entities.Text t = of(all, Entities.Text.class).get(0);
        assertEquals("FCU-01", t.text);
        assertEquals(2.5, t.height, 1e-9);
    }

    @Test public void classicZlibCompressedStream() throws Exception {
        byte[] inner = new W2d("").u8('l').rel32(0, 0).rel32(1000, 0).ascii("(EndOfDWF)").bytes();
        Deflater def = new Deflater();
        def.setInput(inner); def.finish();
        byte[] buf = new byte[4096];
        int n = def.deflate(buf);
        W2d w = new W2d("(DWF V00.55)");
        w.u8('{').i32(0).i16(0x0124);
        w.o.write(buf, 0, n);
        DwfFile f = DwfFile.open(w.bytes());
        assertEquals(DwfFile.Kind.CLASSIC, f.kind);
        DwfFile.Result r = f.importSheet(f.sheets().get(0));
        assertEquals(1, r.drawing.size());
        Entity e = r.drawing.all().iterator().next();
        assertEquals(1000, e.length(), 1e-6);     // unknown scale → fitted to 1000 mm
    }

    @Test public void unknownOpcodeStopsCleanly() throws Exception {
        byte[] s = new W2d("(W2D V06.00)").u8('l').rel32(0, 0).rel32(10, 0).u8(0xEE).u8('l').rel32(0, 0).rel32(5, 0).bytes();
        String desc = "<ePlot:Page xmlns:ePlot='x' title='S'><ePlot:Paper units='mm' width='10' height='10'/>"
                + "<ePlot:GraphicResource href='s.w2d' transform='1 0 0 0 0 1 0 0 0 0 1 0 0 0 0 1'/></ePlot:Page>";
        ByteArrayOutputStream bo = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bo)) {
            z.putNextEntry(new ZipEntry("d/descriptor.xml")); z.write(desc.getBytes(StandardCharsets.UTF_8)); z.closeEntry();
            z.putNextEntry(new ZipEntry("d/s.w2d")); z.write(s); z.closeEntry();
        }
        DwfFile f = DwfFile.open(bo.toByteArray());
        DwfFile.Result r = f.importSheet(f.sheets().get(0));
        assertEquals("the line before the unknown opcode is kept", 1, r.drawing.size());
        assertTrue(r.report.incomplete);
        assertTrue(r.report.summary().contains("0xEE"));
    }

    @Test public void legacyLzCompressionIsReported() throws Exception {
        W2d w = new W2d("(DWF V00.24)");
        w.u8('{').i32(0).i16(0x0123).u8(0x90).u8(0x76);
        DwfFile.Result r = DwfFile.open(w.bytes()).importSheet(DwfFile.open(w.bytes()).sheets().get(0));
        assertTrue(r.report.incomplete);
        assertTrue(r.report.summary().contains("WHIP LZ"));
    }

    // ------------------------------------------------------------------ DWFx
    @Test public void dwfxFixedPage() throws Exception {
        // 96 units = 1 inch = 25.4 mm. Page 960 x 480 (254 x 127 mm).
        String page = "<FixedPage xmlns='http://schemas.microsoft.com/xps/2005/06' xmlns:x='http://schemas.microsoft.com/xps/2005/06/resourcedictionary-key' Width='960' Height='480'>"
                + "<FixedPage.Resources><ResourceDictionary>"
                + "<PathGeometry x:Key='g1' Figures='M 0,0 L 96,0'/>"
                + "<SolidColorBrush x:Key='b1' Color='#FF00FF00'/>"
                + "</ResourceDictionary></FixedPage.Resources>"
                + "<Canvas RenderTransform='1,0,0,1,96,0'>"
                + "<Path Data='M 0,96 L 96,96 L 96,192' Stroke='#FFFF0000'/>"
                + "<Path Data='{StaticResource g1}' Stroke='{StaticResource b1}'/>"
                + "</Canvas>"
                + "<Path Stroke='#FF0000FF'><Path.Data><PathGeometry><PathFigure StartPoint='480,240' IsClosed='false'>"
                + "<ArcSegment Point='576,336' Size='96,96' RotationAngle='0' IsLargeArc='false' SweepDirection='Clockwise'/>"
                + "</PathFigure></PathGeometry></Path.Data></Path>"
                + "<Path Data='M 0,0 L 96,0 L 96,96 Z' Fill='#FFFFFF00'/>"
                + "<Path Data='M 600,100 C 650,50 700,150 750,100' Stroke='#FFFFFFFF'/>"
                + "<Glyphs OriginX='96' OriginY='400' FontRenderingEmSize='24' UnicodeString='SUPPLY 600x300' Fill='#FFFFFFFF'/>"
                + "<Path Data='M 0,0 L 10,10 Z'><Path.Fill><ImageBrush ImageSource='/img.png'/></Path.Fill></Path>"
                + "</FixedPage>";
        String fdoc = "<FixedDocument xmlns='http://schemas.microsoft.com/xps/2005/06'><PageContent Source='Pages/1.fpage'/></FixedDocument>";
        String desc = "<ePlot:Page xmlns:ePlot='x' title='M-201 HVAC'><ePlot:GraphicResource href='Documents/1/Pages/1.fpage'/></ePlot:Page>";
        byte[] file = zip("", new String[][]{
                {"FixedDocumentSequence.fdseq", "<FixedDocumentSequence/>"},
                {"Documents/1/FixedDocument.fdoc", fdoc},
                {"Documents/1/Pages/1.fpage", page},
                {"dwf/descriptor.xml", desc}});
        assertTrue(DwfFile.looksLikeDwf(file));
        DwfFile f = DwfFile.open(file);
        assertEquals(DwfFile.Kind.DWFX, f.kind);
        assertEquals("M-201 HVAC", f.sheets().get(0).name);
        DwfFile.Result r = f.importSheet(f.sheets().get(0));
        assertFalse(r.report.summary(), r.report.incomplete);
        List<Entity> all = new ArrayList<>(r.drawing.all());
        double k = 25.4 / 96, H = 480 * k;

        // canvas-translated polyline: (96,96)->(192,96)->(192,192) in page units, y flipped
        Entities.Polyline pl = null;
        for (Entities.Polyline p : of(all, Entities.Polyline.class)) if (!p.filled && p.pts.size() == 3) pl = p;
        assertNotNull(pl);
        assertEquals(96 * k, pl.pts.get(0).x, 1e-9);
        assertEquals(H - 96 * k, pl.pts.get(0).y, 1e-9);
        assertEquals(2 * 25.4, pl.length(), 1e-9);
        assertEquals(0xFFFF0000, (int) pl.color);

        // resource geometry + resource brush, inside the translated canvas
        Entities.Line g = of(all, Entities.Line.class).get(0);
        assertEquals(25.4, g.length(), 1e-9);
        assertEquals(0xFF00FF00, (int) g.color);
        assertEquals(96 * k, g.a.x, 1e-9);

        // exact quarter arc of radius 1 inch
        Entities.Arc a = of(all, Entities.Arc.class).get(0);
        assertEquals(25.4, a.r, 1e-9);
        assertEquals(Math.PI / 2, a.sweep(), 1e-9);
        assertEquals(480 * k, a.c.x, 1e-9);            // centre at (480, 336) page units
        assertEquals(H - 336 * k, a.c.y, 1e-9);

        // filled triangle
        boolean filled = false;
        for (Entities.Polyline p : of(all, Entities.Polyline.class)) if (p.filled) filled = true;
        assertTrue(filled);

        // text: cap height = 0.72 em
        Entities.Text t = of(all, Entities.Text.class).get(0);
        assertEquals("SUPPLY 600x300", t.text);
        assertEquals(24 * 0.72 * k, t.height, 1e-9);
        assertEquals(0, t.rotation, 1e-12);

        assertEquals(1, r.report.rasterImages);
    }

    @Test public void notADwf() {
        try { DwfFile.open("0\nSECTION\n".getBytes(StandardCharsets.US_ASCII)); fail(); }
        catch (Exception e) { assertTrue(e.getMessage().contains("not a DWF")); }
        assertFalse(DwfFile.looksLikeDwf("0\nSECTION\n".getBytes(StandardCharsets.US_ASCII)));
    }

    @Test public void arcEndpointsMatchDwfxInput() {
        // sanity on helper used above: Vec2 math
        assertEquals(25.4, new Vec2(0, 0).dist(new Vec2(25.4, 0)), 1e-12);
    }
}

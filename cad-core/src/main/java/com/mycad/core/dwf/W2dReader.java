package com.mycad.core.dwf;

import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;
import com.mycad.core.io.Aci;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.Inflater;

/**
 * Decoder for WHIP!/W2D 2D graphics streams (classic .dwf and the W2D sections of DWF 6).
 *
 * Written from the published WHIP data-format description: little-endian integers, S = int16,
 * L = int32 relative coordinates, US/UL unsigned, counts with a 2-byte extension, extended ASCII
 * "( … )" and extended binary "{ len opcode … }" blocks. Relative coordinates are taken relative
 * to the previous absolute point.
 *
 * Fail-closed: an opcode whose size is unknown stops decoding of that stream (what was decoded
 * is kept) and the report says where and why — geometry is never guessed.
 */
final class W2dReader {
    private final byte[] b;
    private int i;
    private final Sink out;
    private final Transform t;
    private final DwfReport rep;

    private long cx, cy;                       // current point (logical)
    private int color = 0xFFFFFFFF;
    private int[] colorMap = defaultMap();
    private boolean fill, visible = true;
    private String layer = "";
    private final Map<Integer, String> layerNames = new HashMap<>();
    private int major = 6;
    private double fontHeight = 0;             // v6: text height comes from the font state
    private double fontRotation = 0;

    W2dReader(byte[] data, Sink out, Transform logicalToPaper, DwfReport rep) {
        this.b = data;
        this.out = out;
        this.t = logicalToPaper;
        this.rep = rep;
    }

    private static int[] defaultMap() {
        int[] m = new int[256];
        for (int k = 0; k < 256; k++) m[k] = Aci.toArgb(k == 0 ? 7 : k);
        m[0] = 0xFF000000;
        return m;
    }

    // ------------------------------------------------------------------ primitives
    private int u8() { return b[i++] & 0xFF; }
    private int s16() { int v = (b[i] & 0xFF) | (b[i + 1] << 8); i += 2; return (short) v; }
    private int u16() { int v = (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8); i += 2; return v; }
    private int s32() { int v = (b[i] & 0xFF) | ((b[i + 1] & 0xFF) << 8) | ((b[i + 2] & 0xFF) << 16) | (b[i + 3] << 24); i += 4; return v; }
    private long u32() { return s32() & 0xFFFFFFFFL; }
    private int count() { int c = u8(); return c == 0 ? 256 + u16() : c; }

    private void need(int n) { if (i + n > b.length) throw new Stop("stream ended inside an opcode"); }

    private Vec2 rel32() { cx += s32(); cy += s32(); return paper(cx, cy); }
    private Vec2 rel16() { cx += s16(); cy += s16(); return paper(cx, cy); }
    private Vec2 paper(long x, long y) { return t.apply(new Vec2(x, y)); }
    private double len(double logical) { return logical * t.scaleFactor(); }

    private static final class Stop extends RuntimeException {
        Stop(String m) { super(m, null, false, false); }
    }

    // ------------------------------------------------------------------ main loop
    void read() {
        i = 0;
        // header "(DWF V06.00)" or "(W2D V06.00)"
        if (b.length >= 12 && b[0] == '(') {
            String h = new String(b, 0, 12, StandardCharsets.US_ASCII);
            if (h.startsWith("(DWF V") || h.startsWith("(W2D V")) {
                try { major = Integer.parseInt(h.substring(6, 8)); } catch (NumberFormatException ignored) { }
                rep.format = (h.startsWith("(W2D") ? "W2D" : "DWF") + " " + h.substring(6, 11);
                i = 12;
            }
        }
        try {
            loop();
        } catch (Stop s) {
            rep.incomplete = true;
            rep.note("Decoding stopped at byte " + i + ": " + s.getMessage() + ".");
        } catch (IndexOutOfBoundsException e) {
            rep.incomplete = true;
            rep.note("Decoding stopped at byte " + i + ": unexpected end of data.");
        }
    }

    private void loop() {
        while (i < b.length) {
            int start = i;
            int op = u8();
            switch (op) {
                case ' ': case '\t': case '\r': case '\n': break;
                case '(':
                    if (!extendedAscii()) return;
                    break;
                case '{':
                    if (!extendedBinary(start)) return;
                    break;
                // ---- colour
                case 0x03: need(4); { int r = u8(), g = u8(), bl = u8(), a = u8(); color = (a << 24) | (r << 16) | (g << 8) | bl; if ((color >>> 24) == 0) color |= 0xFF000000; } break;
                case 'c': color = colorMap[u8()]; break;
                case 'C': color = colorMap[Math.max(0, Math.min(255, asciiInt()))]; break;
                // ---- state
                case 'F': fill = true; break;
                case 'f': fill = false; break;
                case 'V': visible = true; break;
                case 'v': visible = false; break;
                case 0x17: need(4); s32(); break;                        // line weight (logical units)
                case 0xAC: need(4); setLayer(s32(), null); break;        // binary layer (DWF 6)
                case 'O': need(8); cx = u32(); cy = u32(); break;        // set current point
                // ---- lines
                case 0x0C: need(8); { Vec2 a = rel16(), c = rel16(); line(a, c); } break;
                case 'l': need(16); { Vec2 a = rel32(), c = rel32(); line(a, c); } break;
                case 'L': { long x1 = asciiInt(); asciiComma(); long y1 = asciiInt(); long x2 = asciiInt(); asciiComma(); long y2 = asciiInt();
                    cx = x2; cy = y2; line(paper(x1, y1), paper(x2, y2)); } break;
                case 0x8C: { int n = u8(); need(8 * n); for (int k = 0; k < n; k++) { Vec2 a = rel16(), c = rel16(); line(a, c); } } break;
                // ---- polylines / polygons
                case 0x10: { int n = count(); need(4 * n); List<Vec2> pts = new ArrayList<>(n); for (int k = 0; k < n; k++) pts.add(rel16()); poly(pts); } break;
                case 'p': { int n = count(); need(8 * n); List<Vec2> pts = new ArrayList<>(n); for (int k = 0; k < n; k++) pts.add(rel32()); poly(pts); } break;
                case 'P': { int n = asciiInt(); List<Vec2> pts = new ArrayList<>(n); for (int k = 0; k < n; k++) { long x = asciiInt(); asciiComma(); long y = asciiInt(); cx = x; cy = y; pts.add(paper(x, y)); } poly(pts); } break;
                // ---- polytriangles (strips) and contour sets (filled regions)
                case 0x14: { int n = count(); need(4 * n); List<Vec2> pts = new ArrayList<>(n); for (int k = 0; k < n; k++) pts.add(rel16()); strip(pts); } break;
                case 't': { int n = count(); need(8 * n); List<Vec2> pts = new ArrayList<>(n); for (int k = 0; k < n; k++) pts.add(rel32()); strip(pts); } break;
                case 0x0B: contours(false); break;
                case 'k': contours(true); break;
                // ---- circles / arcs / ellipses
                case 0x12: need(6); { Vec2 c = rel16(); double r = len(u16()); if (visible) out.circle(c, r, color, layer); } break;
                case 'r': need(12); { Vec2 c = rel32(); double r = len(u32()); if (visible) out.circle(c, r, color, layer); } break;
                case 0x92: need(16); { Vec2 c = rel32(); double r = len(u32()); double s = ang(u16()), e = ang(u16()); if (visible) out.arc(c, r, s + rot(), e + rot(), color, layer); } break;
                case 'R': { long x = asciiInt(); asciiComma(); long y = asciiInt(); asciiComma(); long r = asciiInt(); int s = asciiInt(); asciiComma(); int e = asciiInt();
                    cx = x; cy = y; if (visible) out.arc(paper(x, y), len(r), ang(s) + rot(), ang(e) + rot(), color, layer); } break;
                case 'e': need(20); { Vec2 c = rel32(); double rh = len(u32()), rv = len(u32()); double s = ang(u16()), e = ang(u16()), tilt = ang(u16()); ellipse(c, rh, rv, s, e, tilt + rot()); } break;
                case 'E': { long x = asciiInt(); asciiComma(); long y = asciiInt(); long rh = asciiInt(); asciiComma(); long rv = asciiInt(); int s = asciiInt(); asciiComma(); int e = asciiInt(); int tl = asciiInt();
                    cx = x; cy = y; ellipse(paper(x, y), len(rh), len(rv), ang(s), ang(e), ang(tl) + rot()); } break;
                // ---- markers
                case 'm': { int n = count(); need(8 * n); for (int k = 0; k < n; k++) marker(rel32()); } break;
                case 0x8D: { int n = count(); need(4 * n); for (int k = 0; k < n; k++) marker(rel16()); } break;
                case 's': need(4); s32(); break;                         // marker size
                // ---- text and fonts
                case 0x18: text(false); break;
                case 'x': text(true); break;
                case 0x06: font(); break;
                default:
                    i = start;
                    throw new Stop(String.format(Locale.US, "opcode 0x%02X is not supported yet", op));
            }
        }
    }

    private double rot() { return t.rotationAngle(); }
    private static double ang(int units) { return units * (2 * Math.PI / 65536.0); }

    private void line(Vec2 a, Vec2 c) { if (visible) out.line(a, c, color, layer); }

    private void poly(List<Vec2> pts) {
        if (!visible || pts.isEmpty()) return;
        boolean filled = fill && pts.size() >= 3;
        out.polyline(pts, filled, filled, color, layer);
    }

    private void strip(List<Vec2> pts) {
        if (!visible) return;
        for (int k = 0; k + 2 < pts.size(); k++) {
            List<Vec2> tri = new ArrayList<>(3);
            tri.add(pts.get(k)); tri.add(pts.get(k + 1)); tri.add(pts.get(k + 2));
            out.polyline(tri, true, true, color, layer);
        }
    }

    private void contours(boolean longs) {
        int nc = count();
        int[] counts = new int[nc];
        int total = 0;
        for (int k = 0; k < nc; k++) { counts[k] = count(); total += counts[k]; }
        need(total * (longs ? 8 : 4));
        for (int k = 0; k < nc; k++) {
            List<Vec2> pts = new ArrayList<>(counts[k]);
            for (int j = 0; j < counts[k]; j++) pts.add(longs ? rel32() : rel16());
            if (visible) out.polyline(pts, true, true, color, layer);
        }
        if (nc > 1) rep.note("Filled regions with holes are shown as overlapping fills (hole cut-out not supported yet).");
    }

    private void ellipse(Vec2 c, double rh, double rv, double s, double e, double tilt) {
        if (!visible) return;
        if (Math.abs(rh - rv) <= 1e-9 * Math.max(1, rh)) {
            boolean full = s == 0 && (e == 0 || e >= 2 * Math.PI - 1e-9);
            if (full) out.circle(c, rh, color, layer); else out.arc(c, rh, s + tilt, e + tilt, color, layer);
            return;
        }
        double sweep = e - s;
        if (sweep <= 0) sweep += 2 * Math.PI;
        int n = Math.max(16, (int) Math.ceil(sweep / (Math.PI / 32)));
        List<Vec2> pts = new ArrayList<>(n + 1);
        for (int k = 0; k <= n; k++) {
            double a = s + sweep * k / n;
            pts.add(c.add(new Vec2(rh * Math.cos(a), rv * Math.sin(a)).rotate(tilt)));
        }
        boolean full = sweep >= 2 * Math.PI - 1e-9;
        out.polyline(pts, full, fill && full, color, layer);
        rep.conv("Ellipses (as polylines)");
    }

    private void marker(Vec2 p) {
        if (!visible) return;
        out.point(p, color, layer);
    }

    // ------------------------------------------------------------------ text
    private String utf16(int n) {
        need(2 * n);
        char[] cs = new char[n];
        for (int k = 0; k < n; k++) cs[k] = (char) u16();
        return new String(cs);
    }

    private void text(boolean advanced) {
        if (major >= 6) {
            // DWF 6 binary text: position, then the string; height/rotation come from the font state.
            Vec2 p = rel32();
            String s = string6();
            if (advanced) skipTextOptions6();
            double h = fontHeight > 0 ? len(fontHeight) : len(1);
            if (visible) out.text(p, h, fontRotation + rot(), s, color, layer);
            return;
        }
        if (advanced) {
            need(8); u16(); u16(); s32(); u16();             // width scale, spacing, flags, oblique
            skipPositions(); skipPositions();                 // overscore / underscore
        }
        need(16);
        double rotation = ang(s32() & 0xFFFF);
        double h = len(s32());
        Vec2 p = rel32();
        if (advanced) { need(32); i += 32; }                  // bounding box D0..D7
        String s = utf16(count());
        if (visible) out.text(p, h, rotation + rot(), s, color, layer);
    }

    private void skipPositions() {
        int n = count();
        for (int k = 1; k < n; k++) count();
    }

    /** DWF 6 string: 4-byte length then UTF-16LE characters, or a quoted ASCII form. */
    private String string6() {
        int peek = b[i] & 0xFF;
        if (peek == '\'' || peek == '"') {
            int q = u8(), st = i;
            while (i < b.length && (b[i] & 0xFF) != q) i++;
            String s = new String(b, st, i - st, StandardCharsets.ISO_8859_1);
            i++;
            return s;
        }
        need(4);
        int n = s32();
        if (n < 0 || n > 65536) throw new Stop("text string length " + n + " not understood");
        return utf16(n);
    }

    private void skipTextOptions6() {
        // overscore, underscore, bounds, reserved — each starts with a count/flag byte
        for (int k = 0; k < 2; k++) { int n = count(); need(2 * Math.max(0, n - 1)); i += 2 * Math.max(0, n - 1); }
        int flag = u8();
        if (flag != 0) { need(32); i += 32; }
        int reserved = u8();
        if (reserved != 0) { need(4); i += 4; }
    }

    private void font() {
        if (major < 6) {
            int n = count(); need(n + 9); i += n; u8(); s32(); s32();   // name, bold/italic, charset, pitch&family
            return;
        }
        need(2);
        int mask = u16();
        if ((mask & 0x0001) != 0) string6();          // name
        if ((mask & 0x0002) != 0) u8();               // charset
        if ((mask & 0x0004) != 0) u8();               // pitch
        if ((mask & 0x0008) != 0) u8();               // family
        if ((mask & 0x0010) != 0) u8();               // style
        if ((mask & 0x0020) != 0) { need(4); fontHeight = s32(); }
        if ((mask & 0x0040) != 0) { need(2); fontRotation = ang(u16()); }
        if ((mask & 0x0080) != 0) { need(2); u16(); } // width scale
        if ((mask & 0x0100) != 0) { need(2); u16(); } // spacing
        if ((mask & 0x0200) != 0) { need(2); u16(); } // oblique
        if ((mask & 0x0400) != 0) { need(4); s32(); } // flags
        if ((mask & ~0x07FF) != 0) throw new Stop(String.format(Locale.US, "font option mask 0x%04X not understood", mask));
    }

    // ------------------------------------------------------------------ extended opcodes
    private void setLayer(int num, String name) {
        if (name != null && !name.isEmpty()) layerNames.put(num, name);
        String n = layerNames.get(num);
        layer = n != null ? n : (num == 0 ? "" : "L" + num);
    }

    /** Parses "(Name …)". Returns false when the stream ends (EndOfDWF). */
    private boolean extendedAscii() {
        int st = i;
        while (i < b.length && b[i] > ' ' && b[i] != '(' && b[i] != ')') i++;
        String name = new String(b, st, i - st, StandardCharsets.US_ASCII);
        int bodyStart = i;
        skipBalanced();
        String body = new String(b, bodyStart, Math.max(0, i - 1 - bodyStart), StandardCharsets.ISO_8859_1).trim();
        switch (name) {
            case "EndOfDWF": case "EndOfW2D": return false;
            case "Layer": {
                String[] parts = body.split("\\s+", 2);
                try {
                    int num = Integer.parseInt(parts[0]);
                    String nm = parts.length > 1 ? parts[1].replace("'", "").replace("\"", "").trim() : null;
                    setLayer(num, nm);
                } catch (NumberFormatException ignored) { }
                break;
            }
            case "Color": {
                String[] c = body.replace(",", " ").trim().split("\\s+");
                try {
                    if (c.length >= 3) color = 0xFF000000 | (Integer.parseInt(c[0]) << 16) | (Integer.parseInt(c[1]) << 8) | Integer.parseInt(c[2]);
                    else if (c.length == 1) color = colorMap[Math.max(0, Math.min(255, Integer.parseInt(c[0])))];
                } catch (NumberFormatException ignored) { }
                break;
            }
            case "ColorMap": {
                String[] c = body.replace(",", " ").trim().split("\\s+");
                try {
                    int n = Integer.parseInt(c[0]);
                    int[] m = defaultMap();
                    for (int k = 0; k < n && 1 + 4 * k + 2 < c.length && k < 256; k++)
                        m[k] = 0xFF000000 | (Integer.parseInt(c[1 + 4 * k]) << 16) | (Integer.parseInt(c[2 + 4 * k]) << 8) | Integer.parseInt(c[3 + 4 * k]);
                    colorMap = m;
                } catch (NumberFormatException ignored) { }
                break;
            }
            case "Image": case "PNGGroup4Image": case "Group4PNGImage":
                rep.rasterImages++;
                break;
            default: break;  // metadata (Author, Title, Units, Viewport, …) is not geometry
        }
        return true;
    }

    private void skipBalanced() {
        int depth = 1;
        while (i < b.length && depth > 0) {
            int ch = b[i++] & 0xFF;
            if (ch == '(') depth++;
            else if (ch == ')') depth--;
            else if (ch == '\'' || ch == '"') {
                while (i < b.length && (b[i] & 0xFF) != ch) { if (b[i] == '\\') i++; i++; }
                i++;
            } else if (ch == '{') {
                // binary block nested inside an ASCII opcode: skip by its length
                if (i + 4 <= b.length) { long len = u32(); if (len > 0) i += (int) len; }
            }
        }
    }

    /** Parses "{ len opcode data }". Returns false when decoding must stop. */
    private boolean extendedBinary(int start) {
        need(6);
        long len = u32();
        int opcode = u16();
        if (len == 0) {
            // unskippable block: compressed remainder of the stream
            if (b.length > i && (b[i] & 0xFF) == 0x78) {
                byte[] inflated = inflate(b, i);
                if (inflated == null) throw new Stop("compressed block could not be inflated");
                W2dReader inner = new W2dReader(inflated, out, t, rep);
                inner.major = major; inner.color = color; inner.layer = layer; inner.colorMap = colorMap;
                inner.i = 0;
                try { inner.loop(); }
                catch (Stop s) { rep.incomplete = true; rep.note("Decoding stopped inside compressed data: " + s.getMessage() + "."); }
                catch (IndexOutOfBoundsException e) { rep.incomplete = true; rep.note("Compressed data ended unexpectedly."); }
                return false;
            }
            if (opcode == 0x0123) throw new Stop("this is a legacy DWF using WHIP LZ compression (pre-2004 format), which is not supported yet. Re-publish it from AutoCAD as DWF 6 or DWFx");
            throw new Stop(String.format(Locale.US, "unskippable binary block 0x%04X", opcode));
        }
        if (opcode >= 0x0002 && opcode <= 0x0010 || opcode == 0x0020) rep.rasterImages++;
        int end = (int) Math.min(b.length, start + 5 + len);
        i = end;
        return true;
    }

    static byte[] inflate(byte[] src, int off) {
        try {
            Inflater inf = new Inflater();
            inf.setInput(src, off, src.length - off);
            ByteArrayOutputStream bo = new ByteArrayOutputStream(src.length * 4);
            byte[] buf = new byte[1 << 16];
            while (!inf.finished()) {
                int n = inf.inflate(buf);
                if (n == 0 && (inf.needsInput() || inf.needsDictionary())) break;
                bo.write(buf, 0, n);
            }
            inf.end();
            return bo.toByteArray();
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ ASCII operands
    private void skipWs() { while (i < b.length && (b[i] == ' ' || b[i] == '\t' || b[i] == '\r' || b[i] == '\n')) i++; }

    private int asciiInt() {
        skipWs();
        int st = i;
        if (i < b.length && (b[i] == '-' || b[i] == '+')) i++;
        while (i < b.length && b[i] >= '0' && b[i] <= '9') i++;
        if (st == i) throw new Stop("malformed ASCII number");
        return (int) Long.parseLong(new String(b, st, i - st, StandardCharsets.US_ASCII));
    }

    private void asciiComma() { skipWs(); if (i < b.length && b[i] == ',') i++; }
}

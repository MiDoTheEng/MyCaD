package com.mycad.core.dwf;

import com.mycad.core.geom.Transform;
import com.mycad.core.geom.Vec2;

import org.xml.sax.Attributes;
import org.xml.sax.helpers.DefaultHandler;

import java.io.ByteArrayInputStream;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

/**
 * Reads an XPS FixedPage (the 2D sheet format inside DWFx) with a streaming SAX parser and
 * converts Path and Glyphs elements to CAD entities in paper millimetres (Y up).
 */
final class XpsPageReader {
    /** Shared resources from .dict files: keyed geometries and brush colours. */
    static final class Resources {
        final Map<String, List<XpsGeometry.Figure>> geometry = new HashMap<>();
        final Map<String, Transform> geometryTransform = new HashMap<>();
        final Map<String, Integer> brushes = new HashMap<>();
    }

    static final double PX_TO_MM = 25.4 / 96.0;

    private XpsPageReader() {}

    /** Returns {width, height} of the page in mm, or null. */
    static double[] pageSize(byte[] xml) {
        final double[] wh = new double[2];
        try {
            parser().parse(new ByteArrayInputStream(xml), new DefaultHandler() {
                @Override public void startElement(String uri, String local, String q, Attributes a) {
                    if (name(local, q).equals("FixedPage")) {
                        wh[0] = num(a.getValue("Width")) * PX_TO_MM;
                        wh[1] = num(a.getValue("Height")) * PX_TO_MM;
                        throw new Done();
                    }
                }
            });
        } catch (Done d) {
            return wh;
        } catch (Exception e) {
            return null;
        }
        return null;
    }

    private static final class Done extends RuntimeException { Done() { super(null, null, false, false); } }

    static SAXParser parser() throws Exception {
        SAXParserFactory f = SAXParserFactory.newInstance();
        f.setNamespaceAware(true);
        return f.newSAXParser();
    }

    static String name(String local, String q) {
        String n = local == null || local.isEmpty() ? q : local;
        int c = n.indexOf(':');
        return c >= 0 ? n.substring(c + 1) : n;
    }

    static double num(String s) {
        if (s == null) return 0;
        try { return Double.parseDouble(s.trim()); } catch (NumberFormatException e) { return 0; }
    }

    /** "#AARRGGBB", "#RRGGBB", or "sc#a,r,g,b" / "sc#r,g,b" (0..1 floats). */
    static Integer color(String s) {
        if (s == null) return null;
        s = s.trim();
        try {
            if (s.startsWith("sc#")) {
                String[] p = s.substring(3).split(",");
                double[] v = new double[p.length];
                for (int k = 0; k < p.length; k++) v[k] = Double.parseDouble(p[k].trim());
                int o = v.length == 4 ? 1 : 0;
                int r = (int) Math.round(Math.min(1, v[o]) * 255), g = (int) Math.round(Math.min(1, v[o + 1]) * 255), b = (int) Math.round(Math.min(1, v[o + 2]) * 255);
                return 0xFF000000 | (r << 16) | (g << 8) | b;
            }
            if (s.startsWith("#")) {
                long v = Long.parseLong(s.substring(1), 16);
                if (s.length() == 7) return (int) (0xFF000000L | v);
                return (int) v;
            }
        } catch (RuntimeException ignored) { }
        return null;
    }

    static Transform matrix(String s) {
        if (s == null || s.trim().isEmpty()) return Transform.IDENTITY;
        String[] p = s.trim().split("[ ,]+");
        if (p.length != 6) return Transform.IDENTITY;
        return new Transform(num(p[0]), num(p[1]), num(p[2]), num(p[3]), num(p[4]), num(p[5]));
    }

    static String key(String ref) {
        if (ref == null) return null;
        String r = ref.trim();
        if (r.startsWith("{StaticResource") && r.endsWith("}")) return r.substring(15, r.length() - 1).trim();
        return null;
    }

    /** Parses a resource dictionary (.dict) into `res`. */
    static void readDictionary(byte[] xml, Resources res) {
        Handler h = new Handler(null, null, null, res, true);
        try { parser().parse(new ByteArrayInputStream(xml), h); } catch (Exception ignored) { }
    }

    /** Converts one FixedPage into entities. */
    static void read(byte[] xml, Sink out, DwfReport rep, Resources res) throws Exception {
        Handler h = new Handler(out, rep, null, res, false);
        parser().parse(new ByteArrayInputStream(xml), h);
    }

    // ------------------------------------------------------------------ handler
    private static final class Handler extends DefaultHandler {
        final Sink out;
        final DwfReport rep;
        final Resources res;
        final boolean dictOnly;
        final Deque<Transform> canvas = new ArrayDeque<>();
        final Deque<String> path = new ArrayDeque<>();     // element names
        Transform base = Transform.IDENTITY;

        // element being built
        String kind;                       // "Path" / "Glyphs" / "PathGeometry-res"
        Map<String, String> attrs;
        Transform localT;
        Integer stroke, fill;
        List<XpsGeometry.Figure> figs;
        Transform geomTransform;
        XpsGeometry.Figure fig;
        String resKey;
        boolean imageBrush;

        Handler(Sink out, DwfReport rep, Object unused, Resources res, boolean dictOnly) {
            this.out = out; this.rep = rep; this.res = res; this.dictOnly = dictOnly;
        }

        private Transform top() { return canvas.isEmpty() ? base : canvas.peek(); }

        private static Map<String, String> map(Attributes a) {
            Map<String, String> m = new HashMap<>();
            for (int k = 0; k < a.getLength(); k++) m.put(name(a.getLocalName(k), a.getQName(k)), a.getValue(k));
            return m;
        }

        private String parent() { return path.isEmpty() ? "" : path.peek(); }

        @Override public void startElement(String uri, String local, String q, Attributes a) {
            String n = name(local, q);
            String par = parent();
            path.push(n);
            Map<String, String> at = map(a);
            switch (n) {
                case "FixedPage": {
                    double h = num(at.get("Height"));
                    base = new Transform(PX_TO_MM, 0, 0, -PX_TO_MM, 0, h * PX_TO_MM);
                    break;
                }
                case "Canvas":
                    canvas.push(top().compose(matrix(at.get("RenderTransform"))));
                    if (at.containsKey("Clip") && rep != null) rep.note("Clipping regions are ignored (content outside viewports may show).");
                    break;
                case "Path":
                case "Glyphs":
                    kind = n; attrs = at; localT = matrix(at.get("RenderTransform"));
                    stroke = resolveBrush(at.get("Stroke")); fill = resolveBrush(at.get("Fill"));
                    imageBrush = false; figs = null; geomTransform = Transform.IDENTITY;
                    if (n.equals("Path")) {
                        String data = at.get("Data");
                        String k = key(data);
                        if (k != null) {
                            figs = res.geometry.get(k);
                            Transform gt = res.geometryTransform.get(k);
                            if (gt != null) geomTransform = gt;
                            if (figs == null && rep != null) rep.unsup("Path geometry resource not found");
                        } else if (data != null) {
                            try { figs = XpsGeometry.parse(data); } catch (RuntimeException e) { if (rep != null) rep.unsup("Unreadable path data"); }
                        }
                    }
                    break;
                case "MatrixTransform": {
                    Transform m = matrix(at.get("Matrix"));
                    if (par.equals("Canvas.RenderTransform") && !canvas.isEmpty()) {
                        Transform cur = canvas.pop();
                        canvas.push(top().compose(m));
                        if (cur == null) break;
                    } else if (par.equals("Path.RenderTransform") || par.equals("Glyphs.RenderTransform")) {
                        localT = m;
                    } else if (par.equals("PathGeometry.Transform")) {
                        geomTransform = m;
                    }
                    break;
                }
                case "PathGeometry": {
                    String k = at.get("Key");
                    boolean inData = par.equals("Path.Data");
                    if (k != null || inData) {
                        resKey = inData ? null : k;
                        List<XpsGeometry.Figure> f = new ArrayList<>();
                        String figures = at.get("Figures");
                        if (figures != null) {
                            try { f.addAll(XpsGeometry.parse(figures)); } catch (RuntimeException e) { if (rep != null) rep.unsup("Unreadable path data"); }
                        }
                        Transform gt = matrix(at.get("Transform"));
                        if (inData) { figs = f; geomTransform = gt; }
                        else { res.geometry.put(k, f); res.geometryTransform.put(k, gt); figsForRes = f; }
                    }
                    break;
                }
                case "PathFigure": {
                    fig = new XpsGeometry.Figure();
                    fig.start = XpsGeometry.point(at.get("StartPoint"));
                    fig.closed = "true".equalsIgnoreCase(at.get("IsClosed"));
                    fig.filled = !"false".equalsIgnoreCase(at.get("IsFilled"));
                    List<XpsGeometry.Figure> target = resKey != null ? figsForRes : figs;
                    if (target == null) { target = new ArrayList<>(); figs = target; }
                    target.add(fig);
                    break;
                }
                case "LineSegment": if (fig != null) fig.segs.add(XpsGeometry.Seg.line(XpsGeometry.point(at.get("Point")))); break;
                case "PolyLineSegment": if (fig != null) for (Vec2 v : XpsGeometry.points(at.get("Points"))) fig.segs.add(XpsGeometry.Seg.line(v)); break;
                case "ArcSegment": if (fig != null) {
                    Vec2 size = XpsGeometry.point(at.get("Size"));
                    fig.segs.add(new XpsGeometry.Seg('A', null, null, XpsGeometry.point(at.get("Point")), size.x, size.y,
                            num(at.get("RotationAngle")), "true".equalsIgnoreCase(at.get("IsLargeArc")), "Clockwise".equals(at.get("SweepDirection"))));
                    break;
                }
                case "BezierSegment": if (fig != null) fig.segs.add(new XpsGeometry.Seg('C', XpsGeometry.point(at.get("Point1")), XpsGeometry.point(at.get("Point2")), XpsGeometry.point(at.get("Point3")), 0, 0, 0, false, false)); break;
                case "PolyBezierSegment": if (fig != null) {
                    List<Vec2> p = XpsGeometry.points(at.get("Points"));
                    for (int k = 0; k + 2 < p.size(); k += 3) fig.segs.add(new XpsGeometry.Seg('C', p.get(k), p.get(k + 1), p.get(k + 2), 0, 0, 0, false, false));
                    break;
                }
                case "QuadraticBezierSegment": if (fig != null) fig.segs.add(new XpsGeometry.Seg('Q', XpsGeometry.point(at.get("Point1")), null, XpsGeometry.point(at.get("Point2")), 0, 0, 0, false, false)); break;
                case "PolyQuadraticBezierSegment": if (fig != null) {
                    List<Vec2> p = XpsGeometry.points(at.get("Points"));
                    for (int k = 0; k + 1 < p.size(); k += 2) fig.segs.add(new XpsGeometry.Seg('Q', p.get(k), null, p.get(k + 1), 0, 0, 0, false, false));
                    break;
                }
                case "SolidColorBrush": {
                    Integer c = color(at.get("Color"));
                    String k = at.get("Key");
                    if (k != null && c != null) res.brushes.put(k, c);
                    else if (par.endsWith(".Fill")) fill = c;
                    else if (par.endsWith(".Stroke")) stroke = c;
                    break;
                }
                case "ImageBrush":
                    if (!dictOnly && (par.endsWith(".Fill") || par.endsWith(".Stroke"))) imageBrush = true;
                    break;
                case "LinearGradientBrush": case "RadialGradientBrush":
                    if (rep != null) rep.note("Gradient fills are shown in a single colour.");
                    break;
                case "GradientStop": {
                    Integer c = color(at.get("Color"));
                    String gp = path.size() > 2 ? ((String) path.toArray()[2]) : "";
                    if (c != null && gp.endsWith(".Fill") && fill == null) fill = c;
                    break;
                }
                default: break;
            }
        }

        List<XpsGeometry.Figure> figsForRes;

        private Integer resolveBrush(String v) {
            if (v == null) return null;
            String k = key(v);
            if (k != null) return res.brushes.get(k);
            return color(v);
        }

        @Override public void endElement(String uri, String local, String q) {
            String n = name(local, q);
            path.pop();
            switch (n) {
                case "Canvas": if (!canvas.isEmpty()) canvas.pop(); break;
                case "PathFigure": fig = null; break;
                case "PathGeometry": resKey = null; break;
                case "Path": if (!dictOnly) emitPath(); kind = null; break;
                case "Glyphs": if (!dictOnly) emitGlyphs(); kind = null; break;
                default: break;
            }
        }

        private void emitPath() {
            if (imageBrush) { rep.rasterImages++; return; }
            if (figs == null || figs.isEmpty()) return;
            Transform m = top().compose(localT).compose(geomTransform);
            if (fill != null && (fill >>> 24) != 0) XpsGeometry.emit(figs, m, true, fill, out, "");
            if (stroke != null && (stroke >>> 24) != 0) XpsGeometry.emit(figs, m, false, stroke, out, "");
        }

        private void emitGlyphs() {
            String s = attrs.get("UnicodeString");
            if (s == null || s.isEmpty()) { rep.unsup("Text stored as glyph indices only"); return; }
            if (s.startsWith("{}")) s = s.substring(2);
            double em = num(attrs.get("FontRenderingEmSize"));
            Vec2 o = new Vec2(num(attrs.get("OriginX")), num(attrs.get("OriginY")));
            Transform m = top().compose(localT);
            Vec2 p = m.apply(o);
            Vec2 dir = m.applyVector(new Vec2(1, 0));
            double h = em * 0.72 * m.scaleFactor();     // em size → cap height (CAD text height)
            int c = fill != null ? fill : 0xFFFFFFFF;
            out.text(p, h, dir.angle(), s, c, "");
        }
    }
}

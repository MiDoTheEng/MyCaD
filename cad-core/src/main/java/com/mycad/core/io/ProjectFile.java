package com.mycad.core.io;

import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entities;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;
import com.mycad.core.model.Units;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Native MyCaD drawing format (.mycad): versioned JSON, full double precision.
 * Unknown entity types from newer versions are reported, never silently dropped on load.
 */
public final class ProjectFile {
    private ProjectFile() {}

    public static final String FORMAT = "MyCaD";
    public static final int VERSION = 1;

    public static String save(Drawing d) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("format", FORMAT);
        root.put("version", VERSION);
        root.put("units", d.units.symbol);
        root.put("currentLayer", d.currentLayer);
        List<Object> layers = new ArrayList<>();
        for (Layer l : d.layers()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("name", l.name);
            m.put("color", hex(l.color));
            m.put("visible", l.visible);
            m.put("locked", l.locked);
            m.put("linetype", l.linetype);
            m.put("lineweight", l.lineweight);
            m.put("transparency", l.transparency);
            layers.add(m);
        }
        root.put("layers", layers);
        List<Object> ents = new ArrayList<>();
        for (Entity e : d.all()) ents.add(entity(e));
        root.put("entities", ents);
        return Json.write(root);
    }

    private static String hex(int argb) { return String.format("#%08X", argb); }
    private static int unhex(Object o) { return (int) Long.parseLong(((String) o).substring(1), 16); }

    private static List<Object> pt(Vec2 v) { List<Object> l = new ArrayList<>(2); l.add(v.x); l.add(v.y); return l; }
    private static Vec2 pt(Object o) { List<?> l = (List<?>) o; return new Vec2(num(l.get(0)), num(l.get(1))); }
    private static double num(Object o) { return o == null ? Double.NaN : ((Number) o).doubleValue(); }

    private static Map<String, Object> entity(Entity e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", e.id());
        m.put("type", e.type());
        m.put("layer", e.layer);
        if (e.color != null) m.put("color", hex(e.color));
        if (e.lineweight >= 0) m.put("lineweight", e.lineweight);
        if (e.linetype != null) m.put("linetype", e.linetype);
        if (e instanceof Entities.Line) {
            Entities.Line l = (Entities.Line) e; m.put("a", pt(l.a)); m.put("b", pt(l.b));
        } else if (e instanceof Entities.Polyline) {
            Entities.Polyline p = (Entities.Polyline) e;
            List<Object> pts = new ArrayList<>();
            for (Vec2 v : p.pts) pts.add(pt(v));
            m.put("points", pts); m.put("closed", p.closed);
            if (p.filled) m.put("filled", true);
        } else if (e instanceof Entities.Cloud) {
            Entities.Cloud c = (Entities.Cloud) e;
            List<Object> pts = new ArrayList<>();
            for (Vec2 v : c.pts) pts.add(pt(v));
            m.put("points", pts); m.put("arc", c.arc);
        } else if (e instanceof Entities.Dim) {
            Entities.Dim dm = (Entities.Dim) e;
            m.put("kind", dm.kind.name()); m.put("p1", pt(dm.p1)); m.put("p2", pt(dm.p2)); m.put("loc", pt(dm.loc));
            m.put("angle", dm.angle); m.put("textHeight", dm.textHeight); m.put("arrow", dm.arrow);
            m.put("decimals", dm.decimals);
            if (dm.override != null && !dm.override.isEmpty()) m.put("override", dm.override);
        } else if (e instanceof Entities.Leader) {
            Entities.Leader l = (Entities.Leader) e;
            List<Object> pts = new ArrayList<>();
            for (Vec2 v : l.pts) pts.add(pt(v));
            m.put("points", pts); m.put("arrow", l.arrow);
        } else if (e instanceof Entities.Circle) {
            Entities.Circle c = (Entities.Circle) e; m.put("center", pt(c.c)); m.put("radius", c.r);
        } else if (e instanceof Entities.Arc) {
            Entities.Arc a = (Entities.Arc) e;
            m.put("center", pt(a.c)); m.put("radius", a.r); m.put("start", a.start); m.put("end", a.end);
        } else if (e instanceof Entities.Point) {
            m.put("p", pt(((Entities.Point) e).p));
        } else if (e instanceof Entities.Text) {
            Entities.Text t = (Entities.Text) e;
            m.put("p", pt(t.p)); m.put("height", t.height); m.put("rotation", t.rotation); m.put("text", t.text);
        }
        return m;
    }

    /** Result of loading: the drawing plus any problems found. */
    public static final class LoadResult {
        public final Drawing drawing;
        public final List<String> warnings;
        LoadResult(Drawing d, List<String> w) { drawing = d; warnings = w; }
    }

    @SuppressWarnings("unchecked")
    public static LoadResult load(String json) {
        Object parsed = Json.parse(json);
        if (!(parsed instanceof Map)) throw new IllegalArgumentException("Not a MyCaD drawing.");
        Map<String, Object> root = (Map<String, Object>) parsed;
        if (!FORMAT.equals(root.get("format"))) throw new IllegalArgumentException("Not a MyCaD drawing.");
        List<String> warnings = new ArrayList<>();
        int version = (int) num(root.get("version"));
        if (version > VERSION) warnings.add("File was written by a newer MyCaD (format v" + version + "); some data may not load.");
        Drawing d = new Drawing();
        d.units = Units.fromSymbol(String.valueOf(root.get("units")));
        Object ls = root.get("layers");
        if (ls instanceof List) for (Object o : (List<?>) ls) {
            Map<String, Object> m = (Map<String, Object>) o;
            Layer l = new Layer((String) m.get("name"), unhex(m.get("color")));
            l.visible = Boolean.TRUE.equals(m.get("visible"));
            l.locked = Boolean.TRUE.equals(m.get("locked"));
            if (m.get("linetype") != null) l.linetype = (String) m.get("linetype");
            if (m.get("lineweight") != null) l.lineweight = num(m.get("lineweight"));
            if (m.get("transparency") != null) l.transparency = (int) num(m.get("transparency"));
            d.addLayer(l);
        }
        Object es = root.get("entities");
        if (es instanceof List) for (Object o : (List<?>) es) {
            Map<String, Object> m = (Map<String, Object>) o;
            String type = String.valueOf(m.get("type"));
            Entity e;
            switch (type) {
                case "LINE": e = new Entities.Line(pt(m.get("a")), pt(m.get("b"))); break;
                case "POLYLINE": {
                    List<Vec2> pts = new ArrayList<>();
                    for (Object p : (List<?>) m.get("points")) pts.add(pt(p));
                    Entities.Polyline pl = new Entities.Polyline(pts, Boolean.TRUE.equals(m.get("closed")));
                    pl.filled = Boolean.TRUE.equals(m.get("filled"));
                    e = pl;
                    break;
                }
                case "CLOUD": case "LEADER": {
                    List<Vec2> pts = new ArrayList<>();
                    for (Object p : (List<?>) m.get("points")) pts.add(pt(p));
                    e = type.equals("CLOUD") ? new Entities.Cloud(pts, num(m.get("arc"))) : new Entities.Leader(pts, num(m.get("arrow")));
                    break;
                }
                case "CIRCLE": e = new Entities.Circle(pt(m.get("center")), num(m.get("radius"))); break;
                case "ARC": e = new Entities.Arc(pt(m.get("center")), num(m.get("radius")), num(m.get("start")), num(m.get("end"))); break;
                case "POINT": e = new Entities.Point(pt(m.get("p"))); break;
                case "DIMENSION": {
                    Entities.Dim dm = new Entities.Dim(Entities.Dim.Kind.valueOf(String.valueOf(m.get("kind"))), pt(m.get("p1")), pt(m.get("p2")),
                            pt(m.get("loc")), num(m.get("angle")), num(m.get("textHeight")), (int) num(m.get("decimals")));
                    if (m.get("arrow") != null) dm.arrow = num(m.get("arrow"));
                    if (m.get("override") != null) dm.override = String.valueOf(m.get("override"));
                    e = dm;
                    break;
                }
                case "TEXT": e = new Entities.Text(pt(m.get("p")), num(m.get("height")), num(m.get("rotation")), String.valueOf(m.get("text"))); break;
                default:
                    warnings.add("Unsupported entity type " + type + " (id " + m.get("id") + ") could not be loaded.");
                    continue;
            }
            e.layer = m.get("layer") == null ? Layer.DEFAULT : (String) m.get("layer");
            if (m.get("color") != null) e.color = unhex(m.get("color"));
            if (m.get("lineweight") != null) e.lineweight = num(m.get("lineweight"));
            if (m.get("linetype") != null) e.linetype = (String) m.get("linetype");
            d.restore(e, (long) num(m.get("id")));
        }
        Object cur = root.get("currentLayer");
        if (cur != null && d.layer((String) cur) != null) d.currentLayer = (String) cur;
        d.reindex();
        return new LoadResult(d, warnings);
    }
}

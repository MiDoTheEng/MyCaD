package com.mycad.core.cmd;

import com.mycad.core.edit.Edit;
import com.mycad.core.edit.UndoManager;
import com.mycad.core.geom.BBox;
import com.mycad.core.geom.Geom;
import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entity;
import com.mycad.core.snap.SnapSettings;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Command-line driven editor core. UI-independent: the Android view converts touches into world
 * points and forwards them here; the command line forwards typed text. Fully unit-testable.
 */
public final class CommandProcessor {

    /** Hooks for things only the UI can do. */
    public interface Host {
        void zoomExtents();
        void message(String line);
    }

    public final Drawing drawing;
    public final UndoManager undo;
    public final SnapSettings snap = new SnapSettings();
    public final Set<Long> selection = new LinkedHashSet<>();
    private final List<String> log = new ArrayList<>();
    private Host host;

    private Cmd active;
    private String lastCommand;
    public Vec2 lastPoint;
    /** Current cursor in world units (set by the UI); used for direct distance entry and previews. */
    public Vec2 cursor = Vec2.ZERO;
    /** Pick aperture in world units (set by the UI from pixels / zoom). */
    public double pickTol = 1;

    /** Bumped on selection / command-state changes (not saved data) so the UI knows to refresh. */
    public long selRev;

    /** When on, drawing commands start again after each finished shape until Stop / Esc. */
    public boolean repeatDraw = false;
    private static final java.util.Set<String> REPEATABLE = new java.util.HashSet<>(java.util.Arrays.asList(
            "LINE", "PLINE", "CIRCLE", "ARC", "RECTANGLE", "POLYGON", "POINT", "TEXT", "REVCLOUD", "LEADER",
            "DIMLINEAR", "DIMALIGNED", "DIMRADIUS", "DIMDIAMETER", "DIST", "AREA"));

    /** Settings remembered between uses, like AutoCAD system variables. */
    public double offsetDist = Double.NaN, filletRadius = 0, chamferD1 = 0, chamferD2 = 0;
    /** Dimension text height in drawing units (0 = choose from the view on first use). */
    public double dimTextHeight = 0;

    public double dimHeight() {
        if (dimTextHeight <= 0) {
            double v = Math.max(viewWidth / 100, 1e-9);
            double p10 = Math.pow(10, Math.floor(Math.log10(v)));
            double m = v / p10;
            dimTextHeight = (m < 1.5 ? 1 : m < 2.25 ? 2 : m < 3.75 ? 2.5 : m < 7.5 ? 5 : 10) * p10;
        }
        return dimTextHeight;
    }

    public int dimDecimals() { return drawing.units == com.mycad.core.model.Units.MILLIMETERS ? 0 : 2; }

    /** Moves grip i of an entity as one undoable step. */
    public void gripEdit(Entity e, int i, Vec2 to) {
        if (e == null || !drawing.isEditable(e)) return;
        Entity s = e.snapshot();
        s.moveGrip(i, to);
        perform(new Edit.Modify("GRIP EDIT", java.util.Collections.singletonList(e), java.util.Collections.singletonList(s)));
        selRev++;
    }

    /** Width of the visible area in world units (set by the UI); sizes markups to the view. */
    public double viewWidth = 10000;

    /** Layer used by review markups (REVCLOUD, LEADER); created in red on first use. */
    public static final String MARKUP_LAYER = "MARKUP";

    public void ensureMarkupLayer() {
        if (drawing.layer(MARKUP_LAYER) == null) {
            com.mycad.core.model.Layer l = new com.mycad.core.model.Layer(MARKUP_LAYER, 0xFFFF3B30);
            l.lineweight = 0.35;
            perform(new Edit.LayerChange("MARKUP LAYER", null, l, drawing.currentLayer, drawing.currentLayer));
        }
        com.mycad.core.model.Layer l = drawing.layer(MARKUP_LAYER);
        if (!l.visible || l.locked) {
            com.mycad.core.model.Layer a = l.copy(); a.visible = true; a.locked = false;
            perform(new Edit.LayerChange("MARKUP LAYER", l, a, drawing.currentLayer, drawing.currentLayer));
        }
    }

    /** Last text height used by TEXT, in drawing units. */
    public double textHeight = 250;

    private static final Map<String, Supplier<Cmd>> COMMANDS = new LinkedHashMap<>();
    private static final Map<String, String> ALIASES = new LinkedHashMap<>();

    static {
        reg("LINE", Commands.LineCmd::new, "L");
        reg("PLINE", Commands.PlineCmd::new, "PL", "POLYLINE");
        reg("CIRCLE", Commands.CircleCmd::new, "C");
        reg("ARC", Commands.ArcCmd::new, "A");
        reg("RECTANGLE", Commands.RectCmd::new, "REC", "RECTANG");
        reg("POLYGON", Commands.PolygonCmd::new, "POL");
        reg("POINT", Commands.PointCmd::new, "PO");
        reg("TEXT", Commands.TextCmd::new, "DT", "DTEXT");
        reg("MOVE", Commands.MoveCmd::new, "M");
        reg("COPY", Commands.CopyCmd::new, "CO", "CP");
        reg("ROTATE", Commands.RotateCmd::new, "RO");
        reg("SCALE", Commands.ScaleCmd::new, "SC");
        reg("MIRROR", Commands.MirrorCmd::new, "MI");
        reg("ERASE", Commands.EraseCmd::new, "E", "DELETE");
        reg("DIST", Commands.DistCmd::new, "DI");
        reg("AREA", Commands.AreaCmd::new, "AA");
        reg("CALIBRATE", Commands.CalibrateCmd::new, "CAL");
        reg("REVCLOUD", Commands.CloudCmd::new, "RC", "CLOUD");
        reg("LEADER", Commands.LeaderCmd::new, "LE", "LEAD");
        reg("OFFSET", Commands2.OffsetCmd::new, "O");
        reg("TRIM", Commands2.TrimCmd::new, "TR");
        reg("EXTEND", Commands2.ExtendCmd::new, "EX");
        reg("FILLET", Commands2.FilletCmd::new, "F");
        reg("CHAMFER", Commands2.ChamferCmd::new, "CHA");
        reg("BREAK", Commands2.BreakCmd::new, "BR");
        reg("JOIN", Commands2.JoinCmd::new, "J");
        reg("EXPLODE", Commands2.ExplodeCmd::new, "X");
        reg("STRETCH", Commands2.StretchCmd::new, "S");
        reg("ARRAYRECT", Commands2.ArrayRectCmd::new, "AR", "ARRAY");
        reg("ARRAYPOLAR", Commands2.ArrayPolarCmd::new, "AP");
        reg("DIMLINEAR", () -> new Commands2.DimCmd(false), "DLI", "DIM");
        reg("DIMALIGNED", () -> new Commands2.DimCmd(true), "DAL");
        reg("DIMRADIUS", () -> new Commands2.DimRadialCmd(false), "DRA");
        reg("DIMDIAMETER", () -> new Commands2.DimRadialCmd(true), "DDI");
    }

    private static void reg(String name, Supplier<Cmd> f, String... aliases) {
        COMMANDS.put(name, f);
        ALIASES.put(name, name);
        for (String a : aliases) ALIASES.put(a, name);
    }

    public static Set<String> commandNames() { return Collections.unmodifiableSet(COMMANDS.keySet()); }

    public CommandProcessor(Drawing drawing) {
        this.drawing = drawing;
        this.undo = new UndoManager(drawing, 500);
    }

    public void setHost(Host h) { host = h; }

    // ---------------------------------------------------------------- state
    public Cmd active() { return active; }
    public boolean isIdle() { return active == null; }
    public List<String> log() { return log; }

    public String prompt() {
        if (active == null) return "Command:";
        return active.name() + ": " + active.prompt();
    }

    public void say(String line) {
        log.add(line);
        if (log.size() > 400) log.subList(0, 100).clear();
        if (host != null) host.message(line);
    }

    public void perform(Edit e) { undo.perform(e); }

    // ---------------------------------------------------------------- input
    /** Starts a command by name or alias. Returns false if unknown. */
    public boolean run(String nameOrAlias) {
        String key = nameOrAlias.trim().toUpperCase(Locale.US);
        if (key.startsWith("_")) key = key.substring(1);
        switch (key) {
            case "U": case "UNDO": cancelActive(); doUndo(); return true;
            case "REDO": cancelActive(); doRedo(); return true;
            case "Z": case "ZE": case "ZOOM": cancelActive(); if (host != null) host.zoomExtents(); return true;
            default: break;
        }
        String name = ALIASES.get(key);
        if (name == null) { say("Unknown command \"" + nameOrAlias.trim() + "\"."); return false; }
        cancelActive();
        Cmd c = COMMANDS.get(name).get();
        active = c;
        lastCommand = name;
        say("Command: " + name);
        c.start(this);
        afterStep();
        return true;
    }

    /** Text from the command line (or keyboard). Empty text means Enter. */
    public void submit(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (active != null && active.wantsRawText()) {
            if (text.isEmpty()) { active.enter(); afterStep(); return; }
            active.rawText(raw);
            afterStep();
            return;
        }
        if (text.isEmpty()) { enter(); return; }
        if (active == null) { run(text); return; }

        if (active.selecting()) {
            String u = text.toUpperCase(Locale.US);
            if (u.equals("ALL")) { selectAll(); return; }
            say("Pick objects on screen, or type ALL. Press Enter when done.");
            return;
        }
        Vec2 pt = CoordInput.parse(text, lastPoint);
        if (pt != null) { point(pt); return; }
        double v = CoordInput.number(text);
        if (!Double.isNaN(v)) {
            if (active.number(v)) { afterStep(); return; }
            Vec2 b = active.base();
            if (b != null) {
                // direct distance entry: along the cursor direction from the base point
                Vec2 dir = cursor.sub(b);
                if (dir.length() < Geom.EPS) dir = new Vec2(1, 0);
                point(b.add(dir.normalized().mul(v)));
                return;
            }
            say("A point is required.");
            return;
        }
        String up = text.toUpperCase(Locale.US);
        if (!active.option(up)) {
            String key = up.startsWith("_") ? up.substring(1) : up;
            if (ALIASES.containsKey(key) || key.equals("U") || key.equals("UNDO") || key.equals("REDO") || key.equals("Z") || key.equals("ZE") || key.equals("ZOOM")) {
                run(text);          // typing another command switches to it
                return;
            }
            say("Invalid input \"" + text + "\".");
        }
        afterStep();
    }

    /** A picked point in world coordinates (already snapped). */
    public void point(Vec2 p) {
        if (active == null) return;
        if (active.selecting()) { togglePick(p, pickTol); return; }
        active.point(p);
        lastPoint = p;
        afterStep();
    }

    /** Enter key / Enter button. Repeats the previous command when idle (AutoCAD behaviour). */
    public void enter() {
        if (active == null) { if (lastCommand != null) run(lastCommand); return; }
        active.enter();
        afterStep();
    }

    /** Escape: cancels the command, or clears the selection when idle. */
    public void escape() {
        if (active != null) { say("*Cancel*"); cancelActive(); }
        else selection.clear();
        selRev++;
    }

    private void cancelActive() {
        if (active != null) { active.cancel(); active = null; }
    }

    private void afterStep() {
        if (active != null && active.isDone()) {
            String name = active.name();
            active = null;
            selRev++;
            if (repeatDraw && REPEATABLE.contains(name)) {
                Cmd c = COMMANDS.get(name).get();
                active = c;
                c.start(this);
                if (c.isDone()) active = null;
            }
        }
    }

    /** Stops the running command (the Stop button); same as Escape. */
    public void stop() { escape(); }

    public void preview(List<Entity> out) {
        if (active != null) active.preview(cursor, out);
    }

    // ------------------------------------------------------------ selection
    /** Nearest editable entity within tol of p, or null. */
    public Entity pick(Vec2 p, double tol) {
        BBox box = new BBox(p.x - tol, p.y - tol, p.x + tol, p.y + tol);
        Entity best = null;
        double bd = tol;
        for (Entity e : drawing.query(box)) {
            if (!drawing.isEditable(e)) continue;
            double d = e.distance(p);
            if (d <= bd) { bd = d; best = e; }
        }
        return best;
    }

    /** Tap selection: toggles the entity under p. Returns the entity or null. */
    public Entity togglePick(Vec2 p, double tol) {
        Entity e = pick(p, tol);
        if (e != null) {
            if (!selection.remove(e.id())) selection.add(e.id());
            selRev++;
            if (active != null && active.selecting()) say(selection.size() + " selected.");
        }
        return e;
    }

    /** Window (fully inside) or crossing (touching) selection; adds to the current set. */
    public int selectBox(BBox box, boolean crossing) {
        int n = 0;
        for (Entity e : drawing.query(box)) {
            if (!drawing.isEditable(e)) continue;
            boolean hit = crossing ? e.crosses(box) : box.contains(e.bounds());
            if (hit && selection.add(e.id())) n++;
        }
        selRev++;
        if (active != null && active.selecting()) say(selection.size() + " selected.");
        return n;
    }

    public void selectAll() {
        for (Entity e : drawing.all()) if (drawing.isEditable(e)) selection.add(e.id());
        selRev++;
        say(selection.size() + " selected.");
    }

    /** Selected entities that still exist and are editable. */
    public List<Entity> selected() {
        List<Entity> l = new ArrayList<>();
        for (Long id : selection) {
            Entity e = drawing.get(id);
            if (e != null && drawing.isEditable(e)) l.add(e);
        }
        return l;
    }

    // ------------------------------------------------------------ undo
    public void doUndo() {
        String l = undo.undo();
        say(l == null ? "Nothing to undo." : "Undo " + l);
        pruneSelection();
    }

    public void doRedo() {
        String l = undo.redo();
        say(l == null ? "Nothing to redo." : "Redo " + l);
        pruneSelection();
    }

    private void pruneSelection() {
        selection.removeIf(id -> !drawing.contains(id));
        selRev++;
    }

    /** Deletes the current selection immediately (Delete key / button). */
    public void eraseSelection() {
        List<Entity> sel = selected();
        if (sel.isEmpty()) return;
        perform(new Edit.Remove("ERASE", sel));
        selection.clear();
        say(sel.size() + " erased.");
    }
}

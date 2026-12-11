package com.mycad.core.cmd;

import com.mycad.core.geom.Vec2;
import com.mycad.core.model.Entity;

import java.util.List;

/**
 * An interactive command (LINE, MOVE …). The {@link CommandProcessor} feeds it points, numbers,
 * keywords and Enter, and asks it for a prompt and for preview ("rubber band") geometry.
 */
public abstract class Cmd {
    protected CommandProcessor p;
    boolean done;

    public abstract String name();
    public abstract String prompt();

    /** Called once when the command starts. */
    public void start(CommandProcessor proc) { this.p = proc; }

    /** A picked or typed point (already snapped / constrained). */
    public abstract void point(Vec2 pt);

    /** A plain number typed on the command line. Return false if not meaningful now. */
    public boolean number(double v) { return false; }

    /** Keyword option text (e.g. "C", "U"). Return false if not recognised. */
    public boolean option(String opt) { return false; }

    /** True while the command wants the next command-line text verbatim (TEXT contents). */
    public boolean wantsRawText() { return false; }
    public void rawText(String s) {}

    /** Enter / Space / right-click. Default: finish. */
    public void enter() { finish(); }

    /** Escape. Default: finish without further output. */
    public void cancel() { finish(); }

    /** Base point for rubber-banding, relative input, ortho and direct-distance entry. */
    public Vec2 base() { return null; }

    /** Chain commands (LINE, PLINE): a new drag stroke that starts away from the last point starts a new chain. */
    public boolean chains() { return false; }

    /** True while the command wants a raw object pick (no object snap), e.g. TRIM, OFFSET. */
    public boolean picksObjects() { return false; }

    /** True while the command is collecting a selection set. */
    public boolean selecting() { return false; }

    /** Temporary geometry to draw for the current cursor position. */
    public void preview(Vec2 cursor, List<Entity> out) {}

    protected void finish() { done = true; }
    public boolean isDone() { return done; }
}

package com.mycad.core.edit;

import com.mycad.core.model.Drawing;

import java.util.ArrayDeque;
import java.util.Deque;

/** Linear undo / redo history. Performing a new edit clears the redo stack. */
public final class UndoManager {
    private final Drawing drawing;
    private final Deque<Edit> undo = new ArrayDeque<>();
    private final Deque<Edit> redo = new ArrayDeque<>();
    private final int limit;

    public UndoManager(Drawing drawing, int limit) {
        this.drawing = drawing;
        this.limit = limit;
    }

    /** Applies the edit to the drawing and records it. */
    public void perform(Edit e) {
        e.apply(drawing);
        undo.push(e);
        redo.clear();
        while (undo.size() > limit) undo.removeLast();
    }

    public boolean canUndo() { return !undo.isEmpty(); }
    public boolean canRedo() { return !redo.isEmpty(); }

    public String undo() {
        if (undo.isEmpty()) return null;
        Edit e = undo.pop();
        e.revert(drawing);
        redo.push(e);
        return e.label;
    }

    public String redo() {
        if (redo.isEmpty()) return null;
        Edit e = redo.pop();
        e.apply(drawing);
        undo.push(e);
        return e.label;
    }

    public int undoDepth() { return undo.size(); }
    public void clear() { undo.clear(); redo.clear(); }
}

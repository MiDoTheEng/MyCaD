package com.mycad.core.edit;

import com.mycad.core.model.Drawing;
import com.mycad.core.model.Entity;
import com.mycad.core.model.Layer;

import java.util.ArrayList;
import java.util.List;

/**
 * A reversible change to a drawing. Every modification made by a command is expressed as an Edit
 * so undo / redo is exact (entity ids are preserved).
 */
public abstract class Edit {
    public final String label;
    protected Edit(String label) { this.label = label; }

    public abstract void apply(Drawing d);
    public abstract void revert(Drawing d);

    /** Adds new entities. After the first apply the entities keep their ids for redo. */
    public static final class Add extends Edit {
        private final List<Entity> items;
        public Add(String label, List<Entity> items) { super(label); this.items = new ArrayList<>(items); }
        public List<Entity> items() { return items; }
        @Override public void apply(Drawing d) { for (Entity e : items) d.add(e); }
        @Override public void revert(Drawing d) { for (Entity e : items) d.remove(e.id()); }
    }

    /** Removes entities; keeps snapshots to restore them. */
    public static final class Remove extends Edit {
        private final List<Entity> snapshots = new ArrayList<>();
        public Remove(String label, List<Entity> items) {
            super(label);
            for (Entity e : items) snapshots.add(e.snapshot());
        }
        @Override public void apply(Drawing d) { for (Entity e : snapshots) d.remove(e.id()); }
        @Override public void revert(Drawing d) { for (Entity e : snapshots) d.replace(e.snapshot()); }
    }

    /** Replaces entities with modified versions (same ids). */
    public static final class Modify extends Edit {
        private final List<Entity> before = new ArrayList<>(), after = new ArrayList<>();
        public Modify(String label, List<Entity> beforeSnapshots, List<Entity> afterSnapshots) {
            super(label);
            for (Entity e : beforeSnapshots) before.add(e.snapshot());
            for (Entity e : afterSnapshots) after.add(e.snapshot());
        }
        @Override public void apply(Drawing d) { for (Entity e : after) d.replace(e.snapshot()); }
        @Override public void revert(Drawing d) { for (Entity e : before) d.replace(e.snapshot()); }
    }

    /** Creates, changes or deletes a layer (before == null: created; after == null: deleted). */
    public static final class LayerChange extends Edit {
        private final Layer before, after;
        private final String currentBefore, currentAfter;
        public LayerChange(String label, Layer before, Layer after, String currentBefore, String currentAfter) {
            super(label);
            this.before = before == null ? null : before.copy();
            this.after = after == null ? null : after.copy();
            this.currentBefore = currentBefore;
            this.currentAfter = currentAfter;
        }
        private static void set(Drawing d, Layer from, Layer to, String current) {
            if (current != null && d.layer(current) != null) d.currentLayer = current;
            if (to == null) { if (from != null) d.removeLayer(from.name); }
            else {
                if (from != null && !from.name.equals(to.name)) d.removeLayer(from.name);
                d.addLayer(to.copy());
            }
            if (current != null && d.layer(current) != null) d.currentLayer = current;
            d.touch();
        }
        @Override public void apply(Drawing d) { set(d, before, after, currentAfter); }
        @Override public void revert(Drawing d) { set(d, after, before, currentBefore); }
    }

    /** Several edits applied as one undo step. */
    public static final class Group extends Edit {
        private final List<Edit> parts;
        public Group(String label, List<Edit> parts) { super(label); this.parts = new ArrayList<>(parts); }
        @Override public void apply(Drawing d) { for (Edit e : parts) e.apply(d); }
        @Override public void revert(Drawing d) { for (int i = parts.size() - 1; i >= 0; i--) parts.get(i).revert(d); }
    }
}

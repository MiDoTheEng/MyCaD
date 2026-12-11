package com.mycad.core.model;

import com.mycad.core.geom.BBox;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The CAD document: entities, layers, units. Every structural change goes through this class so
 * the spatial index and the revision counter stay correct. Not thread-safe: the UI thread owns it.
 */
public final class Drawing {
    private final LinkedHashMap<Long, Entity> entities = new LinkedHashMap<>();
    private final LinkedHashMap<String, Layer> layers = new LinkedHashMap<>();
    private final GridIndex index;
    private long nextId = 1;
    private long revision = 0;

    public Units units = Units.MILLIMETERS;
    public String currentLayer = Layer.DEFAULT;

    public Drawing() {
        layers.put(Layer.DEFAULT, new Layer(Layer.DEFAULT, 0xFFFFFFFF));
        index = new GridIndex(1000);
    }

    /** Monotonic counter, bumped on every change. Used for redraw and autosave decisions. */
    public long revision() { return revision; }
    public void touch() { revision++; }

    // ------------------------------------------------------------- entities
    public Entity add(Entity e) {
        if (e.id == 0) e.id = nextId++;
        else nextId = Math.max(nextId, e.id + 1);
        if (!layers.containsKey(e.layer)) addLayer(new Layer(e.layer, 0xFFFFFFFF));
        entities.put(e.id, e);
        index.insert(e.id, e.bounds());
        revision++;
        return e;
    }

    /** Adds an entity keeping a known id (file loading). */
    public Entity restore(Entity e, long id) {
        e.id = id;
        return add(e);
    }

    public Entity remove(long id) {
        Entity e = entities.remove(id);
        if (e != null) { index.remove(id); revision++; }
        return e;
    }

    /** Puts a snapshot back in place of the entity with the same id (used by undo / modify). */
    public void replace(Entity snapshot) {
        if (entities.containsKey(snapshot.id)) index.remove(snapshot.id);
        entities.put(snapshot.id, snapshot);
        index.insert(snapshot.id, snapshot.bounds());
        revision++;
    }

    /** Call after mutating an entity's geometry in place. */
    public void updated(Entity e) {
        index.remove(e.id);
        index.insert(e.id, e.bounds());
        revision++;
    }

    public Entity get(long id) { return entities.get(id); }
    public boolean contains(long id) { return entities.containsKey(id); }
    public Collection<Entity> all() { return Collections.unmodifiableCollection(entities.values()); }
    public int size() { return entities.size(); }

    /** Entities whose bounds intersect the box, in drawing order. */
    public List<Entity> query(BBox box) {
        Set<Long> ids = index.query(box);
        List<Entity> out = new ArrayList<>(ids.size());
        for (Long id : ids) { Entity e = entities.get(id); if (e != null) out.add(e); }
        return out;
    }

    public BBox extents() {
        BBox b = new BBox();
        for (Entity e : entities.values()) if (isVisible(e)) b.add(e.bounds());
        return b;
    }

    /** Rebuilds the spatial index with a cell size suited to the drawing extents. */
    public void reindex() {
        BBox ext = new BBox();
        for (Entity e : entities.values()) ext.add(e.bounds());
        double span = ext.isEmpty() ? 1000 : Math.max(ext.width(), ext.height());
        double cell = Math.max(span / 64, 1e-6);
        index.clear(cell);
        for (Entity e : entities.values()) index.insert(e.id, e.bounds());
    }

    // --------------------------------------------------------------- layers
    public Collection<Layer> layers() { return Collections.unmodifiableCollection(layers.values()); }
    public Layer layer(String name) { return layers.get(name); }

    public Layer addLayer(Layer l) {
        layers.put(l.name, l);
        revision++;
        return l;
    }

    public boolean removeLayer(String name) {
        if (Layer.DEFAULT.equals(name) || name.equals(currentLayer)) return false;
        for (Entity e : entities.values()) if (e.layer.equals(name)) return false;
        layers.remove(name);
        revision++;
        return true;
    }

    public Layer currentLayer() {
        Layer l = layers.get(currentLayer);
        if (l == null) { currentLayer = Layer.DEFAULT; l = layers.get(Layer.DEFAULT); }
        return l;
    }

    public boolean isVisible(Entity e) {
        Layer l = layers.get(e.layer);
        return l == null || l.visible;
    }

    public boolean isEditable(Entity e) {
        Layer l = layers.get(e.layer);
        return l == null || (l.visible && !l.locked);
    }

    /** Colour actually used for display, resolving ByLayer. */
    public int effectiveColor(Entity e) {
        if (e.color != null) return e.color;
        Layer l = layers.get(e.layer);
        return l == null ? 0xFFFFFFFF : l.color;
    }

    public double effectiveLineweight(Entity e) {
        if (e.lineweight >= 0) return e.lineweight;
        Layer l = layers.get(e.layer);
        return l == null ? 0.25 : l.lineweight;
    }

    public String effectiveLinetype(Entity e) {
        if (e.linetype != null) return e.linetype;
        Layer l = layers.get(e.layer);
        return l == null ? "Continuous" : l.linetype;
    }

    /** New entities are created on the current layer. */
    public <T extends Entity> T onCurrentLayer(T e) {
        e.layer = currentLayer;
        return e;
    }

    Map<Long, Entity> raw() { return entities; }
}

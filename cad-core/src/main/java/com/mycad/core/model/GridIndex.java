package com.mycad.core.model;

import com.mycad.core.geom.BBox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Uniform-grid spatial hash. Each entity is registered in every cell its bounding box touches;
 * very large entities (spanning more than MAX_CELLS cells) go to a separate "big" list that every
 * query returns. Good enough for tens of thousands of objects; a quadtree / R-tree can replace it
 * behind the same API later.
 */
final class GridIndex {
    private static final int MAX_CELLS = 256;

    private double cell;
    private final Map<Long, List<Long>> cells = new HashMap<>();
    private final Map<Long, BBox> boxes = new HashMap<>();
    private final Set<Long> big = new LinkedHashSet<>();

    GridIndex(double cellSize) { this.cell = cellSize; }

    double cellSize() { return cell; }

    private static long key(long ix, long iy) { return (ix << 32) ^ (iy & 0xffffffffL); }

    void clear(double newCell) {
        cell = newCell;
        cells.clear();
        boxes.clear();
        big.clear();
    }

    void insert(long id, BBox b) {
        if (b.isEmpty()) return;
        boxes.put(id, b.copy());
        long x0 = (long) Math.floor(b.minX / cell), x1 = (long) Math.floor(b.maxX / cell);
        long y0 = (long) Math.floor(b.minY / cell), y1 = (long) Math.floor(b.maxY / cell);
        if ((x1 - x0 + 1) * (y1 - y0 + 1) > MAX_CELLS) { big.add(id); return; }
        for (long ix = x0; ix <= x1; ix++)
            for (long iy = y0; iy <= y1; iy++)
                cells.computeIfAbsent(key(ix, iy), k -> new ArrayList<>(4)).add(id);
    }

    void remove(long id) {
        BBox b = boxes.remove(id);
        if (b == null) return;
        if (big.remove(id)) return;
        long x0 = (long) Math.floor(b.minX / cell), x1 = (long) Math.floor(b.maxX / cell);
        long y0 = (long) Math.floor(b.minY / cell), y1 = (long) Math.floor(b.maxY / cell);
        for (long ix = x0; ix <= x1; ix++)
            for (long iy = y0; iy <= y1; iy++) {
                List<Long> l = cells.get(key(ix, iy));
                if (l != null) { l.remove(id); if (l.isEmpty()) cells.remove(key(ix, iy)); }
            }
    }

    /** Ids whose bounding boxes intersect the query box (no duplicates). */
    Set<Long> query(BBox q) {
        Set<Long> out = new LinkedHashSet<>();
        if (q.isEmpty()) return out;
        for (Long id : big) if (boxes.get(id).intersects(q)) out.add(id);
        long x0 = (long) Math.floor(q.minX / cell), x1 = (long) Math.floor(q.maxX / cell);
        long y0 = (long) Math.floor(q.minY / cell), y1 = (long) Math.floor(q.maxY / cell);
        if ((x1 - x0 + 1) * (y1 - y0 + 1) > cells.size() * 2L + 64) {
            // Query bigger than the populated area: scan boxes directly.
            for (Map.Entry<Long, BBox> e : boxes.entrySet()) if (e.getValue().intersects(q)) out.add(e.getKey());
            return out;
        }
        for (long ix = x0; ix <= x1; ix++)
            for (long iy = y0; iy <= y1; iy++) {
                List<Long> l = cells.get(key(ix, iy));
                if (l == null) continue;
                for (Long id : l) if (boxes.get(id).intersects(q)) out.add(id);
            }
        return out;
    }

    int size() { return boxes.size(); }
}

package com.mycad.core.dwf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * What happened when a DWF sheet was imported. Content is classified as:
 * B — vector geometry converted to editable CAD entities (on locked reference layers),
 * C — raster content (counted; not displayed yet),
 * D — unsupported / protected content (listed, never silently dropped).
 */
public final class DwfReport {
    public String format = "";
    public String sheet = "";
    public final Map<String, Integer> converted = new TreeMap<>();
    public final Map<String, Integer> unsupported = new TreeMap<>();
    public int rasterImages;
    public final List<String> notes = new ArrayList<>();
    /** True when decoding stopped before the end of a graphics stream. */
    public boolean incomplete;

    void conv(String type) { converted.merge(type, 1, Integer::sum); }
    void unsup(String what) { unsupported.merge(what, 1, Integer::sum); }
    void note(String n) { if (!notes.contains(n)) notes.add(n); }

    public int convertedTotal() {
        int n = 0;
        for (int v : converted.values()) n += v;
        return n;
    }

    public String summary() {
        StringBuilder sb = new StringBuilder();
        sb.append(format).append(sheet.isEmpty() ? "" : " — " + sheet).append('\n');
        sb.append("\nConverted to CAD geometry (snappable, measurable; on locked DWF layers — unlock to edit):");
        if (converted.isEmpty()) sb.append("\n  nothing");
        for (Map.Entry<String, Integer> e : converted.entrySet()) sb.append("\n  ").append(e.getKey()).append(": ").append(e.getValue());
        if (rasterImages > 0) sb.append("\n\nRaster images (not shown yet): ").append(rasterImages);
        if (!unsupported.isEmpty()) {
            sb.append("\n\nNot supported (not imported):");
            for (Map.Entry<String, Integer> e : unsupported.entrySet()) sb.append("\n  ").append(e.getKey()).append(": ").append(e.getValue());
        }
        if (incomplete) sb.append("\n\n⚠ The sheet was only partly decoded — see notes. The original file is unchanged.");
        for (String n : notes) sb.append("\n• ").append(n);
        return sb.toString();
    }
}

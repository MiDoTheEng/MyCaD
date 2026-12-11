package com.mycad.core.io;

/**
 * AutoCAD Color Index ↔ RGB. Indices 1–9 and 250–255 use the standard values; 10–249 are
 * generated from the ACI hue/shade pattern (matches the standard table to within a few units).
 */
public final class Aci {
    private Aci() {}

    private static final int[] TABLE = new int[256];

    static {
        int[] base = {0x000000, 0xFF0000, 0xFFFF00, 0x00FF00, 0x00FFFF, 0x0000FF, 0xFF00FF, 0xFFFFFF, 0x808080, 0xC0C0C0};
        System.arraycopy(base, 0, TABLE, 0, 10);
        int[] levels = {255, 165, 127, 76, 38};
        for (int i = 10; i < 250; i++) {
            int hue = ((i - 10) / 10) * 15;
            int sub = (i - 10) % 10;
            double v = levels[sub / 2] / 255.0;
            double s = (sub % 2 == 0) ? 1.0 : 0.5;
            TABLE[i] = hsv(hue, s, v);
        }
        int[] grays = {33, 80, 105, 130, 190, 255};
        for (int i = 0; i < 6; i++) TABLE[250 + i] = grays[i] << 16 | grays[i] << 8 | grays[i];
    }

    private static int hsv(double h, double s, double v) {
        double c = v * s, x = c * (1 - Math.abs((h / 60) % 2 - 1)), m = v - c;
        double r, g, b;
        if (h < 60) { r = c; g = x; b = 0; }
        else if (h < 120) { r = x; g = c; b = 0; }
        else if (h < 180) { r = 0; g = c; b = x; }
        else if (h < 240) { r = 0; g = x; b = c; }
        else if (h < 300) { r = x; g = 0; b = c; }
        else { r = c; g = 0; b = x; }
        int ri = (int) Math.round((r + m) * 255), gi = (int) Math.round((g + m) * 255), bi = (int) Math.round((b + m) * 255);
        return ri << 16 | gi << 8 | bi;
    }

    /** ARGB for an ACI index (1–255). */
    public static int toArgb(int aci) {
        int a = Math.abs(aci);
        if (a < 1 || a > 255) a = 7;
        return 0xFF000000 | TABLE[a];
    }

    /** Nearest ACI index (1–255) for an ARGB colour. */
    public static int fromArgb(int argb) {
        int r = (argb >> 16) & 0xFF, g = (argb >> 8) & 0xFF, b = argb & 0xFF;
        int best = 7;
        long bd = Long.MAX_VALUE;
        for (int i = 1; i < 256; i++) {
            int t = TABLE[i];
            long dr = r - ((t >> 16) & 0xFF), dg = g - ((t >> 8) & 0xFF), db = b - (t & 0xFF);
            long d = dr * dr + dg * dg + db * db;
            if (d < bd) { bd = d; best = i; }
        }
        return best;
    }
}

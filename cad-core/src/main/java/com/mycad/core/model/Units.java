package com.mycad.core.model;

import java.util.Locale;

/** Drawing units. Geometry is stored in the drawing's own unit; conversion is explicit. */
public enum Units {
    MILLIMETERS("mm", 0.001),
    METERS("m", 1.0),
    INCHES("in", 0.0254),
    FEET("ft", 0.3048);

    public final String symbol;
    /** Size of one unit in metres. */
    public final double meters;

    Units(String symbol, double meters) {
        this.symbol = symbol;
        this.meters = meters;
    }

    public boolean isImperial() { return this == INCHES || this == FEET; }

    /** Converts a length expressed in this unit into another unit. */
    public double convert(double value, Units to) { return value * meters / to.meters; }

    public String format(double value, int decimals) {
        return String.format(Locale.US, "%." + decimals + "f", value);
    }

    public String formatWithUnit(double value, int decimals) { return format(value, decimals) + " " + symbol; }

    public static Units fromSymbol(String s) {
        for (Units u : values()) if (u.symbol.equalsIgnoreCase(s) || u.name().equalsIgnoreCase(s)) return u;
        return MILLIMETERS;
    }
}

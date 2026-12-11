package com.mycad.core.model;

/** A drawing layer. Colours are ARGB. Lineweight in mm. */
public final class Layer {
    public static final String DEFAULT = "0";

    public String name;
    public int color;
    public boolean visible = true;
    public boolean locked = false;
    public String linetype = "Continuous";
    public double lineweight = 0.25;
    /** 0 = opaque, 90 = almost invisible (AutoCAD-style percentage). */
    public int transparency = 0;

    public Layer(String name, int color) {
        this.name = name;
        this.color = color;
    }

    public Layer copy() {
        Layer l = new Layer(name, color);
        l.visible = visible;
        l.locked = locked;
        l.linetype = linetype;
        l.lineweight = lineweight;
        l.transparency = transparency;
        return l;
    }
}

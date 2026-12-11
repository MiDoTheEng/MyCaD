package com.mycad.core.snap;

import java.util.EnumSet;

/** Drafting aids state: object snap modes, grid, ortho and polar tracking. */
public final class SnapSettings {
    public boolean osnap = true;
    public final EnumSet<SnapType> modes = EnumSet.of(
            SnapType.ENDPOINT, SnapType.MIDPOINT, SnapType.CENTER, SnapType.INTERSECTION,
            SnapType.PERPENDICULAR, SnapType.QUADRANT, SnapType.INSERTION);
    public boolean gridVisible = true;
    public boolean gridSnap = false;
    public double gridSpacing = 100;
    public boolean ortho = false;
    public boolean polar = false;
    public double polarIncrementDeg = 15;
    /** Polar tracking catch window either side of a tracking angle, degrees. */
    public double polarToleranceDeg = 4;
}

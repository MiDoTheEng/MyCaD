package com.mycad.core.snap;

/** Object-snap modes. `priority` is used to break ties: lower wins when two candidates are close. */
public enum SnapType {
    ENDPOINT("END", 0),
    INSERTION("INS", 0),
    CENTER("CEN", 1),
    MIDPOINT("MID", 1),
    INTERSECTION("INT", 0),
    QUADRANT("QUA", 2),
    PERPENDICULAR("PER", 3),
    TANGENT("TAN", 3),
    NEAREST("NEA", 9),
    GRID("GRID", 10);

    public final String label;
    public final int priority;

    SnapType(String label, int priority) {
        this.label = label;
        this.priority = priority;
    }
}

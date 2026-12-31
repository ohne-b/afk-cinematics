package dev.ohneb.afkcinematics.core;

public final class GeometryFixtures {
    private GeometryFixtures() { }

    /** Unobstructed space with no landmarks or animals. */
    public static final Geometry OPEN = new Geometry() {
        public boolean clear(Vec from, Vec to, double margin) { return true; }
        public boolean visible(Vec from, Vec to, double margin) { return true; }
    };
}

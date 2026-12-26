package dev.ohneb.afkcinematics.core;

public record Vec(double x, double y, double z) {
    public static final Vec ZERO = new Vec(0, 0, 0);

    public Vec {
        if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z))
            throw new IllegalArgumentException("Non-finite position");
    }

    public Vec add(Vec other) { return new Vec(x + other.x, y + other.y, z + other.z); }
    public Vec subtract(Vec other) { return new Vec(x - other.x, y - other.y, z - other.z); }
    public Vec scale(double factor) { return new Vec(x * factor, y * factor, z * factor); }
    public double dot(Vec other) { return x * other.x + y * other.y + z * other.z; }

    public Vec rotateY(double degrees) {
        double angle = Math.toRadians(degrees), cosine = Math.cos(angle), sine = Math.sin(angle);
        return new Vec(x * cosine - z * sine, y, x * sine + z * cosine);
    }

    public double length() { return Math.sqrt(x * x + y * y + z * z); }
    public double distance(Vec other) { return subtract(other).length(); }
    public Vec lerp(Vec other, double progress) { return add(other.subtract(this).scale(progress)); }
}

package dev.ohneb.afkcinematics.core.scenery;

import dev.ohneb.afkcinematics.core.Scene;
import dev.ohneb.afkcinematics.core.Vec;

import java.util.List;

/** Place a camera along the edge of a visible feature, using a small patch of terrain. */
public record SurfaceProbe(Vec center, Vec direction, Scene.Kind kind, double distance, double elevation,
                           double aimHeight) {
    public static final int COUNT = 24;

    public enum Cover { GROUND, TREES, FLOWERS, WATER }

    public record Column(Vec top, Cover cover, double floor) {
        public Column(Vec top, Cover cover) { this(top, cover, top.y()); }

        // Positive points toward the open side of a slope, shoreline or canopy.
        private double drop(Column other) {
            double step = top.y() - other.top.y();
            if (Math.abs(step) < 1 && cover != other.cover) {
                if (cover == Cover.WATER || other.cover == Cover.WATER) return cover == Cover.WATER ? -1 : 1;
                if (cover == Cover.TREES || other.cover == Cover.TREES) return cover == Cover.TREES ? 1 : -1;
            }
            return Math.clamp(step / 4, -1, 1);
        }
    }

    public static SurfaceProbe at(Vec anchor, double bearing, int index) {
        double angle = bearing + index % 8 * 45;
        double radius = index >= 16 ? 14 : index < 8 ? 8 : 16;
        Vec center = anchor.add(radial(angle).scale(radius));
        if (index >= 16) {
            // Mix high views looking down with shallower passes that keep the skyline in frame.
            boolean wide = index % 2 == 1, skyline = index % 4 >= 2;
            return new SurfaceProbe(center, radial(angle + 180 + (wide ? -35 : 40)), Scene.Kind.AERIAL,
                wide ? 22 : 18, skyline ? 7 : wide ? 14 : 10, skyline ? 3 : .5);
        }
        if (index % 2 == 1)
            return new SurfaceProbe(center, radial(angle + 180 + 25), Scene.Kind.GROUND, 8, .3, .35);
        boolean near = index < 8;
        return new SurfaceProbe(center, radial(angle + 180 + (near ? 25 : -55)), Scene.Kind.LANDSCAPE,
            near ? 10 : 12, near ? 1.8 : 3.5, near ? .6 : 1.2);
    }

    public Scene frame(Column point, List<Column> patch) {
        if (kind == Scene.Kind.GROUND && point.cover == Cover.WATER) {
            Vec focus = new Vec(point.top.x(), point.floor + 1, point.top.z());
            Vec eye = focus.add(direction.scale(6));
            double y = Math.min(point.top.y() - 1.2, focus.y() + 1.3);
            return new Scene(focus, new Vec(eye.x(), y, eye.z()), Scene.Kind.WATER, 1.5);
        }

        double downhillX = 0, downhillZ = 0, relief = 0;
        for (Column other : patch) {
            double dx = other.top.x() - point.top.x(), dz = other.top.z() - point.top.z();
            double squared = dx * dx + dz * dz;
            if (squared == 0 || squared > 8) continue;
            double drop = point.drop(other);
            downhillX += dx * drop / squared;
            downhillZ += dz * drop / squared;
            relief = Math.max(relief, Math.abs(drop));
        }
        Vec focus = point.top.add(new Vec(0, aimHeight, 0));
        Vec course = alongContour(new Vec(downhillX, 0, downhillZ));
        Vec eye = focus.add(course.scale(distance)).add(new Vec(0, elevation, 0));
        double feature = switch (point.cover) {
            case FLOWERS, WATER -> .5;
            case TREES -> .4;
            case GROUND -> .15;
        };
        return new Scene(focus, eye, kind, feature + relief + (kind == Scene.Kind.GROUND ? .75 : 0));
    }

    private Vec alongContour(Vec downhill) {
        if (downhill.length() < .2) return direction;
        double cross = downhill.x() * direction.z() - downhill.z() * direction.x();
        double angle = Math.toDegrees(Math.atan2(cross, downhill.dot(direction)));
        // Sight diagonally along the feature, leaving more of the camera on its open side.
        double correction = Math.copySign(65, angle) - angle;
        return direction.rotateY(Math.clamp(correction, -35, 35));
    }

    private static Vec radial(double degrees) {
        double angle = Math.toRadians(degrees);
        return new Vec(Math.sin(angle), 0, Math.cos(angle));
    }
}

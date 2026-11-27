package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;

/**
 * Where a scene's positions land in the world. Every position in a scene is
 * blocks from its area's min corner; a run turns each into a world position
 * here, and nowhere else, so a scene played somewhere else moves as one piece.
 *
 * <p>At home the scene's point {@code (0,0,0)} is the area's corner and
 * nothing turns. A PORTABLE scene ({@code settings.anchor}) played at a place
 * puts its anchor point there, and with {@code anchorTurn} turns everything
 * about it by the difference between the place's facing and the anchor's.
 *
 * <p>Minecraft's yaw: 0 faces +z and 90 faces -x, so facing {@code (−sin θ, cos θ)}.
 * Turning by {@code r} maps {@code (x, z)} to {@code (x cos r − z sin r, x sin r + z cos r)},
 * which takes the facing at yaw θ to the facing at θ + r.
 */
public record Anchor(double ox, double oy, double oz, double px, double py, double pz, double turn) {

    /** A scene in its own area. */
    public static Anchor home(int[] min) {
        return new Anchor(min[0], min[1], min[2], 0, 0, 0, 0);
    }

    /** A portable scene played at a place, facing {@code yaw}. The settings must have an anchor. */
    public static Anchor at(SceneWire.Settings settings, double x, double y, double z, float yaw) {
        SceneWire.Placement a = settings.anchor;
        double turn = settings.anchorTurn ? wrap(yaw - a.yaw) : 0;
        return new Anchor(x, y, z, a.pos[0], a.pos[1], a.pos[2], turn);
    }

    /** Whether a scene can be played away from its area. */
    public static boolean portable(SceneWire.Scene scene) {
        return scene.settings != null && scene.settings.anchor != null && scene.settings.anchor.pos != null
                && scene.settings.anchor.pos.length >= 3;
    }

    /** A scene position as a world position. */
    public double[] world(double[] pos) {
        double dx = pos[0] - px;
        double dy = pos[1] - py;
        double dz = pos[2] - pz;
        if (turn != 0) {
            double r = Math.toRadians(turn);
            double c = Math.cos(r);
            double s = Math.sin(r);
            double x = dx * c - dz * s;
            double z = dx * s + dz * c;
            dx = x;
            dz = z;
        }
        return new double[]{ox + dx, oy + dy, oz + dz};
    }

    /** A scene yaw as a world yaw. */
    public float yaw(double yaw) {
        return (float) (yaw + turn);
    }

    static double wrap(double d) {
        double w = d % 360;
        if (w >= 180) w -= 360;
        if (w < -180) w += 360;
        return w;
    }
}

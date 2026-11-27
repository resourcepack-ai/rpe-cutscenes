package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Where a scene's positions land: at home, and played somewhere else. */
class AnchorTest {
    private static final double E = 1e-9;

    private static SceneWire.Settings settings(double[] pos, float yaw, boolean turn) {
        SceneWire.Settings s = new SceneWire.Settings();
        s.anchor = new SceneWire.Placement();
        s.anchor.pos = pos;
        s.anchor.yaw = yaw;
        s.anchorTurn = turn;
        return s;
    }

    @Test
    void homeIsTheAreaCorner() {
        Anchor a = Anchor.home(new int[]{100, 64, -20});
        assertArrayEquals(new double[]{101.5, 65, -18.5}, a.world(new double[]{1.5, 1, 1.5}), E);
        assertEquals(37f, a.yaw(37), 1e-6);
    }

    @Test
    void portableWithoutTurningKeepsItsCompass() {
        Anchor a = Anchor.at(settings(new double[]{5, 1, 5}, 0, false), 1000, 70, 1000, 123);
        // The anchor point lands on the place; everything keeps its offset from it.
        assertArrayEquals(new double[]{1000, 70, 1000}, a.world(new double[]{5, 1, 5}), E);
        assertArrayEquals(new double[]{1002, 71, 997}, a.world(new double[]{7, 2, 2}), E);
        assertEquals(90f, a.yaw(90), 1e-6);
    }

    @Test
    void turningMapsTheAnchorsFacingOntoThePlaces() {
        // Anchor faces south (yaw 0); played at a place facing west (yaw 90).
        Anchor a = Anchor.at(settings(new double[]{0, 0, 0}, 0, true), 0, 0, 0, 90);
        // A point a block south of the anchor (in front of it) lands a block west of the place (in front of it).
        assertArrayEquals(new double[]{-1, 0, 0}, a.world(new double[]{0, 0, 1}), E);
        // A point a block east (+x) lands a block south.
        assertArrayEquals(new double[]{0, 0, 1}, a.world(new double[]{1, 0, 0}), E);
        assertEquals(90f, a.yaw(0), 1e-6);
        assertEquals(-90, Anchor.wrap(a.yaw(180)), 1e-6);
    }

    @Test
    void facingTurnsWithThePositions() {
        // Whatever the turn, a figure at A facing B still faces B after it.
        Anchor a = Anchor.at(settings(new double[]{3, 0, 3}, 45, true), 10, 0, 10, -120);
        double[] from = {3, 0, 3};
        double[] to = {6, 0, 7};
        double yaw = Math.toDegrees(Math.atan2(-(to[0] - from[0]), to[2] - from[2]));
        double[] wf = a.world(from);
        double[] wt = a.world(to);
        double worldYaw = Math.toDegrees(Math.atan2(-(wt[0] - wf[0]), wt[2] - wf[2]));
        assertEquals(0, Anchor.wrap(a.yaw(yaw) - worldYaw), 1e-4);
    }

    @Test
    void portableNeedsAnAnchorPosition() {
        SceneWire.Scene s = new SceneWire.Scene();
        s.settings = new SceneWire.Settings();
        assertFalse(Anchor.portable(s));
        s.settings = settings(new double[]{1, 2, 3}, 0, false);
        assertTrue(Anchor.portable(s));
    }
}

package ai.resourcepack.addons.cutscenes.record;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** A take thinned to its keys, and spliced into what was there. */
class TakesTest {
    private static Takes.Sample s(int t, double x, double z, float yaw) {
        return new Takes.Sample(t, x, 64, z, yaw, 0, false, null);
    }

    @Test
    void aStraightWalkIsItsEndsAndASecondApart() {
        List<Takes.Sample> take = new ArrayList<>();
        for (int t = 0; t <= 60; t++) take.add(s(t, 100 + t * 0.07, 200, -90));
        List<SceneWire.Key> keys = Takes.thin(take, new int[]{100, 60, 200});
        // First, last, and one a second (at most 20 ticks apart).
        assertEquals(0, keys.get(0).t);
        assertEquals(60, keys.get(keys.size() - 1).t);
        assertTrue(keys.size() <= 5, "kept " + keys.size());
        for (int i = 1; i < keys.size(); i++) assertTrue(keys.get(i).t - keys.get(i - 1).t <= 20);
        assertArrayEquals(new double[]{0, 4, 0}, keys.get(0).pos, 1e-9);
        assertEquals("linear", keys.get(0).ease);
    }

    @Test
    void aCornerIsKept() {
        List<Takes.Sample> take = new ArrayList<>();
        for (int t = 0; t <= 10; t++) take.add(s(t, t * 0.2, 0, 0));
        for (int t = 11; t <= 20; t++) take.add(s(t, 2, (t - 10) * 0.2, 0));
        List<SceneWire.Key> keys = Takes.thin(take, new int[]{0, 0, 0});
        assertTrue(keys.stream().anyMatch(k -> k.t == 10), "the corner at tick 10");
    }

    @Test
    void aTurnOnTheSpotIsKept() {
        List<Takes.Sample> take = new ArrayList<>();
        for (int t = 0; t <= 10; t++) take.add(s(t, 0, 0, 0));
        for (int t = 11; t <= 20; t++) take.add(s(t, 0, 0, 90));
        List<SceneWire.Key> keys = Takes.thin(take, new int[]{0, 0, 0});
        assertTrue(keys.stream().anyMatch(k -> k.t == 10 || k.t == 11), "the turn");
    }

    @Test
    void aTakeReplacesOnlyItsOwnStretch() {
        List<SceneWire.Key> old = new ArrayList<>();
        for (int t : new int[]{0, 40, 80, 120}) {
            SceneWire.Key k = new SceneWire.Key();
            k.t = t;
            k.pos = new double[]{t, 0, 0};
            old.add(k);
        }
        List<SceneWire.Key> take = new ArrayList<>();
        for (int t : new int[]{30, 60, 90}) {
            SceneWire.Key k = new SceneWire.Key();
            k.t = t;
            k.pos = new double[]{0, t, 0};
            take.add(k);
        }
        List<SceneWire.Key> out = Takes.splice(old, take, 30, 90);
        assertEquals(List.of(0, 30, 60, 90, 120), out.stream().map(k -> k.t).toList());
    }
}

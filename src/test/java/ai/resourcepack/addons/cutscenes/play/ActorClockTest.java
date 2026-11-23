package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The rules Studio's preview animates by, held on worked cases. */
class ActorClockTest {
    private static final ActorClock.Lengths LENGTHS = id -> Map.of(
            "wave", new ActorClock.Length(1.5, false),
            "dance", new ActorClock.Length(2.0, true),
            Gait.IDLE_EMOTE, new ActorClock.Length(3.0, true),
            Gait.WALK_EMOTE, new ActorClock.Length(1.0, true),
            Gait.RUN_EMOTE, new ActorClock.Length(0.66, true),
            Gait.SPRINT_EMOTE, new ActorClock.Length(0.5, true)).get(id);

    private static SceneWire.Clip clip(int t, String kind, String id) {
        SceneWire.Clip c = new SceneWire.Clip();
        c.t = t;
        c.kind = kind;
        c.id = id;
        return c;
    }

    private static SceneWire.Key key(int t, double x) {
        SceneWire.Key k = new SceneWire.Key();
        k.t = t;
        k.pos = new double[]{x, 0, 0};
        k.ease = "linear";
        return k;
    }

    private static SceneWire.Actor actor(SceneWire.Clip... clips) {
        SceneWire.Actor a = new SceneWire.Actor();
        a.id = "a";
        a.kind = "npc";
        a.path = List.of(key(0, 0));
        a.clips = new ArrayList<>(List.of(clips));
        return a;
    }

    @Test
    void aOneShotLastsItsOwnLengthOverItsSpeed() {
        SceneWire.Clip wave = clip(10, "emote", "wave");
        wave.speed = 2.0;
        SceneWire.Actor a = actor(wave);
        // 1.5 s at speed 2 = 0.75 s = 15 ticks: [10, 25).
        assertSame(wave, ActorClock.clipAt(a, 24, LENGTHS).clip());
        assertNull(ActorClock.clipAt(a, 25, LENGTHS));
        assertEquals(0.5, ActorClock.clipAt(a, 15, LENGTHS).seconds(), 1e-9); // 5 ticks * 2 / 20
        // After it, the gait: standing still is idle.
        assertEquals(Gait.IDLE_EMOTE, ActorClock.figureAt(a, 30, LENGTHS).emote());
    }

    @Test
    void aLoopLastsUntilTheNextClipAndWraps() {
        SceneWire.Clip dance = clip(0, "emote", "dance");
        SceneWire.Clip wave = clip(100, "emote", "wave");
        SceneWire.Actor a = actor(dance, wave);
        ActorClock.Showing at50 = ActorClock.clipAt(a, 50, LENGTHS);
        assertSame(dance, at50.clip());
        assertEquals(0.5, at50.seconds(), 1e-9); // 2.5 s wrapped by 2 s
        assertSame(wave, ActorClock.clipAt(a, 100, LENGTHS).clip());
    }

    @Test
    void anExplicitLengthWins() {
        SceneWire.Clip dance = clip(0, "emote", "dance");
        dance.length = 20;
        SceneWire.Actor a = actor(dance);
        assertSame(dance, ActorClock.clipAt(a, 19, LENGTHS).clip());
        assertNull(ActorClock.clipAt(a, 20, LENGTHS));
        // A one-shot clamps rather than wraps.
        SceneWire.Clip wave = clip(0, "emote", "wave");
        wave.length = 100;
        assertEquals(1.5, ActorClock.clipAt(actor(wave), 80, LENGTHS).seconds(), 1e-9);
    }

    @Test
    void gaitFollowsPathSpeedOnOneClock() {
        SceneWire.Actor a = actor();
        a.path = List.of(key(0, 0), key(20, 2)); // 2 blocks a second: walk
        ActorClock.Showing walk = ActorClock.figureAt(a, 10, LENGTHS);
        assertEquals(Gait.WALK_EMOTE, walk.emote());
        assertTrue(walk.gait());
        assertEquals(0.5, walk.seconds(), 1e-9); // 10 ticks = 0.5 s into a 1 s loop
        a.path = List.of(key(0, 0), key(20, 4)); // 4: run
        assertEquals(Gait.RUN_EMOTE, ActorClock.figureAt(a, 10, LENGTHS).emote());
        a.path = List.of(key(0, 0), key(20, 6)); // 6: sprint
        assertEquals(Gait.SPRINT_EMOTE, ActorClock.figureAt(a, 10, LENGTHS).emote());
        a.gait = "none";
        assertNull(ActorClock.figureAt(a, 10, LENGTHS));
    }

    @Test
    void defaultLengthsOfOtherClips() {
        SceneWire.Actor a = actor(clip(0, "animation", "spin"), clip(0, "swing", null), clip(5, "hold", "minecraft:stick"),
                clip(50, "hold", ""));
        assertEquals("spin", ActorClock.animationAt(a, 39).id);
        assertNull(ActorClock.animationAt(a, 40));
        assertEquals("minecraft:stick", ActorClock.latestOf(a, "hold", "main", 49).id);
        assertEquals("", ActorClock.latestOf(a, "hold", "main", 60).id); // empties the hand
        assertNull(ActorClock.latestOf(a, "hold", "off", 60));
        assertEquals(10, ActorClock.defaultLength("hurt"));
    }

    @Test
    void aRiderSitsOnItsSeatTurnedWithTheVehicle() {
        Sampler.Pose vehicle = new Sampler.Pose(new double[]{10, 0, 10}, 90, 0);
        // Yaw 90 faces -x: its right is -z, its front is -x. Seat 1 right, 0.5 up, 2 forward, at scale 2.
        Sampler.Pose seat = ActorClock.seatPose(vehicle, new double[]{1, 0.5, 2}, 2);
        assertEquals(10 - 4, seat.pos()[0], 1e-9);
        assertEquals(1, seat.pos()[1], 1e-9);
        assertEquals(10 - 2, seat.pos()[2], 1e-9);
        assertEquals(90, seat.yaw(), 1e-9);
        assertEquals(0, seat.pitch(), 1e-9);
        Sampler.Pose dflt = ActorClock.seatPose(vehicle, null, 1);
        assertEquals(0.5, dflt.pos()[1], 1e-9);
    }
}

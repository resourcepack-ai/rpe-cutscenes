package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.reflect.TypeToken;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Holds {@link Sampler} to Studio's {@code lib/cutscene/sample.ts}.
 *
 * <p>The shared cases are {@code src/test/resources/cutscene/sampling.json},
 * written by Studio's {@code npm run verify:cutscene} from the TypeScript:
 * {@code {"cases": [{"name", "fn", "input", "expect"}]}}. What each {@code fn}
 * reads from {@code input}, and what it answers:
 *
 * <ul>
 *   <li>{@code ease}: {@code kind} (string or absent), {@code u} - a number.</li>
 *   <li>{@code wrap}: {@code a} - a number.</li>
 *   <li>{@code path}: {@code keys} (Key[]), {@code t}, {@code smooth} - a pose
 *       {@code {pos, yaw, pitch}} or null.</li>
 *   <li>{@code zoom}: {@code keys} (Zoom[]), {@code t} - a number.</li>
 *   <li>{@code speed}: {@code keys}, {@code t}, {@code smooth} - a number.</li>
 *   <li>{@code camera}: {@code scene}, {@code camera} (an id), {@code t} - a pose or null.</li>
 *   <li>{@code live}: {@code scene}, {@code t} - the live camera's id or null.</li>
 *   <li>{@code look}: {@code scene}, {@code actor} (an id), {@code t} - {@code {yaw, pitch}} or null.</li>
 * </ul>
 *
 * An {@code expect} may be the bare answer or an object holding it under
 * {@code value} / {@code camera}. The file is skipped while it does not exist.
 */
class SamplerTest {
    private static final Gson GSON = new Gson();
    private static final double EPS = 1e-4;

    @TestFactory
    Stream<DynamicTest> sharedCases() throws Exception {
        InputStream in = SamplerTest.class.getResourceAsStream("/cutscene/sampling.json");
        assumeTrue(in != null, "cutscene/sampling.json is not there yet (Studio's npm run verify:cutscene writes it)");
        JsonObject root;
        try (in) {
            root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
        }
        List<DynamicTest> tests = new ArrayList<>();
        for (JsonElement e : root.getAsJsonArray("cases")) {
            JsonObject c = e.getAsJsonObject();
            String name = c.has("name") ? c.get("name").getAsString() : c.get("fn").getAsString();
            tests.add(DynamicTest.dynamicTest(name, () -> run(c)));
        }
        return tests.stream();
    }

    private static void run(JsonObject c) {
        String fn = c.get("fn").getAsString();
        JsonObject in = c.getAsJsonObject("input");
        JsonElement expect = c.get("expect");
        double t = in.has("t") ? in.get("t").getAsDouble() : 0;
        boolean smooth = in.has("smooth") && in.get("smooth").getAsBoolean();
        switch (fn) {
            case "ease" -> number(expect, Sampler.ease(str(in, "kind"), in.get("u").getAsDouble()));
            case "wrap" -> number(expect, Sampler.wrapDegrees((in.has("a") ? in.get("a") : in.get("angle")).getAsDouble()));
            case "path" -> pose(expect, Sampler.samplePath(keys(in.get("keys")), t, smooth));
            case "zoom" -> number(expect, Sampler.sampleZoom(zooms(in.get("keys")), t));
            case "speed" -> number(expect, Sampler.pathSpeed(keys(in.get("keys")), t, smooth));
            case "camera" -> {
                SceneWire.Scene scene = GSON.fromJson(in.get("scene"), SceneWire.Scene.class);
                SceneWire.Camera cam = Sampler.camera(scene, str(in, "camera"));
                assertNotNull(cam, "no camera " + str(in, "camera"));
                pose(expect, Sampler.cameraPose(scene, cam, t));
            }
            case "strideRate" -> number(expect, Sampler.strideRate(in.get("speed").getAsDouble()));
            case "stride" -> {
                SceneWire.Scene scene = GSON.fromJson(in.get("scene"), SceneWire.Scene.class);
                SceneWire.Actor actor = Sampler.actor(scene, str(in, "actor"));
                assertNotNull(actor, "no actor " + str(in, "actor"));
                number(expect, Sampler.strideSeconds(actor, t));
            }
            case "livePose" -> {
                SceneWire.Scene scene = GSON.fromJson(in.get("scene"), SceneWire.Scene.class);
                pose(expect, Sampler.livePose(scene, t));
            }
            case "actor" -> {
                SceneWire.Scene scene = GSON.fromJson(in.get("scene"), SceneWire.Scene.class);
                SceneWire.Actor actor = Sampler.actor(scene, str(in, "actor"));
                assertNotNull(actor, "no actor " + str(in, "actor"));
                pose(expect, Sampler.actorPose(actor, t));
            }
            case "live" -> {
                SceneWire.Scene scene = GSON.fromJson(in.get("scene"), SceneWire.Scene.class);
                SceneWire.Camera cam = Sampler.liveCamera(scene, t);
                JsonElement want = expect != null && expect.isJsonObject() ? expect.getAsJsonObject().get("camera") : expect;
                if (want == null || want.isJsonNull()) assertNull(cam);
                else assertEquals(want.getAsString(), cam == null ? null : cam.id);
            }
            case "look" -> {
                SceneWire.Scene scene = GSON.fromJson(in.get("scene"), SceneWire.Scene.class);
                SceneWire.Actor actor = Sampler.actor(scene, str(in, "actor"));
                assertNotNull(actor, "no actor " + str(in, "actor"));
                Sampler.Angles got = Sampler.headLook(scene, actor, t);
                if (expect == null || expect.isJsonNull()) {
                    assertNull(got);
                } else {
                    assertNotNull(got);
                    JsonObject o = expect.getAsJsonObject();
                    assertEquals(o.get("yaw").getAsDouble(), got.yaw(), EPS, "yaw");
                    assertEquals(o.get("pitch").getAsDouble(), got.pitch(), EPS, "pitch");
                }
            }
            default -> throw new AssertionError("unknown fn " + fn);
        }
    }

    private static String str(JsonObject o, String k) {
        return o.has(k) && !o.get(k).isJsonNull() ? o.get(k).getAsString() : null;
    }

    private static List<SceneWire.Key> keys(JsonElement e) {
        Type type = new TypeToken<List<SceneWire.Key>>() {}.getType();
        return e == null || e.isJsonNull() ? null : GSON.fromJson(e, type);
    }

    private static List<SceneWire.Zoom> zooms(JsonElement e) {
        Type type = new TypeToken<List<SceneWire.Zoom>>() {}.getType();
        return e == null || e.isJsonNull() ? null : GSON.fromJson(e, type);
    }

    private static void number(JsonElement expect, double got) {
        JsonElement v = expect.isJsonObject() ? expect.getAsJsonObject().get("value") : expect;
        assertEquals(v.getAsDouble(), got, EPS);
    }

    private static void pose(JsonElement expect, Sampler.Pose got) {
        if (expect == null || expect.isJsonNull()) {
            assertNull(got);
            return;
        }
        assertNotNull(got);
        JsonObject o = expect.getAsJsonObject();
        JsonArray pos = o.getAsJsonArray("pos");
        for (int i = 0; i < 3; i++) assertEquals(pos.get(i).getAsDouble(), got.pos()[i], EPS, "pos[" + i + "]");
        assertEquals(o.get("yaw").getAsDouble(), got.yaw(), EPS, "yaw");
        assertEquals(o.get("pitch").getAsDouble(), got.pitch(), EPS, "pitch");
    }

    // ------------------------------------------------------------------ worked by hand

    @Test
    void eases() {
        assertEquals(0.5, Sampler.ease("smooth", 0.5), 1e-12);
        assertEquals(0.5, Sampler.ease(null, 0.5), 1e-12);
        assertEquals(0.104, Sampler.ease("smooth", 0.2), 1e-12); // 0.04 * (3 - 0.4)
        assertEquals(0.25, Sampler.ease("in", 0.5), 1e-12);
        assertEquals(0.75, Sampler.ease("out", 0.5), 1e-12);
        assertEquals(0.3, Sampler.ease("linear", 0.3), 1e-12);
        assertEquals(0, Sampler.ease("step", 0.9), 1e-12);
        assertEquals(1, Sampler.ease("linear", 4), 1e-12);
        assertEquals(0, Sampler.ease("in", -1), 1e-12);
    }

    @Test
    void wraps() {
        assertEquals(-170, Sampler.wrapDegrees(190), 1e-12);
        assertEquals(170, Sampler.wrapDegrees(-190), 1e-12);
        assertEquals(-180, Sampler.wrapDegrees(180), 1e-12);
        assertEquals(-180, Sampler.wrapDegrees(-180), 1e-12);
        assertEquals(10, Sampler.wrapDegrees(370), 1e-12);
        assertEquals(0, Sampler.wrapDegrees(720), 1e-12);
    }

    @Test
    void catmullRomPassesThroughItsKeys() {
        assertEquals(2, Sampler.catmull(0, 2, 5, 9, 0), 1e-12);
        assertEquals(5, Sampler.catmull(0, 2, 5, 9, 1), 1e-12);
        // Evenly spaced points on a line stay on it: halfway is the middle.
        assertEquals(1.5, Sampler.catmull(0, 1, 2, 3, 0.5), 1e-12);
        // 0.5 * (2*1 + (-0+2)*0.5 + (0-5+8-3)*0.25 + (-0+3-6+3)*0.125)
        assertEquals(1.5, Sampler.catmull(0, 1, 2, 3, 0.5), 1e-12);
        // Not evenly spaced: 0.5 * (0 + 4*0.5 + (0 - 0 + 16 - 2)*0.25 + (0 + 0 - 12 + 2)*0.125) = 2.125
        assertEquals(2.125, Sampler.catmull(0, 0, 4, 2, 0.5), 1e-12);
    }

    private static SceneWire.Key key(int t, double x, double y, double z, float yaw, String ease) {
        SceneWire.Key k = new SceneWire.Key();
        k.t = t;
        k.pos = new double[]{x, y, z};
        k.yaw = yaw;
        k.ease = ease;
        return k;
    }

    @Test
    void pathsLerpEaseAndHoldTheirEnds() {
        List<SceneWire.Key> keys = List.of(key(10, 0, 0, 0, 0, "linear"), key(30, 10, 2, -4, 90, "linear"));
        Sampler.Pose before = Sampler.samplePath(keys, 0, false);
        assertEquals(0, before.pos()[0], 1e-12);
        Sampler.Pose mid = Sampler.samplePath(keys, 20, false);
        assertEquals(5, mid.pos()[0], 1e-12);
        assertEquals(1, mid.pos()[1], 1e-12);
        assertEquals(-2, mid.pos()[2], 1e-12);
        assertEquals(45, mid.yaw(), 1e-12);
        Sampler.Pose after = Sampler.samplePath(keys, 99, false);
        assertEquals(10, after.pos()[0], 1e-12);
        assertEquals(90, after.yaw(), 1e-12);
        assertNull(Sampler.samplePath(List.of(), 5, false));
        // Smooth ease on the first key: a quarter of the way in time is 0.15625 of the way in space.
        List<SceneWire.Key> eased = List.of(key(0, 0, 0, 0, 0, null), key(8, 8, 0, 0, 0, null));
        assertEquals(8 * Sampler.ease("smooth", 0.25), Sampler.samplePath(eased, 2, false).pos()[0], 1e-12);
    }

    @Test
    void yawTakesTheShortWayRound() {
        List<SceneWire.Key> keys = List.of(key(0, 0, 0, 0, 350, "linear"), key(10, 0, 0, 0, 10, "linear"));
        assertEquals(360, Sampler.samplePath(keys, 5, false).yaw(), 1e-9);
        List<SceneWire.Key> back = List.of(key(0, 0, 0, 0, -170, "linear"), key(10, 0, 0, 0, 170, "linear"));
        assertEquals(-180, Sampler.samplePath(back, 5, false).yaw(), 1e-9);
    }

    @Test
    void speedIsBlocksASecondOverTwoTicks() {
        List<SceneWire.Key> keys = List.of(key(0, 0, 0, 0, 0, "linear"), key(20, 4, 0, 3, 0, "linear"));
        // 5 blocks in a second.
        assertEquals(5, Sampler.pathSpeed(keys, 10, false), 1e-9);
        assertEquals(0, Sampler.pathSpeed(keys, 40, false), 1e-9);
    }

    @Test
    void lookAnglesAreMinecrafts() {
        Sampler.Angles south = Sampler.lookAngles(0, 0, 1);
        assertEquals(0, south.yaw(), 1e-9);
        Sampler.Angles west = Sampler.lookAngles(-1, 0, 0);
        assertEquals(90, west.yaw(), 1e-9);
        Sampler.Angles down = Sampler.lookAngles(0, -1, 1);
        assertEquals(45, down.pitch(), 1e-9);
        double[] f = Sampler.forward(90, 0);
        assertEquals(-1, f[0], 1e-9);
        assertEquals(0, f[2], 1e-9);
    }

    private static SceneWire.Scene sceneWith(SceneWire.Camera... cams) {
        SceneWire.Scene s = new SceneWire.Scene();
        s.id = "test";
        s.actors = new ArrayList<>();
        s.cameras = new ArrayList<>(List.of(cams));
        s.shots = new ArrayList<>();
        return s;
    }

    private static SceneWire.Camera camera(String id, SceneWire.Key... keys) {
        SceneWire.Camera c = new SceneWire.Camera();
        c.id = id;
        c.path = new ArrayList<>(List.of(keys));
        return c;
    }

    @Test
    void liveCameraFollowsShotsAndFallsBack() {
        SceneWire.Scene s = sceneWith(camera("a", key(0, 0, 0, 0, 0, null)), camera("b", key(0, 1, 0, 0, 0, null)));
        assertEquals("a", Sampler.liveCamera(s, 5).id);
        SceneWire.Shot one = new SceneWire.Shot();
        one.t = 10;
        one.camera = "b";
        s.shots.add(one);
        // Before the first shot, the first shot's camera.
        assertEquals("b", Sampler.liveCamera(s, 0).id);
        SceneWire.Shot two = new SceneWire.Shot();
        two.t = 20;
        two.camera = "a";
        s.shots.add(two);
        assertEquals("b", Sampler.liveCamera(s, 19).id);
        assertEquals("a", Sampler.liveCamera(s, 20).id);
    }

    @Test
    void zoomIsADollyAndShakeFades() {
        SceneWire.Camera c = camera("a", key(0, 0, 0, 0, 0, null));
        SceneWire.Zoom z = new SceneWire.Zoom();
        z.t = 0;
        z.value = 2;
        c.zoom = List.of(z);
        SceneWire.Scene s = sceneWith(c);
        Sampler.Pose p = Sampler.cameraPose(s, c, 5);
        assertEquals(2, p.pos()[2], 1e-9); // yaw 0 looks along +z
        SceneWire.Shake shake = new SceneWire.Shake();
        shake.t = 0;
        shake.length = 10;
        shake.strength = 5;
        assertEquals(0, Sampler.shakeAt(List.of(shake), 10).yaw(), 1e-12);
        assertEquals(0, Sampler.shakeAt(List.of(shake), 0).yaw(), 1e-12); // sin(0)
        assertTrue(Math.abs(Sampler.shakeAt(List.of(shake), 1).yaw()) > 0);
    }

    @Test
    void followPutsTheCameraBehindTheActor() {
        SceneWire.Actor a = new SceneWire.Actor();
        a.id = "hero";
        a.path = List.of(key(0, 10, 0, 10, 0, null));
        SceneWire.Camera c = camera("a", key(0, 0, 0, 0, 0, null));
        SceneWire.CameraTarget follow = new SceneWire.CameraTarget();
        follow.t = 0;
        follow.actor = "hero";
        follow.mode = "follow";
        c.target = List.of(follow);
        SceneWire.Scene s = sceneWith(c);
        s.actors.add(a);
        Sampler.Pose p = Sampler.cameraPose(s, c, 0);
        // Default offset [0, 0.5, -4]: four blocks behind (facing +z), half a block above the eye.
        assertEquals(10, p.pos()[0], 1e-9);
        assertEquals(1.6 + 0.5, p.pos()[1], 1e-9);
        assertEquals(6, p.pos()[2], 1e-9);
        assertEquals(0, p.yaw(), 1e-9);
    }
}

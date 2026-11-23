package ai.resourcepack.addons.cutscenes.scene;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The checks Studio's validate.ts makes, made again on a scene file. */
class SceneCheckTest {
    private static final Gson GSON = new Gson();

    private static JsonObject fresh() {
        SceneWire.Scene s = NewScene.of("intro", "world", new int[]{0, 60, 0}, new int[]{31, 79, 23});
        return GSON.toJsonTree(s).getAsJsonObject();
    }

    @Test
    void aNewSceneIsValidAndLikeStudios() {
        JsonObject s = fresh();
        assertNull(SceneCheck.check(s, "intro"));
        SceneWire.Scene scene = GSON.fromJson(s, SceneWire.Scene.class);
        assertEquals(200, scene.length);
        assertEquals("sneak", scene.settings.skip);
        assertTrue(scene.settings.hideOthers);
        assertEquals("return", scene.settings.end);
        assertEquals("camera_1", scene.shots.get(0).camera);
        // newScene: size 32 x 20 x 24, camera at (max(0.5, 16 - 11.2), min(2, 19) + 3, max(0.5, 12 - 8.4)).
        double[] pos = scene.cameras.get(0).path.get(0).pos;
        assertEquals(4.8, pos[0], 1e-9);
        assertEquals(5, pos[1], 1e-9);
        assertEquals(3.6, pos[2], 1e-9);
        assertEquals(Math.round(Math.atan2(-(16 - 4.8), 12 - 3.6) * 180 / Math.PI), scene.cameras.get(0).path.get(0).yaw, 1e-9);
    }

    @Test
    void theSampleFileIsValid() throws Exception {
        try (var in = getClass().getResourceAsStream("/cutscene/sample-scene.json")) {
            assertNotNull(in);
            JsonObject s = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            assertNull(SceneCheck.check(s, "sample"));
            assertNotNull(Scenes.parse(s, "sample").scene());
        }
    }

    @Test
    void refusesWhatStudioRefuses() {
        JsonObject s = fresh();
        assertNotNull(SceneCheck.check(s, "other"));

        s = fresh();
        s.addProperty("format", 2);
        assertNotNull(SceneCheck.check(s, "intro"));

        s = fresh();
        s.addProperty("length", 0);
        assertNotNull(SceneCheck.check(s, "intro"));

        s = fresh();
        s.addProperty("length", SceneCheck.MAX_SCENE_TICKS + 1);
        assertNotNull(SceneCheck.check(s, "intro"));

        s = fresh();
        s.addProperty("length", 10.5);
        assertNotNull(SceneCheck.check(s, "intro"));

        s = fresh();
        s.remove("area");
        assertEquals("A scene needs its area", SceneCheck.check(s, "intro"));

        s = fresh();
        s.remove("markers");
        assertEquals("A scene needs a list of markers", SceneCheck.check(s, "intro"));

        s = fresh();
        JsonObject actor = new JsonObject();
        actor.addProperty("id", "camera_1"); // the camera's id
        actor.add("path", new JsonArray());
        actor.add("clips", new JsonArray());
        s.getAsJsonArray("actors").add(actor);
        assertEquals("Two things are called camera_1", SceneCheck.check(s, "intro"));

        s = fresh();
        JsonObject bad = new JsonObject();
        bad.addProperty("id", "has space");
        s.getAsJsonArray("actors").add(bad);
        assertEquals("Every actor needs an id", SceneCheck.check(s, "intro"));

        s = fresh();
        JsonObject key = s.getAsJsonArray("cameras").get(0).getAsJsonObject().getAsJsonArray("path").get(0).getAsJsonObject();
        key.addProperty("t", -1);
        assertNotNull(SceneCheck.check(s, "intro"));

        s = fresh();
        JsonArray actors = s.getAsJsonArray("actors");
        for (int i = 0; i <= SceneCheck.MAX_ACTORS; i++) {
            JsonObject a = new JsonObject();
            a.addProperty("id", "a" + i);
            a.add("path", new JsonArray());
            a.add("clips", new JsonArray());
            actors.add(a);
        }
        assertEquals("A scene holds at most 120 actors", SceneCheck.check(s, "intro"));

        s = fresh();
        JsonObject shot = new JsonObject();
        shot.addProperty("camera", "camera_1");
        s.getAsJsonArray("shots").add(shot);
        assertEquals("Something in shots has no time", SceneCheck.check(s, "intro"));
    }

    @Test
    void sceneIdsAreFileNames() {
        assertTrue(SceneCheck.SCENE_ID.matcher("intro_2-b").matches());
        assertTrue(!SceneCheck.SCENE_ID.matcher("Intro").matches());
        assertTrue(!SceneCheck.SCENE_ID.matcher("../x").matches());
    }
}

package ai.resourcepack.addons.cutscenes.play;

import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The emotes this addon ships: all there, readable, and every loop closing on its first frame. */
class EmoteFilesTest {

    private static Map<String, EmoteFiles.Emote> shipped() throws Exception {
        Map<String, EmoteFiles.Emote> out = new HashMap<>();
        try (var in = EmoteFilesTest.class.getResourceAsStream("/content/cutscenes/emotes/cutscenes.json")) {
            assertNotNull(in);
            EmoteFiles.read(JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)), out);
        }
        return out;
    }

    @Test
    void everyEmoteTheSceneFormatNamesIsShipped() throws Exception {
        Map<String, EmoteFiles.Emote> e = shipped();
        for (String id : List.of(Gait.IDLE_EMOTE, Gait.WALK_EMOTE, Gait.RUN_EMOTE, Gait.SPRINT_EMOTE,
                "cutscenes_wave", "cutscenes_talk", "cutscenes_sit", "cutscenes_point", "cutscenes_nod",
                "cutscenes_bow", "cutscenes_cheer", "cutscenes_attack", "cutscenes_jump")) {
            assertTrue(e.containsKey(id), id);
            assertTrue(e.get(id).length() > 0, id);
            assertTrue(!e.get(id).animators().isEmpty(), id);
        }
        assertTrue(e.get(Gait.WALK_EMOTE).loop());
        assertEquals(1.0, e.get(Gait.WALK_EMOTE).length(), 1e-9);
        assertEquals(0.66, e.get(Gait.RUN_EMOTE).length(), 1e-9);
        assertEquals(0.5, e.get(Gait.SPRINT_EMOTE).length(), 1e-9);
    }

    @Test
    void loopsCloseOnTheirFirstFrame() throws Exception {
        for (Map.Entry<String, EmoteFiles.Emote> e : shipped().entrySet()) {
            if (!e.getValue().loop()) continue;
            e.getValue().animators().forEach((bone, channels) -> channels.forEach((channel, frames) -> {
                var first = frames.get(0);
                var last = frames.get(frames.size() - 1);
                assertEquals(0, first.time, 1e-9, e.getKey() + " " + bone);
                assertEquals(e.getValue().length(), last.time, 1e-6, e.getKey() + " " + bone);
                for (int i = 0; i < 3; i++) assertEquals(first.value[i], last.value[i], 1e-6, e.getKey() + " " + bone + " " + channel);
            }));
        }
    }
}

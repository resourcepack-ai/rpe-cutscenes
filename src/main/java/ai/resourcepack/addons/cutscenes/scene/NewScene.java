package ai.resourcepack.addons.cutscenes.scene;

import ai.resourcepack.addons.cutscenes.play.Gait;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;

import java.util.ArrayList;
import java.util.List;

/**
 * A new scene for an area: one camera looking at the middle from a corner,
 * one shot, ten seconds. The same scene Studio's {@code newScene} makes, so a
 * scene created here and one created in the editor start alike.
 */
public final class NewScene {
    private NewScene() {
    }

    public static SceneWire.Scene of(String id, String world, int[] min, int[] max) {
        SceneWire.Area area = new SceneWire.Area();
        area.world = world;
        area.min = min.clone();
        area.max = max.clone();
        double[] size = {max[0] - min[0] + 1, max[1] - min[1] + 1, max[2] - min[2] + 1};
        double cx = size[0] / 2;
        double cz = size[2] / 2;
        double ground = Math.min(2, size[1] - 1);
        double[] camPos = {Math.max(0.5, cx - size[0] * 0.35), ground + 3, Math.max(0.5, cz - size[2] * 0.35)};
        double dx = cx - camPos[0];
        double dz = cz - camPos[2];
        double yaw = (Math.atan2(-dx, dz) * 180) / Math.PI;

        SceneWire.Scene scene = new SceneWire.Scene();
        scene.format = Gait.SCENE_FORMAT;
        scene.id = id;
        scene.name = id;
        scene.area = area;
        scene.length = 200;
        SceneWire.Settings settings = new SceneWire.Settings();
        settings.skip = "sneak";
        settings.hideOthers = true;
        settings.end = "return";
        settings.letterbox = false;
        settings.triggers = new ArrayList<>();
        scene.settings = settings;
        scene.actors = new ArrayList<>();

        SceneWire.Key key = new SceneWire.Key();
        key.t = 0;
        key.pos = camPos;
        key.yaw = Math.round(yaw);
        key.pitch = 20;
        key.ease = "smooth";
        SceneWire.Camera camera = new SceneWire.Camera();
        camera.id = "camera_1";
        camera.name = "Camera 1";
        camera.smooth = true;
        camera.path = new ArrayList<>(List.of(key));
        scene.cameras = new ArrayList<>(List.of(camera));

        SceneWire.Shot shot = new SceneWire.Shot();
        shot.t = 0;
        shot.camera = "camera_1";
        scene.shots = new ArrayList<>(List.of(shot));
        scene.screen = new ArrayList<>();
        scene.events = new ArrayList<>();
        scene.markers = new ArrayList<>();
        return scene;
    }
}

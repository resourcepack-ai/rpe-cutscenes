package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.wire.SceneWire.Actor;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Camera;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.CameraTarget;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Key;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Look;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Scene;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Shake;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Shot;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Zoom;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.function.ToIntFunction;

/**
 * Where everything in a scene is at a given tick.
 *
 * <p><strong>A line-for-line port of Studio's {@code lib/cutscene/sample.ts}</strong>,
 * which is the definition: the editor's preview draws from that file and the
 * server plays from this one, so a scene looks in game the way it looked in the
 * editor. Same formulas, same constants, same defaults, in the same order. The
 * test {@code SamplerTest} holds this file to answers the TypeScript wrote
 * ({@code src/test/resources/cutscene/sampling.json}); change a rule there,
 * regenerate, and make this pass. Never change a rule here first.
 *
 * <p>Pure: no Bukkit. Positions are blocks relative to the area's min corner.
 */
public final class Sampler {
    private Sampler() {
    }

    /** A point and a facing. {@code pos} is a fresh array the caller may keep. */
    public record Pose(double[] pos, double yaw, double pitch) {
    }

    /** A yaw and a pitch. */
    public record Angles(double yaw, double pitch) {
    }

    private record Segment(int i, double u) {
    }

    /** How far along a segment, eased. {@code step} holds the start until the next key. */
    public static double ease(String kind, double u) {
        double x = Math.min(1, Math.max(0, u));
        switch (kind == null ? "smooth" : kind) {
            case "linear":
                return x;
            case "in":
                return x * x;
            case "out":
                return 1 - (1 - x) * (1 - x);
            case "step":
                return 0;
            case "smoother":
                return x * x * x * (x * (x * 6 - 15) + 10);
            case "smooth":
            default:
                return x * x * (3 - 2 * x);
        }
    }

    /** An angle in degrees brought into [-180, 180). */
    public static double wrapDegrees(double a) {
        double d = (a + 180) % 360;
        if (d < 0) d += 360;
        return d - 180;
    }

    private static double lerp(double a, double b, double u) {
        return a + (b - a) * u;
    }

    static double catmull(double p0, double p1, double p2, double p3, double u) {
        double u2 = u * u;
        double u3 = u2 * u;
        return 0.5 * (2 * p1 + (-p0 + p2) * u + (2 * p0 - 5 * p1 + 4 * p2 - p3) * u2 + (-p0 + 3 * p1 - 3 * p2 + p3) * u3);
    }

    /** The segment {@code t} falls in: the index of its first key and how far along it is (raw, uneased). */
    private static Segment segment(int[] times, double t) {
        int n = times.length;
        if (t <= times[0]) return new Segment(0, 0);
        if (t >= times[n - 1]) return new Segment(n - 1, 0);
        int i = 0;
        while (i < n - 2 && times[i + 1] <= t) i++;
        int span = times[i + 1] - times[i];
        return new Segment(i, span > 0 ? (t - times[i]) / span : 0);
    }

    /** Keys in time order (stable for equal ticks: List.sort is). */
    public static <T> List<T> ordered(List<T> keys, ToIntFunction<T> tick) {
        List<T> list = new ArrayList<>();
        if (keys != null) {
            for (T k : keys) {
                if (k != null) list.add(k);
            }
        }
        list.sort(Comparator.comparingInt(tick));
        return list;
    }

    private static List<Key> orderedKeys(List<Key> keys) {
        return ordered(keys, k -> k.t);
    }

    private static double[] pos(Key k) {
        return k.pos == null || k.pos.length < 3 ? new double[3] : k.pos;
    }

    /**
     * A path at tick {@code t}: position, yaw (the short way round) and pitch.
     * Null for a path with no keys. {@code smooth} takes a Catmull-Rom curve
     * through the positions.
     */
    public static Pose samplePath(List<Key> keys, double t, boolean smooth) {
        List<Key> list = orderedKeys(keys);
        if (list.isEmpty()) return null;
        int[] times = new int[list.size()];
        for (int k = 0; k < times.length; k++) times[k] = list.get(k).t;
        Segment s = segment(times, t);
        int i = s.i();
        double u = s.u();
        Key a = list.get(i);
        double[] ap = pos(a);
        if (i >= list.size() - 1 || u <= 0) {
            return new Pose(new double[]{ap[0], ap[1], ap[2]}, a.yaw, a.pitch);
        }
        Key b = list.get(i + 1);
        double[] bp = pos(b);
        double e = ease(a.ease, u);
        double[] out;
        if (smooth && list.size() > 2) {
            double[] p0 = pos(list.get(Math.max(0, i - 1)));
            double[] p3 = pos(list.get(Math.min(list.size() - 1, i + 2)));
            out = new double[]{
                    catmull(p0[0], ap[0], bp[0], p3[0], e),
                    catmull(p0[1], ap[1], bp[1], p3[1], e),
                    catmull(p0[2], ap[2], bp[2], p3[2], e),
            };
        } else {
            out = new double[]{lerp(ap[0], bp[0], e), lerp(ap[1], bp[1], e), lerp(ap[2], bp[2], e)};
        }
        double ya = a.yaw;
        double yaw = ya + wrapDegrees(b.yaw - ya) * e;
        double pitch = lerp(a.pitch, b.pitch, e);
        return new Pose(out, yaw, pitch);
    }

    /** A scalar track (zoom) at {@code t}; 0 with no keys. */
    public static double sampleZoom(List<Zoom> keys, double t) {
        List<Zoom> list = ordered(keys, z -> z.t);
        if (list.isEmpty()) return 0;
        int[] times = new int[list.size()];
        for (int k = 0; k < times.length; k++) times[k] = list.get(k).t;
        Segment s = segment(times, t);
        Zoom a = list.get(s.i());
        if (s.i() >= list.size() - 1 || s.u() <= 0) return a.value;
        return lerp(a.value, list.get(s.i() + 1).value, ease(a.ease, s.u()));
    }

    /** Horizontal speed along a path at {@code t}, in blocks a second, over a two-tick window. */
    public static double pathSpeed(List<Key> keys, double t, boolean smooth) {
        Pose before = samplePath(keys, t - 1, smooth);
        Pose after = samplePath(keys, t + 1, smooth);
        if (before == null || after == null) return 0;
        double dx = after.pos()[0] - before.pos()[0];
        double dz = after.pos()[2] - before.pos()[2];
        return Math.hypot(dx, dz) * 10; // over 2 ticks = 0.1 s
    }

    /** Minecraft's yaw and pitch for looking along (dx, dy, dz). */
    public static Angles lookAngles(double dx, double dy, double dz) {
        double flat = Math.hypot(dx, dz);
        double yaw = flat < 1e-9 ? 0 : (Math.atan2(-dx, dz) * 180) / Math.PI;
        double pitch = flat < 1e-9 && Math.abs(dy) < 1e-9 ? 0 : (-Math.atan2(dy, flat) * 180) / Math.PI;
        return new Angles(yaw, pitch);
    }

    /** The unit vector a yaw and pitch look along. */
    public static double[] forward(double yaw, double pitch) {
        double y = (yaw * Math.PI) / 180;
        double p = (pitch * Math.PI) / 180;
        return new double[]{-Math.sin(y) * Math.cos(p), -Math.sin(p), Math.cos(y) * Math.cos(p)};
    }

    /** Whether an actor is in the scene at {@code t}. */
    public static boolean actorPresent(Actor actor, double t) {
        int from = actor.spawn;
        return t >= from && (actor.despawn == null || t < actor.despawn);
    }

    /** Below this a facePath actor keeps its keys' yaw: it is standing, not travelling. */
    public static final double FACE_PATH_MIN_SPEED = 0.2;

    /**
     * An actor's pose at {@code t} (its first key before the path starts, its
     * last after). With {@code facePath}, while it travels faster than
     * FACE_PATH_MIN_SPEED its yaw is the way it moves, over the same two-tick
     * window {@code pathSpeed} measures.
     */
    public static Pose actorPose(Actor actor, double t) {
        Pose pose = samplePath(actor.path, t, actor.smooth);
        if (pose == null || !actor.facePath) return pose;
        Pose before = samplePath(actor.path, t - 1, actor.smooth);
        Pose after = samplePath(actor.path, t + 1, actor.smooth);
        if (before == null || after == null) return pose;
        double dx = after.pos()[0] - before.pos()[0];
        double dz = after.pos()[2] - before.pos()[2];
        if (Math.hypot(dx, dz) * 10 < FACE_PATH_MIN_SPEED) return pose;
        return new Pose(pose.pos(), lookAngles(dx, 0, dz).yaw(), pose.pitch());
    }

    /**
     * How fast a gait cycle plays at a path speed, for an actor with
     * {@code strideMatch}: the speed over the cycle's nominal, clamped. 1 while
     * it idles. The rule is {@link Gait#strideRate}'s.
     */
    public static double strideRate(double speed) {
        return Gait.strideRate(speed);
    }

    /** A path's gait clock at each whole tick so far, per path list (identity). */
    private static final Map<List<Key>, double[]> STRIDE_CLOCKS = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Seconds into a figure's gait loop at {@code t}: {@code t / 20}, or with
     * {@code strideMatch} the sum over every tick before it of strideRate at
     * that tick's path speed, over 20, so a cycle slows and quickens with its
     * feet and never jumps.
     */
    public static double strideSeconds(Actor actor, double t) {
        if (!actor.strideMatch || t <= 0 || actor.path == null) return t / 20;
        int whole = (int) Math.floor(t);
        double[] at = STRIDE_CLOCKS.get(actor.path);
        int have = at == null ? 0 : at.length;
        if (have <= whole) {
            double[] grown = new double[Math.max(whole + 1, have * 2)];
            if (at != null) System.arraycopy(at, 0, grown, 0, have);
            for (int tick = Math.max(1, have); tick < grown.length; tick++) {
                grown[tick] = grown[tick - 1] + strideRate(pathSpeed(actor.path, tick - 1, actor.smooth)) / 20;
            }
            at = grown;
            STRIDE_CLOCKS.put(actor.path, at);
        }
        return at[whole] + (t - whole) * strideRate(pathSpeed(actor.path, whole, actor.smooth)) / 20;
    }

    /** The latest entry at or before {@code t} in a list keyed by tick. */
    public static <T> T latest(List<T> list, double t, ToIntFunction<T> tick) {
        T found = null;
        for (T item : ordered(list, tick)) {
            if (tick.applyAsInt(item) <= t) found = item;
            else break;
        }
        return found;
    }

    /** How much a shake turns the view at {@code t}, in degrees: yaw and pitch. */
    public static Angles shakeAt(List<Shake> shakes, double t) {
        double yaw = 0;
        double pitch = 0;
        if (shakes != null) {
            for (Shake s : shakes) {
                if (s == null) continue;
                double dt = t - s.t;
                if (dt < 0 || dt >= s.length || s.length <= 0) continue;
                double k = s.strength * (1 - dt / s.length);
                yaw += k * Math.sin(dt * 2.1);
                pitch += k * Math.sin(dt * 2.9 + 1.3);
            }
        }
        return new Angles(yaw, pitch);
    }

    private record Point(double[] pos, double yaw) {
    }

    static Actor actor(Scene scene, String id) {
        if (scene.actors == null || id == null) return null;
        for (Actor a : scene.actors) {
            if (a != null && id.equals(a.id)) return a;
        }
        return null;
    }

    static Camera camera(Scene scene, String id) {
        if (scene.cameras == null || id == null) return null;
        for (Camera c : scene.cameras) {
            if (c != null && id.equals(c.id)) return c;
        }
        return null;
    }

    /** A point on an actor a camera looks at or follows. */
    private static Point actorPoint(Scene scene, String id, double t, double height) {
        Actor actor = actor(scene, id);
        if (actor == null) return null;
        Pose pose = actorPose(actor, t);
        if (pose == null) return null;
        return new Point(new double[]{pose.pos()[0], pose.pos()[1] + height, pose.pos()[2]}, pose.yaw());
    }

    /** How many samples a lagging target averages over. */
    public static final int LAG_SAMPLES = 9;

    /**
     * The same point, trailing by {@code lag} ticks: the average of LAG_SAMPLES
     * points evenly over [t - lag, t]. Its yaw is the newest sample's.
     */
    private static Point laggedPoint(Scene scene, String id, double t, double height, double lag) {
        Point now = actorPoint(scene, id, t, height);
        if (now == null || !(lag > 0)) return now;
        double[] sum = new double[3];
        int n = 0;
        for (int k = 0; k < LAG_SAMPLES; k++) {
            Point p = actorPoint(scene, id, t - (lag * k) / (LAG_SAMPLES - 1), height);
            if (p == null) continue;
            sum[0] += p.pos()[0];
            sum[1] += p.pos()[1];
            sum[2] += p.pos()[2];
            n++;
        }
        return new Point(new double[]{sum[0] / n, sum[1] / n, sum[2] / n}, now.yaw());
    }

    /**
     * Where a camera is and which way it looks at {@code t}, with its target,
     * zoom and shake applied. A {@code follow} target puts the camera at
     * {@code offset} from the actor, turned with the actor's yaw (x to the
     * actor's right, y up, z ahead of it).
     */
    public static Pose cameraPose(Scene scene, Camera camera, double t) {
        Pose pose = samplePath(camera.path, t, camera.smooth);
        CameraTarget target = latest(camera.target, t, c -> c.t);
        if (target != null && target.actor != null) {
            double height = target.height != null ? target.height : Gait.DEFAULT_LOOK_HEIGHT;
            Point point = laggedPoint(scene, target.actor, t, height, target.lag != null ? target.lag : 0);
            if (point != null) {
                if ("follow".equals(target.mode)) {
                    double[] o = target.offset != null && target.offset.length >= 3 ? target.offset : new double[]{0, 0.5, -4};
                    double y = (point.yaw() * Math.PI) / 180;
                    // The actor's right is (-cos, 0, -sin) in Minecraft's axes, its front (-sin, 0, cos).
                    double rx = -Math.cos(y);
                    double rz = -Math.sin(y);
                    double fx = -Math.sin(y);
                    double fz = Math.cos(y);
                    double[] p = {
                            point.pos()[0] + o[0] * rx + o[2] * fx,
                            point.pos()[1] + o[1],
                            point.pos()[2] + o[0] * rz + o[2] * fz,
                    };
                    Angles look = lookAngles(point.pos()[0] - p[0], point.pos()[1] - p[1], point.pos()[2] - p[2]);
                    pose = new Pose(p, look.yaw(), look.pitch());
                } else if (pose != null) {
                    Angles look = lookAngles(point.pos()[0] - pose.pos()[0], point.pos()[1] - pose.pos()[1], point.pos()[2] - pose.pos()[2]);
                    pose = new Pose(pose.pos(), look.yaw(), look.pitch());
                }
            }
        }
        if (pose == null) return null;
        double zoom = sampleZoom(camera.zoom, t);
        if (zoom != 0) {
            double[] f = forward(pose.yaw(), pose.pitch());
            pose = new Pose(new double[]{pose.pos()[0] + f[0] * zoom, pose.pos()[1] + f[1] * zoom, pose.pos()[2] + f[2] * zoom},
                    pose.yaw(), pose.pitch());
        }
        Angles shake = shakeAt(camera.shake, t);
        return new Pose(pose.pos(), pose.yaw() + shake.yaw(), Math.max(-90, Math.min(90, pose.pitch() + shake.pitch())));
    }

    /**
     * What the viewer sees at {@code t}: the live camera's pose, or while a
     * shot's {@code blend} runs, a glide from the camera before it (where that
     * camera is now) to the new one, eased {@code smooth}, yaw the short way.
     */
    public static Pose livePose(Scene scene, double t) {
        List<Shot> shots = ordered(scene.shots, s -> s.t);
        int at = -1;
        for (int i = 0; i < shots.size(); i++) if (shots.get(i).t <= t) at = i;
        Camera cam = liveCamera(scene, t);
        Pose to = cam != null ? cameraPose(scene, cam, t) : null;
        Shot shot = at >= 0 ? shots.get(at) : null;
        int blend = shot != null && shot.blend != null ? shot.blend : 0;
        if (to == null || shot == null || at == 0 || !(blend > 0) || t >= shot.t + blend) return to;
        Camera prevCam = camera(scene, shots.get(at - 1).camera);
        Pose from = prevCam != null ? cameraPose(scene, prevCam, t) : null;
        if (from == null) return to;
        double u = ease("smooth", (t - shot.t) / blend);
        return new Pose(
                new double[]{lerp(from.pos()[0], to.pos()[0], u), lerp(from.pos()[1], to.pos()[1], u), lerp(from.pos()[2], to.pos()[2], u)},
                from.yaw() + wrapDegrees(to.yaw() - from.yaw()) * u,
                lerp(from.pitch(), to.pitch(), u));
    }

    /** The camera that is live at {@code t}: the last shot's, else the first camera. */
    public static Camera liveCamera(Scene scene, double t) {
        Shot shot = latest(scene.shots, t, s -> s.t);
        if (shot == null) {
            List<Shot> all = ordered(scene.shots, s -> s.t);
            shot = all.isEmpty() ? null : all.get(0);
        }
        String id = shot == null ? null : shot.camera;
        Camera found = id != null ? camera(scene, id) : null;
        if (found != null) return found;
        return scene.cameras == null || scene.cameras.isEmpty() ? null : scene.cameras.get(0);
    }

    /** Where a head looks at {@code t}, relative to its body, or null for the animation's own. */
    public static Angles headLook(Scene scene, Actor actor, double t) {
        Look look = latest(actor.look, t, l -> l.t);
        if (look == null) return null;
        Pose body = actorPose(actor, t);
        if (body == null) return null;
        if (look.target != null) {
            double[] point = null;
            Point other = actorPoint(scene, look.target, t, Gait.DEFAULT_LOOK_HEIGHT);
            if (other != null) point = other.pos();
            else {
                Camera cam = camera(scene, look.target);
                Pose pose = cam != null ? cameraPose(scene, cam, t) : null;
                if (pose != null) point = pose.pos();
            }
            if (point == null) return null;
            double[] eye = {body.pos()[0], body.pos()[1] + Gait.DEFAULT_LOOK_HEIGHT, body.pos()[2]};
            Angles want = lookAngles(point[0] - eye[0], point[1] - eye[1], point[2] - eye[2]);
            double yaw = Math.max(-75, Math.min(75, wrapDegrees(want.yaw() - body.yaw())));
            return new Angles(yaw, Math.max(-60, Math.min(60, want.pitch())));
        }
        if (look.yaw == null && look.pitch == null) return null;
        return new Angles(look.yaw != null ? look.yaw : 0, look.pitch != null ? look.pitch : 0);
    }
}

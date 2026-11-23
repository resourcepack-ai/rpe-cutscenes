package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.wire.SceneWire.Actor;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.Clip;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * What an actor is doing at a tick, by the rules Studio's preview animates by
 * ({@code components/cutscene-editor/animate.ts}), so a figure in game shows at
 * each tick what it showed in the editor. Pure, like {@link Sampler}: no
 * Bukkit, and asked about any tick at all, which is what makes a seek or a
 * marker jump land on the right pose rather than replaying from the start.
 *
 * <ol>
 *   <li>A figure's emote or pose clip covers [its tick, end), where end is the
 *       next emote/pose clip's tick or its own duration, whichever is first.
 *       Duration: {@code length} when above 0; none for a looping animation
 *       (it lasts until the next clip or the end); else the animation's own
 *       length divided by its speed, in ticks. Its time is
 *       {@code (t - start) / 20 * speed} seconds, wrapped when it loops,
 *       clamped when it does not.</li>
 *   <li>No such clip, and moving at walking speed or faster with gait not
 *       {@code none}: the gait emote for its path speed, on one continuous clock,
 *       {@link Sampler#strideSeconds} wrapped by its length (plain {@code t / 20}
 *       unless it matches its stride).</li>
 *   <li>Standing (or gait {@code none}): its {@code base} emote, else its
 *       stance's, else (gait not {@code none}) the idle, on {@code t / 20}.</li>
 *   <li>Animation and state clips last 40 ticks by default, swing and hurt 10;
 *       hold, ride, name and glow last until a later clip of the same kind
 *       (hold: of the same hand) or the end. A hold with no item empties the
 *       hand.</li>
 *   <li>A rider sits at its vehicle's seat, turned with the vehicle; its own
 *       path is ignored while it rides.</li>
 * </ol>
 */
public final class ActorClock {
    private ActorClock() {
    }

    /** How long an animation is, and whether it loops. */
    public record Length(double seconds, boolean loop) {
    }

    /** Answers lengths: an emote's by name, a model's animation by model and name. */
    public interface Lengths {
        /** An emote's length, or null when the server does not know it. */
        Length emote(String id);

        /** A model's animation length in seconds, or null. */
        default Length animation(Actor actor, String name) {
            return null;
        }
    }

    /** What a figure shows at a tick: an emote by name or a pose clip, and how far into it. */
    public record Showing(Clip clip, String emote, double seconds, double speed, boolean loop, int start) {
        /** True for a gait emote, which has no clip of its own. */
        public boolean gait() {
            return clip == null;
        }

        /** Whether two answers are the same animation started at the same tick (so the second is a continuation). */
        public boolean sameAs(Showing other) {
            return other != null && clip == other.clip && Objects.equals(emote, other.emote) && start == other.start
                    && speed == other.speed;
        }
    }

    public static boolean isPoseClip(Clip c) {
        return c != null && ("emote".equals(c.kind) || "pose".equals(c.kind));
    }

    private static double speedOf(Clip c) {
        return c.speed != null && c.speed > 0 ? c.speed : 1;
    }

    /** The emote or pose clip covering tick {@code t}, with its seconds; null for none. */
    public static Showing clipAt(Actor actor, double t, Lengths lengths) {
        List<Clip> clips = new ArrayList<>();
        for (Clip c : Sampler.ordered(actor.clips, k -> k.t)) {
            if (isPoseClip(c)) clips.add(c);
        }
        for (int i = 0; i < clips.size(); i++) {
            Clip c = clips.get(i);
            if (c.t > t) break;
            double next = i + 1 < clips.size() ? clips.get(i + 1).t : Double.POSITIVE_INFINITY;
            Length own = lengthOf(c, lengths);
            boolean loop = c.loop != null ? c.loop : own != null && own.loop();
            double speed = speedOf(c);
            double end = next;
            if (c.length != null && c.length > 0) {
                end = Math.min(next, c.t + c.length);
            } else if (!loop) {
                double seconds = own == null ? 0 : own.seconds();
                end = Math.min(next, c.t + Math.round(seconds / Math.max(0.05, speed) * 20));
            }
            if (t >= c.t && t < end) {
                double into = (t - c.t) / 20.0 * speed;
                double len = own == null ? 0 : own.seconds();
                if (len > 0) into = loop ? into % len : Math.min(into, len);
                String emote = "emote".equals(c.kind) ? c.id : null;
                return new Showing(c, emote, into, speed, loop, c.t);
            }
        }
        return null;
    }

    private static Length lengthOf(Clip c, Lengths lengths) {
        if ("pose".equals(c.kind)) {
            return c.pose == null ? null : new Length(c.pose.length, c.pose.loop);
        }
        return c.id == null ? null : lengths.emote(c.id);
    }

    /** The emote a figure rests in when it stands with no clip: its base loop, else its stance's, else null. */
    public static String restEmote(Actor actor) {
        if (actor.base != null && !actor.base.isBlank()) return actor.base;
        return Gait.stanceEmote(actor.stance);
    }

    /** What a figure shows at {@code t}: its clip, else its gait or rest, else nothing (null). */
    public static Showing figureAt(Actor actor, double t, Lengths lengths) {
        Showing clip = clipAt(actor, t, lengths);
        if (clip != null) return clip;
        boolean gait = !"none".equals(actor.gait);
        double speed = gait ? Sampler.pathSpeed(actor.path, t, actor.smooth) : 0;
        String rest = restEmote(actor);
        String emote;
        double seconds;
        if (gait && speed >= Gait.WALK) {
            emote = Gait.emoteFor(speed);
            seconds = Sampler.strideSeconds(actor, t);
        } else if (rest != null) {
            emote = rest;
            seconds = t / 20.0;
        } else if (gait) {
            emote = Gait.IDLE_EMOTE;
            seconds = t / 20.0;
        } else {
            return null;
        }
        Length own = lengths.emote(emote);
        double len = own == null ? 0 : own.seconds();
        if (len > 0) seconds = seconds % len;
        return new Showing(null, emote, seconds, 1, true, 0);
    }

    /** The default length of a timed clip kind, in ticks; -1 for "until the next of its kind". */
    public static int defaultLength(String kind) {
        if (kind == null) return 1;
        return switch (kind) {
            case "animation", "state" -> 40;
            case "swing", "hurt" -> 10;
            case "hold", "ride", "name", "glow" -> -1;
            default -> 1;
        };
    }

    /**
     * The clip of {@code kind} in force at {@code t}: the latest one started at
     * or before it (for {@code hold}, of {@code hand}) that has not run out.
     * Null for none.
     */
    public static Clip latestOf(Actor actor, String kind, String hand, double t) {
        Clip found = null;
        for (Clip c : Sampler.ordered(actor.clips, k -> k.t)) {
            if (c.t > t) break;
            if (!kind.equals(c.kind)) continue;
            if (hand != null && !hand.equals(c.hand == null ? "main" : c.hand)) continue;
            found = c;
        }
        if (found == null) return null;
        int length = found.length != null && found.length > 0 ? found.length : defaultLength(kind);
        if (length > 0 && t >= found.t + length) return null;
        return found;
    }

    /** The animation or state clip playing at {@code t} (each lasts its own length, 40 ticks by default). */
    public static Clip animationAt(Actor actor, double t) {
        Clip found = null;
        for (Clip c : Sampler.ordered(actor.clips, k -> k.t)) {
            if (c.t > t) break;
            if (!"animation".equals(c.kind) && !"state".equals(c.kind)) continue;
            int length = c.length != null && c.length > 0 ? c.length : 40;
            if (t < c.t + length) found = c;
        }
        return found;
    }

    /** The name over an actor's head at {@code t}: a name clip's text, else its own name tag. */
    public static String nameAt(Actor actor, double t) {
        Clip c = latestOf(actor, "name", null, t);
        if (c != null) return c.text == null || c.text.isEmpty() ? null : c.text;
        return actor.nameTag == null || actor.nameTag.isEmpty() ? null : actor.nameTag;
    }

    /**
     * Where a rider sits: its vehicle's pose plus the seat, turned with the
     * vehicle. {@code seat} is blocks (x right, y up, z forward); null takes
     * the default seat half a block up.
     */
    public static Sampler.Pose seatPose(Sampler.Pose vehicle, double[] seat, double scale) {
        double[] s = seat != null && seat.length >= 3 ? seat : new double[]{0, 0.5, 0};
        double k = scale > 0 ? scale : 1;
        double y = vehicle.yaw() * Math.PI / 180;
        double rx = -Math.cos(y);
        double rz = -Math.sin(y);
        double fx = -Math.sin(y);
        double fz = Math.cos(y);
        double[] p = vehicle.pos();
        return new Sampler.Pose(new double[]{
                p[0] + (s[0] * rx + s[2] * fx) * k,
                p[1] + s[1] * k,
                p[2] + (s[0] * rz + s[2] * fz) * k,
        }, vehicle.yaw(), 0);
    }
}

package ai.resourcepack.addons.cutscenes.play;

/**
 * The numbers the editor and the addon must agree on that a type cannot say:
 * Studio's {@code lib/cutscene/types.ts} holds the same values, and
 * {@code npm run verify:cutscene} reads these out of this file. Change one,
 * change the other.
 */
public final class Gait {
    private Gait() {
    }

    /** Below this (blocks a second) a figure idles. */
    public static final double WALK = 0.4;
    /** Below this it walks. */
    public static final double RUN = 3.2;
    /** Below this it runs; at or above it sprints. */
    public static final double SPRINT = 5.0;

    /** The path speed each cycle is drawn for, blocks a second: with strideMatch a cycle plays at speed / this. */
    public static final double NOMINAL_WALK = 1.4;
    public static final double NOMINAL_RUN = 4.0;
    public static final double NOMINAL_SPRINT = 5.6;
    /** The bounds a stride-matched cycle's speed is clamped to. */
    public static final double STRIDE_MIN = 0.5;
    public static final double STRIDE_MAX = 2;

    public static final String SIT_EMOTE = "cutscenes_sit";
    public static final String SNEAK_EMOTE = "cutscenes_sneak";
    public static final String SLEEP_EMOTE = "cutscenes_sleep";

    public static final String IDLE_EMOTE = "cutscenes_idle";
    public static final String WALK_EMOTE = "cutscenes_walk";
    public static final String RUN_EMOTE = "cutscenes_run";
    public static final String SPRINT_EMOTE = "cutscenes_sprint";

    /** Where a camera looks on an actor when nothing says, blocks above the feet. */
    public static final double DEFAULT_LOOK_HEIGHT = 1.6;

    /** A clip's ease-in when nothing says, ticks. */
    public static final int DEFAULT_BLEND = 4;

    /** The scene format this addon reads and writes. */
    public static final int SCENE_FORMAT = 1;

    /** The gait emote for a horizontal speed in blocks a second. */
    public static String emoteFor(double speed) {
        if (speed < WALK) return IDLE_EMOTE;
        if (speed < RUN) return WALK_EMOTE;
        if (speed < SPRINT) return RUN_EMOTE;
        return SPRINT_EMOTE;
    }

    /**
     * How fast to play a gait cycle at this speed, for an actor with
     * strideMatch: the speed over the cycle's nominal, clamped. 1 for idle.
     */
    public static double strideRate(double speed) {
        double nominal;
        if (speed < WALK) return 1;
        else if (speed < RUN) nominal = NOMINAL_WALK;
        else if (speed < SPRINT) nominal = NOMINAL_RUN;
        else nominal = NOMINAL_SPRINT;
        return Math.max(STRIDE_MIN, Math.min(STRIDE_MAX, speed / nominal));
    }

    /** The emote a figure rests in for a stance, or null for standing (the gait's idle). */
    public static String stanceEmote(String stance) {
        if (stance == null) return null;
        return switch (stance) {
            case "sit" -> SIT_EMOTE;
            case "sneak" -> SNEAK_EMOTE;
            case "sleep" -> SLEEP_EMOTE;
            default -> null;
        };
    }
}

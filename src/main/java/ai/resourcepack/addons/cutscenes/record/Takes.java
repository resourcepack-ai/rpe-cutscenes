package ai.resourcepack.addons.cutscenes.record;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;

import java.util.ArrayList;
import java.util.List;

/** What a take is made of, and how it becomes keys. Pure: no Bukkit. */
final class Takes {
    /** How far off a straight line a sample may be and still be dropped, blocks and degrees. */
    private static final double KEEP_POS = 0.06;
    private static final double KEEP_ANGLE = 3;

    private Takes() {
    }

    /** One tick of a take: where the player was, which way they looked, whether they crouched, what they held. */
    record Sample(int t, double x, double y, double z, float yaw, float pitch, boolean sneaking, String held) {
    }

    /** The old keys before and after the take, the take's in between. */
    static List<SceneWire.Key> splice(List<SceneWire.Key> old, List<SceneWire.Key> take, int start, int end) {
        List<SceneWire.Key> out = new ArrayList<>();
        if (old != null) {
            for (SceneWire.Key k : old) {
                if (k != null && (k.t < start || k.t > end)) out.add(k);
            }
        }
        out.addAll(take);
        out.sort((a, b) -> Integer.compare(a.t, b.t));
        return out;
    }

    /**
     * Thins a take to the keys that matter: a sample is dropped when the line
     * from the last kept key to the next sample passes within a few
     * hundredths of a block and a few degrees of it. Every key eases linearly,
     * so what is left plays back as it was acted.
     */
    static List<SceneWire.Key> thin(List<Sample> samples, int[] origin) {
        List<SceneWire.Key> out = new ArrayList<>();
        int last = 0;
        out.add(key(samples.get(0), origin));
        for (int i = 1; i < samples.size() - 1; i++) {
            Sample a = samples.get(last);
            Sample b = samples.get(i);
            Sample c = samples.get(i + 1);
            double f = (double) (b.t() - a.t()) / Math.max(1, c.t() - a.t());
            double dx = a.x() + (c.x() - a.x()) * f - b.x();
            double dy = a.y() + (c.y() - a.y()) * f - b.y();
            double dz = a.z() + (c.z() - a.z()) * f - b.z();
            double yaw = Math.abs(wrap(a.yaw() + wrap(c.yaw() - a.yaw()) * f - b.yaw()));
            double pitch = Math.abs(a.pitch() + (c.pitch() - a.pitch()) * f - b.pitch());
            boolean off = dx * dx + dy * dy + dz * dz > KEEP_POS * KEEP_POS || yaw > KEEP_ANGLE || pitch > KEEP_ANGLE;
            // Never more than a second without a key, so a slow turn is not smeared.
            if (off || b.t() - a.t() >= 20) {
                out.add(key(b, origin));
                last = i;
            }
        }
        out.add(key(samples.get(samples.size() - 1), origin));
        return out;
    }

    private static SceneWire.Key key(Sample s, int[] o) {
        SceneWire.Key k = new SceneWire.Key();
        k.t = s.t();
        k.pos = new double[]{round(s.x() - o[0]), round(s.y() - o[1]), round(s.z() - o[2])};
        k.yaw = Math.round(s.yaw() * 10) / 10f;
        k.pitch = Math.round(s.pitch() * 10) / 10f;
        k.ease = "linear";
        return k;
    }

    private static double round(double v) {
        return Math.round(v * 1000) / 1000.0;
    }

    private static double wrap(double d) {
        double w = d % 360;
        if (w >= 180) w -= 360;
        if (w < -180) w += 360;
        return w;
    }

}

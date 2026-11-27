package ai.resourcepack.addons.cutscenes.play;

import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Random;

/**
 * The pieces an {@code explosion} event throws: block displays of the blocks
 * it broke, shown to the viewers only, flying out from the blast and falling,
 * tumbling as they go, gone after their time. Moved every tick by teleport
 * with a one-tick glide, so the client draws the arc smoothly; no physics, no
 * collisions, nothing that touches the world.
 */
final class Debris {
    /** Blocks a tick squared: Minecraft's own gravity on a falling block, near enough. */
    private static final double GRAVITY = 0.04;
    private static final double DRAG = 0.98;

    private static final class Piece {
        final BlockDisplay display;
        double x, y, z, vx, vy, vz;
        float spin, spinSpeed;
        final float size;
        final Vector3f axis;
        final int until;

        Piece(BlockDisplay display, double x, double y, double z, float size, Vector3f axis, int until) {
            this.display = display;
            this.size = size;
            this.x = x;
            this.y = y;
            this.z = z;
            this.axis = axis;
            this.until = until;
        }
    }

    private final List<Piece> pieces = new ArrayList<>();
    private final Random random = new Random();

    /**
     * Throws up to {@code max} of {@code blocks} away from {@code centre}. Each
     * piece is the block's own look, shrunk a little so neighbours do not overlap.
     */
    void burst(Plugin plugin, Location centre, List<Block> blocks, List<Player> viewers, int max, int life, int now) {
        List<Block> pick = new ArrayList<>(blocks);
        java.util.Collections.shuffle(pick, random);
        int n = Math.min(max, pick.size());
        for (int i = 0; i < n; i++) {
            Block b = pick.get(i);
            BlockData data = b.getBlockData();
            Location at = b.getLocation().add(0.5, 0.5, 0.5);
            float size = 0.55f + random.nextFloat() * 0.3f;
            BlockDisplay d = at.getWorld().spawn(at, BlockDisplay.class, e -> {
                e.setPersistent(false);
                e.addScoreboardTag(Stage.TAG);
                e.setVisibleByDefault(false);
                e.setBlock(data);
                e.setBrightness(new Display.Brightness(15, 15));
                e.setTransformation(new Transformation(new Vector3f(-size / 2, -size / 2, -size / 2),
                        new AxisAngle4f(), new Vector3f(size, size, size), new AxisAngle4f()));
                Stage.glide(e, 1);
            });
            for (Player p : viewers) p.showEntity(plugin, d);
            Vector3f axis = new Vector3f(random.nextFloat() - 0.5f, random.nextFloat() - 0.5f, random.nextFloat() - 0.5f);
            if (axis.lengthSquared() < 1e-4) axis.set(0, 1, 0);
            axis.normalize();
            Piece p = new Piece(d, at.getX(), at.getY(), at.getZ(), size, axis, now + life + random.nextInt(Math.max(1, life / 3)));
            double dx = at.getX() - centre.getX();
            double dy = at.getY() - centre.getY();
            double dz = at.getZ() - centre.getZ();
            double len = Math.max(0.3, Math.sqrt(dx * dx + dy * dy + dz * dz));
            double push = 0.35 + random.nextDouble() * 0.45;
            p.vx = dx / len * push + (random.nextDouble() - 0.5) * 0.15;
            p.vy = Math.max(0.15, dy / len * push) + 0.25 + random.nextDouble() * 0.3;
            p.vz = dz / len * push + (random.nextDouble() - 0.5) * 0.15;
            p.spinSpeed = (random.nextFloat() - 0.5f) * 0.6f;
            pieces.add(p);
        }
    }

    /** One tick of flight; pieces past their time go. */
    void tick(int now) {
        for (Iterator<Piece> it = pieces.iterator(); it.hasNext(); ) {
            Piece p = it.next();
            if (now >= p.until || !p.display.isValid()) {
                p.display.remove();
                it.remove();
                continue;
            }
            p.vy -= GRAVITY;
            p.vx *= DRAG;
            p.vy *= DRAG;
            p.vz *= DRAG;
            p.x += p.vx;
            p.y += p.vy;
            p.z += p.vz;
            p.spin += p.spinSpeed;
            Location to = p.display.getLocation();
            to.setX(p.x);
            to.setY(p.y);
            to.setZ(p.z);
            Stage.move(p.display, to);
            // Turned about its own middle: the block model's corner is at the origin, so the
            // translation is the middle turned the same way, backwards.
            Quaternionf q = new Quaternionf(new AxisAngle4f(p.spin, p.axis.x, p.axis.y, p.axis.z));
            float h = p.size / 2;
            Vector3f middle = new Vector3f(h, h, h).rotate(q).negate();
            p.display.setTransformation(new Transformation(middle, q, new Vector3f(p.size, p.size, p.size), new Quaternionf()));
            p.display.setInterpolationDelay(0);
            p.display.setInterpolationDuration(1);
        }
    }

    void clear() {
        for (Piece p : pieces) p.display.remove();
        pieces.clear();
    }
}

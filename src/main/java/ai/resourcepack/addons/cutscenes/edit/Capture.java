package ai.resourcepack.addons.cutscenes.edit;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.play.Stage;
import ai.resourcepack.addons.cutscenes.util.Looks;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.Placement;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.Chunk;
import org.bukkit.ChunkSnapshot;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.BlockState;
import org.bukkit.block.Sign;
import org.bukkit.block.Skull;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.sign.Side;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.BlockDisplay;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Painting;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.profile.PlayerProfile;

import java.io.ByteArrayOutputStream;
import java.lang.reflect.Method;
import java.net.URL;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Captures an area as the editor's {@link SceneWire.Snapshot}: every block, the
 * biomes, what signs say and heads wear, and what stands there that is not a
 * block.
 *
 * <p>Two halves. Reading the world happens on the thread that owns each chunk
 * ({@link Tasks#at}: the main thread, or on Folia the chunk's region), a few
 * chunks a tick so a big area costs no single tick much, and keeps only plain
 * values: a {@link ChunkSnapshot} and records. Turning that into the wire
 * (the palette, the run-length blocks, the biome cells) happens off every
 * server thread.
 */
public final class Capture {
    private Capture() {
    }

    /** How many chunks are read in one tick. */
    private static final int CHUNKS_PER_TICK = 6;

    private record Chunked(int cx, int cz, ChunkSnapshot snapshot, List<SceneWire.BlockEntity> blockEntities,
                           List<SceneWire.Scenery> scenery) {
    }

    /** Captures {@code min}..{@code max} (world block coordinates, corners included) and completes off the main thread. */
    public static CompletableFuture<SceneWire.Snapshot> area(CutscenesPlugin plugin, World world, int[] min, int[] max) {
        List<CompletableFuture<Chunked>> parts = new ArrayList<>();
        int n = 0;
        for (int cx = min[0] >> 4; cx <= max[0] >> 4; cx++) {
            for (int cz = min[2] >> 4; cz <= max[2] >> 4; cz++) {
                int x = cx;
                int z = cz;
                CompletableFuture<Chunked> part = new CompletableFuture<>();
                Location at = new Location(world, (x << 4) + 8, 0, (z << 4) + 8);
                long delay = 1 + n / CHUNKS_PER_TICK;
                Tasks.atLater(plugin, at, () -> {
                    try {
                        part.complete(readChunk(plugin, world, x, z, min, max));
                    } catch (Throwable t) {
                        part.completeExceptionally(t);
                    }
                }, delay);
                parts.add(part);
                n++;
            }
        }
        // Models standing in the area, asked once of the engine from the area's middle.
        CompletableFuture<List<SceneWire.Scenery>> models = new CompletableFuture<>();
        Location centre = new Location(world, (min[0] + max[0] + 1) / 2.0, (min[1] + max[1] + 1) / 2.0, (min[2] + max[2] + 1) / 2.0);
        Tasks.at(plugin, centre, () -> {
            try {
                models.complete(placedModels(plugin, centre, min, max));
            } catch (Throwable t) {
                models.complete(List.of());
            }
        });
        int dayTime = (int) (world.getTime() % 24000L);
        CompletableFuture<Void> all = CompletableFuture.allOf(parts.toArray(CompletableFuture[]::new));
        return all.thenCombine(models, (v, placed) -> placed).thenApplyAsync(placed -> {
            List<Chunked> read = new ArrayList<>();
            for (CompletableFuture<Chunked> p : parts) read.add(p.join());
            return encode(read, placed, min, max, dayTime);
        }, task -> Tasks.async(plugin, task));
    }

    private static Chunked readChunk(CutscenesPlugin plugin, World world, int cx, int cz, int[] min, int[] max) {
        Chunk chunk = world.getChunkAt(cx, cz);
        ChunkSnapshot snapshot = chunk.getChunkSnapshot(false, true, false);
        List<SceneWire.BlockEntity> blockEntities = new ArrayList<>();
        for (BlockState state : chunk.getTileEntities()) {
            int x = state.getX();
            int y = state.getY();
            int z = state.getZ();
            if (!inside(x, y, z, min, max)) continue;
            SceneWire.BlockEntity be = blockEntity(state);
            if (be == null) continue;
            be.pos = new int[]{x - min[0], y - min[1], z - min[2]};
            blockEntities.add(be);
        }
        List<SceneWire.Scenery> scenery = new ArrayList<>();
        for (Entity entity : chunk.getEntities()) {
            Location l = entity.getLocation();
            if (!inside(l.getX(), l.getY(), l.getZ(), min, max)) continue;
            if (entity instanceof Player || Stage.isOurs(entity)) continue;
            if (plugin.engine().models().isModel(entity)) continue; // a part of a model, captured whole below
            SceneWire.Scenery s = scenery(entity);
            if (s == null) continue;
            s.pos = new double[]{l.getX() - min[0], l.getY() - min[1], l.getZ() - min[2]};
            s.yaw = l.getYaw();
            s.pitch = l.getPitch();
            scenery.add(s);
        }
        return new Chunked(cx, cz, snapshot, blockEntities, scenery);
    }

    private static boolean inside(double x, double y, double z, int[] min, int[] max) {
        return x >= min[0] && x < max[0] + 1 && y >= min[1] && y < max[1] + 1 && z >= min[2] && z < max[2] + 1;
    }

    private static SceneWire.BlockEntity blockEntity(BlockState state) {
        SceneWire.BlockEntity be = new SceneWire.BlockEntity();
        if (state instanceof Sign sign) {
            List<String> lines = new ArrayList<>();
            for (String line : sign.getSide(Side.FRONT).getLines()) lines.add(ChatColor.stripColor(line));
            be.lines = lines;
            return be;
        }
        if (state instanceof Skull skull) {
            PlayerProfile profile = skull.getOwnerProfile();
            URL skin = profile == null ? null : profile.getTextures().getSkin();
            if (skin == null) return null;
            be.owner = skin.toString();
            return be;
        }
        String type = state.getType().name();
        if (type.contains("DECORATED_POT") || type.endsWith("SHELF")) {
            // Pots and shelves, by reflection: the pot's inventory arrived in a
            // later API than this compiles against, and the shelf later still.
            ItemStack shown = shownItem(state);
            if (shown == null) return null;
            be.item = shown.getType().getKey().toString();
            return be;
        }
        return null;
    }

    private static ItemStack shownItem(BlockState state) {
        try {
            Method inv = state.getClass().getMethod("getInventory");
            Object inventory = inv.invoke(state);
            if (inventory == null) return null;
            try {
                Object one = inventory.getClass().getMethod("getItem").invoke(inventory);
                if (one instanceof ItemStack s && !s.getType().isAir()) return s;
            } catch (NoSuchMethodException ignored) {
                // A shelf: several slots.
            }
            if (inventory instanceof org.bukkit.inventory.Inventory i) {
                for (ItemStack s : i.getContents()) {
                    if (s != null && !s.getType().isAir()) return s;
                }
            }
        } catch (ReflectiveOperationException | RuntimeException ignored) {
            // Not a container on this server version.
        }
        return null;
    }

    private static SceneWire.Scenery scenery(Entity entity) {
        SceneWire.Scenery s = new SceneWire.Scenery();
        if (entity instanceof ItemFrame frame) {
            s.kind = "item_frame";
            s.item = Looks.of(frame.getItem());
            s.facing = frame.getFacing().name().toLowerCase(Locale.ROOT);
            return s;
        }
        if (entity instanceof ArmorStand stand) {
            if (stand.isMarker() && stand.isInvisible()) return null;
            s.kind = "armor_stand";
            s.item = stand.getEquipment() == null ? null : Looks.of(stand.getEquipment().getHelmet());
            return s;
        }
        if (entity instanceof Painting painting) {
            s.kind = "painting";
            try {
                s.ref = painting.getArt().getKey().toString();
            } catch (RuntimeException e) {
                s.ref = painting.getArt().toString().toLowerCase(Locale.ROOT);
            }
            s.facing = painting.getFacing().name().toLowerCase(Locale.ROOT);
            return s;
        }
        if (entity instanceof ItemDisplay display) {
            s.kind = "item_display";
            s.item = Looks.of(display.getItemStack());
            if (s.item == null) return null;
            s.scale = scale(display);
            return s;
        }
        if (entity instanceof BlockDisplay display) {
            s.kind = "block_display";
            s.ref = display.getBlock().getAsString();
            s.scale = scale(display);
            return s;
        }
        return null;
    }

    private static Double scale(Display display) {
        float k = display.getTransformation().getScale().x();
        return Math.abs(k - 1f) < 1e-4 ? null : (double) k;
    }

    private static List<SceneWire.Scenery> placedModels(CutscenesPlugin plugin, Location centre, int[] min, int[] max) {
        double radius = Math.sqrt(Math.pow(max[0] - min[0] + 1, 2) + Math.pow(max[1] - min[1] + 1, 2)
                + Math.pow(max[2] - min[2] + 1, 2)) / 2 + 1;
        List<SceneWire.Scenery> out = new ArrayList<>();
        for (Placement p : plugin.engine().models().near(centre, radius)) {
            Location l = p.location();
            if (l == null || !inside(l.getX(), l.getY(), l.getZ(), min, max)) continue;
            SceneWire.Scenery s = new SceneWire.Scenery();
            s.kind = "model";
            s.ref = p.modelId();
            s.pos = new double[]{l.getX() - min[0], l.getY() - min[1], l.getZ() - min[2]};
            s.yaw = l.getYaw();
            out.add(s);
        }
        return out;
    }

    // ------------------------------------------------------------------ off the server's threads

    private static SceneWire.Snapshot encode(List<Chunked> read, List<SceneWire.Scenery> placed, int[] min, int[] max, int dayTime) {
        int sx = max[0] - min[0] + 1;
        int sy = max[1] - min[1] + 1;
        int sz = max[2] - min[2] + 1;
        Map<Long, ChunkSnapshot> chunks = new HashMap<>();
        List<SceneWire.BlockEntity> blockEntities = new ArrayList<>();
        List<SceneWire.Scenery> scenery = new ArrayList<>(placed);
        for (Chunked c : read) {
            chunks.put(key(c.cx(), c.cz()), c.snapshot());
            blockEntities.addAll(c.blockEntities());
            scenery.addAll(c.scenery());
        }
        Map<BlockData, Integer> byData = new HashMap<>();
        Map<String, Integer> byString = new LinkedHashMap<>();
        List<String> palette = new ArrayList<>();
        palette.add("minecraft:air");
        byString.put("minecraft:air", 0);
        Rle rle = new Rle();
        for (int y = 0; y < sy; y++) {
            int wy = min[1] + y;
            for (int z = 0; z < sz; z++) {
                int wz = min[2] + z;
                for (int x = 0; x < sx; x++) {
                    int wx = min[0] + x;
                    ChunkSnapshot c = chunks.get(key(wx >> 4, wz >> 4));
                    if (c == null || c.getBlockType(wx & 15, wy, wz & 15).isAir()) {
                        rle.add(0);
                        continue;
                    }
                    BlockData data = c.getBlockData(wx & 15, wy, wz & 15);
                    Integer index = byData.get(data);
                    if (index == null) {
                        String s = data.getAsString();
                        index = byString.get(s);
                        if (index == null) {
                            index = palette.size();
                            palette.add(s);
                            byString.put(s, index);
                        }
                        byData.put(data, index);
                    }
                    rle.add(index);
                }
            }
        }
        // Biomes: one byte per 4x4x4 cell, same order, cells of the area rounded up.
        int cx = (sx + 3) / 4;
        int cy = (sy + 3) / 4;
        int cz = (sz + 3) / 4;
        Map<String, Integer> biomeIndex = new LinkedHashMap<>();
        List<String> biomes = new ArrayList<>();
        ByteArrayOutputStream cells = new ByteArrayOutputStream(cx * cy * cz);
        for (int y = 0; y < cy; y++) {
            for (int z = 0; z < cz; z++) {
                for (int x = 0; x < cx; x++) {
                    int wx = min[0] + Math.min(sx - 1, x * 4 + 2);
                    int wy = min[1] + Math.min(sy - 1, y * 4 + 2);
                    int wz = min[2] + Math.min(sz - 1, z * 4 + 2);
                    ChunkSnapshot c = chunks.get(key(wx >> 4, wz >> 4));
                    String biome = "minecraft:plains";
                    if (c != null) {
                        try {
                            biome = c.getBiome(wx & 15, wy, wz & 15).getKey().toString();
                        } catch (RuntimeException ignored) {
                            // A custom biome with no key: plains is as good a guess as any.
                        }
                    }
                    Integer index = biomeIndex.get(biome);
                    if (index == null) {
                        index = Math.min(255, biomes.size());
                        if (biomes.size() < 256) {
                            biomes.add(biome);
                            biomeIndex.put(biome, index);
                        }
                    }
                    cells.write(index);
                }
            }
        }
        SceneWire.Snapshot snap = new SceneWire.Snapshot();
        snap.format = 1;
        snap.size = new int[]{sx, sy, sz};
        snap.origin = min.clone();
        snap.palette = palette;
        snap.blocks = Base64.getEncoder().encodeToString(rle.finish());
        snap.biomes = biomes;
        snap.biomeCells = Base64.getEncoder().encodeToString(cells.toByteArray());
        snap.blockEntities = blockEntities;
        snap.scenery = scenery;
        snap.minecraftVersion = minecraftVersion();
        snap.dayTime = dayTime;
        return snap;
    }

    private static long key(int cx, int cz) {
        return ((long) cx << 32) ^ (cz & 0xFFFFFFFFL);
    }

    /** "1.21.4", from Bukkit's "1.21.4-R0.1-SNAPSHOT" (or Paper 26's "26.1.2.build.74-..."). */
    public static String minecraftVersion() {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(\\d+\\.\\d+(?:\\.\\d+)?)").matcher(Bukkit.getBukkitVersion());
        return m.find() ? m.group(1) : Bukkit.getBukkitVersion();
    }
}

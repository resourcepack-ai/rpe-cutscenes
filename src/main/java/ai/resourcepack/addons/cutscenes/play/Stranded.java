package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Messages;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

/**
 * What a viewer was before a scene took them: where they stood, their game
 * mode, flight, health, food, effects and held slot.
 *
 * <p>Written to {@code stranded/<uuid>.json} <strong>before anything about
 * them changes</strong>, and deleted only once they are put back. So a server
 * that crashes mid-scene leaves the file, and the viewer is put back the next
 * time they join rather than waking up as a spectator somewhere in the scene.
 */
public final class Stranded {
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    /** A viewer as they were. */
    public static final class State {
        public String world;
        public double x;
        public double y;
        public double z;
        public float yaw;
        public float pitch;
        public String gameMode;
        public boolean allowFlight;
        public boolean flying;
        public double health;
        public int food;
        public float saturation;
        public int heldSlot;
        public int fireTicks;
        public float fallDistance;
        public List<Effect> effects = new ArrayList<>();
        public String scene;
    }

    public static final class Effect {
        public String type;
        public int duration;
        public int amplifier;
        public boolean ambient;
        public boolean particles;
        public boolean icon;
    }

    private final Path folder;
    private final Logger log;

    public Stranded(Path folder, Logger log) {
        this.folder = folder;
        this.log = log;
    }

    /** Takes and writes a viewer's state. Throws if it could not be written: then nothing may change. */
    public State save(Player p, String scene) throws IOException {
        State s = new State();
        Location l = p.getLocation();
        s.world = l.getWorld() == null ? null : l.getWorld().getName();
        s.x = l.getX();
        s.y = l.getY();
        s.z = l.getZ();
        s.yaw = l.getYaw();
        s.pitch = l.getPitch();
        s.gameMode = p.getGameMode().name();
        s.allowFlight = p.getAllowFlight();
        s.flying = p.isFlying();
        s.health = p.getHealth();
        s.food = p.getFoodLevel();
        s.saturation = p.getSaturation();
        s.heldSlot = p.getInventory().getHeldItemSlot();
        s.fireTicks = p.getFireTicks();
        s.fallDistance = p.getFallDistance();
        for (PotionEffect e : p.getActivePotionEffects()) {
            Effect f = new Effect();
            f.type = e.getType().getKey().toString();
            f.duration = e.getDuration();
            f.amplifier = e.getAmplifier();
            f.ambient = e.isAmbient();
            f.particles = e.hasParticles();
            f.icon = e.hasIcon();
            s.effects.add(f);
        }
        s.scene = scene;
        Files.createDirectories(folder);
        Path file = file(p.getUniqueId());
        Path part = folder.resolve(p.getUniqueId() + ".json.part");
        Files.writeString(part, GSON.toJson(s), StandardCharsets.UTF_8);
        Files.move(part, file, StandardCopyOption.REPLACE_EXISTING);
        return s;
    }

    private Path file(UUID id) {
        return folder.resolve(id + ".json");
    }

    public State read(UUID id) {
        Path file = file(id);
        if (!Files.isRegularFile(file)) return null;
        try {
            return GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), State.class);
        } catch (IOException | RuntimeException e) {
            log.warning(Messages.console("file-not-read", "file", file.getFileName(), "error", e.getMessage()));
            return null;
        }
    }

    public void forget(UUID id) {
        try {
            Files.deleteIfExists(file(id));
        } catch (IOException e) {
            log.warning(Messages.console("stranded-not-deleted", "scene", id, "error", e.getMessage()));
        }
    }

    /** Where a state stood, or null when its world is gone. */
    public static Location location(State s) {
        World w = s.world == null ? null : Bukkit.getWorld(s.world);
        return w == null ? null : new Location(w, s.x, s.y, s.z, s.yaw, s.pitch);
    }

    /**
     * Puts a player back as the state says, except where they stand (the caller
     * moves them: back to {@link #location}, or wherever the scene left them).
     */
    public static void restore(Player p, State s) {
        if (p.getSpectatorTarget() != null) p.setSpectatorTarget(null);
        GameMode mode;
        try {
            mode = GameMode.valueOf(s.gameMode);
        } catch (RuntimeException e) {
            mode = Bukkit.getDefaultGameMode();
        }
        p.setGameMode(mode);
        p.setAllowFlight(s.allowFlight || mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR);
        if (p.getAllowFlight()) p.setFlying(s.flying);
        double max = maxHealth(p);
        if (s.health > 0) p.setHealth(Math.min(max, s.health));
        p.setFoodLevel(s.food);
        p.setSaturation(s.saturation);
        if (s.heldSlot >= 0 && s.heldSlot <= 8) p.getInventory().setHeldItemSlot(s.heldSlot);
        p.setFireTicks(s.fireTicks);
        p.setFallDistance(0);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        for (Effect f : s.effects) {
            NamespacedKey key = NamespacedKey.fromString(f.type);
            PotionEffectType type = key == null ? null : Registry.EFFECT.get(key);
            if (type != null) p.addPotionEffect(new PotionEffect(type, f.duration, f.amplifier, f.ambient, f.particles, f.icon));
        }
    }

    private static double maxHealth(Player p) {
        try {
            AttributeInstance a = p.getAttribute(Attribute.MAX_HEALTH);
            return a == null ? 20 : a.getValue();
        } catch (Throwable t) {
            return 20;
        }
    }
}

package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.edit.CatalogueBuilder;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.engine.api.Puppets;
import org.bukkit.Bukkit;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;

import java.net.URL;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The skins a scene's NPCs wear, turned into RP Engine puppet skin keys.
 *
 * <p>A puppet's skin is baked into the rigs pack, so a new one only shows
 * after {@link Puppets#bake()}, which sends every holder the rigs pack again
 * (a resource reload on their screen). So skins are registered when a scene is
 * loaded or saved, never as it plays, and the bake waits until no scene is
 * playing: a reload in the middle of a cutscene is the one thing worse than a
 * Steve.
 *
 * <p>An NPC named by a Minecraft username is looked up through Bukkit's
 * profile API and its skin fetched from Mojang, off the main thread; one
 * uploaded in the editor is a PNG in the scene file.
 */
public final class Skins {
    private final CutscenesPlugin plugin;
    /** "scene/actor" -> skin key. */
    private final Map<String, String> keys = new ConcurrentHashMap<>();
    /** lower-case username -> skin key, so a name is looked up once per start. */
    private final Map<String, String> byName = new ConcurrentHashMap<>();
    private final Map<String, Boolean> lookingUp = new ConcurrentHashMap<>();
    private volatile boolean bakeWanted;
    private Tasks.Handle bakeTimer;

    public Skins(CutscenesPlugin plugin) {
        this.plugin = plugin;
    }

    private Puppets puppets() {
        return plugin.engine().puppets();
    }

    /** The key an NPC actor wears, or null for the default figure. */
    public String keyFor(SceneWire.Scene scene, SceneWire.Actor actor) {
        return keys.get(scene.id + "/" + actor.id);
    }

    /** Registers every NPC skin a scene names. Main thread. */
    public void prepare(SceneWire.Scene scene) {
        if (!puppets().available() || scene.actors == null) return;
        for (SceneWire.Actor a : scene.actors) {
            // An NPC's skin, and a Viewer's stand-in for when nobody fills its slot.
            boolean wears = a != null && ("npc".equals(a.kind) || ("viewer".equals(a.kind) && "stand_in".equals(a.viewerFallback)));
            if (!wears || a.skin == null) continue;
            String slot = scene.id + "/" + a.id;
            if (a.skin.png != null && !a.skin.png.isBlank()) {
                try {
                    byte[] png = Base64.getDecoder().decode(stripDataUrl(a.skin.png));
                    Optional<String> key = puppets().skin(scene.id + ":" + a.id, png, a.skin.slim);
                    key.ifPresent(k -> remember(slot, k));
                } catch (IllegalArgumentException e) {
                    plugin.getLogger().warning(Messages.console("bad-skin", "scene", scene.id, "actor", a.id));
                }
            } else if (a.skin.player != null && !a.skin.player.isBlank()) {
                String name = a.skin.player.trim();
                String known = byName.get(name.toLowerCase(Locale.ROOT));
                if (known != null) {
                    remember(slot, known);
                } else {
                    lookUp(name, a.skin.slim, slot);
                }
            }
        }
    }

    private static String stripDataUrl(String s) {
        int comma = s.indexOf(',');
        return s.startsWith("data:") && comma > 0 ? s.substring(comma + 1) : s.trim();
    }

    private void lookUp(String name, boolean slimAsked, String slot) {
        if (!name.matches("[A-Za-z0-9_]{1,16}") || lookingUp.putIfAbsent(name.toLowerCase(Locale.ROOT), true) != null) return;
        PlayerProfile profile;
        try {
            profile = Bukkit.createPlayerProfile(name);
        } catch (RuntimeException e) {
            lookingUp.remove(name.toLowerCase(Locale.ROOT));
            return;
        }
        profile.update().whenComplete((updated, error) -> {
            try {
                if (error != null || updated == null) return;
                PlayerTextures textures = updated.getTextures();
                URL url = textures.getSkin();
                if (url == null) return;
                boolean slim = slimAsked || textures.getSkinModel() == PlayerTextures.SkinModel.SLIM;
                byte[] png = CatalogueBuilder.download(url, 64 * 1024);
                if (png == null) return;
                Tasks.global(plugin, () -> puppets().skin(name, png, slim).ifPresent(k -> {
                    byName.put(name.toLowerCase(Locale.ROOT), k);
                    remember(slot, k);
                }));
            } finally {
                lookingUp.remove(name.toLowerCase(Locale.ROOT));
            }
        });
    }

    private void remember(String slot, String key) {
        keys.put(slot, key);
        if (!puppets().ready(key)) wantBake();
    }

    private synchronized void wantBake() {
        bakeWanted = true;
        if (bakeTimer != null) return;
        // Every few seconds until no scene is playing; registrations that arrive
        // meanwhile ride the same bake.
        bakeTimer = Tasks.globalTimer(plugin, this::tryBake, 60L, 100L);
    }

    private synchronized void tryBake() {
        if (!bakeWanted) {
            stopTimer();
            return;
        }
        if (!plugin.runs().runs().isEmpty()) return;
        bakeWanted = false;
        stopTimer();
        plugin.getLogger().info(Messages.console("baking-skins"));
        puppets().bake();
    }

    private void stopTimer() {
        if (bakeTimer != null) {
            bakeTimer.cancel();
            bakeTimer = null;
        }
    }

    public void shutdown() {
        stopTimer();
    }
}

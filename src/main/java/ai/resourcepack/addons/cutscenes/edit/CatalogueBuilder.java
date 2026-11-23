package ai.resourcepack.addons.cutscenes.edit;

import ai.resourcepack.addons.cutscenes.CutscenesPlugin;
import ai.resourcepack.addons.cutscenes.play.EmoteFiles;
import ai.resourcepack.addons.cutscenes.util.Looks;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import ai.resourcepack.engine.api.DialogInfo;
import ai.resourcepack.engine.api.EmoteInfo;
import ai.resourcepack.engine.api.EntityInfo;
import ai.resourcepack.engine.api.ItemInfo;
import ai.resourcepack.engine.api.ItemOptions;
import ai.resourcepack.engine.api.MobState;
import ai.resourcepack.engine.api.SoundInfo;
import ai.resourcepack.engine.api.TransitionInfo;
import ai.resourcepack.engine.api.VehicleInfo;
import ai.resourcepack.engine.api.VehicleSeat;
import ai.resourcepack.engine.api.VehicleState;
import ai.resourcepack.engine.api.VfxInfo;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.profile.PlayerTextures;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;

/**
 * Every id a scene can name on this server, for the editor's library
 * ({@link SceneWire.Catalogue}). Built from the engine's API on the main
 * thread ({@link #build}), then the online players' skins are fetched off it
 * ({@link #fetchSkins}).
 */
public final class CatalogueBuilder {
    private CatalogueBuilder() {
    }

    /** The most players whose skins are fetched for one catalogue. */
    private static final int MAX_PLAYERS = 32;

    /** The catalogue, and the skin URLs still to fetch for its players. */
    public record Built(SceneWire.Catalogue catalogue, Map<SceneWire.CataloguePlayer, URL> skins) {
    }

    /** Main thread. */
    public static Built build(CutscenesPlugin plugin) {
        RPEnginePlugin engine = plugin.engine();
        SceneWire.Catalogue c = new SceneWire.Catalogue();

        // Emotes, with their keyframes wherever this addon can read them: its
        // own (in its jar) and every content folder's emote files. A Studio
        // push's emotes have none here; the API answers only length and loop.
        Map<String, EmoteFiles.Emote> keyframes = EmoteFiles.all(plugin);
        c.emotes = new ArrayList<>();
        Set<String> emoteIds = new LinkedHashSet<>(engine.emotes().ids());
        for (String id : emoteIds) {
            Optional<EmoteInfo> info = engine.emotes().info(id);
            if (info.isEmpty() || info.get().isGroup()) continue;
            SceneWire.CatalogueEmote e = new SceneWire.CatalogueEmote();
            e.id = id;
            e.name = info.get().name();
            e.length = info.get().length();
            e.loop = info.get().loop();
            EmoteFiles.Emote frames = keyframes.get(id);
            if (frames != null) {
                e.animators = frames.animators();
                e.root = frames.root();
            } else {
                // A Studio push's emote (or anything the files above miss):
                // the engine's own keyframes, since 0.2.92.
                engine.emotes().keyframes(id).ifPresent(k -> {
                    e.animators = wireBones(k.bones());
                    e.root = k.root() == null ? null : wireChannels(k.root());
                });
            }
            c.emotes.add(e);
        }

        c.models = new ArrayList<>();
        for (String id : engine.models().ids()) {
            SceneWire.CatalogueModel m = new SceneWire.CatalogueModel();
            m.id = id;
            m.kind = "model";
            m.look = engine.models().itemFor(id, ItemOptions.defaults()).map(Looks::of).orElse(null);
            m.animations = animations(engine, id, engine.models().animationsOf(id));
            c.models.add(m);
        }
        for (ContentId id : engine.mobs().ids()) {
            Optional<EntityInfo> found = engine.mobs().info(id);
            if (found.isEmpty()) continue;
            EntityInfo info = found.get();
            SceneWire.CatalogueModel m = new SceneWire.CatalogueModel();
            m.id = id.toString();
            m.kind = "mob";
            m.name = info.name().orElse(null);
            String rig = info.model().map(ContentId::toString).orElse(info.carrier().orElse(null));
            m.look = look(engine, info.model(), info.carrier());
            m.scale = (double) info.scale();
            m.turn = (double) info.turn();
            Map<String, String> states = new LinkedHashMap<>();
            Set<String> names = new LinkedHashSet<>();
            for (Map.Entry<MobState, String> s : info.animations().entrySet()) {
                states.put(s.getKey().name().toLowerCase(Locale.ROOT), s.getValue());
                names.add(s.getValue());
            }
            if (rig != null) names.addAll(engine.models().animationsOf(rig));
            m.states = states.isEmpty() ? null : states;
            m.animations = animations(engine, rig, new ArrayList<>(names));
            c.models.add(m);
        }
        for (ContentId id : engine.vehicles().ids()) {
            Optional<VehicleInfo> found = engine.vehicles().info(id);
            if (found.isEmpty()) continue;
            VehicleInfo info = found.get();
            SceneWire.CatalogueModel m = new SceneWire.CatalogueModel();
            m.id = id.toString();
            m.kind = "vehicle";
            m.name = info.name().orElse(null);
            String rig = info.model().map(ContentId::toString).orElse(info.carrier().orElse(null));
            m.look = look(engine, info.model(), info.carrier());
            m.scale = info.scale();
            Set<String> names = new LinkedHashSet<>();
            for (Map.Entry<VehicleState, String> s : info.animations().entrySet()) names.add(s.getValue());
            if (rig != null) names.addAll(engine.models().animationsOf(rig));
            m.animations = animations(engine, rig, new ArrayList<>(names));
            m.seats = new ArrayList<>();
            for (VehicleSeat seat : info.seats()) m.seats.add(new double[]{seat.x(), seat.y(), seat.z()});
            c.models.add(m);
        }

        c.vfx = new ArrayList<>();
        for (ContentId id : engine.vfx().ids()) {
            c.vfx.add(entry(id.toString(), engine.vfx().info(id).map(VfxInfo::name).orElse(null)));
        }
        c.sounds = new ArrayList<>();
        for (ContentId id : engine.sounds().ids()) {
            Optional<SoundInfo> info = engine.sounds().info(id);
            if (info.isEmpty()) continue;
            SceneWire.CatalogueSound s = new SceneWire.CatalogueSound();
            s.id = id.toString();
            s.event = info.get().event();
            s.length = info.get().length();
            c.sounds.add(s);
        }
        c.music = new ArrayList<>();
        for (ContentId id : engine.music().ids()) c.music.add(entry(id.toString(), null));
        c.transitions = new ArrayList<>();
        for (ContentId id : engine.transitions().ids()) {
            Optional<TransitionInfo> info = engine.transitions().info(id);
            if (info.isEmpty()) continue;
            SceneWire.CatalogueTransition t = new SceneWire.CatalogueTransition();
            t.id = id.toString();
            t.name = info.get().name();
            t.inTicks = info.get().inTicks();
            t.holdTicks = info.get().holdTicks();
            t.outTicks = info.get().outTicks();
            c.transitions.add(t);
        }
        c.dialogs = new ArrayList<>();
        for (ContentId id : engine.dialogs().ids()) {
            c.dialogs.add(entry(id.toString(), engine.dialogs().info(id).map(DialogInfo::name).orElse(null)));
        }
        c.huds = new ArrayList<>();
        for (ContentId id : engine.overlays().ids()) {
            if (id.namespace().equals("cutscenes")) continue; // our own letterbox and fade, not for scenes
            c.huds.add(entry(id.toString(), null));
        }
        c.items = new ArrayList<>();
        for (ContentId id : engine.items().ids()) {
            Optional<ItemStack> stack = engine.items().create(id);
            SceneWire.ItemLook look = stack.map(Looks::of).orElse(null);
            if (look == null) continue;
            SceneWire.CatalogueItem item = new SceneWire.CatalogueItem();
            item.id = id.toString();
            item.name = engine.items().info(id).flatMap(ItemInfo::name).orElse(null);
            item.look = look;
            c.items.add(item);
        }

        c.players = new ArrayList<>();
        Map<SceneWire.CataloguePlayer, URL> skins = new LinkedHashMap<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (c.players.size() >= MAX_PLAYERS) break;
            SceneWire.CataloguePlayer cp = new SceneWire.CataloguePlayer();
            cp.name = p.getName();
            cp.uuid = p.getUniqueId().toString();
            try {
                PlayerTextures textures = p.getPlayerProfile().getTextures();
                cp.slim = textures.getSkinModel() == PlayerTextures.SkinModel.SLIM;
                if (textures.getSkin() != null) skins.put(cp, textures.getSkin());
            } catch (RuntimeException ignored) {
                // An offline-mode player has no textures; they show as the default.
            }
            c.players.add(cp);
        }
        c.scenes = plugin.scenes().ids();
        return new Built(c, skins);
    }

    /** Off the main thread: fetches each player's skin sheet into the catalogue. */
    public static void fetchSkins(Built built) {
        for (Map.Entry<SceneWire.CataloguePlayer, URL> e : built.skins().entrySet()) {
            byte[] png = download(e.getValue(), 64 * 1024);
            if (png != null) e.getKey().skin = Base64.getEncoder().encodeToString(png);
        }
    }

    /** A skin from Mojang's texture server (http or https, textures.minecraft.net), or null. */
    public static byte[] download(URL url, int limit) {
        if (url == null) return null;
        String host = url.getHost() == null ? "" : url.getHost().toLowerCase(Locale.ROOT);
        if (!host.equals("textures.minecraft.net")) return null;
        try {
            URL safe = java.net.URI.create("https://" + host + url.getPath()).toURL();
            HttpURLConnection c = (HttpURLConnection) safe.openConnection();
            c.setConnectTimeout(4000);
            c.setReadTimeout(4000);
            c.setRequestProperty("User-Agent", "RPECutscenes");
            if (c.getResponseCode() != 200) return null;
            try (InputStream in = c.getInputStream()) {
                byte[] data = in.readNBytes(limit + 1);
                return data.length > limit ? null : data;
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static SceneWire.ItemLook look(RPEnginePlugin engine, Optional<ContentId> model, Optional<String> carrier) {
        if (model.isPresent()) return engine.items().create(model.get()).map(Looks::of).orElse(null);
        return carrier.map(s -> Looks.of(Looks.carrier(s))).orElse(null);
    }

    private static List<SceneWire.CatalogueAnimation> animations(RPEnginePlugin engine, String rig, List<String> names) {
        List<SceneWire.CatalogueAnimation> out = new ArrayList<>();
        if (rig == null) return out;
        for (String name : names) {
            SceneWire.CatalogueAnimation a = new SceneWire.CatalogueAnimation();
            a.name = name;
            OptionalDouble length = engine.models().animationLength(rig, name);
            a.length = length.orElse(0);
            a.loop = engine.models().animationLoops(rig, name);
            out.add(a);
        }
        return out;
    }

    private static Map<String, Map<String, List<SceneWire.Keyframe>>> wireBones(
            Map<String, Map<String, List<ai.resourcepack.engine.api.Keyframe>>> bones) {
        Map<String, Map<String, List<SceneWire.Keyframe>>> out = new LinkedHashMap<>();
        if (bones == null) return out;
        for (Map.Entry<String, Map<String, List<ai.resourcepack.engine.api.Keyframe>>> b : bones.entrySet()) {
            if (b.getValue() != null) out.put(b.getKey(), wireChannels(b.getValue()));
        }
        return out;
    }

    private static Map<String, List<SceneWire.Keyframe>> wireChannels(
            Map<String, List<ai.resourcepack.engine.api.Keyframe>> channels) {
        Map<String, List<SceneWire.Keyframe>> out = new LinkedHashMap<>();
        for (Map.Entry<String, List<ai.resourcepack.engine.api.Keyframe>> ch : channels.entrySet()) {
            List<SceneWire.Keyframe> frames = new ArrayList<>();
            if (ch.getValue() != null) {
                for (ai.resourcepack.engine.api.Keyframe k : ch.getValue()) {
                    if (k == null || k.value == null || k.value.length < 3) continue;
                    SceneWire.Keyframe w = new SceneWire.Keyframe();
                    w.time = k.time;
                    w.value = new float[] {k.value[0], k.value[1], k.value[2]};
                    w.interpolation = k.interpolation;
                    frames.add(w);
                }
            }
            out.put(ch.getKey(), frames);
        }
        return out;
    }

    private static SceneWire.CatalogueEntry entry(String id, String name) {
        SceneWire.CatalogueEntry e = new SceneWire.CatalogueEntry();
        e.id = id;
        e.name = name;
        return e;
    }
}

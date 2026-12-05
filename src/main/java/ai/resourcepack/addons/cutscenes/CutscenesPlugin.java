package ai.resourcepack.addons.cutscenes;

import ai.resourcepack.addons.cutscenes.api.Cutscenes;
import ai.resourcepack.addons.cutscenes.area.Selections;
import ai.resourcepack.addons.cutscenes.command.CutsceneCommand;
import ai.resourcepack.addons.cutscenes.edit.EditSessions;
import ai.resourcepack.addons.cutscenes.play.RunManager;
import ai.resourcepack.addons.cutscenes.play.Skins;
import ai.resourcepack.addons.cutscenes.play.Stage;
import ai.resourcepack.addons.cutscenes.play.Stats;
import ai.resourcepack.addons.cutscenes.record.Recorder;
import ai.resourcepack.addons.cutscenes.play.Stranded;
import ai.resourcepack.addons.cutscenes.scene.Scenes;
import ai.resourcepack.addons.cutscenes.text.Messages;
import ai.resourcepack.addons.cutscenes.text.Settings;
import ai.resourcepack.addons.cutscenes.text.Text;
import ai.resourcepack.addons.cutscenes.trigger.Triggers;
import ai.resourcepack.common.banner.StartupBanner;
import ai.resourcepack.common.scheduler.Tasks;
import ai.resourcepack.common.update.UpdateCheck;
import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.AddonContent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.List;

/**
 * RPE Cutscenes: scenes staged in an area of the world, built in Studio's 3D
 * cutscene editor, played for chosen players through the scene's own cameras.
 * An RP Engine addon, so it may use only {@code ai.resourcepack.engine.api}.
 */
public final class CutscenesPlugin extends JavaPlugin {
    /** Puppets, audience binds, Models.move and Models.animationLength are first published in 0.2.93; 0.2.99 takes a puppet away when its chunk unloads. */
    static final String MIN_ENGINE = "0.2.99";

    /** The SpigotMC resource id, once it is listed there; 0 turns the update check off. */
    private static final int SPIGOT_RESOURCE = 141275;

    private RPEnginePlugin engine;
    private Settings settings;
    private Messages messages;
    private Scenes scenes;
    private Selections selections;
    private EditSessions edits;
    private RunManager runs;
    private Skins skins;
    private Triggers triggers;
    private Stranded stranded;
    private Stats stats;
    private Recorder recorder;
    private UpdateCheck updates;
    private Tasks.Handle wandTimer;

    @Override
    public void onLoad() {
        if (SPIGOT_RESOURCE > 0) UpdateCheck.early(this, SPIGOT_RESOURCE);
    }

    @Override
    public void onEnable() {
        StartupBanner banner = StartupBanner.begin(this)
                .name("RPE Cutscenes")
                .addonOf("RP Engine")
                .tagline("Cutscenes built in a 3D editor, played through their own cameras.")
                .docs("https://resourcepack.ai/docs/rp-engine");
        if (SPIGOT_RESOURCE > 0) {
            updates = UpdateCheck.spigot(this, SPIGOT_RESOURCE)
                    .name("RPE Cutscenes")
                    .permission("cutscenes.update")
                    .enabledWhen(() -> settings == null || settings.updateCheck())
                    .player(this::tellUpdate);
            banner.updates(updates);
        }
        Plugin found = getServer().getPluginManager().getPlugin("RPEngine");
        if (!(found instanceof RPEnginePlugin rp)) {
            getLogger().severe("RP Engine isn't here, and every actor in a scene is one of its puppets or models. Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        engine = rp;
        String have = rp.getDescription().getVersion();
        if (!atLeast(have, MIN_ENGINE)) {
            getLogger().severe("RPE Cutscenes needs RP Engine " + MIN_ENGINE + " or newer, and this server has " + have
                    + ". Update it from https://resourcepack.ai/rp-engine and restart. Disabling.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        try {
            if (AddonContent.install(this, engine, "cutscenes")) {
                banner.ok("Content", "Installed into RP Engine, which reloaded once");
                engine.reload();
            }
        } catch (Exception e) {
            getLogger().severe("Could not install the cutscenes content: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        saveDefaultConfig();
        getConfig().options().copyDefaults(true);
        saveConfig();
        settings = new Settings(getConfig(), getLogger());
        messages = new Messages(getConfig());
        stranded = new Stranded(getDataFolder().toPath().resolve("stranded"), getLogger());
        scenes = new Scenes(getDataFolder().toPath().resolve("scenes"), getLogger());
        List<String> problems = scenes.load();
        selections = new Selections(this);
        stats = new Stats(this);
        runs = new RunManager(this);
        runs.load();
        recorder = new Recorder(this);
        skins = new Skins(this);
        triggers = new Triggers(this);
        triggers.rebuild();
        edits = new EditSessions(this);
        for (Scenes.Entry e : scenes.all()) skins.prepare(e.scene());

        sweepStrays();
        getServer().getPluginManager().registerEvents(selections, this);
        getServer().getPluginManager().registerEvents(triggers, this);
        getServer().getPluginManager().registerEvents(recorder, this);
        runs.register();
        getServer().getServicesManager().register(Cutscenes.class, runs, this, ServicePriority.Normal);
        PluginCommand cmd = getCommand("cutscene");
        if (cmd != null) {
            CutsceneCommand handler = new CutsceneCommand(this);
            cmd.setExecutor(handler);
            cmd.setTabCompleter(handler);
        }
        wandTimer = Tasks.globalTimer(this, selections::drawHeld, 10L, 10L);

        int n = scenes.ids().size();
        banner.ok("Scenes", n == 0 ? "None yet. /cutscene wand, select an area, /cutscene create <id>"
                : n + (n == 1 ? " scene" : " scenes") + ". /cutscene edit <id> opens the editor");
        if (!problems.isEmpty()) banner.warn("Scenes", problems.size() + " would not load; see above");
        if (!engine.puppets().available()) {
            banner.warn("Puppets", "RP Engine cannot stand puppets up here (Minecraft 1.21.4+, emotes.rigs on); people in scenes will be missing");
        }
        if (updates != null) updates.start();
        banner.print();
    }

    @Override
    public void onDisable() {
        if (wandTimer != null) wandTimer.cancel();
        if (runs != null) {
            runs.stopAll();
            runs.unregister();
        }
        if (recorder != null) recorder.shutdown();
        if (triggers != null) triggers.shutdown();
        if (stats != null) stats.save();
        if (edits != null) edits.shutdown();
        if (skins != null) skins.shutdown();
        if (updates != null) updates.stop();
        getServer().getServicesManager().unregisterAll(this);
    }

    /** {@code /cutscene reload}: config, scenes, triggers and skins again. */
    public void reloadEverything() {
        reloadConfig();
        settings = new Settings(getConfig(), getLogger());
        messages = new Messages(getConfig());
        scenes.load();
        triggers.rebuild();
        runs.load();
        for (Scenes.Entry e : scenes.all()) skins.prepare(e.scene());
    }

    private void tellUpdate(Player player, UpdateCheck.Update update) {
        Component line = messages.component("update", "latest", update.latest(), "running", update.running())
                .append(Component.space())
                .append(messages.component("update-link").clickEvent(ClickEvent.openUrl(update.url())))
                // Our Discord beside the download: where release notes and help are.
                .append(Component.text(" · ", net.kyori.adventure.text.format.NamedTextColor.DARK_GRAY))
                .append(Component.text("Discord", net.kyori.adventure.text.format.TextColor.color(0x8c9eff))
                        .decorate(net.kyori.adventure.text.format.TextDecoration.UNDERLINED)
                        .clickEvent(ClickEvent.openUrl(ai.resourcepack.common.banner.StartupBanner.DISCORD)));
        Text.send(player, line);
    }

    /** Anything a run spawned that a crash left standing. */
    private void sweepStrays() {
        int n = 0;
        for (World w : getServer().getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (Stage.isOurs(e)) {
                    e.remove();
                    n++;
                }
            }
        }
        if (n > 0) getLogger().info("Removed " + n + " stray cutscene entit" + (n == 1 ? "y" : "ies") + ".");
    }

    static boolean atLeast(String have, String need) {
        String[] a = have.split("-", 2)[0].split("\\.");
        String[] b = need.split("\\.");
        try {
            for (int i = 0; i < Math.max(a.length, b.length); i++) {
                int x = i < a.length ? Integer.parseInt(a[i].trim()) : 0;
                int y = i < b.length ? Integer.parseInt(b[i].trim()) : 0;
                if (x != y) return x > y;
            }
            return true;
        } catch (NumberFormatException e) {
            return true;
        }
    }

    public RPEnginePlugin engine() {
        return engine;
    }

    public Settings settings() {
        return settings;
    }

    public Messages messages() {
        return messages;
    }

    public Scenes scenes() {
        return scenes;
    }

    public Selections selections() {
        return selections;
    }

    public EditSessions edits() {
        return edits;
    }

    public RunManager runs() {
        return runs;
    }

    public Skins skins() {
        return skins;
    }

    public Triggers triggers() {
        return triggers;
    }

    public Stranded stranded() {
        return stranded;
    }

    public Stats stats() {
        return stats;
    }

    public Recorder recorder() {
        return recorder;
    }
}

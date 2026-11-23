package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Text;
import ai.resourcepack.addons.cutscenes.wire.SceneWire.ScreenItem;
import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.TextComponent;
import org.bukkit.Bukkit;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * What a run draws on its viewers' screens: transitions, subtitles, titles,
 * dialogs, HUDs, fades and the letterbox.
 *
 * <p><b>The fade</b> is a title: one glyph, {@code cutscenes:black} from the
 * addon's own content folder, a black picture big enough at the title's 4x
 * scale to cover the screen, sent with the fade's in, hold and out as the
 * title's own fade times. So the game does the fading, smoothly, on its own
 * clock, and nothing has to be re-sent while it plays. Where the icon is
 * missing (RP Engine's packs not on the client) it falls back to blindness.
 *
 * <p><b>The letterbox</b> is two glyphs from the same folder. The top bar is
 * the title of a boss bar, which the game draws at the very top of the screen
 * at any resolution; the bottom bar rides in the action bar, which the game
 * draws a fixed distance above the bottom edge, its ascent dropping it onto
 * the edge. A boss bar or an action bar is anchored to its edge whatever the
 * window size, which a HUD overlay picture is not. Subtitles share the action
 * bar with the bottom bar, centred over it with negative space measured by
 * RP Engine ({@code Overlays.width} and {@code Overlays.space}).
 */
final class Screen {
    private static final ContentId BLACK = ContentId.of("cutscenes", "black").orElseThrow();
    private static final ContentId BAR_TOP = ContentId.of("cutscenes", "bar_top").orElseThrow();
    private static final ContentId BAR_BOTTOM = ContentId.of("cutscenes", "bar_bottom").orElseThrow();
    /** How often the action bar is re-sent so the game does not fade it out. */
    private static final int ACTION_BAR_REFRESH = 20;

    private record Hud(String id, ScreenItem item, int end) {
    }

    private final Run run;
    private final RPEnginePlugin engine;
    private final List<Hud> huds = new ArrayList<>();
    private BossBar topBar;
    private String actionBar = "";
    private int actionBarSent = -1000;
    private ScreenItem subtitle;
    private int voiced;
    private boolean titleSubtitle;

    Screen(Run run) {
        this.run = run;
        this.engine = run.plugin().engine();
    }

    /** An item whose tick has come. */
    void fire(ScreenItem item, int t) {
        if (item.kind == null) return;
        switch (item.kind) {
            case "transition" -> {
                Optional<ContentId> id = ContentId.parse(item.id == null ? "" : item.id);
                if (id.isEmpty()) return;
                int hold = item.hold != null ? item.hold
                        : engine.transitions().info(id.get()).map(i -> i.holdTicks()).orElse(10);
                for (Player p : run.viewers()) engine.transitions().play(p, id.get(), Math.max(0, hold), () -> {
                });
            }
            case "title" -> {
                int stay = item.length != null ? item.length : 60;
                String title = Text.colour(item.text == null ? "" : item.text);
                String sub = Text.colour(item.subtitle == null ? "" : item.subtitle);
                for (Player p : run.viewers()) p.sendTitle(title.isEmpty() ? " " : title, sub, 10, stay, 10);
                if (item.voice != null) run.playSound(item.voice, null, 1, 1);
            }
            case "dialog" -> {
                if (item.id == null) return;
                boolean shown = false;
                for (Player p : run.viewers()) shown |= engine.dialogs().show(p, item.id);
                if (shown && item.pause) run.pauseForDialog();
            }
            case "fade" -> fade(item);
            case "hud" -> {
                if (item.id == null) return;
                int end = item.length != null && item.length > 0 ? t + item.length : Integer.MAX_VALUE;
                for (Player p : run.viewers()) {
                    if (item.values != null) {
                        for (Map.Entry<String, String> v : item.values.entrySet()) {
                            engine.overlays().set(p, v.getKey(), v.getValue() == null ? null : v.getValue().replace("{player}", p.getName()));
                        }
                    }
                    engine.overlays().show(p, item.id);
                }
                huds.add(new Hud(item.id, item, end));
            }
            default -> {
                // subtitle and letterbox are states, worked out every tick.
            }
        }
    }

    private void fade(ScreenItem item) {
        int in = Math.max(0, item.length != null ? item.length : 10);
        int hold = Math.max(0, item.hold != null ? item.hold : 10);
        Optional<String> glyph = engine.icons().character(BLACK);
        for (Player p : run.viewers()) {
            if (glyph.isPresent()) {
                p.sendTitle("§f" + glyph.get(), "", in, hold, in);
            } else {
                p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, in * 2 + hold, 0, false, false, false));
            }
        }
    }

    /** Every tick of the clock. */
    void tick(int t) {
        for (Iterator<Hud> it = huds.iterator(); it.hasNext(); ) {
            Hud h = it.next();
            if (t >= h.end()) {
                hide(h);
                it.remove();
            }
        }
        boolean letterbox = letterboxAt(t);
        setTopBar(letterbox);

        // Subtitles: the latest one still showing.
        ScreenItem now = subtitleAt(t);
        if (now != subtitle) {
            subtitle = now;
            voiced = 0;
        }
        String line = "";
        if (now != null) {
            String text = now.text == null ? "" : now.text;
            int letters = Text.letters(text);
            int shown = now.typewriter ? (int) Math.min(letters, Math.floor((t - now.t) * run.plugin().settings().lettersPerTick())) : letters;
            if (now.typewriter && now.voice != null && shown > voiced) {
                String plain = Text.plain(Text.ampersand(text));
                int every = run.plugin().settings().voiceEvery();
                for (int i = voiced; i < shown && i < plain.length(); i++) {
                    if (!Character.isWhitespace(plain.charAt(i)) && i % every == 0) {
                        run.playSound(now.voice, null, 0.6, 1);
                        break;
                    }
                }
            } else if (!now.typewriter && now.voice != null && voiced == 0) {
                run.playSound(now.voice, null, 1, 1);
            }
            voiced = shown;
            line = subtitleLine(now, Text.reveal(text, shown));
        }
        if ("title".equals(run.plugin().settings().subtitleStyle())) {
            sendTitleSubtitle(line, t);
            sendActionBar(letterbox ? compose("", true) : "", t);
        } else {
            sendActionBar(compose(line, letterbox), t);
        }
    }

    private String subtitleLine(ScreenItem item, String revealed) {
        boolean speaker = item.speaker != null && !item.speaker.isBlank();
        String format = run.plugin().messages().raw(speaker ? "subtitle-format" : "subtitle-format-no-speaker");
        Component c = Text.mm(format,
                Placeholder.component("speaker", Text.ampersand(speaker ? item.speaker : "")),
                Placeholder.component("text", Text.ampersand(revealed)));
        return Text.legacy(c);
    }

    private ScreenItem subtitleAt(int t) {
        ScreenItem found = null;
        for (ScreenItem s : run.screenItems()) {
            if (!"subtitle".equals(s.kind) || s.t > t) continue;
            int letters = Text.letters(s.text == null ? "" : s.text);
            int reveal = s.typewriter ? (int) Math.ceil(letters / run.plugin().settings().lettersPerTick()) : 0;
            int length = s.length != null && s.length > 0 ? s.length : reveal + 60;
            if (t < s.t + length) found = s;
        }
        return found;
    }

    private boolean letterboxAt(int t) {
        if (run.scene().settings != null && run.scene().settings.letterbox) return true;
        for (ScreenItem s : run.screenItems()) {
            if (!"letterbox".equals(s.kind) || s.t > t) continue;
            int length = s.length != null && s.length > 0 ? s.length : Integer.MAX_VALUE;
            if ((long) t < (long) s.t + length) return true;
        }
        return false;
    }

    /** The action bar: the bottom bar centred under the line, then the line, all in one string. */
    private String compose(String line, boolean letterbox) {
        if (!letterbox) return line;
        Optional<String> glyph = engine.icons().character(BAR_BOTTOM);
        if (glyph.isEmpty()) return line;
        String g = "§0" + glyph.get() + "§r";
        int w = engine.overlays().width(glyph.get());
        int textWidth = line.isEmpty() ? 0 : engine.overlays().width(org.bukkit.ChatColor.stripColor(line));
        int before = (textWidth - w) / 2;
        int after = -(before + w);
        return engine.overlays().space(before) + g + engine.overlays().space(after) + line;
    }

    private void sendActionBar(String text, int t) {
        if (text.equals(actionBar) && (text.isEmpty() || t - actionBarSent < ACTION_BAR_REFRESH)) return;
        boolean wasEmpty = actionBar.isEmpty();
        actionBar = text;
        actionBarSent = t;
        if (text.isEmpty() && wasEmpty) return;
        TextComponent component = new TextComponent(TextComponent.fromLegacy(text));
        for (Player p : run.viewers()) p.spigot().sendMessage(ChatMessageType.ACTION_BAR, component);
    }

    private String titleLine = "";
    private int titleSent = -1000;

    private void sendTitleSubtitle(String line, int t) {
        if (line.equals(titleLine) && (line.isEmpty() || t - titleSent < ACTION_BAR_REFRESH)) return;
        boolean was = !titleLine.isEmpty();
        titleLine = line;
        titleSent = t;
        for (Player p : run.viewers()) {
            if (line.isEmpty()) {
                if (was) p.resetTitle();
            } else {
                p.sendTitle(" ", line, 0, ACTION_BAR_REFRESH + 10, 5);
            }
        }
        titleSubtitle = !line.isEmpty();
    }

    private void setTopBar(boolean on) {
        if (on && topBar == null) {
            Optional<String> glyph = engine.icons().character(BAR_TOP);
            if (glyph.isEmpty()) return;
            topBar = Bukkit.createBossBar("§0" + glyph.get(), BarColor.WHITE, BarStyle.SOLID);
            topBar.setProgress(0);
            for (Player p : run.viewers()) topBar.addPlayer(p);
        } else if (!on && topBar != null) {
            topBar.removeAll();
            topBar = null;
        }
    }

    private void hide(Hud h) {
        for (Player p : run.viewers()) clearHud(p, h);
    }

    private void clearHud(Player p, Hud h) {
        engine.overlays().hide(p, h.id());
        if (h.item().values != null) {
            for (String k : h.item().values.keySet()) engine.overlays().set(p, k, null);
        }
    }

    /** Takes everything off one viewer's screen, as they leave. */
    void clear(Player p) {
        for (Hud h : huds) clearHud(p, h);
        if (topBar != null) topBar.removePlayer(p);
        if (!actionBar.isEmpty()) p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(""));
        if (titleSubtitle) p.resetTitle();
    }

    /** Takes everything off every screen, as the run ends. */
    void clear() {
        for (Player p : run.viewers()) clear(p);
        huds.clear();
        if (topBar != null) {
            topBar.removeAll();
            topBar = null;
        }
        actionBar = "";
    }
}

package ai.resourcepack.addons.cutscenes.play;

import ai.resourcepack.addons.cutscenes.text.Placeholders;
import ai.resourcepack.addons.cutscenes.text.Text;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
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
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * What a run draws on its viewers' screens: transitions, subtitles, titles,
 * dialogs, HUDs, fades, flashes and the letterbox.
 *
 * <p><b>Words are each viewer's own.</b> A subtitle or a title is shown in
 * the viewer's client language when the item has a translation for it, and
 * with that viewer's placeholders filled ({@code {player}}, values other
 * plugins set through RP Engine, PlaceholderAPI). So every viewer's line is
 * worked out and sent to them alone.
 *
 * <p><b>The fade</b> is a title: one glyph, {@code cutscenes:black} from the
 * addon's own content folder, a black picture big enough at the title's 4x
 * scale to cover the screen, sent with the fade's in, hold and out as the
 * title's own fade times. So the game does the fading, smoothly, on its own
 * clock, and nothing has to be re-sent while it plays. A fade or a flash in a
 * colour is the same picture in white ({@code cutscenes:white}), the title's
 * text colour tinting it. Where the icon is missing (RP Engine's packs not on
 * the client) a fade falls back to blindness and a flash to nothing.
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
    private static final ContentId WHITE = ContentId.of("cutscenes", "white").orElseThrow();
    private static final ContentId BAR_TOP = ContentId.of("cutscenes", "bar_top").orElseThrow();
    private static final ContentId BAR_BOTTOM = ContentId.of("cutscenes", "bar_bottom").orElseThrow();
    /** How often the action bar is re-sent so the game does not fade it out. */
    private static final int ACTION_BAR_REFRESH = 20;
    /**
     * How many bar tiles make a letterbox bar. The tile is 256 pixels wide, the
     * most a glyph can be (one font atlas page; a wider one is drawn as the
     * missing-glyph box), 768 GUI pixels at its height, so four cover 3072.
     */
    private static final int BAR_TILES = 4;
    /** The longest single move asked of {@code Overlays.space}, inside its reach of 1023. */
    private static final int SHIFT_CHUNK = 1000;

    private record Hud(String id, ScreenItem item, int end) {
    }

    /** What was last sent to one viewer on one line, and when. */
    private record Sent(String text, int at) {
    }

    private final Run run;
    private final RPEnginePlugin engine;
    private final List<Hud> huds = new ArrayList<>();
    private BossBar topBar;
    private final Map<UUID, Sent> actionBars = new HashMap<>();
    private final Map<UUID, Sent> titleLines = new HashMap<>();
    private ScreenItem subtitle;
    private int voiced;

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
                for (Player p : run.viewers()) {
                    SceneWire.Translation tr = Placeholders.translation(item, Placeholders.locale(p));
                    String title = words(p, tr != null && tr.text != null ? tr.text : item.text);
                    String sub = words(p, tr != null && tr.subtitle != null ? tr.subtitle : item.subtitle);
                    p.sendTitle(title.isEmpty() ? " " : title, sub, 10, stay, 10);
                }
                if (item.voice != null) run.playSound(item.voice, null, 1, 1);
            }
            case "dialog" -> {
                if (item.id == null) return;
                boolean shown = false;
                for (Player p : run.viewers()) shown |= engine.dialogs().show(p, item.id);
                if (shown && item.pause) run.pauseForDialog();
            }
            case "fade" -> fade(item, false);
            case "flash" -> fade(item, true);
            case "hud" -> {
                if (item.id == null) return;
                int end = item.length != null && item.length > 0 ? t + item.length : Integer.MAX_VALUE;
                for (Player p : run.viewers()) {
                    if (item.values != null) {
                        for (Map.Entry<String, String> v : item.values.entrySet()) {
                            engine.overlays().set(p, v.getKey(), v.getValue() == null ? null : Placeholders.fill(engine, p, v.getValue()));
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

    /** A scene's words for one viewer: placeholders filled, & colours applied. */
    private String words(Player p, String raw) {
        return Text.colour(Placeholders.fill(engine, p, raw == null ? "" : raw));
    }

    /**
     * A fade (in {@code length}, {@code hold}, out {@code length}) or a flash
     * (in a tick, {@code hold} default 2, out {@code length} default 8), in the
     * item's colour: black for a fade, white for a flash, unless it says.
     */
    private void fade(ScreenItem item, boolean flash) {
        int in = flash ? 1 : Math.max(0, item.length != null ? item.length : 10);
        int hold = Math.max(0, item.hold != null ? item.hold : flash ? 2 : 10);
        int out = flash ? Math.max(1, item.length != null ? item.length : 8) : in;
        String hex = colour(item.color, flash ? "ffffff" : "000000");
        boolean black = hex.equals("000000");
        Optional<String> glyph = engine.icons().character(black ? BLACK : WHITE);
        for (Player p : run.viewers()) {
            if (glyph.isPresent()) {
                p.sendTitle((black ? "§f" : legacyHex(hex)) + glyph.get(), "", in, hold, out);
            } else if (!flash) {
                p.addPotionEffect(new PotionEffect(PotionEffectType.BLINDNESS, in + out + hold, 0, false, false, false));
            }
        }
    }

    /** {@code #rrggbb} (or {@code rrggbb}) as six lower-case hex digits, else the fallback. */
    static String colour(String raw, String fallback) {
        if (raw == null) return fallback;
        String h = raw.trim().toLowerCase(java.util.Locale.ROOT);
        if (h.startsWith("#")) h = h.substring(1);
        return h.matches("[0-9a-f]{6}") ? h : fallback;
    }

    /** Six hex digits as the legacy {@code §x§r§r§g§g§b§b} the title takes. */
    static String legacyHex(String hex) {
        StringBuilder b = new StringBuilder("§x");
        for (char c : hex.toCharArray()) b.append('§').append(c);
        return b.toString();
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
        if (now != null) voice(now, t);
        boolean asTitle = "title".equals(run.plugin().settings().subtitleStyle());
        for (Player p : run.viewers()) {
            String line = now == null ? "" : subtitleLine(now, p, t);
            if (asTitle) {
                sendTitleSubtitle(p, line, t);
                sendActionBar(p, letterbox ? compose("", true) : "", t);
            } else {
                sendActionBar(p, compose(line, letterbox), t);
            }
        }
    }

    /** A typewriter line's voice, once every few letters of its own words; a plain line's once. */
    private void voice(ScreenItem now, int t) {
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
    }

    /** One viewer's line: their language, their placeholders, revealed as far as the typewriter has got. */
    private String subtitleLine(ScreenItem item, Player p, int t) {
        SceneWire.Translation tr = Placeholders.translation(item, Placeholders.locale(p));
        String text = Placeholders.fill(engine, p, tr != null && tr.text != null ? tr.text : item.text == null ? "" : item.text);
        String speakerText = tr != null && tr.speaker != null ? tr.speaker : item.speaker;
        int letters = Text.letters(text);
        int shown = item.typewriter ? (int) Math.min(letters, Math.floor((t - item.t) * run.plugin().settings().lettersPerTick())) : letters;
        String revealed = Text.reveal(text, shown);
        boolean speaker = speakerText != null && !speakerText.isBlank();
        String format = run.plugin().messages().raw(speaker ? "subtitle-format" : "subtitle-format-no-speaker");
        Component c = Text.mm(format,
                Placeholder.component("speaker", Text.ampersand(speaker ? Placeholders.fill(engine, p, speakerText) : "")),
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

    /**
     * A letterbox bar: the tile {@link #BAR_TILES} times, each pulled back one
     * pixel over the gap the game leaves after a glyph. Empty without the icon.
     */
    private Optional<String> bar(ContentId icon) {
        Optional<String> glyph = engine.icons().character(icon);
        if (glyph.isEmpty()) return glyph;
        String back = engine.overlays().space(-1);
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < BAR_TILES; i++) {
            if (i > 0) b.append(back);
            b.append(glyph.get());
        }
        return Optional.of(b.toString());
    }

    /** The action bar: the bottom bar centred under the line, then the line, all in one string. */
    private String compose(String line, boolean letterbox) {
        if (!letterbox) return line;
        Optional<String> glyph = bar(BAR_BOTTOM);
        if (glyph.isEmpty()) return line;
        String g = "§0" + glyph.get() + "§r";
        int w = engine.overlays().width(glyph.get());
        int textWidth = line.isEmpty() ? 0 : engine.overlays().width(org.bukkit.ChatColor.stripColor(line));
        int before = (textWidth - w) / 2;
        int after = -(before + w);
        return shift(before) + g + shift(after) + line;
    }

    /**
     * A move of the cursor by {@code pixels}, any distance. One
     * {@code Overlays.space} reaches only about a thousand pixels (it is made of
     * power-of-two glyphs, ten of them), and centring a line over a 3072-pixel
     * bar needs half of that and more: past the reach it stopped short, and the
     * subtitle was drawn a thousand pixels to the right, off the screen.
     */
    private String shift(int pixels) {
        StringBuilder b = new StringBuilder();
        int left = pixels;
        while (left != 0) {
            int step = Math.max(-SHIFT_CHUNK, Math.min(SHIFT_CHUNK, left));
            b.append(engine.overlays().space(step));
            left -= step;
        }
        return b.toString();
    }

    private void sendActionBar(Player p, String text, int t) {
        Sent last = actionBars.get(p.getUniqueId());
        String was = last == null ? "" : last.text();
        if (text.equals(was) && (text.isEmpty() || (last != null && t - last.at() < ACTION_BAR_REFRESH))) return;
        actionBars.put(p.getUniqueId(), new Sent(text, t));
        if (text.isEmpty() && was.isEmpty()) return;
        p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(TextComponent.fromLegacy(text)));
    }

    private void sendTitleSubtitle(Player p, String line, int t) {
        Sent last = titleLines.get(p.getUniqueId());
        String was = last == null ? "" : last.text();
        if (line.equals(was) && (line.isEmpty() || (last != null && t - last.at() < ACTION_BAR_REFRESH))) return;
        titleLines.put(p.getUniqueId(), new Sent(line, t));
        if (line.isEmpty()) {
            if (!was.isEmpty()) p.resetTitle();
        } else {
            p.sendTitle(" ", line, 0, ACTION_BAR_REFRESH + 10, 5);
        }
    }

    private void setTopBar(boolean on) {
        if (on && topBar == null) {
            Optional<String> glyph = bar(BAR_TOP);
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
        Sent bar = actionBars.remove(p.getUniqueId());
        if (bar != null && !bar.text().isEmpty()) p.spigot().sendMessage(ChatMessageType.ACTION_BAR, new TextComponent(""));
        Sent title = titleLines.remove(p.getUniqueId());
        if (title != null && !title.text().isEmpty()) p.resetTitle();
    }

    /** Takes everything off every screen, as the run ends. */
    void clear() {
        for (Player p : run.viewers()) clear(p);
        huds.clear();
        if (topBar != null) {
            topBar.removeAll();
            topBar = null;
        }
        actionBars.clear();
        titleLines.clear();
    }
}

package ai.resourcepack.addons.cutscenes.text;

import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

import java.lang.reflect.Method;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * A scene's words as one viewer reads them: {@code {player}}, any
 * {@code {name}} value another plugin set for that player through RP Engine
 * ({@code Overlays.set}, the same values its HUDs and dialogs print), and
 * PlaceholderAPI's {@code %placeholders%} when the server has it. And the
 * language they read them in, from a subtitle's or a title's translations.
 *
 * <p>PlaceholderAPI is reached by reflection, so the addon neither needs it
 * nor ships a copy; it is looked up once and again only if it was missing.
 */
public final class Placeholders {
    private static final Pattern BRACED = Pattern.compile("\\{([A-Za-z0-9_.-]{1,48})}");

    private static volatile Method papi;
    private static volatile long lookedAt;

    private Placeholders() {
    }

    /** {@code text} with this viewer's values in it. */
    public static String fill(RPEnginePlugin engine, Player p, String text) {
        if (text == null || text.isEmpty() || p == null) return text == null ? "" : text;
        String out = text.replace("{player}", p.getName());
        if (out.indexOf('{') >= 0 && engine != null) {
            Matcher m = BRACED.matcher(out);
            StringBuilder b = new StringBuilder();
            while (m.find()) {
                Optional<String> v = engine.dialogs().value(p, m.group(1));
                m.appendReplacement(b, Matcher.quoteReplacement(v.orElse(m.group())));
            }
            m.appendTail(b);
            out = b.toString();
        }
        if (out.indexOf('%') >= 0) out = papi(p, out);
        return out;
    }

    private static String papi(Player p, String text) {
        Method m = papiMethod();
        if (m == null) return text;
        try {
            Object r = m.invoke(null, p, text);
            return r instanceof String s ? s : text;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return text;
        }
    }

    private static Method papiMethod() {
        Method m = papi;
        if (m != null) return m;
        long now = System.currentTimeMillis();
        if (now - lookedAt < 30_000) return null;
        lookedAt = now;
        if (Bukkit.getPluginManager().getPlugin("PlaceholderAPI") == null) return null;
        try {
            Class<?> c = Class.forName("me.clip.placeholderapi.PlaceholderAPI");
            m = c.getMethod("setPlaceholders", OfflinePlayer.class, String.class);
            papi = m;
            return m;
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ languages

    /**
     * The translation of an item for a client locale ({@code es_es}): the exact
     * locale, else the language alone ({@code es}), else any locale of that
     * language. Null when there is none, and the item's own words stand.
     */
    public static SceneWire.Translation translation(SceneWire.ScreenItem item, String locale) {
        return pick(item.translations, locale);
    }

    static <T> T pick(Map<String, T> translations, String locale) {
        if (translations == null || translations.isEmpty() || locale == null || locale.isBlank()) return null;
        String want = norm(locale);
        String lang = want.contains("_") ? want.substring(0, want.indexOf('_')) : want;
        T byLang = null;
        T anyOfLang = null;
        for (Map.Entry<String, T> e : translations.entrySet()) {
            if (e.getKey() == null || e.getValue() == null) continue;
            String k = norm(e.getKey());
            if (k.equals(want)) return e.getValue();
            if (k.equals(lang)) byLang = e.getValue();
            else if (anyOfLang == null && k.startsWith(lang + "_")) anyOfLang = e.getValue();
        }
        return byLang != null ? byLang : anyOfLang;
    }

    static String norm(String locale) {
        return locale.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    /** A player's client language, as the game reports it ({@code en_us}). */
    public static String locale(Player p) {
        try {
            return p.getLocale();
        } catch (RuntimeException e) {
            return "en_us";
        }
    }
}

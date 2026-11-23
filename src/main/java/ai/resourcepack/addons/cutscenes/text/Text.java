package ai.resourcepack.addons.cutscenes.text;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.gson.GsonComponentSerializer;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.md_5.bungee.api.ChatMessageType;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.chat.ComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * Text out: MiniMessage in, BungeeCord components to the client, so the same
 * code runs on Spigot (which has no Adventure) and Paper. Adventure is this
 * plugin's own copy, relocated.
 */
public final class Text {
    private Text() {
    }

    public static final MiniMessage MM = MiniMessage.miniMessage();

    private static final LegacyComponentSerializer SECTION = LegacyComponentSerializer.builder()
            .character('§').hexColors().useUnusualXRepeatedCharacterHexFormat().build();
    private static final LegacyComponentSerializer AMPERSAND = LegacyComponentSerializer.builder()
            .character('&').hexColors().build();

    public static Component mm(String miniMessage, TagResolver... resolvers) {
        return MM.deserialize(miniMessage, resolvers).decoration(TextDecoration.ITALIC, false);
    }

    public static void send(CommandSender to, Component text) {
        to.spigot().sendMessage(bungee(text));
    }

    public static void actionBar(Player to, Component text) {
        to.spigot().sendMessage(ChatMessageType.ACTION_BAR, bungee(text));
    }

    public static BaseComponent bungee(Component text) {
        return ComponentSerializer.deserialize(GsonComponentSerializer.gson().serialize(text));
    }

    /** A component as a {@code §} string, for the places Spigot takes only that (titles, boss bars, puppet names). */
    public static String legacy(Component text) {
        return SECTION.serialize(text);
    }

    /** Text an author wrote with {@code &} colour codes, as a component. */
    public static Component ampersand(String text) {
        return AMPERSAND.deserialize(text == null ? "" : text);
    }

    /** Text an author wrote with {@code &} colour codes, as a {@code §} string. */
    public static String colour(String text) {
        return legacy(ampersand(text));
    }

    public static String plain(Component text) {
        return PlainTextComponentSerializer.plainText().serialize(text);
    }

    /**
     * The first {@code letters} visible letters of text written with {@code &}
     * codes, keeping every code before the cut so the colours are right.
     */
    public static String reveal(String text, int letters) {
        if (text == null) return "";
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '&' && i + 1 < text.length() && "0123456789abcdefklmnorABCDEFKLMNOR#".indexOf(text.charAt(i + 1)) >= 0) {
                if (text.charAt(i + 1) == '#' && i + 8 <= text.length()) {
                    out.append(text, i, i + 8);
                    i += 7;
                } else {
                    out.append(c).append(text.charAt(i + 1));
                    i++;
                }
                continue;
            }
            if (shown >= letters) break;
            out.append(c);
            shown++;
        }
        return out.toString();
    }

    /** How many visible letters text written with {@code &} codes has. */
    public static int letters(String text) {
        return plain(ampersand(text)).length();
    }
}

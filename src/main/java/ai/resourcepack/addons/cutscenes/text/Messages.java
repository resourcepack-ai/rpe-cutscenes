package ai.resourcepack.addons.cutscenes.text;

import ai.resourcepack.common.text.MessagesFile;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.function.UnaryOperator;

/**
 * Every word the plugin says, out of {@code messages.yml}: {@code players} is
 * what it sends and shows people, {@code problems} the reasons that go into
 * those, and {@code console} the log. The words are in that file and nowhere in
 * the code; a line the server's copy does not have is the English one from the
 * jar.
 *
 * <p>MiniMessage, with {@code {name}} placeholders filled from the pairs each
 * call passes. A value is escaped before it goes in: a scene id or a player
 * name is never markup.
 *
 * <p>A key without a section is one of {@code players}.
 */
public final class Messages {

    /** Where the words were before they had a file of their own. */
    private static final Map<String, String> MOVED = Map.of("messages", "players", "messages.prefix", "prefix");

    /** Reads the server's messages.yml. Before config.yml, which older versions kept the words in. */
    public Messages(Plugin plugin) {
        ai.resourcepack.common.text.Messages.format(UnaryOperator.identity(), Text.MM::escapeTags);
        MessagesFile.load(plugin.getDataFolder().toPath(), MOVED, plugin.getLogger()::warning);
    }

    /** A message as MiniMessage, its placeholders filled with escaped values. */
    public String raw(String key, Object... values) {
        return ai.resourcepack.common.text.Messages.get("players." + key, values);
    }

    /** The line as a component. */
    public Component component(String key, Object... values) {
        return Text.mm(raw(key, values));
    }

    public void send(CommandSender to, String key, Object... values) {
        if (to == null || raw(key).isEmpty()) return;
        Text.send(to, component(key, values));
    }

    /** One of {@code problems} as plain words, to go into another message as a value. */
    public static String line(String key, Object... values) {
        return PlainTextComponentSerializer.plainText()
                .serialize(Text.mm(ai.resourcepack.common.text.Messages.get("problems." + key, values)));
    }

    /** A line for the console. */
    public static String console(String key, Object... values) {
        return ai.resourcepack.common.text.Messages.get("console." + key, values);
    }
}

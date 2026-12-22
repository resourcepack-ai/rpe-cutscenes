package ai.resourcepack.addons.cutscenes.util;

import ai.resourcepack.addons.cutscenes.text.Messages;
import org.bukkit.DyeColor;
import org.bukkit.Keyed;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.entity.Axolotl;
import org.bukkit.entity.Cat;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fox;
import org.bukkit.entity.Frog;
import org.bukkit.entity.Horse;
import org.bukkit.entity.Llama;
import org.bukkit.entity.MushroomCow;
import org.bukkit.entity.Parrot;
import org.bukkit.entity.Rabbit;
import org.bukkit.entity.Sheep;
import org.bukkit.entity.Slime;
import org.bukkit.entity.Villager;
import org.bukkit.entity.Wolf;

import java.util.Locale;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * A vanilla mob's look from one word, the scene's {@code variant}: a cat or
 * wolf variant, a frog's, a villager's profession (or {@code type:desert} for
 * its biome look), a sheep's colour, a llama's or horse's colour, an
 * axolotl's, rabbit's, fox's, parrot's or mooshroom's, a slime's size.
 *
 * <p>Each type's own registry or enum, so the names are the game's. A word the
 * type does not know is logged and the mob keeps its default look; a server
 * whose API moved one of these on just skips it.
 */
public final class MobLooks {
    private MobLooks() {
    }

    public static void apply(Entity entity, String variant, Logger log, String actorId) {
        if (variant == null || variant.isBlank()) return;
        String word = variant.trim().toLowerCase(Locale.ROOT).replace(' ', '_');
        boolean done;
        try {
            done = applyTo(entity, word);
        } catch (LinkageError | RuntimeException e) {
            done = false;
        }
        if (!done) log.warning(Messages.console("actor-no-look", "actor", actorId, "entity", entity.getType().getKey().getKey(), "look", variant));
    }

    private static boolean applyTo(Entity e, String word) {
        if (e instanceof Villager v) {
            if (word.startsWith("type:")) return keyed(Registry.VILLAGER_TYPE, word.substring(5), v::setVillagerType);
            return keyed(Registry.VILLAGER_PROFESSION, word, v::setProfession);
        }
        if (e instanceof Cat c) return keyed(Registry.CAT_VARIANT, word, c::setCatType);
        if (e instanceof Wolf w) return keyed(Registry.WOLF_VARIANT, word, w::setVariant);
        if (e instanceof Frog f) return keyed(Registry.FROG_VARIANT, word, f::setVariant);
        if (e instanceof Sheep s) return named(DyeColor.class, word, s::setColor);
        if (e instanceof Llama l) return named(Llama.Color.class, word, l::setColor);
        if (e instanceof Horse h) return named(Horse.Color.class, word, h::setColor);
        if (e instanceof Axolotl a) return named(Axolotl.Variant.class, word, a::setVariant);
        if (e instanceof Rabbit r) return named(Rabbit.Type.class, word, r::setRabbitType);
        if (e instanceof Fox f) return named(Fox.Type.class, word, f::setFoxType);
        if (e instanceof Parrot p) return named(Parrot.Variant.class, word, p::setVariant);
        if (e instanceof MushroomCow m) return named(MushroomCow.Variant.class, word, m::setVariant);
        if (e instanceof Slime s) {
            try {
                s.setSize(Math.max(1, Math.min(16, Integer.parseInt(word))));
                return true;
            } catch (NumberFormatException ignored) {
                return false;
            }
        }
        return false;
    }

    private static <T extends Keyed> boolean keyed(Registry<T> registry, String word, Consumer<T> set) {
        NamespacedKey key = NamespacedKey.fromString(word.contains(":") ? word : "minecraft:" + word);
        T value = key == null ? null : registry.get(key);
        if (value == null) return false;
        set.accept(value);
        return true;
    }

    private static <E extends Enum<E>> boolean named(Class<E> type, String word, Consumer<E> set) {
        for (E value : type.getEnumConstants()) {
            if (value.name().equalsIgnoreCase(word)) {
                set.accept(value);
                return true;
            }
        }
        return false;
    }
}

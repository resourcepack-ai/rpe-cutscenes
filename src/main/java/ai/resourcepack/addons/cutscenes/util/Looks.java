package ai.resourcepack.addons.cutscenes.util;

import ai.resourcepack.addons.cutscenes.wire.SceneWire;
import ai.resourcepack.engine.RPEnginePlugin;
import ai.resourcepack.engine.api.ContentId;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.components.CustomModelDataComponent;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Items: how one is drawn (for the editor), and the stack a scene's name for one means. */
public final class Looks {
    private Looks() {
    }

    /** How a stack is drawn: its material, its item model and its custom model data strings. Null for air. */
    public static SceneWire.ItemLook of(ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return null;
        SceneWire.ItemLook look = new SceneWire.ItemLook();
        look.material = stack.getType().getKey().toString();
        ItemMeta meta = stack.getItemMeta();
        if (meta != null) {
            try {
                if (meta.hasItemModel() && meta.getItemModel() != null) look.itemModel = meta.getItemModel().toString();
            } catch (NoSuchMethodError ignored) {
                // Older than 1.21.4: no item_model component to read.
            }
            try {
                List<String> strings = meta.getCustomModelDataComponent().getStrings();
                if (strings != null && !strings.isEmpty()) look.strings = new ArrayList<>(strings);
            } catch (NoSuchMethodError ignored) {
                // Older than 1.21.4: custom model data was a single number then.
            }
        }
        return look;
    }

    /**
     * The stack a scene's item name means: one of the server's own items by
     * content id first, then a vanilla material ({@code minecraft:diamond} or
     * {@code diamond}). Empty for neither. Main thread.
     */
    public static Optional<ItemStack> stack(RPEnginePlugin engine, String ref) {
        if (ref == null || ref.isBlank()) return Optional.empty();
        String id = ref.trim();
        if (id.contains(":") && !id.startsWith("minecraft:")) {
            Optional<ContentId> content = ContentId.parse(id);
            if (content.isPresent()) {
                Optional<ItemStack> made = engine.items().create(content.get());
                if (made.isPresent()) return made;
            }
        }
        Material material = Material.matchMaterial(id.toLowerCase(Locale.ROOT));
        if (material != null && material.isItem() && !material.isAir()) return Optional.of(new ItemStack(material));
        Optional<ContentId> content = ContentId.parse(id);
        return content.flatMap(c -> engine.items().create(c));
    }

    /** Paper drawn by a {@code custom_model_data} string: how a Studio-pushed mob or vehicle's art is reached. */
    public static ItemStack carrier(String string) {
        ItemStack paper = new ItemStack(Material.PAPER);
        ItemMeta meta = paper.getItemMeta();
        if (meta != null) {
            try {
                CustomModelDataComponent cmd = meta.getCustomModelDataComponent();
                cmd.setStrings(List.of(string));
                meta.setCustomModelDataComponent(cmd);
                paper.setItemMeta(meta);
            } catch (NoSuchMethodError ignored) {
                // Below 1.21.4 there is no string to draw by.
            }
        }
        return paper;
    }

    /** A namespaced key, or null. */
    public static NamespacedKey key(String id) {
        return id == null ? null : NamespacedKey.fromString(id.toLowerCase(Locale.ROOT));
    }
}

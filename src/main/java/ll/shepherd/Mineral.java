package ll.shepherd;

import cn.epicmc.foundry.api.item.AbstractItem;
import java.util.List;
import java.util.Set;
import io.papermc.paper.datacomponent.DataComponentTypes;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

final class Mineral extends AbstractItem {
    private static final NamespacedKey SCHEMA = new NamespacedKey("ll", "schema");
    final Catalog.Spec spec;
    private final Component title;
    private final List<Component> description;

    private final ItemStack sample;
    private final MineralContent content;

    Mineral(NamespacedKey id, Catalog.Spec spec, MineralContent content) {
        super(id, spec.carrier(), spec.name(), spec.lore().toArray(String[]::new), spec.stack());
        this.spec = spec;
        var mini = MiniMessage.miniMessage();
        title = mini.deserialize(spec.name());
        description = spec.lore().stream().map(line -> mini.deserialize(line)).toList();
        this.content = content;
        sample = content.samples().get(id);
        if (sample != null) {
            var meta = sample.getItemMeta();
            if (!matches(sample) || sample.getMaxStackSize() != spec.stack()
                    || !spec.model().equals(meta.getItemModel()) || !title.equals(meta.itemName())
                    || !description.equals(meta.hasLore() ? meta.lore() : List.of()))
                throw new IllegalArgumentException("CE sample disagrees with catalog: " + id);
        } else if (!content.samples().isEmpty() && spec.enabled()) {
            throw new IllegalArgumentException("Missing CE sample for enabled mineral " + id);
        }
    }

    List<Component> description() { return description; }
    Component title() { return title; }

    @Override public boolean isBlockItem() { return spec.places() != null; }
    @Override public NamespacedKey getBlockDefinition() { return spec.places(); }

    // Read the complete stored string, including the namespace. Unknown versions stay protected.
    static String taggedId(ItemStack stack) {
        if (stack == null || stack.isEmpty()) return null;
        var data = stack.getPersistentDataContainer();
        if (!data.has(ITEM_ID_KEY, PersistentDataType.STRING)) return null;
        String value = data.get(ITEM_ID_KEY, PersistentDataType.STRING);
        return value != null && value.startsWith("ll:") ? value : null;
    }

    static Mineral resolve(Catalog catalog, ItemStack stack) {
        var value = taggedId(stack);
        if (value == null) return null;
        var key = NamespacedKey.fromString(value);
        var mineral = key == null ? null : catalog.items().get(key);
        return mineral != null && mineral.matches(stack) ? mineral : null;
    }

    private void apply(ItemMeta meta) {
        meta.itemName(title);
        meta.lore(description);
        meta.setMaxStackSize(spec.stack());
        meta.setItemModel(spec.model());
    }

    @Override
    public ItemStack createItemStack(int amount) {
        if (!spec.enabled()) throw new IllegalStateException("Disabled " + getId());
        if (sample != null) {
            if (amount <= 0) throw new IllegalArgumentException("Invalid amount");
            return sample.asQuantity(amount);
        }
        return legacy(amount);
    }

    private ItemStack legacy(int amount) {
        var stack = super.createItemStack(amount);
        stack.editMeta(meta -> {
            meta.displayName(null);
            apply(meta);
            meta.getPersistentDataContainer().set(SCHEMA, PersistentDataType.INTEGER, 2);
        });
        return stack;
    }

    boolean permits(NamespacedKey recipe, ItemStack input) {
        return sample != null && spec.enabled() && !spec.premiumOnly()
                && content.recipes().getOrDefault(recipe.toString(), Set.of()).contains(getId().toString())
                && sample.isSimilar(input) && input.getAmount() <= spec.stack();
    }

    @Override
    public boolean matches(ItemStack stack) {
        if (!getId().toString().equals(taggedId(stack)) || stack.getType() != getBaseMaterial()) return false;
        var data = stack.getPersistentDataContainer();
        return data.has(SCHEMA, PersistentDataType.INTEGER)
                && Integer.valueOf(2).equals(data.get(SCHEMA, PersistentDataType.INTEGER));
    }

    // Only update owned components on a clone. Never split, truncate or rewrite custom names.
    ItemStack refreshed(ItemStack stack) {
        if (!matches(stack) || stack.getAmount() > spec.stack()) return stack;
        var meta = stack.getItemMeta();
        if (sample != null && spec.enabled() && !sample.isSimilar(stack)
                && stack.matchesWithoutData(legacy(1), Set.of(DataComponentTypes.CUSTOM_NAME), true)) {
            var upgraded = sample.asQuantity(stack.getAmount());
            if (meta.hasDisplayName()) upgraded.editMeta(m -> m.displayName(meta.displayName()));
            return upgraded;
        }
        if (title.equals(meta.itemName()) && spec.model().equals(meta.getItemModel())
                && stack.getMaxStackSize() == spec.stack()
                && (description.isEmpty() ? !meta.hasLore() : description.equals(meta.lore()))) return stack;
        var copy = stack.clone();
        copy.editMeta(this::apply);
        return copy.isSimilar(stack) ? stack : copy;
    }
}

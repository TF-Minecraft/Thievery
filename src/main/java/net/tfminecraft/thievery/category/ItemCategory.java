package net.tfminecraft.thievery.category;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;

import net.tfminecraft.tlibs.TLibs;
import net.tfminecraft.tlibs.objects.api.subapi.StringFormatter;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.utils.Keys;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;

public class ItemCategory {

    public static final class CategoryItemEntry {
        private final String slug;
        private final double weight;

        public CategoryItemEntry(String slug, double weight) {
            this.slug = slug;
            this.weight = weight;
        }

        public String getSlug() {
            return slug;
        }

        public double getWeight() {
            return weight;
        }
    }

    public static final String TYPE_MONEY = "money";

    private final String id;
    private final String name;
    private final String icon;
    private final int cost;
    private final double value;
    private final String type;
    private final double amountPerMoney;
    private final boolean loadoutVisible;
    private final List<CategoryItemEntry> items = new ArrayList<>();

    public ItemCategory(String key, ConfigurationSection config) {
        id = key;
        name = StringFormatter.formatHex(config.getString("name", key));
        icon = config.getString("icon", "v.paper");
        cost = config.getInt("cost", 1);
        value = config.getDouble("value", 1.0);
        type = config.getString("type", "");
        if (config.contains("amount_per_money")) {
            amountPerMoney = config.getDouble("amount_per_money");
        } else {
            amountPerMoney = value;
        }
        if (config.contains("loadout")) {
            loadoutVisible = config.getBoolean("loadout");
        } else {
            loadoutVisible = true;
        }
        if (config.contains("match")) {
            Thievery.getInstance().getLogger().severe("[Thievery] Category '" + key
                    + "' uses deprecated 'match' — remove it.");
        }

        for (String entry : config.getStringList("items")) {
            String trimmed = entry.trim();
            if (trimmed.isEmpty()) {
                continue;
            }
            String[] parts = trimmed.split("\\s+");
            String slug = parts[0];
            double weight = value;
            if (parts.length > 1) {
                try {
                    weight = Double.parseDouble(parts[1]);
                } catch (NumberFormatException ignored) {
                }
            }
            items.add(new CategoryItemEntry(slug, weight));
        }
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public String getIcon() {
        return icon;
    }

    public int getCost() {
        return cost;
    }

    public double getValue() {
        return value;
    }

    public String getType() {
        return type;
    }

    public boolean isMoneyType() {
        return TYPE_MONEY.equalsIgnoreCase(type);
    }

    public double getAmountPerMoney() {
        return amountPerMoney;
    }

    public boolean isLoadoutVisible() {
        return loadoutVisible;
    }

    public List<CategoryItemEntry> getItems() {
        return Collections.unmodifiableList(items);
    }

    // Keep the existing legacy text representation, formatting, and exact-string comparisons.
    @SuppressWarnings("deprecation")
    public ItemStack getIconItem(boolean active) {
        ItemStack item = TLibs.getItemAPI().getCreator().getItemFromPath(icon);
        if (item == null) {
            return null;
        }

        item = item.clone();
        ItemMeta meta = item.getItemMeta();
        if (meta == null) {
            return item;
        }

        meta.setDisplayName(name);
        meta.getPersistentDataContainer().set(Keys.categoryId, PersistentDataType.STRING, id);

        List<String> lore = new ArrayList<>();
        lore.add(Texts.legacy("loadout.cost", Arg.text("cost", cost)));
        lore.add(" ");
        lore.add(Texts.legacy("loadout.line"));
        lore.add(Texts.legacy("loadout.items"));
        lore.addAll(CategoryHandler.buildDisplayLines(this));
        lore.add(Texts.legacy("loadout.line"));
        lore.add(" ");
        if (active) {
            lore.add(Texts.legacy("loadout.active"));
        } else {
            lore.add(Texts.legacy("loadout.inactive"));
        }
        meta.setLore(lore);
        item.setItemMeta(meta);
        return item;
    }
}

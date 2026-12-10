package net.tfminecraft.thievery.category;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;

import io.lumine.mythic.lib.api.item.NBTItem;
import net.tfminecraft.thievery.cache.Cache;

/**
 * GemInfusion's infused gems keep their base gem's MMOItem, so the category lookup prices them as the
 * base gem. Each one also carries its share of the Infusion Ticket that infused it
 * ({@link Cache#infusedGemShare()}), loose or socketed.
 */
public final class InfusedGems {

    /** Set by GemInfusion's InfusedGemBuilder on every gem it infuses. */
    static final NamespacedKey GEM_RARITY = NamespacedKey.fromString("geminfusion:gem_rarity");
    /** JSON object on a socketed item: socketed gem historic UUID -> rarity id. */
    static final NamespacedKey SOCKET_RARITIES = NamespacedKey.fromString("geminfusion:socket_rarities");
    private static final String INFUSED_DISPLAY_TYPE = "Infused Gemstone";

    private InfusedGems() {
    }

    public static boolean isInfused(ItemStack item) {
        if (!ItemValue.hasType(item)) {
            return false;
        }
        // hasType rules out air, so the item has (or gets) meta.
        if (item.getItemMeta().getPersistentDataContainer().has(GEM_RARITY, PersistentDataType.STRING)) {
            return true;
        }
        // Gems infused before GemInfusion recorded the rarity (July 2026) only carry the displayed type.
        return INFUSED_DISPLAY_TYPE.equalsIgnoreCase(NBTItem.get(item).getString("MMOITEMS_DISPLAYED_TYPE"));
    }

    /** The ticket share a loose infused gem adds on top of its base gem; 0 for anything else. */
    public static double shareFor(ItemStack item) {
        return isInfused(item) ? Cache.infusedGemShare() : 0;
    }

    /** Historic UUIDs of the socketed gems GemInfusion recorded as infused on this item. */
    public static Set<String> infusedSocketIds(ItemStack host) {
        Set<String> ids = new HashSet<>();
        if (host == null || !host.hasItemMeta()) {
            return ids;
        }
        try {
            String json = host.getItemMeta().getPersistentDataContainer().get(SOCKET_RARITIES, PersistentDataType.STRING);
            if (json == null || json.isBlank()) {
                return ids;
            }
            JsonElement parsed = JsonParser.parseString(json);
            if (!parsed.isJsonObject()) {
                return ids;
            }
            for (Map.Entry<String, JsonElement> entry : parsed.getAsJsonObject().entrySet()) {
                JsonElement rarity = entry.getValue();
                // Gson keeps JSON null as JsonNull, never a Java null.
                if (rarity.isJsonPrimitive() && rarity.getAsJsonPrimitive().isString()
                        && !rarity.getAsString().isBlank()) {
                    ids.add(entry.getKey());
                }
            }
        } catch (RuntimeException ignored) {
            // A record of the wrong PDC type throws IllegalArgumentException; price the sockets as plain gems.
            // A damaged record prices the sockets as plain gems.
        }
        return ids;
    }
}

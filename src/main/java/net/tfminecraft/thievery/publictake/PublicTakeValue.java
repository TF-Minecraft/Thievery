package net.tfminecraft.thievery.publictake;

import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;

import net.tfminecraft.thievery.category.CategoryHandler;

/**
 * The value of one item of a stack for public takes: Thievery's item value plus, for shulker boxes and bundles, the
 * value of everything inside, however deep. Anything that cannot be read, or that nests deeper or holds more than a
 * real item can, has no value and cannot be taken.
 */
public final class PublicTakeValue {

    /** No value could be given; the item cannot be taken. */
    public static final double UNKNOWN = -1;
    // A shulker in a bundle in a shulker is three levels; real items never nest deeper than this.
    static final int MAX_DEPTH = 4;
    // More stacks than a shulker box holds, summed over every level.
    static final int MAX_STACKS = 1_000;

    private PublicTakeValue() {}

    /** The value of one item of the stack, or {@link #UNKNOWN}. */
    public static double unit(ItemStack item) {
        try {
            int[] budget = { MAX_STACKS };
            return unit(item, 0, budget);
        } catch (RuntimeException e) {
            return UNKNOWN;
        }
    }

    private static double unit(ItemStack item, int depth, int[] budget) {
        if (item == null || item.getType().isAir()) {
            return 0;
        }
        double own = CategoryHandler.getPerItemValue(item);
        if (!item.hasItemMeta()) {
            return own;
        }
        ItemMeta meta = item.getItemMeta();
        ItemStack[] inside;
        if (meta instanceof BundleMeta bundle) {
            inside = bundle.getItems().toArray(ItemStack[]::new);
        } else if (meta instanceof BlockStateMeta block && block.hasBlockState()
                && block.getBlockState() instanceof ShulkerBox box) {
            inside = box.getInventory().getContents();
        } else {
            return own;
        }
        if (depth >= MAX_DEPTH) {
            return UNKNOWN;
        }
        double total = own;
        for (ItemStack inner : inside) {
            if (inner == null || inner.getType().isAir()) {
                continue;
            }
            if (--budget[0] < 0) {
                return UNKNOWN;
            }
            double value = unit(inner, depth + 1, budget);
            if (value < 0) {
                return UNKNOWN;
            }
            total += value * inner.getAmount();
        }
        return total;
    }
}

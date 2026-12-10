package net.tfminecraft.thievery.publictake;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.bukkit.Material;
import org.bukkit.block.Chest;
import org.bukkit.block.ShulkerBox;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.BlockStateMeta;
import org.bukkit.inventory.meta.BundleMeta;
import org.bukkit.inventory.meta.ItemMeta;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import net.tfminecraft.thievery.category.CategoryHandler;

class PublicTakeValueTest {
    MockedStatic<CategoryHandler> values;

    @BeforeEach
    void setUp() {
        values = mockStatic(CategoryHandler.class);
        // Diamonds are worth 10, anything else 1.
        values.when(() -> CategoryHandler.getPerItemValue(any())).thenAnswer(call -> {
            ItemStack item = call.getArgument(0);
            return item.getType() == Material.DIAMOND ? 10.0 : 1.0;
        });
    }

    @AfterEach
    void tearDown() {
        values.close();
    }

    static ItemStack plain(Material type, int amount) {
        ItemStack item = mock(ItemStack.class);
        when(item.getType()).thenReturn(type);
        when(item.getAmount()).thenReturn(amount);
        return item;
    }

    static ItemStack withMeta(Material type, ItemMeta meta) {
        ItemStack item = plain(type, 1);
        when(item.hasItemMeta()).thenReturn(true);
        when(item.getItemMeta()).thenReturn(meta);
        return item;
    }

    static ItemStack bundle(ItemStack... inside) {
        BundleMeta meta = mock(BundleMeta.class);
        when(meta.getItems()).thenReturn(java.util.Arrays.asList(inside));
        return withMeta(Material.BUNDLE, meta);
    }

    static ItemStack shulker(ItemStack... inside) {
        BlockStateMeta meta = mock(BlockStateMeta.class);
        ShulkerBox box = mock(ShulkerBox.class);
        Inventory inventory = mock(Inventory.class);
        when(meta.hasBlockState()).thenReturn(true);
        when(meta.getBlockState()).thenReturn(box);
        when(box.getInventory()).thenReturn(inventory);
        when(inventory.getContents()).thenReturn(inside);
        return withMeta(Material.SHULKER_BOX, meta);
    }

    @Test
    void plainItemsAreWorthTheirItemValue() {
        assertEquals(0, PublicTakeValue.unit(null));
        assertEquals(0, PublicTakeValue.unit(plain(Material.AIR, 1)));
        assertEquals(10, PublicTakeValue.unit(plain(Material.DIAMOND, 64)), "per item, not per stack");
        assertEquals(1, PublicTakeValue.unit(withMeta(Material.IRON_SWORD, mock(ItemMeta.class))));
        BlockStateMeta emptyShulker = mock(BlockStateMeta.class);
        assertEquals(1, PublicTakeValue.unit(withMeta(Material.SHULKER_BOX, emptyShulker)), "no block state");
        BlockStateMeta chest = mock(BlockStateMeta.class);
        when(chest.hasBlockState()).thenReturn(true);
        when(chest.getBlockState()).thenReturn(mock(Chest.class));
        assertEquals(1, PublicTakeValue.unit(withMeta(Material.CHEST, chest)), "only shulker contents count");
    }

    @Test
    void shulkersAndBundlesAddEverythingInsideHoweverDeep() {
        ItemStack inner = bundle(plain(Material.DIAMOND, 2), plain(Material.AIR, 1), null);
        // shulker 1 + diamonds 3x10 + bundle (1 + 2x10) + an empty slot
        ItemStack box = shulker(plain(Material.DIAMOND, 3), null, inner);
        assertEquals(1 + 30 + 21, PublicTakeValue.unit(box));
        assertEquals(1, PublicTakeValue.unit(bundle()), "an empty bundle is just the bundle");
    }

    @Test
    void tooDeepTooFullOrUnreadableItemsCannotBeValued() {
        ItemStack nested = plain(Material.DIAMOND, 1);
        for (int level = 0; level < PublicTakeValue.MAX_DEPTH; level++) {
            nested = bundle(nested);
        }
        assertEquals(1 + 1 + 1 + 1 + 10, PublicTakeValue.unit(nested), "as deep as real items go");
        assertEquals(PublicTakeValue.UNKNOWN, PublicTakeValue.unit(bundle(nested)));
        assertEquals(PublicTakeValue.UNKNOWN, PublicTakeValue.unit(shulker(bundle(nested))), "inside a valued shulker");

        List<ItemStack> many = new ArrayList<>(Collections.nCopies(PublicTakeValue.MAX_STACKS, plain(Material.STONE, 1)));
        assertEquals(1 + PublicTakeValue.MAX_STACKS, PublicTakeValue.unit(shulker(many.toArray(ItemStack[]::new))));
        many.add(plain(Material.STONE, 1));
        assertEquals(PublicTakeValue.UNKNOWN, PublicTakeValue.unit(shulker(many.toArray(ItemStack[]::new))));

        ItemStack broken = plain(Material.BUNDLE, 1);
        when(broken.hasItemMeta()).thenReturn(true);
        when(broken.getItemMeta()).thenThrow(new IllegalStateException("bad component"));
        assertEquals(PublicTakeValue.UNKNOWN, PublicTakeValue.unit(broken));
    }
}

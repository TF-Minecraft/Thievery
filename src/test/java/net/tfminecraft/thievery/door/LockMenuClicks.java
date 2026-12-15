package net.tfminecraft.thievery.door;

import static org.mockito.Mockito.*;

import java.util.Map;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.mockito.ArgumentCaptor;

import net.tfminecraft.thievery.TestInventories;

/** Clicks in the lock menu a mocked player has open. */
public final class LockMenuClicks {

    private LockMenuClicks() {}

    /** The menu opened last. */
    public static Inventory opened(Player player) {
        ArgumentCaptor<Inventory> menus = ArgumentCaptor.forClass(Inventory.class);
        verify(player, atLeastOnce()).openInventory(menus.capture());
        return menus.getValue();
    }

    /** Chooses a setting, and confirms it if the menu asks. */
    public static void pick(Player player, LockState state) {
        Inventory menu = opened(player);
        World world = player.getLocation().getWorld();
        when(player.getWorld()).thenReturn(world);
        click(player, menu, LockMenu.BUTTONS.entrySet().stream().filter(button -> button.getValue() == state)
                .map(Map.Entry::getKey).findFirst().orElseThrow());
        click(player, menu, LockMenu.CONFIRM);
    }

    static InventoryClickEvent click(Player player, Inventory menu, int slot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class, RETURNS_DEEP_STUBS);
        Inventory top = TestInventories.withHolderLookup(menu);
        when(event.getView().getTopInventory()).thenReturn(top);
        when(event.getRawSlot()).thenReturn(slot);
        when(event.getWhoClicked()).thenReturn(player);
        new LockMenu().onClick(event);
        return event;
    }
}

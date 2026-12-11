package net.tfminecraft.thievery.clue;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.*;
import org.junit.jupiter.api.*;
import org.mockito.*;

class ClearCluesManagerTest {
    MockedStatic<ClearCluesResolver> resolver;
    Player player;
    ClearCluesManager manager;
    net.tfminecraft.thievery.Targeting targeting;

    @BeforeEach void setup() {
        resolver = mockStatic(ClearCluesResolver.class);
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        targeting = new net.tfminecraft.thievery.Targeting(id -> false);
        manager = new ClearCluesManager(targeting);
    }
    @AfterEach void close() { resolver.close(); }
    PlayerInteractEvent event(Action action,Block block) { var event=mock(PlayerInteractEvent.class); when(event.getAction()).thenReturn(action); when(event.getPlayer()).thenReturn(player); when(event.getClickedBlock()).thenReturn(block); return event; }
    @Test void onlyAwaitedBlockRightClicksConsumeSelectionMode() {
        var block=mock(Block.class); var before=event(Action.RIGHT_CLICK_BLOCK,block); manager.onPlayerInteract(before); verify(before,never()).setCancelled(true);
        manager.startAwaiting(player); var left=event(Action.LEFT_CLICK_BLOCK,block); manager.onPlayerInteract(left); verify(left,never()).setCancelled(true);
        var missing=event(Action.RIGHT_CLICK_BLOCK,null); manager.onPlayerInteract(missing); verify(missing,never()).setCancelled(true);
        var selected=event(Action.RIGHT_CLICK_BLOCK,block); resolver.when(()->ClearCluesResolver.resolve(block)).thenReturn(Optional.empty()); manager.onPlayerInteract(selected);
        verify(selected).setCancelled(true);  verify(player).sendMessage("§cThat block is not a door or container.");
        clearInvocations(selected); manager.onPlayerInteract(selected); verify(selected,never()).setCancelled(true);
    }
    @Test void deniedTargetsAreNotClearedAndAuthorizedTargetsReportRemovedCount() {
        var block=mock(Block.class); var target=mock(ClearCluesResolver.ClearCluesTarget.class); resolver.when(()->ClearCluesResolver.resolve(block)).thenReturn(Optional.of(target));
        manager.startAwaiting(player); manager.onPlayerInteract(event(Action.RIGHT_CLICK_BLOCK,block)); verify(player).sendMessage("§cYou cannot clear clues from this block."); resolver.verify(()->ClearCluesResolver.clearLinkedClues(target),never());
        when(player.hasPermission("thievery.admin")).thenReturn(true); resolver.when(()->ClearCluesResolver.canClear(player,target,true)).thenReturn(true); resolver.when(()->ClearCluesResolver.clearLinkedClues(target)).thenReturn(3);
        manager.startAwaiting(player); manager.onPlayerInteract(event(Action.RIGHT_CLICK_BLOCK,block)); verify(player).sendMessage("§a[Thievery] Removed §e3§a clue(s).");
    }
    @Test void cluesCannotBeClearedWhileLocksAreStartingUp() {
        var block=mock(Block.class); net.tfminecraft.thievery.owner.LockGuard.enter("test");
        manager.startAwaiting(player); var selected=event(Action.RIGHT_CLICK_BLOCK,block); manager.onPlayerInteract(selected);
        verify(selected).setCancelled(true); verify(player).sendMessage("§cLocks are starting up. Try again shortly."); resolver.verifyNoInteractions();
    }
    @Test void quitAndExpiryClearSelection() {
        manager.startAwaiting(player);
        manager.onPlayerQuit(new PlayerQuitEvent(player, (String) null));
        targeting.tick(Long.MAX_VALUE);
        verify(player, never()).sendMessage(contains("expired"));
        manager.startAwaiting(player);
        targeting.tick(0);
        targeting.tick(Long.MAX_VALUE);
        verify(player).sendMessage(contains("expired"));
    }

    @Test void switchingModesAndSneakingOnlyCancelTheCurrentSelection() {
        var mode = net.tfminecraft.thievery.Targeting.Mode.ROBBERY;
        targeting.start(player, mode);
        manager.startAwaiting(player);
        assertFalse(targeting.awaiting(player.getUniqueId(), mode));
        var off = event(Action.RIGHT_CLICK_BLOCK, mock(Block.class));
        when(off.getHand()).thenReturn(org.bukkit.inventory.EquipmentSlot.OFF_HAND);
        manager.onPlayerInteract(off);
        verify(off, never()).setCancelled(true);
        var sneak = mock(PlayerToggleSneakEvent.class);
        when(sneak.getPlayer()).thenReturn(player);
        targeting.onSneak(sneak);
        when(sneak.isSneaking()).thenReturn(true);
        targeting.onSneak(sneak);
        targeting.onSneak(sneak);
        manager.cancelTarget(player);
        verify(player).sendMessage(contains("cancelled"));
        var occupied = new java.util.concurrent.atomic.AtomicBoolean();
        var selection = new net.tfminecraft.thievery.Targeting(id -> occupied.get());
        selection.start(player, mode);
        occupied.set(true);
        selection.cancel(player, net.tfminecraft.thievery.Targeting.Mode.CLUES);
        selection.cancel(player, mode);
        verify(player, times(2)).sendMessage(contains("cancelled"));
        occupied.set(false);
        assertFalse(selection.awaiting(player.getUniqueId(), mode));
        selection.start(player, mode);
        occupied.set(true);
        selection.tick(0);
        occupied.set(false);
        assertFalse(selection.awaiting(player.getUniqueId(), mode));
        new ClearCluesManager(new net.tfminecraft.thievery.Targeting(id -> true)).startAwaiting(player);
        verify(player).sendMessage(contains("already busy"));
    }

}

package net.tfminecraft.thievery.clue;

import net.tfminecraft.thievery.Targeting;
import net.tfminecraft.thievery.Targeting.Mode;
import org.bukkit.inventory.EquipmentSlot;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import net.tfminecraft.thievery.clue.ClearCluesResolver;
import net.tfminecraft.thievery.clue.ClearCluesResolver.ClearCluesTarget;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;

public class ClearCluesManager implements Listener {

    private final Targeting targeting;

    public ClearCluesManager(Targeting targeting) {
        this.targeting = targeting;
    }

    public void startAwaiting(Player player) {
        if (!targeting.start(player, Mode.CLUES)) return;
        Texts.info(player, "clues.start");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerInteract(PlayerInteractEvent event) {
        if (event.getHand() == EquipmentSlot.OFF_HAND || event.getAction() != Action.RIGHT_CLICK_BLOCK) {
            return;
        }
        Player player = event.getPlayer();
        UUID playerId = player.getUniqueId();
        if (!targeting.awaiting(playerId, Mode.CLUES)) {
            return;
        }
        if (event.getClickedBlock() == null) {
            return;
        }

        event.setCancelled(true);
        targeting.clear(playerId);
        if (LockGuard.guarded()) {
            Texts.denied(player, "general.locks-starting");
            return;
        }

        Optional<ClearCluesTarget> target = ClearCluesResolver.resolve(event.getClickedBlock());
        if (target.isEmpty()) {
            Texts.denied(player, "clues.not-lockable");
            return;
        }

        boolean admin = player.hasPermission("thievery.admin");
        if (!ClearCluesResolver.canClear(player, target.get(), admin)) {
            Texts.error(player, "clues.refused");
            return;
        }

        int removed = ClearCluesResolver.clearLinkedClues(target.get());
        Texts.success(player, "clues.cleared", Arg.text("count", removed));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        targeting.clear(event.getPlayer().getUniqueId());
    }

    public void cancelTarget(Player player) {
        targeting.cancel(player, Mode.CLUES);
    }
}

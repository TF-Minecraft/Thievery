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
import net.tfminecraft.thievery.utils.ThieveryTexts;

public class ClearCluesManager implements Listener {

    private final Targeting targeting;

    public ClearCluesManager(Targeting targeting) {
        this.targeting = targeting;
    }

    public void startAwaiting(Player player) {
        if (!targeting.start(player, Mode.CLUES)) return;
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.WARN + "Right-click a door or container to clear linked clues."));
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
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }

        Optional<ClearCluesTarget> target = ClearCluesResolver.resolve(event.getClickedBlock());
        if (target.isEmpty()) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "That block is not a door or container."));
            return;
        }

        boolean admin = player.hasPermission("thievery.admin");
        if (!ClearCluesResolver.canClear(player, target.get(), admin)) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "You cannot clear clues from this block."));
            return;
        }

        int removed = ClearCluesResolver.clearLinkedClues(target.get());
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "[Thievery] Removed " + ThieveryTexts.WARN + removed
                + ThieveryTexts.SUCCESS + " clue(s)."));
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        targeting.clear(event.getPlayer().getUniqueId());
    }

    public void cancelTarget(Player player) {
        targeting.cancel(player, Mode.CLUES);
    }

}

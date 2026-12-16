package net.tfminecraft.thievery.door;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.entity.Player;

import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.database.Database;
import net.tfminecraft.thievery.player.PlayerData;
import net.tfminecraft.thievery.utils.Texts;

public final class FactionLockTutorial {

    private static final Map<UUID, Long> lastSentAt = new ConcurrentHashMap<>();

    private FactionLockTutorial() {}

    public static void onLockState(Player player, LockState lockState) {
        if (player == null || lockState != LockState.FACTION) {
            return;
        }
        UUID playerId = player.getUniqueId();
        long now = System.currentTimeMillis();
        if (!FactionLockWarningGate.shouldSend(isDismissed(playerId), lastSentAt.get(playerId), now)) {
            return;
        }
        lastSentAt.put(playerId, now);
        Texts.warning(player, "lock.faction-warning");
    }

    public static void dismiss(Player player) {
        UUID playerId = player.getUniqueId();
        PlayerData data = Thievery.getPlayerManager().get(playerId);
        data.setFactionLockWarningDismissed(true);
        Database.savePlayerData(data);
        lastSentAt.remove(playerId);
    }

    private static boolean isDismissed(UUID playerId) {
        return Thievery.getPlayerManager().get(playerId).isFactionLockWarningDismissed();
    }
}

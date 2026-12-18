package net.tfminecraft.thievery.door;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.bukkit.entity.Player;

import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.database.Database;
import net.tfminecraft.thievery.player.PlayerData;
import net.tfminecraft.thievery.utils.Texts;

/** The one-time warnings for the faction and realm locks, each dismissed on its own. */
public final class FactionLockTutorial {

    private static final Map<String, Long> lastSentAt = new ConcurrentHashMap<>();

    private FactionLockTutorial() {}

    public static void onLockState(Player player, LockState lockState) {
        if (player == null || (lockState != LockState.FACTION && lockState != LockState.REALM)) {
            return;
        }
        UUID playerId = player.getUniqueId();
        String key = playerId + ":" + lockState;
        long now = System.currentTimeMillis();
        if (!FactionLockWarningGate.shouldSend(isDismissed(playerId, lockState), lastSentAt.get(key), now)) {
            return;
        }
        lastSentAt.put(key, now);
        Texts.warning(player, lockState == LockState.REALM ? "lock.realm-warning" : "lock.faction-warning");
    }

    public static void dismiss(Player player) {
        dismiss(player, LockState.FACTION);
    }

    public static void dismiss(Player player, LockState lockState) {
        UUID playerId = player.getUniqueId();
        PlayerData data = Thievery.getPlayerManager().get(playerId);
        if (lockState == LockState.REALM) {
            data.setRealmLockWarningDismissed(true);
        } else {
            data.setFactionLockWarningDismissed(true);
        }
        Database.savePlayerData(data);
        lastSentAt.remove(playerId + ":" + lockState);
    }

    private static boolean isDismissed(UUID playerId, LockState lockState) {
        PlayerData data = Thievery.getPlayerManager().get(playerId);
        return lockState == LockState.REALM ? data.isRealmLockWarningDismissed() : data.isFactionLockWarningDismissed();
    }
}

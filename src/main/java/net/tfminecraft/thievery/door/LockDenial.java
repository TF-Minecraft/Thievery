package net.tfminecraft.thievery.door;

import java.util.List;

import org.bukkit.Material;
import org.bukkit.entity.Player;

import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.utils.Texts;

/** In-world lines for a lock that turns a player away, shared by containers and displays. */
public final class LockDenial {

    private LockDenial() {}

    /** Tells them in the action bar; the pick hint only applies to personal locks a thief can pick. */
    public static void send(Player player, LockState state, boolean pickable) {
        String key = switch (state) {
            case GUILD -> "guild";
            case FACTION -> "faction";
            case REALM -> "realm";
            default -> pickable ? "private-pickable" : "private";
        };
        Texts.denied(player, "lock.denied." + key);
    }

    public static void sendNotOwner(Player player) {
        Texts.error(player, "lock.not-owner");
    }

    /** Why a player who may not change this lock cannot: it belongs to a guild or faction, or to someone else. */
    static void sendNotController(Player player, List<Lock> locks) {
        Texts.error(player, locks.stream().filter(Lock::communal).findFirst()
                .map(lock -> switch (lock.state()) {
                    case GUILD -> "lock.guild-owned";
                    case REALM -> "lock.realm-owned";
                    default -> "lock.faction-owned";
                })
                .orElse("lock.not-owner"));
    }

    public static void sendAlreadyOpen(Player player) {
        Texts.denied(player, "lock.already-open");
    }

    /** Chest lockpicking skips the configured excluded container materials. */
    public static boolean chestPickable(Material type) {
        return !Parameters.excludedContainerMaterials.contains(type);
    }

    /** Stricter of the halves that turn the player away: private, then guild, faction and realm. */
    static LockState deniedState(Player player, ContainerData left, ContainerData right) {
        LockState state = LockState.PUBLIC;
        for (ContainerData half : new ContainerData[] { left, right }) {
            if (!half.canAccess(player) && half.getLockState().ordinal() < state.ordinal()) {
                state = half.getLockState();
            }
        }
        return state;
    }
}

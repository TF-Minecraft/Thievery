package net.tfminecraft.thievery.door;

import org.bukkit.entity.Player;

import net.tfminecraft.thievery.owner.LockGroups;
import net.tfminecraft.thievery.owner.LockOwner;

/**
 * Who a lockable belongs to: its recorded character (or the server), its state and the guild or faction it is bound
 * to. While it is bound the group owns it and the character is only kept on record.
 */
public record Lock(LockOwner owner, LockState state, String group) {

    public boolean owned() {
        return owner != null;
    }

    /** Whether a guild or faction owns this lock. */
    public boolean communal() {
        return LockGroups.communal(state, group);
    }

    /** Whether both belong to the same guild or the same faction at the same setting, whoever is on record. */
    public boolean sharesGroup(Lock other) {
        return communal() && state == other.state && group.equals(other.group);
    }

    public boolean canAccess(Player player) {
        return LockAccess.canAccess(player, owner, state, group);
    }

    public boolean isControlledBy(Player player) {
        return LockAccess.controls(player, owner, state, group);
    }
}

package net.tfminecraft.thievery.door;

import java.util.UUID;

import org.bukkit.entity.Player;

import net.tfminecraft.thievery.owner.LockOwner;

public class EntityLockData {

    private final UUID entityId;
    private LockOwner owner;
    private LockState lockState = LockState.DEFAULT;
    // As for containers: the group a GUILD or FACTION lock was set to, or null to follow the owner's lock guild.
    private String lockGroup;
    private boolean unreadable;

    public EntityLockData(UUID entityId) {
        this.entityId = entityId;
    }

    public EntityLockData(UUID entityId, LockOwner owner) {
        this.entityId = entityId;
        this.owner = owner;
    }

    /** A record that could not be read: locked, owner unresolved. */
    public static EntityLockData unreadable(UUID entityId) {
        EntityLockData data = new EntityLockData(entityId, LockOwner.unreadable());
        data.lockState = LockState.PRIVATE;
        data.unreadable = true;
        return data;
    }

    public UUID getEntityId() {
        return entityId;
    }

    public LockOwner getOwner() {
        return owner;
    }

    public void setOwner(LockOwner owner) {
        this.owner = owner;
        this.unreadable = false;
    }

    public boolean isUnreadable() {
        return unreadable;
    }

    public boolean canAccess(Player player) {
        return LockAccess.canAccess(player, owner, lockState, lockGroup);
    }

    /** Whether the player may rotate or hand on this lock: the owner while it still lets them in. */
    public boolean isControlledBy(Player player) {
        return LockAccess.controls(player, owner, lockState, lockGroup);
    }

    /** Whether the player may take this lock over as the leader of the faction it is bound to. */
    public boolean isLedBy(Player player) {
        return LockAccess.leadsGroup(player, owner, lockState, lockGroup);
    }

    public String getLockGroup() {
        return lockGroup;
    }

    public void setLockGroup(String lockGroup) {
        this.lockGroup = lockGroup;
    }

    public LockState getLockState() {
        return lockState;
    }

    public void setLockState(LockState lockState) {
        this.lockState = lockState == null ? LockState.DEFAULT : lockState;
    }

    /** Moves to the next state and binds a GUILD or FACTION lock to the owner's current group. */
    public LockState rotateLockState() {
        lockState = lockState.next();
        lockGroup = LockAccess.groupFor(owner, lockState);
        return lockState;
    }
}

package net.tfminecraft.thievery.door;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Player;

import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockRecords;

public class ContainerData {

    private Location location;
    private LockOwner owner;
    private LockState lockState = LockState.DEFAULT;
    private Map<UUID, String> accessMap = new HashMap<>();
    // The guild incarnation or faction ID a GUILD or FACTION lock was set to; null follows the owner's lock guild.
    private String lockGroup;
    // Unreadable records load locked and are never written back; only staff can replace them.
    private boolean unreadable;
    // A classification made while identity was unavailable; it must not be cached or acted on as final.
    private boolean provisional;
    // The record as last read or saved (null for no file) and the writer stamp then; a negative stamp means unknown.
    private LockRecords.Container stored;
    private long storedAt = -1;

    public ContainerData(Location location) {
        this.location = location;
    }

    public ContainerData(Location location, LockOwner owner) {
        this.location = location;
        this.owner = owner;
    }

    /** A record that could not be read: locked, owner unresolved. */
    public static ContainerData unreadable(Location location) {
        ContainerData data = new ContainerData(location, LockOwner.unreadable());
        data.lockState = LockState.PRIVATE;
        data.unreadable = true;
        return data;
    }

    public Location getLocation() {
        return location;
    }

    public LockOwner getOwner() {
        return owner;
    }

    public boolean isOwned() {
        return owner != null;
    }

    public boolean canAccess(Player p) {
        return LockAccess.canAccess(p, owner, lockState, lockGroup);
    }

    /** Whether the player may rotate or hand on this lock: the owner while it still lets them in. */
    public boolean isControlledBy(Player p) {
        return LockAccess.controls(p, owner, lockState, lockGroup);
    }

    /** Whether the player may take this lock over as the leader of the faction it is bound to. */
    public boolean isLedBy(Player p) {
        return LockAccess.leadsGroup(p, owner, lockState, lockGroup);
    }

    public String getLockGroup() {
        return lockGroup;
    }

    public void setLockGroup(String lockGroup) {
        this.lockGroup = lockGroup;
    }

    public void setOwner(LockOwner owner) {
        this.owner = owner;
        this.unreadable = false;
        this.provisional = false;
    }

    public boolean isUnreadable() {
        return unreadable;
    }

    public boolean isProvisional() {
        return provisional;
    }

    void setProvisional(boolean provisional) {
        this.provisional = provisional;
    }

    void remember(LockRecords.Container stored, long storedAt) {
        this.stored = stored;
        this.storedAt = storedAt;
    }

    LockRecords.Container stored() {
        return stored;
    }

    long storedAt() {
        return storedAt;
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

    public void updateAccess(UUID playerUUID, String date) {
        accessMap.put(playerUUID, date);
    }

    public String getLastAccess(UUID playerUUID) {
        return accessMap.get(playerUUID);
    }

    public Map<UUID, String> getAccessMap() {
        return accessMap;
    }

    public void setAccessMap(Map<UUID, String> accessMap) {
        this.accessMap = accessMap;
    }
}

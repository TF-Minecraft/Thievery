package net.tfminecraft.thievery.door;

import static net.tfminecraft.thievery.testsupport.FactionFixture.co;
import net.tfminecraft.thievery.owner.LockOwner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

class LockDataTest {
    @Test
    void doorRetainsLockIdentityAndAllowsExpiryToBeCleared() {
        Location location = new Location(null, 1, 2, 3);
        UUID owner = UUID.randomUUID();
        DoorData door = new DoorData(location, "bronze", 0.75,co( owner));
        assertSame(location, door.getLocation());
        assertEquals("bronze", door.getKey());
        assertEquals(0.75, door.getStrength());
        assertEquals(co(owner), door.getOwner());
        assertFalse(door.isUnreadable());
        assertNull(door.getUnlockExpiryMs());
        door.setUnlockExpiryMs(123456L);
        assertEquals(123456L, door.getUnlockExpiryMs());
        door.setUnlockExpiryMs(null);
        assertNull(door.getUnlockExpiryMs());
        DoorData unreadable = DoorData.unreadable(location, "kept", 0.6);
        assertEquals(0.6, unreadable.getStrength());
        assertTrue(Double.isNaN(DoorData.unreadable(location, null, null).getStrength()));
        assertTrue(unreadable.isUnreadable());
        assertEquals(LockOwner.unreadable(), unreadable.getOwner());
        assertEquals("kept", unreadable.getKey());
        unreadable.setOwner(LockOwner.server());
        assertFalse(unreadable.isUnreadable());
        assertEquals(LockOwner.server(), unreadable.getOwner());
    }

    @Test
    void entityOwnershipCanBeAssignedTransferredAndRemoved() {
        UUID entityId = UUID.randomUUID();
        UUID owner = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(owner);
        EntityLockData lock = new EntityLockData(entityId);
        assertEquals(entityId, lock.getEntityId());
        assertNull(lock.getOwner());
        lock.setOwner(co(owner));
        assertEquals(co(owner), lock.getOwner());
        lock.setOwner(null);
        assertNull(lock.getOwner());
        assertEquals(co(owner), new EntityLockData(entityId,co( owner)).getOwner());
        EntityLockData unreadable = EntityLockData.unreadable(entityId);
        assertTrue(unreadable.isUnreadable());
        assertEquals(LockState.PRIVATE, unreadable.getLockState());
        unreadable.setOwner(LockOwner.server());
        assertFalse(unreadable.isUnreadable());
    }

    @Test
    void entityAccessDelegatesCurrentOwnerAndStateAndPropagatesDecision() {
        Player player = mock(Player.class);
        UUID owner = UUID.randomUUID();
        EntityLockData lock = new EntityLockData(UUID.randomUUID(),co( owner));
        assertEquals(LockState.DEFAULT, lock.getLockState());
        lock.setLockState(LockState.GUILD);
        assertEquals(LockState.GUILD, lock.getLockState());
        try (MockedStatic<LockAccess> access = mockStatic(LockAccess.class)) {
            access.when(() -> LockAccess.canAccess(player, co(owner), LockState.GUILD, null)).thenReturn(true);
            assertTrue(lock.canAccess(player));
            access.verify(() -> LockAccess.canAccess(player, co(owner), LockState.GUILD, null));
            lock.setLockState(LockState.PRIVATE);
            assertFalse(lock.canAccess(player));
            access.verify(() -> LockAccess.canAccess(player, co(owner), LockState.PRIVATE, null));
        }
        lock.setLockState(null);
        assertEquals(LockState.DEFAULT, lock.getLockState());
    }

    @Test
    void containerOwnershipCanBeAssignedTransferredAndRemoved() {
        Location location = new Location(null, 4, 5, 6);
        UUID owner = UUID.randomUUID();
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(owner);
        ContainerData container = new ContainerData(location);
        assertSame(location, container.getLocation());
        assertNull(container.getOwner());
        assertFalse(container.isOwned());
        container.setOwner(co(owner));
        assertEquals(co(owner), container.getOwner());
        assertTrue(container.isOwned());
        container.setOwner(null);
        assertFalse(container.isOwned());
        assertEquals(co(owner), new ContainerData(location,co( owner)).getOwner());
        ContainerData unreadable = ContainerData.unreadable(location);
        assertTrue(unreadable.isUnreadable());
        assertEquals(LockOwner.unreadable(), unreadable.getOwner());
        assertEquals(LockState.PRIVATE, unreadable.getLockState());
        unreadable.setOwner(LockOwner.server());
        assertFalse(unreadable.isUnreadable());
        assertFalse(unreadable.isProvisional());
    }

    @Test
    void containerAccessDelegatesCurrentOwnerAndStateAndPropagatesDecision() {
        Player player = mock(Player.class);
        UUID owner = UUID.randomUUID();
        ContainerData container = new ContainerData(new Location(null, 0, 0, 0),co( owner));
        assertEquals(LockState.DEFAULT, container.getLockState());
        container.setLockState(LockState.FACTION);
        assertEquals(LockState.FACTION, container.getLockState());
        try (MockedStatic<LockAccess> access = mockStatic(LockAccess.class)) {
            access.when(() -> LockAccess.canAccess(player, co(owner), LockState.FACTION, null)).thenReturn(true);
            assertTrue(container.canAccess(player));
            access.verify(() -> LockAccess.canAccess(player, co(owner), LockState.FACTION, null));
            container.setLockState(LockState.PRIVATE);
            assertFalse(container.canAccess(player));
            access.verify(() -> LockAccess.canAccess(player, co(owner), LockState.PRIVATE, null));
        }
        container.setLockState(null);
        assertEquals(LockState.DEFAULT, container.getLockState());
    }

    @Test
    void containerAccessHistoryUpdatesOnlyTheGivenPlayerAndSupportsLoadedMaps() {
        ContainerData container = new ContainerData(new Location(null, 0, 0, 0));
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        assertTrue(container.getAccessMap().isEmpty());
        assertNull(container.getLastAccess(first));
        container.updateAccess(first, "2026-09-25");
        container.updateAccess(second, "2026-09-24");
        container.updateAccess(first, "2026-09-26");
        assertEquals("2026-09-26", container.getLastAccess(first));
        assertEquals("2026-09-24", container.getLastAccess(second));
        Map<UUID, String> loaded = new HashMap<>(Map.of(first, "loaded"));
        container.setAccessMap(loaded);
        assertEquals("loaded", container.getLastAccess(first));
        assertNull(container.getLastAccess(second));
        assertEquals(loaded, container.getAccessMap());
    }

    @Test
    void lockProfilesKeepIdentityAndClampNegativeMultipliersIndependently() {
        LockTypeProfile identity = LockTypeProfile.IDENTITY;
        assertEquals(1, identity.budgetMultiplier());
        assertEquals(1, identity.riskMultiplier());
        assertTrue(identity.criticalRisk());
        assertEquals(1, identity.breakChanceMultiplier());
        LockTypeProfile custom = new LockTypeProfile(2, 0.5, false, 3);
        assertEquals(2, custom.budgetMultiplier());
        assertEquals(0.5, custom.riskMultiplier());
        assertFalse(custom.criticalRisk());
        assertEquals(3, custom.breakChanceMultiplier());
        LockTypeProfile clamped = new LockTypeProfile(-1, -2, true, -3);
        assertEquals(0, clamped.budgetMultiplier());
        assertEquals(0, clamped.riskMultiplier());
        assertTrue(clamped.criticalRisk());
        assertEquals(0, clamped.breakChanceMultiplier());
    }
    @Test
    void groupLocksAskWithTheirStoredGroupAndTakeAWholeLockAtOnce() {
        Player player = mock(Player.class);
        UUID owner = UUID.randomUUID();
        ContainerData container = new ContainerData(new Location(null, 0, 0, 0), co(owner));
        EntityLockData entity = new EntityLockData(UUID.randomUUID(), co(owner));
        container.setLockState(LockState.FACTION);
        entity.setLockState(LockState.FACTION);
        container.setLockGroup("realm");
        entity.setLockGroup("realm");
        assertEquals("realm", container.getLockGroup());
        assertEquals("realm", entity.getLockGroup());
        try (MockedStatic<LockAccess> access = mockStatic(LockAccess.class)) {
            access.when(() -> LockAccess.canAccess(player, co(owner), LockState.FACTION, "realm")).thenReturn(true);
            access.when(() -> LockAccess.controls(player, co(owner), LockState.FACTION, "realm")).thenReturn(true);
            for (var lock : new Object[] { container, entity }) {
                boolean isContainer = lock instanceof ContainerData;
                assertTrue(isContainer ? container.canAccess(player) : entity.canAccess(player));
                assertTrue(isContainer ? container.isControlledBy(player) : entity.isControlledBy(player));
            }
            Lock held = new Lock(co(owner), LockState.FACTION, "realm");
            assertEquals(held, container.lock());
            assertEquals(held, entity.lock());
            assertTrue(held.canAccess(player));
            assertTrue(held.isControlledBy(player));
        }
        Lock next = new Lock(LockOwner.server(), LockState.GUILD, "inc");
        container.apply(next);
        entity.apply(next);
        assertEquals(next, container.lock());
        assertEquals(next, entity.lock());
        assertFalse(new Lock(null, LockState.PUBLIC, null).owned());
        assertTrue(next.owned());
    }

    @Test
    void locksShareAGroupOnlyWhenTheSameGroupOwnsBothAtTheSameSetting() {
        Lock ours = new Lock(co(UUID.randomUUID()), LockState.FACTION, "realm");
        assertTrue(ours.communal());
        assertTrue(ours.sharesGroup(new Lock(co(UUID.randomUUID()), LockState.FACTION, "realm")));
        assertFalse(ours.sharesGroup(new Lock(ours.owner(), LockState.FACTION, "other")));
        assertFalse(ours.sharesGroup(new Lock(ours.owner(), LockState.GUILD, "realm")));
        assertFalse(ours.sharesGroup(new Lock(ours.owner(), LockState.FACTION, null)));
        Lock unbound = new Lock(ours.owner(), LockState.FACTION, null);
        assertFalse(unbound.communal());
        assertFalse(unbound.sharesGroup(unbound));
    }
}

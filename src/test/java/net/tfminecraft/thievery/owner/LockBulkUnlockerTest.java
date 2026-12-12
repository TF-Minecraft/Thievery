package net.tfminecraft.thievery.owner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.testsupport.FactionFixture;
import net.tfminecraft.thievery.testsupport.FakeGuilds;

class LockBulkUnlockerTest {

    @TempDir Path temp;
    World world;
    World otherWorld;
    LockStores stores;
    LockBulkUnlocker unlocker;
    FactionFixture identity;
    FakeGuilds guilds;
    Player staff;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        world = MockBukkit.getMock().addSimpleWorld("world");
        otherWorld = MockBukkit.getMock().addSimpleWorld("nether");
        stores = new LockStores(
                temp.resolve("data"),
                temp.resolve("door-data"),
                temp.resolve("entities"),
                temp.resolve("migrations"));
        unlocker = new LockBulkUnlocker(stores, Logger.getLogger("test"));
        identity = new FactionFixture();
        guilds = FakeGuilds.install();
        staff = mock(Player.class);
        when(staff.getName()).thenReturn("Helper");
    }

    @AfterEach
    void tearDown() {
        LockFileWriter.flush();
        identity.close();
        MockBukkit.unmock();
    }

    @Test
    void unlocksPrivateKeyedAndDisbandedGroupLocksByOwnerAndSkipsActiveGroupAndPublic() throws Exception {
        UUID banned = UUID.randomUUID();
        UUID other = UUID.randomUUID();
        guilds.member(other, "g-active", "active_faction");

        Path privContainer = writeContainer(10, 64, 10, LockOwner.character(banned), LockState.PRIVATE, null);
        Path pubContainer = writeContainer(11, 64, 10, LockOwner.character(banned), LockState.PUBLIC, null);
        Path activeFactionContainer = writeContainer(12, 64, 10, LockOwner.character(banned), LockState.FACTION, "active_faction");
        Path disbandedFactionContainer = writeContainer(13, 64, 10, LockOwner.character(banned), LockState.FACTION, "old_faction");
        Path otherContainer = writeContainer(14, 64, 10, LockOwner.character(other), LockState.PRIVATE, null);
        Path keyedDoor = writeDoor(15, 64, 10, LockOwner.character(banned));
        Path otherDoor = writeDoor(16, 64, 10, LockOwner.character(other));
        UUID dispId = UUID.randomUUID();
        Path privDisplay = writeEntity(dispId, LockOwner.character(banned), LockState.PRIVATE, null);

        LockBulkUnlocker.Target target = LockBulkUnlocker.Target.owner(Set.of(banned), "owner Banned");

        // Dry run leaves everything intact
        LockBulkUnlocker.Result preview = unlocker.run(staff, target, null, true);
        assertTrue(preview.dryRun());
        assertEquals(2, preview.containers());
        assertEquals(1, preview.doors());
        assertEquals(1, preview.displays());
        assertEquals(1, preview.skippedActiveGroupLocks());
        assertTrue(Files.exists(privContainer));
        assertTrue(Files.exists(keyedDoor));
        assertTrue(Files.exists(privDisplay));

        // Actual run unlocks only matching records
        LockBulkUnlocker.Result live = unlocker.run(staff, target, null, false);
        LockFileWriter.flush();
        assertFalse(live.dryRun());
        assertEquals(4, live.total());
        assertEquals(2, live.containers());
        assertEquals(1, live.doors());
        assertEquals(1, live.displays());
        assertEquals(1, live.skippedActiveGroupLocks());

        assertFalse(Files.exists(privContainer));
        assertFalse(Files.exists(disbandedFactionContainer));
        assertFalse(Files.exists(keyedDoor));
        assertFalse(Files.exists(privDisplay));

        assertTrue(Files.exists(pubContainer), "PUBLIC container should stay untouched");
        assertTrue(Files.exists(activeFactionContainer), "Active faction-bound container should be skipped");
        assertTrue(Files.exists(otherContainer), "Other owner's container should stay untouched");
        assertTrue(Files.exists(otherDoor), "Other owner's door should stay untouched");
    }

    @Test
    void unlocksDisbandedAndLiveFactionLocksWithoutTouchingOtherFactions() throws Exception {
        UUID member = UUID.randomUUID();
        UUID formerMember = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        guilds.member(member, "g-iron", "ironclad");
        guilds.member(outsider, "g-gold", "goldcrest");

        // Disbanded faction: no members in guilds, only stored lockGroup
        Path disbandedChest = writeContainer(20, 64, 20, LockOwner.character(formerMember), LockState.FACTION, "FallenRealm");
        Path disbandedDisplay = writeEntity(UUID.randomUUID(), LockOwner.character(formerMember), LockState.FACTION, "fallenrealm");
        Path otherFactionChest = writeContainer(21, 64, 20, LockOwner.character(outsider), LockState.FACTION, "goldcrest");

        LockBulkUnlocker.Result disbandedRes = unlocker.run(
                staff, LockBulkUnlocker.Target.faction("fallenrealm", "disbanded faction fallenrealm"), null, false);
        LockFileWriter.flush();
        assertEquals(1, disbandedRes.containers());
        assertEquals(1, disbandedRes.displays());
        assertFalse(Files.exists(disbandedChest));
        assertFalse(Files.exists(disbandedDisplay));
        assertTrue(Files.exists(otherFactionChest));

        // Live faction: unlocks member's private chest, keyed door, and faction chest, but not a chest bound to goldcrest
        Path memberPrivate = writeContainer(30, 64, 30, LockOwner.character(member), LockState.PRIVATE, null);
        Path memberDoor = writeDoor(31, 64, 30, LockOwner.character(member));
        Path memberOtherBound = writeContainer(32, 64, 30, LockOwner.character(member), LockState.FACTION, "goldcrest");

        LockBulkUnlocker.Result liveRes = unlocker.run(
                staff, LockBulkUnlocker.Target.faction("ironclad", "faction ironclad"), null, false);
        LockFileWriter.flush();
        assertEquals(1, liveRes.containers());
        assertEquals(1, liveRes.doors());
        assertFalse(Files.exists(memberPrivate));
        assertFalse(Files.exists(memberDoor));
        assertTrue(Files.exists(memberOtherBound), "Lock bound to another faction must not be unlocked");
    }

    @Test
    void radiusScopeFiltersByDistanceWorldAndLoadedDisplays() throws Exception {
        UUID owner = UUID.randomUUID();

        Path nearChest = writeContainer(5, 64, 5, LockOwner.character(owner), LockState.PRIVATE, null);
        Path farChest = writeContainer(200, 64, 200, LockOwner.character(owner), LockState.PRIVATE, null);
        Path otherWorldChest = writeContainer(6, 64, 5, LockOwner.character(owner), LockState.PRIVATE, null);
        OwnedLocks.put(LockStores.Store.CONTAINERS, otherWorldChest,
                OwnerCodec.store(LockOwner.character(owner)), LockState.PRIVATE, otherWorld.getName());

        ArmorStand loadedNear = world.spawn(new Location(world, 3, 64, 3), ArmorStand.class);
        Path nearDisplay = writeEntity(loadedNear.getUniqueId(), LockOwner.character(owner), LockState.PRIVATE, null);
        Path unloadedDisplay = writeEntity(UUID.randomUUID(), LockOwner.character(owner), LockState.PRIVATE, null);

        LockBulkUnlocker.RadiusScope scope = LockBulkUnlocker.RadiusScope.around(new Location(world, 0, 64, 0), 20);
        LockBulkUnlocker.Result result = unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner), "owner"), scope, false);
        LockFileWriter.flush();

        assertEquals(1, result.containers());
        assertEquals(1, result.displays());
        assertEquals(1, result.skippedUnloadedDisplays());
        assertFalse(Files.exists(nearChest));
        assertFalse(Files.exists(nearDisplay));
        assertTrue(Files.exists(farChest));
        assertTrue(Files.exists(otherWorldChest));
        assertTrue(Files.exists(unloadedDisplay));
    }

    @Test
    void skipsUnreadableFilesAndBlocksLiveRunDuringGuard() throws Exception {
        UUID owner = UUID.randomUUID();
        Path bad = stores.root(LockStores.Store.CONTAINERS).resolve("0_0").resolve("1_64_1.json");
        Files.createDirectories(bad.getParent());
        Files.writeString(bad, "{not-valid-json");

        LockBulkUnlocker.Result res = unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner), "owner"), null, true);
        assertEquals(0, res.total());
        assertEquals(1, res.unreadableSkipped());

        LockGuard.enter("test-guard");
        assertThrows(IllegalStateException.class, () -> unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner), "owner"), null, false));
    }

    private Path writeContainer(int x, int y, int z, LockOwner owner, LockState state, String group) throws Exception {
        Path file = stores.root(LockStores.Store.CONTAINERS)
                .resolve((x >> 4) + "_" + (z >> 4))
                .resolve(x + "_" + y + "_" + z + ".json");
        Files.createDirectories(file.getParent());
        byte[] bytes = LockRecords.encodeContainer(
                new LockRecords.Container(OwnerCodec.store(owner), state, Map.of(), group));
        Files.write(file, bytes);
        return file;
    }

    private Path writeDoor(int x, int y, int z, LockOwner owner) throws Exception {
        Path file = stores.root(LockStores.Store.DOORS)
                .resolve((x >> 4) + "_" + (z >> 4))
                .resolve(x + "_" + y + "_" + z + ".json");
        Files.createDirectories(file.getParent());
        byte[] bytes = LockRecords.encodeDoor(
                new LockRecords.Door(UUID.randomUUID().toString(), 50.0, OwnerCodec.store(owner), null));
        Files.write(file, bytes);
        return file;
    }

    private Path writeEntity(UUID entityId, LockOwner owner, LockState state, String group) throws Exception {
        Path file = stores.root(LockStores.Store.ENTITIES).resolve(entityId + ".json");
        Files.createDirectories(file.getParent());
        byte[] bytes = LockRecords.encodeEntity(
                new LockRecords.Entity(OwnerCodec.store(owner), state, group));
        Files.write(file, bytes);
        return file;
    }
}

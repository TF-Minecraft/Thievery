package net.tfminecraft.thievery.owner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.DoubleChestInventory;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;

import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.steal.FurnitureLockHelper;
import net.tfminecraft.thievery.testsupport.FactionFixture;
import net.tfminecraft.thievery.testsupport.FakeGuilds;
import net.tfminecraft.tlibs.character.CharacterStatus;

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
    void unlocksDisbandedAndOrphanedFactionLocksWithoutTouchingActiveMembersOrOtherFactions() throws Exception {
        UUID activeMember = UUID.randomUUID();
        UUID deadMember = UUID.randomUUID();
        UUID formerMember = UUID.randomUUID();
        UUID outsider = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(deadMember))
                .thenReturn(java.util.Optional.of(FactionFixture.info(deadMember, UUID.randomUUID(), CharacterStatus.DEAD)));
        guilds.member(activeMember, "g-iron", "ironclad");
        guilds.member(deadMember, "g-iron", "ironclad");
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

        // Live faction: unlocks FACTION-bound chest + dead member's private chest & door,
        // while preserving active member's private chest, door, active guild chest, and other-faction chest.
        Path factionBoundChest = writeContainer(29, 64, 30, LockOwner.character(activeMember), LockState.FACTION, "ironclad");
        Path activePrivate = writeContainer(30, 64, 30, LockOwner.character(activeMember), LockState.PRIVATE, null);
        Path activeDoor = writeDoor(31, 64, 30, LockOwner.character(activeMember));
        Path deadPrivate = writeContainer(32, 64, 30, LockOwner.character(deadMember), LockState.PRIVATE, null);
        Path deadDoor = writeDoor(33, 64, 30, LockOwner.character(deadMember));
        Path deadActiveGuild = writeContainer(34, 64, 30, LockOwner.character(deadMember), LockState.GUILD, "g-iron");
        Path memberOtherBound = writeContainer(35, 64, 30, LockOwner.character(deadMember), LockState.FACTION, "goldcrest");

        LockBulkUnlocker.Result liveRes = unlocker.run(
                staff, LockBulkUnlocker.Target.faction("ironclad", "faction ironclad"), null, false);
        LockFileWriter.flush();
        assertEquals(2, liveRes.containers());
        assertEquals(1, liveRes.doors());
        assertEquals(1, liveRes.skippedActiveGroupLocks());
        assertFalse(Files.exists(factionBoundChest));
        assertFalse(Files.exists(deadPrivate));
        assertFalse(Files.exists(deadDoor));
        assertTrue(Files.exists(activePrivate), "Active member's PRIVATE chest must not be unlocked");
        assertTrue(Files.exists(activeDoor), "Active member's keyed door must not be unlocked");
        assertTrue(Files.exists(deadActiveGuild), "Active guild lock must be skipped");
        assertTrue(Files.exists(memberOtherBound), "Lock bound to another faction must not be unlocked");
    }

    @Test
    void radiusScopeFiltersByDistanceWorldAndLoadedDisplays() throws Exception {
        UUID owner = UUID.randomUUID();

        // Place an actual chest at (5,64,5) in world; leave (7,64,5) as AIR (simulating unsighted lock in another world)
        world.loadChunk(0, 0);
        world.getBlockAt(5, 64, 5).setType(Material.CHEST);
        Path nearChest = writeContainer(5, 64, 5, LockOwner.character(owner), LockState.PRIVATE, null);
        Path unsightedOtherWorldChest = writeContainer(7, 64, 5, LockOwner.character(owner), LockState.PRIVATE, null);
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
        assertTrue(Files.exists(unsightedOtherWorldChest), "Unsighted lock where block is AIR in this world must not match");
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
        assertThrows(LockBulkUnlocker.GuardedException.class, () -> unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner), "owner"), null, false));
    }

    @Test
    void coversMalformedNamesUnreadableDoorsDisplaysSamplesAndGroupEdges() throws Exception {
        UUID owner = UUID.randomUUID();
        UUID dead = UUID.randomUUID();
        UUID legacy = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(dead))
                .thenReturn(Optional.of(FactionFixture.info(dead, UUID.randomUUID(), CharacterStatus.DEAD)));

        // Malformed file names in all three stores
        Files.createDirectories(stores.root(LockStores.Store.CONTAINERS).resolve("0_0"));
        Files.writeString(stores.root(LockStores.Store.CONTAINERS).resolve("0_0/bad.json"), "{}");
        Files.writeString(stores.root(LockStores.Store.CONTAINERS).resolve("0_0/a_b_c.json"), "{}");
        Files.createDirectories(stores.root(LockStores.Store.DOORS).resolve("0_0"));
        Files.writeString(stores.root(LockStores.Store.DOORS).resolve("0_0/bad.json"), "{}");
        Files.writeString(stores.root(LockStores.Store.DOORS).resolve("0_0/1_2_3.json"), "{bad");
        Files.createDirectories(stores.root(LockStores.Store.ENTITIES));
        Files.writeString(stores.root(LockStores.Store.ENTITIES).resolve("not-a-uuid.json"), "{}");
        Files.writeString(stores.root(LockStores.Store.ENTITIES).resolve(UUID.randomUUID() + ".json"), "{bad");

        // Unowned / unbound / guild / faction edge cases + >8 samples cap
        for (int i = 0; i < 9; i++) {
            writeContainer(i, 64, 0, LockOwner.character(owner), LockState.PRIVATE, null);
        }
        // Unowned container & door
        Path unownedContainer = writeContainer(50, 64, 0, null, LockState.PRIVATE, null);
        Path unownedDoor = writeDoor(51, 64, 0, null);
        // Active guild-bound display (skipped in owner mode) + out-of-radius loaded display
        guilds.founded("f-live", LockGroups.BOUND_SINCE + 1).member(owner, "g-live", "f-live");
        ArmorStand activeDisp = world.spawn(new Location(world, 2, 64, 2), ArmorStand.class);
        ArmorStand farDisp = world.spawn(new Location(world, 500, 64, 500), ArmorStand.class);
        writeEntity(activeDisp.getUniqueId(), LockOwner.character(owner), LockState.GUILD, "g-live");
        writeEntity(farDisp.getUniqueId(), LockOwner.character(owner), LockState.PRIVATE, null);
        // Unbound GUILD & FACTION locks for legacy (non-character) and character without guild
        writeContainer(60, 64, 0, LockOwner.legacy(legacy), LockState.GUILD, null);
        writeContainer(61, 64, 0, LockOwner.character(dead), LockState.GUILD, null);
        writeContainer(62, 64, 0, LockOwner.character(owner), LockState.GUILD, null);
        writeContainer(63, 64, 0, LockOwner.character(owner), LockState.FACTION, null);
        // Character in guild with no faction
        UUID noFac = UUID.randomUUID();
        guilds.member(noFac, "g-nofac", null);
        writeContainer(64, 64, 0, LockOwner.character(noFac), LockState.FACTION, null);

        LockBulkUnlocker.Result ownerRes = unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner, legacy, dead, noFac), "multi"), null, true);
        assertEquals(LockBulkUnlocker.MAX_SAMPLES, ownerRes.samples().size());
        assertEquals(2, ownerRes.unreadableSkipped());
        assertTrue(ownerRes.skippedActiveGroupLocks() >= 3);
        assertTrue(Files.exists(unownedContainer));
        assertTrue(Files.exists(unownedDoor));

        // Scope with fractional radius + active group skipped inside vs outside scope + far display skipped
        world.loadChunk(0, 0);
        for (int i = 0; i < 9; i++) {
            world.getBlockAt(i, 64, 0).setType(Material.CHEST);
        }
        LockBulkUnlocker.RadiusScope scope = LockBulkUnlocker.RadiusScope.around(new Location(world, 2, 64, 2), 12.5);
        assertTrue(scope.describe().contains("radius 12.5"));
        assertFalse(scope.containsLocation(null));
        assertFalse(scope.containsLocation(new Location(otherWorld, 2, 64, 2)));
        LockBulkUnlocker.Result scopedRes = unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner), "owner"), scope, true);
        assertEquals(9, scopedRes.containers());
        assertEquals(1, scopedRes.skippedActiveGroupLocks());

        // Character-owned door before guilds.ready = false, plus a dead member who owns ONLY a door (no containers)
        UUID doorOnlyDead = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(doorOnlyDead))
                .thenReturn(Optional.of(FactionFixture.info(doorOnlyDead, UUID.randomUUID(), CharacterStatus.DEAD)));
        guilds.member(doorOnlyDead, "g-live", "f-live");
        writeDoor(69, 64, 0, LockOwner.character(doorOnlyDead));

        // When SimpleFactions is not ready, group locks fail safe (skipped) and faction doors do not match
        guilds.ready = false;
        LockBulkUnlocker.Result degradedRes = unlocker.run(
                staff, LockBulkUnlocker.Target.owner(Set.of(owner), "owner"), null, true);
        assertTrue(degradedRes.skippedActiveGroupLocks() >= 1);
        LockBulkUnlocker.Result degradedFac = unlocker.run(
                staff, LockBulkUnlocker.Target.faction("f-live", "f-live"), null, true);
        assertEquals(0, degradedFac.doors());
        guilds.ready = true;

        // Remaining edge branches:
        // - faction mode door with non-character owner & door with dead member of different faction
        // - faction mode container with dead member in guild with no faction, disbanded guild lock, active group outside radius
        // - unsighted container in unloaded chunk within radius, OwnedLocks world sighting with AIR block & unloaded chunk
        // - display active group skipped when unloaded & outside radius, display unlocked by console actor
        UUID otherFacDead = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(otherFacDead))
                .thenReturn(Optional.of(FactionFixture.info(otherFacDead, UUID.randomUUID(), CharacterStatus.DEAD)));
        guilds.member(otherFacDead, "g-other", "f-other");
        writeDoor(70, 64, 0, LockOwner.legacy(legacy));
        writeDoor(71, 64, 0, LockOwner.character(otherFacDead));
        writeContainer(72, 64, 0, LockOwner.character(noFac), LockState.PRIVATE, null);
        writeContainer(75, 64, 0, LockOwner.character(otherFacDead), LockState.PRIVATE, null);
        writeContainer(73, 64, 0, LockOwner.character(dead), LockState.GUILD, "disbanded-inc");
        guilds.member(dead, "g-live", "f-live");
        writeContainer(74, 64, 0, LockOwner.character(dead), LockState.GUILD, "disbanded-inc");
        writeContainer(500, 64, 500, LockOwner.character(owner), LockState.GUILD, "g-live");
        LockBulkUnlocker.Result facEdge = unlocker.run(
                staff, LockBulkUnlocker.Target.faction("f-live", "f-live"), null, true);
        assertTrue(facEdge.containers() >= 1);

        // Active group display: unloaded + far away under scope, and scope == null
        writeEntity(UUID.randomUUID(), LockOwner.character(owner), LockState.GUILD, "g-live");
        ArmorStand farActiveDisp = world.spawn(new Location(world, 600, 64, 600), ArmorStand.class);
        writeEntity(farActiveDisp.getUniqueId(), LockOwner.character(owner), LockState.GUILD, "g-live");
        // Unsighted container in unloaded chunk (chunk 3, 0) within radius 60
        writeContainer(48, 64, 0, LockOwner.character(owner), LockState.PRIVATE, null);
        // Sighted container in world where block is AIR + sighted container in unloaded chunk (chunk 2, 0)
        Path airSighted = writeContainer(15, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        OwnedLocks.put(LockStores.Store.CONTAINERS, airSighted,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, world.getName());
        Path unloadedSighted = writeContainer(35, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        OwnedLocks.put(LockStores.Store.CONTAINERS, unloadedSighted,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, world.getName());
        // Sighted container with null world
        Path nullWorldSighted = writeContainer(14, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        OwnedLocks.put(LockStores.Store.CONTAINERS, nullWorldSighted,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, null);
        // Door matching blockMatchesStore(DOORS) false (AIR) + door with real OAK_DOOR (covers unlockDoor world != null)
        writeDoor(13, 64, 0, LockOwner.character(dead));
        world.getBlockAt(12, 64, 0).setType(Material.OAK_DOOR);
        writeDoor(12, 64, 0, LockOwner.character(dead));
        // Character not in any guild in faction mode (covers info.isPresent() == false at matchStateLock)
        writeContainer(76, 64, 0, LockOwner.character(UUID.randomUUID()), LockState.PRIVATE, null);
        assertEquals(0, unlocker.run(staff, LockBulkUnlocker.Target.faction("no-such-fac", "no-such-fac"), null, true).containers());

        var consoleActor = mock(org.bukkit.command.CommandSender.class);
        LockBulkUnlocker.RadiusScope wide = LockBulkUnlocker.RadiusScope.around(new Location(world, 0, 64, 0), 60);
        LockBulkUnlocker.Result wideRes = unlocker.run(
                consoleActor, LockBulkUnlocker.Target.owner(Set.of(owner, dead), "both"), wide, false);
        LockFileWriter.flush();
        assertTrue(wideRes.containers() >= 2);
        assertEquals(1, wideRes.doors());
        // Also unlock a loaded display with console actor (playerActor == null)
        ArmorStand consoleDisp = world.spawn(new Location(world, 1, 64, 1), ArmorStand.class);
        writeEntity(consoleDisp.getUniqueId(), LockOwner.character(dead), LockState.PRIVATE, null);
        LockBulkUnlocker.Result dispConsole = unlocker.run(
                consoleActor, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), null, false);
        assertTrue(dispConsole.displays() >= 1);

        // Invoke LockFileWriter.delete failure callbacks portably (so Linux CI covers onFailure lambdas too)
        UUID failOwner = UUID.randomUUID();
        Path fc = writeContainer(90, 64, 0, LockOwner.character(failOwner), LockState.PRIVATE, null);
        Path fd = writeDoor(91, 64, 0, LockOwner.character(failOwner));
        Path fe = writeEntity(UUID.randomUUID(), LockOwner.character(failOwner), LockState.PRIVATE, null);
        try (var writer = mockStatic(LockFileWriter.class, CALLS_REAL_METHODS)) {
            writer.when(() -> LockFileWriter.delete(any(), anyString(), any())).thenAnswer(inv -> {
                Runnable onFailure = inv.getArgument(2);
                onFailure.run();
                return false;
            });
            LockBulkUnlocker.Result failRes = unlocker.run(
                    staff, LockBulkUnlocker.Target.owner(Set.of(failOwner), "fail"), null, false);
            assertEquals(3, failRes.total());
            assertTrue(Files.exists(fc));
            assertTrue(Files.exists(fd));
            assertTrue(Files.exists(fe));
        }
    }

    @Test
    void coversFurnitureDoubleChestPartnersViewersAndOrphanChecks() throws Exception {
        UUID dead = UUID.randomUUID();
        UUID acct = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(dead))
                .thenReturn(Optional.of(FactionFixture.info(dead, acct, CharacterStatus.DEAD)));

        // Furniture scanning: lockable + non-lockable, unreadable, unowned, active group skip, out-of-radius, match
        boolean savedIf = Cache.interactibleFurniture;
        var savedIds = Parameters.lockableFurnitureIds;
        Cache.interactibleFurniture = true;
        Parameters.lockableFurnitureIds = Set.of("chest_prop");
        try (var ifStatic = mockStatic(InteractibleFurniture.class)) {
            InteractibleFurniture ifPlugin = mock(InteractibleFurniture.class, RETURNS_DEEP_STUBS);
            ifStatic.when(InteractibleFurniture::getInstance).thenReturn(ifPlugin);

            Furniture nonLockable = mock(Furniture.class);
            when(nonLockable.getId()).thenReturn("chair");

            Furniture unreadable = mock(Furniture.class);
            when(unreadable.getId()).thenReturn("chest_prop");
            when(unreadable.getLoc()).thenReturn(new Location(world, 1, 64, 1));
            Map<String, Object> badVars = new HashMap<>();
            badVars.put(FurnitureLockHelper.OWNER_KEY, "not-a-uuid");
            when(unreadable.getVariables()).thenReturn(badVars);

            Furniture unowned = mock(Furniture.class);
            when(unowned.getId()).thenReturn("chest_prop");
            when(unowned.getLoc()).thenReturn(new Location(world, 2, 64, 1));
            when(unowned.getVariables()).thenReturn(new HashMap<>());

            UUID activeChar = UUID.randomUUID();
            guilds.member(activeChar, "g-furn", "f-furn");
            Furniture activeGroupFurn = mock(Furniture.class);
            when(activeGroupFurn.getId()).thenReturn("chest_prop");
            when(activeGroupFurn.getLoc()).thenReturn(new Location(world, 3, 64, 1));
            Map<String, Object> grpVars = new HashMap<>();
            grpVars.put(FurnitureLockHelper.OWNER_KEY, activeChar.toString());
            grpVars.put(FurnitureLockHelper.OWNER_KIND_KEY, LockOwner.Kind.CHARACTER.name());
            grpVars.put(FurnitureLockHelper.LOCK_STATE_KEY, LockState.GUILD.name());
            when(activeGroupFurn.getVariables()).thenReturn(grpVars);

            Furniture farFurn = mock(Furniture.class);
            when(farFurn.getId()).thenReturn("chest_prop");
            when(farFurn.getLoc()).thenReturn(new Location(world, 500, 64, 500));
            Map<String, Object> farVars = new HashMap<>();
            farVars.put(FurnitureLockHelper.OWNER_KEY, dead.toString());
            farVars.put(FurnitureLockHelper.OWNER_KIND_KEY, LockOwner.Kind.CHARACTER.name());
            farVars.put(FurnitureLockHelper.LOCK_STATE_KEY, LockState.PRIVATE.name());
            when(farFurn.getVariables()).thenReturn(farVars);

            Furniture matchFurn = mock(Furniture.class);
            when(matchFurn.getId()).thenReturn("chest_prop");
            when(matchFurn.getLoc()).thenReturn(new Location(world, 4, 64, 1));
            Map<String, Object> matchVars = new HashMap<>();
            matchVars.put(FurnitureLockHelper.OWNER_KEY, dead.toString());
            matchVars.put(FurnitureLockHelper.OWNER_KIND_KEY, LockOwner.Kind.CHARACTER.name());
            matchVars.put(FurnitureLockHelper.LOCK_STATE_KEY, LockState.PRIVATE.name());
            when(matchFurn.getVariables()).thenReturn(matchVars);

            Furniture otherFurn = mock(Furniture.class);
            when(otherFurn.getId()).thenReturn("chest_prop");
            when(otherFurn.getLoc()).thenReturn(new Location(world, 5, 64, 1));
            Map<String, Object> otherVars = new HashMap<>();
            otherVars.put(FurnitureLockHelper.OWNER_KEY, UUID.randomUUID().toString());
            otherVars.put(FurnitureLockHelper.OWNER_KIND_KEY, LockOwner.Kind.CHARACTER.name());
            otherVars.put(FurnitureLockHelper.LOCK_STATE_KEY, LockState.PRIVATE.name());
            when(otherFurn.getVariables()).thenReturn(otherVars);

            when(ifPlugin.getFurnitureManager().getPlacedFurniture()).thenReturn(Map.of(
                    UUID.randomUUID(), nonLockable,
                    UUID.randomUUID(), unreadable,
                    UUID.randomUUID(), unowned,
                    UUID.randomUUID(), activeGroupFurn,
                    UUID.randomUUID(), farFurn,
                    UUID.randomUUID(), matchFurn,
                    UUID.randomUUID(), otherFurn));

            LockBulkUnlocker.RadiusScope scope = LockBulkUnlocker.RadiusScope.around(new Location(world, 4, 64, 1), 10);
            // Dry run with null scope + out-of-range active group furniture
            LockBulkUnlocker.RadiusScope awayScope = LockBulkUnlocker.RadiusScope.around(new Location(world, 900, 64, 900), 5);
            assertEquals(0, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(activeChar), "a"), awayScope, true).skippedActiveGroupLocks());
            assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(activeChar), "a"), null, true).skippedActiveGroupLocks());
            assertEquals(2, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "d"), null, true).furniture());

            LockBulkUnlocker.Result res = unlocker.run(
                    staff, LockBulkUnlocker.Target.owner(Set.of(dead, activeChar), "dead+active"), scope, false);
            assertEquals(1, res.furniture());
            assertEquals(1, res.unreadableSkipped());
            assertEquals(1, res.skippedActiveGroupLocks());
            assertEquals(LockState.PUBLIC.name(), matchVars.get(FurnitureLockHelper.LOCK_STATE_KEY));
            assertNull(matchVars.get(FurnitureLockHelper.OWNER_KEY));

            // Furniture plugin throws -> handled gracefully
            ifStatic.when(InteractibleFurniture::getInstance).thenThrow(new RuntimeException("boom"));
            LockBulkUnlocker.Result errRes = unlocker.run(
                    staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), null, true);
            assertEquals(0, errRes.furniture());
        } finally {
            Cache.interactibleFurniture = savedIf;
            Parameters.lockableFurnitureIds = savedIds;
        }

        // Double-chest partner inclusion across radius edge + viewer closing
        World mockedWorld = mock(World.class);
        when(mockedWorld.getName()).thenReturn("dcworld");
        when(mockedWorld.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        Block leftBlock = mock(Block.class);
        Chest leftChest = mock(Chest.class);
        Chest rightChest = mock(Chest.class);
        DoubleChest dc = mock(DoubleChest.class);
        DoubleChestInventory dcInv = mock(DoubleChestInventory.class);
        Inventory sideInv = mock(Inventory.class);
        HumanEntity viewer = mock(HumanEntity.class);
        when(leftBlock.getState()).thenReturn(leftChest);
        when(leftChest.getLocation()).thenReturn(new Location(mockedWorld, 10, 64, 0));
        when(rightChest.getLocation()).thenReturn(new Location(mockedWorld, 11, 64, 0));
        when(leftChest.getInventory()).thenReturn(dcInv);
        when(leftChest.getBlockInventory()).thenReturn(sideInv);
        when(rightChest.getBlockInventory()).thenReturn(sideInv);
        when(sideInv.getViewers()).thenReturn(List.of(viewer));
        when(dcInv.getViewers()).thenReturn(List.of());
        when(dcInv.getHolder(false)).thenReturn(dc);
        when(dc.getLeftSide(false)).thenReturn(leftChest);
        when(dc.getRightSide(false)).thenReturn(rightChest);
        when(mockedWorld.getBlockAt(10, 64, 0)).thenReturn(leftBlock);
        when(mockedWorld.getBlockAt(11, 64, 0)).thenReturn(leftBlock);

        Path leftFile = writeContainer(10, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        // First dry-run with only left half owned (right half unowned -> partner == null branch)
        LockBulkUnlocker.RadiusScope tight = LockBulkUnlocker.RadiusScope.around(new Location(mockedWorld, 10.0, 64.5, 0.5), 1.0);
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), tight, true).containers());
        Path rightFile = writeContainer(11, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        // Radius 1.0 around (10, 64, 0) covers (10,64,0) but not (11,64,0); partner inclusion pulls in (11,64,0)
        LockBulkUnlocker.Result dcRes = unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), tight, false);
        LockFileWriter.flush();
        assertEquals(2, dcRes.containers());
        assertFalse(Files.exists(leftFile));
        assertFalse(Files.exists(rightFile));
        verify(viewer, atLeastOnce()).closeInventory();

        // Unloaded indexed double-chest partner expansion across radius edge (partner matched vs partner not matched)
        Path unloadedLeft = writeContainer(40, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        Path unloadedRight = writeContainer(41, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        OwnedLocks.put(LockStores.Store.CONTAINERS, unloadedLeft,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, world.getName());
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "41_64_0.json");
        LockBulkUnlocker.RadiusScope unloadedTight = LockBulkUnlocker.RadiusScope.around(new Location(world, 40.0, 64.5, 0.5), 1.0);
        // Partner matches -> both halves included even though chunk (2, 0) is unloaded
        assertEquals(2, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        // Partner indexed in same world -> still included
        OwnedLocks.put(LockStores.Store.CONTAINERS, unloadedRight,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, world.getName());
        assertEquals(2, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        // Partner indexed with null world -> still included (re-sight left since remove clears neighbour partner)
        OwnedLocks.remove(unloadedRight);
        OwnedLocks.put(LockStores.Store.CONTAINERS, unloadedRight,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, null);
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "41_64_0.json");
        assertEquals(2, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        // Partner indexed in another world -> excluded
        OwnedLocks.put(LockStores.Store.CONTAINERS, unloadedRight,
                OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, otherWorld.getName());
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        OwnedLocks.remove(unloadedRight);
        // Stale non-adjacent (different x/z or different y) and malformed partner names -> excluded
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "45_64_0.json");
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "41_65_0.json");
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "bad.json");
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "bad");
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "41_64_0.fake");
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        // Partner owned by someone else -> only left half included (partner == null branch)
        OwnedLocks.seen(OwnedLocks.get(unloadedLeft).orElseThrow(), world.getName(), "CHEST", "41_64_0.json");
        writeContainer(41, 64, 0, LockOwner.character(UUID.randomUUID()), LockState.PRIVATE, null);
        assertEquals(1, unlocker.run(staff, LockBulkUnlocker.Target.owner(Set.of(dead), "dead"), unloadedTight, true).containers());
        Files.deleteIfExists(unloadedLeft);
        Files.deleteIfExists(unloadedRight);

        // Orphan check branches: unknown char fails safe (false), banned, online, inactive, recent, lastSeen=0
        UUID unknownChar = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(unknownChar)).thenReturn(Optional.empty());
        assertFalse(LockBulkUnlocker.isCharacterOrphaned(unknownChar, guilds));

        UUID bannedAcc = UUID.randomUUID();
        UUID onlineAcc = UUID.randomUUID();
        UUID inactiveAcc = UUID.randomUUID();
        UUID recentAcc = UUID.randomUUID();
        UUID neverSeenAcc = UUID.randomUUID();
        try (var bukkit = mockStatic(Bukkit.class)) {
            OfflinePlayer pBanned = mock(OfflinePlayer.class); when(pBanned.isBanned()).thenReturn(true);
            OfflinePlayer pOnline = mock(OfflinePlayer.class); when(pOnline.isOnline()).thenReturn(true);
            OfflinePlayer pInactive = mock(OfflinePlayer.class);
            when(pInactive.getLastSeen()).thenReturn(System.currentTimeMillis() - 40L * 86_400_000L);
            OfflinePlayer pRecent = mock(OfflinePlayer.class);
            when(pRecent.getLastSeen()).thenReturn(System.currentTimeMillis() - 2L * 86_400_000L);
            OfflinePlayer pNever = mock(OfflinePlayer.class);
            when(pNever.getLastSeen()).thenReturn(0L);
            bukkit.when(() -> Bukkit.getOfflinePlayer(bannedAcc)).thenReturn(pBanned);
            bukkit.when(() -> Bukkit.getOfflinePlayer(onlineAcc)).thenReturn(pOnline);
            bukkit.when(() -> Bukkit.getOfflinePlayer(inactiveAcc)).thenReturn(pInactive);
            bukkit.when(() -> Bukkit.getOfflinePlayer(recentAcc)).thenReturn(pRecent);
            bukkit.when(() -> Bukkit.getOfflinePlayer(neverSeenAcc)).thenReturn(pNever);

            assertTrue(LockBulkUnlocker.isAccountOrphaned(bannedAcc, guilds));
            assertFalse(LockBulkUnlocker.isAccountOrphaned(onlineAcc, guilds));
            assertTrue(LockBulkUnlocker.isAccountOrphaned(inactiveAcc, guilds));
            assertFalse(LockBulkUnlocker.isAccountOrphaned(recentAcc, guilds));
            assertFalse(LockBulkUnlocker.isAccountOrphaned(neverSeenAcc, guilds));
            guilds.ready = false;
            assertFalse(LockBulkUnlocker.isAccountOrphaned(inactiveAcc, guilds));
            guilds.ready = true;
        }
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

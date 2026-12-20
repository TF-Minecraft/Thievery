package net.tfminecraft.thievery.owner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.testsupport.FakeGuilds;
import net.tfminecraft.tlibs.character.CharacterInfo;
import net.tfminecraft.tlibs.character.CharacterRef;
import net.tfminecraft.tlibs.character.CharacterStatus;

class LockInactivityPassTest {
    private static final long DAY_MS = 86_400_000L;
    private static final Instant NOW = Instant.parse("2026-12-20T06:00:00Z");

    @TempDir Path temp;
    LockStores stores;
    Logger log;
    FakeGuilds guilds;
    MockedStatic<OwnerIdentity> ownerIdentity;
    final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);

    final UUID inactiveAcc = UUID.randomUUID();
    final UUID inactiveChar = UUID.randomUUID();
    final UUID activeAcc = UUID.randomUUID();
    final UUID activeChar = UUID.randomUUID();
    final UUID deadCharOnActiveAcc = UUID.randomUUID();
    final UUID onlineAcc = UUID.randomUUID();
    final UUID onlineChar = UUID.randomUUID();
    final UUID unknownAcc = UUID.randomUUID();
    final UUID unknownChar = UUID.randomUUID();

    final Map<UUID, CharacterInfo> chars = new HashMap<>();
    final Map<UUID, LockInactivityPass.AccountStatus> accounts = new HashMap<>();

    @BeforeEach
    void setUp() {
        stores = new LockStores(temp.resolve("data"), temp.resolve("door-data"), temp.resolve("entities"),
                temp.resolve("migrations"));
        log = mock(Logger.class);
        OwnedLocks.clear();
        LockQuarantine.reset();
        guilds = FakeGuilds.install().founded("active-faction", LockGroups.BOUND_SINCE - 100)
                .member(activeChar, "active-guild", "active-faction");

        registerChar(inactiveChar, inactiveAcc, "OldDwarf", CharacterStatus.ALIVE);
        registerChar(activeChar, activeAcc, "ActivePlayer", CharacterStatus.ALIVE);
        registerChar(deadCharOnActiveAcc, activeAcc, "DeadAlt", CharacterStatus.DEAD);
        registerChar(onlineChar, onlineAcc, "OnlinePlayer", CharacterStatus.ALIVE);
        registerChar(unknownChar, unknownAcc, "UnknownSeen", CharacterStatus.ALIVE);

        accounts.put(inactiveAcc, LockInactivityPass.AccountStatus.offlineSince(NOW.toEpochMilli() - 35L * DAY_MS));
        accounts.put(activeAcc, LockInactivityPass.AccountStatus.offlineSince(NOW.toEpochMilli() - 10L * DAY_MS));
        accounts.put(onlineAcc, LockInactivityPass.AccountStatus.ONLINE);
        accounts.put(unknownAcc, LockInactivityPass.AccountStatus.UNKNOWN);

        ownerIdentity = mockStatic(OwnerIdentity.class);
        ownerIdentity.when(OwnerIdentity::available).thenReturn(true);
        ownerIdentity.when(() -> OwnerIdentity.info(any(UUID.class))).thenAnswer(inv -> {
            UUID id = inv.getArgument(0);
            return Optional.ofNullable(chars.get(id));
        });
    }

    @AfterEach
    void tearDown() {
        ownerIdentity.close();
        OwnedLocks.clear();
        Parameters.inactivityUnlockEnabled = true;
        Parameters.inactivityUnlockDryRun = false;
        Parameters.inactivityUnlockDays = 0;
        Parameters.inactivityUnlockContainers = true;
        Parameters.inactivityUnlockDoors = true;
        Parameters.inactivityUnlockDisplays = true;
        Parameters.inactivityUnlockFurniture = true;
    }

    private void registerChar(UUID charId, UUID accId, String name, CharacterStatus status) {
        CharacterInfo info = mock(CharacterInfo.class);
        when(info.ref()).thenReturn(new CharacterRef(accId, charId));
        when(info.name()).thenReturn(name);
        when(info.status()).thenReturn(status);
        when(info.alive()).thenReturn(status == CharacterStatus.ALIVE);
        chars.put(charId, info);
    }

    private Path put(String rel, String json) throws IOException {
        Path p = temp.resolve(rel);
        Files.createDirectories(p.getParent());
        Files.writeString(p, json);
        return p;
    }

    private static String container(UUID owner, String kind, String state, String extra) {
        return "{\"owner\":\"" + owner + "\",\"ownerKind\":\"" + kind + "\",\"lockState\":\"" + state + "\"" + extra + "}";
    }

    private static String door(UUID owner, String kind) {
        return "{\"key\":\"iron_key\",\"strength\":0.2,\"ownerUUID\":\"" + owner + "\",\"ownerKind\":\"" + kind + "\"}";
    }

    private LockInactivityPass.Outcome run(boolean apply, LockInactivityPass.Options options) {
        return LockInactivityPass.run(stores, log, clock, apply, options,
                id -> accounts.getOrDefault(id, LockInactivityPass.AccountStatus.UNKNOWN));
    }

    private static LockInactivityPass.Options allStores(int daysOverride) {
        return new LockInactivityPass.Options(daysOverride, true, true, true);
    }

    @Test
    void unlocksInactivePrivateDisbandedGroupDoorsAndDisplaysAndArchivesOriginals() throws IOException {
        Path priv = put("data/0_0/1_64_1.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));
        Path goneGuild = put("data/0_0/2_64_1.json",
                container(inactiveChar, "CHARACTER", "GUILD", ",\"lockGroup\":\"gone-guild\""));
        Path unboundGuild = put("data/0_0/3_64_1.json", container(inactiveChar, "CHARACTER", "GUILD", ""));
        Path goneFaction = put("data/0_0/4_64_1.json",
                container(inactiveChar, "CHARACTER", "FACTION", ",\"lockGroup\":\"gone-faction\""));
        Path goneRealm = put("data/0_0/5_64_1.json",
                container(inactiveChar, "CHARACTER", "REALM", ",\"lockGroup\":\"gone-faction\""));
        Path inactiveDoor = put("door-data/0_0/6_64_1.json", door(inactiveChar, "CHARACTER"));
        Path inactiveDisplay = put("entities/disp-1.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));

        // These must all stay untouched:
        Path pub = put("data/0_0/10_64_1.json", container(inactiveChar, "CHARACTER", "PUBLIC", ""));
        Path activePriv = put("data/0_0/11_64_1.json", container(activeChar, "CHARACTER", "PRIVATE", ""));
        Path deadOnActive = put("data/0_0/12_64_1.json", container(deadCharOnActiveAcc, "CHARACTER", "PRIVATE", ""));
        Path onlinePriv = put("data/0_0/13_64_1.json", container(onlineChar, "CHARACTER", "PRIVATE", ""));
        Path unknownPriv = put("data/0_0/14_64_1.json", container(unknownChar, "CHARACTER", "PRIVATE", ""));
        Path serverLock = put("data/0_0/15_64_1.json",
                "{\"owner\":\"" + LockOwner.NIL + "\",\"ownerKind\":\"SERVER\",\"lockState\":\"PRIVATE\"}");
        Path activeGroup = put("data/0_0/16_64_1.json",
                container(inactiveChar, "CHARACTER", "GUILD", ",\"lockGroup\":\"active-guild\""));
        Path activeFaction = put("data/0_0/17_64_1.json",
                container(inactiveChar, "CHARACTER", "FACTION", ",\"lockGroup\":\"active-faction\""));
        Path activeDoor = put("door-data/0_0/18_64_1.json", door(activeChar, "CHARACTER"));

        LockInactivityPass.Outcome out = run(true, allStores(0));

        assertEquals(5, out.containers());
        assertEquals(1, out.doors());
        assertEquals(1, out.displays());
        assertEquals(2, out.skippedActiveGroup());
        assertEquals(0, out.skippedActivePartner());
        assertEquals(0, out.unreadable());

        assertFalse(Files.exists(priv));
        assertFalse(Files.exists(goneGuild));
        assertFalse(Files.exists(unboundGuild));
        assertFalse(Files.exists(goneFaction));
        assertFalse(Files.exists(goneRealm));
        assertFalse(Files.exists(inactiveDoor));
        assertFalse(Files.exists(inactiveDisplay));

        assertTrue(Files.exists(pub));
        assertTrue(Files.exists(activePriv));
        assertTrue(Files.exists(deadOnActive));
        assertTrue(Files.exists(onlinePriv));
        assertTrue(Files.exists(unknownPriv));
        assertTrue(Files.exists(serverLock));
        assertTrue(Files.exists(activeGroup));
        assertTrue(Files.exists(activeFaction));
        assertTrue(Files.exists(activeDoor));

        // Backup zip contains all 7 archived originals
        Path backup = temp.resolve("migrations/backup/inactivity-unlock-20261220-060000.zip");
        assertTrue(Files.exists(backup));
        List<String> zipped = new ArrayList<>();
        try (ZipInputStream zin = new ZipInputStream(Files.newInputStream(backup))) {
            for (var e = zin.getNextEntry(); e != null; e = zin.getNextEntry()) {
                zipped.add(e.getName());
            }
        }
        assertEquals(7, zipped.size());

        // CSV report written
        String csv = Files.readString(temp.resolve("migrations/inactivity-unlock.csv"));
        assertTrue(csv.contains("unlocked"));
        assertTrue(csv.contains("kept: active group"));
    }

    @Test
    void dryRunWritesReportWithoutDeletingOrArchiving() throws IOException {
        Path priv = put("data/0_0/1_64_1.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));

        LockInactivityPass.Outcome out = run(false, allStores(0));

        assertEquals(1, out.containers());
        assertTrue(Files.exists(priv));
        assertFalse(Files.exists(temp.resolve("migrations/backup")));
        String csv = Files.readString(temp.resolve("migrations/inactivity-unlock.csv"));
        assertTrue(csv.contains("would unlock"));
    }

    @Test
    void keepsHalfPairedWithActiveDoubleChestPartner() throws IOException {
        Path inactiveHalf = put("data/0_0/10_64_10.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));
        Path activeHalf = put("data/0_0/11_64_10.json", container(activeChar, "CHARACTER", "PRIVATE", ""));
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, inactiveHalf, "world");
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, activeHalf, "world");
        OwnedLocks.seen(OwnedLocks.get(inactiveHalf).orElseThrow(), "world", "CHEST", "11_64_10.json");
        OwnedLocks.seen(OwnedLocks.get(activeHalf).orElseThrow(), "world", "CHEST", "10_64_10.json");

        LockInactivityPass.Outcome out = run(true, allStores(0));

        assertEquals(0, out.total());
        assertEquals(1, out.skippedActivePartner());
        assertTrue(Files.exists(inactiveHalf));
        assertTrue(Files.exists(activeHalf));
    }

    @Test
    void unlocksHalfPairedWithPublicDoubleChestPartner() throws IOException {
        Path inactiveHalf = put("data/0_0/20_64_10.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));
        Path publicHalf = put("data/0_0/21_64_10.json", container(activeChar, "CHARACTER", "PUBLIC", ""));
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, inactiveHalf, "world");
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, publicHalf, "world");
        OwnedLocks.seen(OwnedLocks.get(inactiveHalf).orElseThrow(), "world", "CHEST", "21_64_10.json");
        OwnedLocks.seen(OwnedLocks.get(publicHalf).orElseThrow(), "world", "CHEST", "20_64_10.json");

        LockInactivityPass.Outcome out = run(true, allStores(0));

        assertEquals(1, out.containers());
        assertEquals(0, out.skippedActivePartner());
        assertFalse(Files.exists(inactiveHalf));
        assertTrue(Files.exists(publicHalf));
    }

    @Test
    void respectsDaysOverrideAndStoreToggles() throws IOException {
        Path priv = put("data/0_0/1_64_1.json", container(activeChar, "CHARACTER", "PRIVATE", ""));
        Path doorFile = put("door-data/0_0/2_64_1.json", door(activeChar, "CHARACTER"));

        // activeChar is 10d offline; override to 7 days, doors disabled
        LockInactivityPass.Outcome out = run(true, new LockInactivityPass.Options(7, true, false, false));

        assertEquals(1, out.containers());
        assertEquals(0, out.doors());
        assertFalse(Files.exists(priv));
        assertTrue(Files.exists(doorFile));
    }

    @Test
    void failsClosedWhenSimpleFactionsOrIdentityUnavailable() throws IOException {
        Path priv = put("data/0_0/1_64_1.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));

        guilds.ready = false;
        assertEquals(LockInactivityPass.Outcome.NONE, run(true, allStores(0)));
        assertTrue(Files.exists(priv));

        guilds.ready = true;
        ownerIdentity.when(OwnerIdentity::available).thenReturn(false);
        assertEquals(LockInactivityPass.Outcome.NONE, run(true, allStores(0)));
        assertTrue(Files.exists(priv));
    }

    @Test
    void coversUnreadableCsvQuotingUnboundGroupsMissingFilesAndStartupCommandHelpers() throws Exception {
        // Unreadable container & unreadable door
        Path badContainer = put("data/0_0/30_64_1.json", "{not-json");
        Path badDoor = put("door-data/0_0/31_64_1.json", "{not-json");
        // Unowned / legacy container
        Path unowned = put("data/0_0/29_64_1.json", "{\"lockState\":\"PRIVATE\"}");
        Path legacy = put("data/0_0/32_64_1.json", "{\"owner\":\"" + inactiveChar + "\",\"lockState\":\"PRIVATE\"}");
        // Character not in OwnerIdentity
        UUID missingChar = UUID.randomUUID();
        Path missingOwner = put("data/0_0/33_64_1.json", container(missingChar, "CHARACTER", "PRIVATE", ""));
        // Unbound guild & unbound faction belonging to an inactive char who IS still in an active guild/faction
        UUID inactiveInActiveGuild = UUID.randomUUID();
        registerChar(inactiveInActiveGuild, inactiveAcc, "StillInGuild", CharacterStatus.ALIVE);
        guilds.member(inactiveInActiveGuild, "active-guild", "active-faction");
        Path unboundActiveGuild = put("data/0_0/34_64_1.json", container(inactiveInActiveGuild, "CHARACTER", "GUILD", ""));
        Path unboundActiveFaction = put("data/0_0/35_64_1.json", container(inactiveInActiveGuild, "CHARACTER", "FACTION", ""));
        // Unbound faction where member has guild with null faction
        UUID inactiveNoFaction = UUID.randomUUID();
        registerChar(inactiveNoFaction, inactiveAcc, "NoFaction", CharacterStatus.ALIVE);
        guilds.member(inactiveNoFaction, "active-guild", null);
        Path unboundNullFaction = put("data/0_0/36_64_1.json", container(inactiveNoFaction, "CHARACTER", "FACTION", ""));
        // Group name with comma/quote/newline for CSV escaping
        Path weirdGroup = put("data/0_0/37_64_1.json",
                container(inactiveChar, "CHARACTER", "GUILD", ",\"lockGroup\":\"a,b\\\"c\""));
        // Non-coordinate filename in containers (exercises parseBlockCoords == null)
        Path weirdName = put("data/0_0/not_coords.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));

        LockInactivityPass.Outcome out = run(true, allStores(0));
        assertEquals(3, out.containers());
        assertEquals(2, out.skippedActiveGroup());
        assertEquals(2, out.unreadable());
        assertTrue(out.describe().contains("unreadable"));
        assertTrue(Files.exists(badContainer));
        assertTrue(Files.exists(badDoor));
        assertTrue(Files.exists(unowned));
        assertTrue(Files.exists(legacy));
        assertTrue(Files.exists(missingOwner));
        assertTrue(Files.exists(unboundActiveGuild));
        assertTrue(Files.exists(unboundActiveFaction));
        assertFalse(Files.exists(unboundNullFaction));
        assertFalse(Files.exists(weirdGroup));
        assertFalse(Files.exists(weirdName));

        // CSV escaping branches
        assertEquals("plain", LockInactivityPass.csv("plain"));
        assertEquals("\"a,b\"", LockInactivityPass.csv("a,b"));
        assertEquals("\"a\"\"b\"", LockInactivityPass.csv("a\"b"));
        assertEquals("\"a\nb\"", LockInactivityPass.csv("a\nb"));
        assertEquals("\"a\rb\"", LockInactivityPass.csv("a\rb"));

        // AccountStatus.offlineSince(0) -> UNKNOWN
        assertEquals(LockInactivityPass.AccountStatus.UNKNOWN, LockInactivityPass.AccountStatus.offlineSince(0L));

        // runStartup disabled vs enabled, and runCommand
        Parameters.inactivityUnlockEnabled = false;
        assertEquals(LockInactivityPass.Outcome.NONE, LockInactivityPass.runStartup(stores, log));
        Parameters.inactivityUnlockEnabled = true;
        Parameters.inactivityUnlockDryRun = true;
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            org.bukkit.OfflinePlayer onlineP = mock(org.bukkit.OfflinePlayer.class);
            when(onlineP.isOnline()).thenReturn(true);
            org.bukkit.OfflinePlayer offlineP = mock(org.bukkit.OfflinePlayer.class);
            when(offlineP.isOnline()).thenReturn(false);
            when(offlineP.getLastSeen()).thenReturn(NOW.toEpochMilli() - 40L * DAY_MS);
            bukkit.when(() -> org.bukkit.Bukkit.getOfflinePlayer(onlineAcc)).thenReturn(onlineP);
            bukkit.when(() -> org.bukkit.Bukkit.getOfflinePlayer(inactiveAcc)).thenReturn(offlineP);

            assertEquals(LockInactivityPass.AccountStatus.ONLINE, LockInactivityPass.AccountActivity.bukkit().status(onlineAcc));
            assertFalse(LockInactivityPass.AccountActivity.bukkit().status(inactiveAcc).online());

            assertNotNull(LockInactivityPass.runStartup(stores, log));
            assertTrue(LockInactivityPass.runCommand(stores, log, false).isPresent());
        }

        // Disabled containers store toggle & daysOverride where account is still active (daysOffline < daysOverride)
        assertEquals(LockInactivityPass.Outcome.NONE,
                run(true, new LockInactivityPass.Options(0, false, false, false)));
        Path stillActiveUnderOverride = put("data/0_0/40_64_1.json", container(activeChar, "CHARACTER", "PRIVATE", ""));
        assertEquals(0, run(true, new LockInactivityPass.Options(60, true, false, false)).total());
        assertTrue(Files.exists(stillActiveUnderOverride));

        // Double chest where BOTH halves are inactive -> both unlock; and kept half with non-null group
        Path bothA = put("data/0_0/50_64_10.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));
        Path bothB = put("data/0_0/51_64_10.json", container(inactiveChar, "CHARACTER", "PRIVATE", ""));
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, bothA, "world");
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, bothB, "world");
        OwnedLocks.seen(OwnedLocks.get(bothA).orElseThrow(), "world", "CHEST", "51_64_10.json");
        OwnedLocks.seen(OwnedLocks.get(bothB).orElseThrow(), "world", "CHEST", "50_64_10.json");
        Path keptGrouped = put("data/0_0/52_64_10.json",
                container(inactiveChar, "CHARACTER", "GUILD", ",\"lockGroup\":\"gone-guild\""));
        Path activePartner = put("data/0_0/53_64_10.json", container(activeChar, "CHARACTER", "PRIVATE", ""));
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, keptGrouped, "world");
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, activePartner, "world");
        OwnedLocks.seen(OwnedLocks.get(keptGrouped).orElseThrow(), "world", "CHEST", "53_64_10.json");
        OwnedLocks.seen(OwnedLocks.get(activePartner).orElseThrow(), "world", "CHEST", "52_64_10.json");
        LockInactivityPass.Outcome doubleOut = run(true, allStores(0));
        assertEquals(2, doubleOut.containers());
        assertEquals(1, doubleOut.skippedActivePartner());
        assertFalse(Files.exists(bothA));
        assertFalse(Files.exists(bothB));
        assertTrue(Files.exists(keptGrouped));

        // Missing file between stores.files() and readIfExists() is skipped cleanly
        LockStores vanishing = mock(LockStores.class);
        when(vanishing.files()).thenReturn(List.of(
                new LockStores.StoreFile(LockStores.Store.CONTAINERS, "data/0_0/missing.json", temp.resolve("data/0_0/missing.json"))));
        assertEquals(LockInactivityPass.Outcome.NONE, LockInactivityPass.run(vanishing, log, clock, true, allStores(0),
                id -> accounts.getOrDefault(id, LockInactivityPass.AccountStatus.UNKNOWN)));

        // Exception path returns null
        LockStores broken = mock(LockStores.class);
        when(broken.files()).thenThrow(new IOException("disk"));
        assertNull(LockInactivityPass.run(broken, log, clock, true, allStores(0),
                id -> accounts.getOrDefault(id, LockInactivityPass.AccountStatus.UNKNOWN)));

        // onDeleteFailure & closeLoadedContainerViewers branches
        LockInactivityPass.onDeleteFailure(LockStores.Store.CONTAINERS, weirdName, null, null).run();
        LockInactivityPass.onDeleteFailure(LockStores.Store.CONTAINERS, weirdName, "world",
                LockInactivityPass.parseBlockCoords("1_64_1.json")).run();
        LockInactivityPass.closeLoadedContainerViewers(null, LockInactivityPass.parseBlockCoords("1_64_1.json"));
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            org.bukkit.Server srv = mock(org.bukkit.Server.class);
            bukkit.when(org.bukkit.Bukkit::getServer).thenReturn(null);
            LockInactivityPass.closeLoadedContainerViewers("world", LockInactivityPass.parseBlockCoords("1_64_1.json"));

            bukkit.when(org.bukkit.Bukkit::getServer).thenReturn(srv);
            bukkit.when(() -> org.bukkit.Bukkit.getWorld("missing")).thenReturn(null);
            LockInactivityPass.closeLoadedContainerViewers("missing", LockInactivityPass.parseBlockCoords("1_64_1.json"));

            org.bukkit.World world = mock(org.bukkit.World.class);
            bukkit.when(() -> org.bukkit.Bukkit.getWorld("world")).thenReturn(world);
            when(world.isChunkLoaded(0, 0)).thenReturn(false);
            LockInactivityPass.closeLoadedContainerViewers("world", LockInactivityPass.parseBlockCoords("1_64_1.json"));

            when(world.isChunkLoaded(0, 0)).thenReturn(true);
            org.bukkit.block.Block nonContainer = mock(org.bukkit.block.Block.class);
            when(world.getBlockAt(1, 64, 1)).thenReturn(nonContainer);
            when(nonContainer.getState()).thenReturn(mock(org.bukkit.block.BlockState.class));
            LockInactivityPass.closeLoadedContainerViewers("world", LockInactivityPass.parseBlockCoords("1_64_1.json"));

            org.bukkit.block.Block containerBlock = mock(org.bukkit.block.Block.class);
            org.bukkit.block.Container containerState = mock(org.bukkit.block.Container.class);
            org.bukkit.inventory.Inventory inv = mock(org.bukkit.inventory.Inventory.class);
            org.bukkit.entity.HumanEntity viewer = mock(org.bukkit.entity.HumanEntity.class);
            when(world.getBlockAt(2, 64, 2)).thenReturn(containerBlock);
            when(containerBlock.getState()).thenReturn(containerState);
            when(containerState.getInventory()).thenReturn(inv);
            when(inv.getViewers()).thenReturn(List.of(viewer));
            LockInactivityPass.closeLoadedContainerViewers("world", LockInactivityPass.parseBlockCoords("2_64_2.json"));
            verify(viewer).closeInventory();
        }
    }

    @Test
    void releasesFurnitureIfInactiveAndRespectsGuardsAndGroups() {
        var furniture = mock(net.tfminecraft.interactiblefurniture.furniture.Furniture.class);
        org.bukkit.World world = mock(org.bukkit.World.class);
        when(world.getName()).thenReturn("world");
        when(furniture.getLoc()).thenReturn(new org.bukkit.Location(world, 10, 64, 10));
        LockInactivityPass.AccountActivity lookup = id -> accounts.getOrDefault(id, LockInactivityPass.AccountStatus.UNKNOWN);

        // Config / guard short-circuits
        Parameters.inactivityUnlockEnabled = false;
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        Parameters.inactivityUnlockEnabled = true;
        Parameters.inactivityUnlockDryRun = true;
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        Parameters.inactivityUnlockDryRun = false;
        Parameters.inactivityUnlockFurniture = false;
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        Parameters.inactivityUnlockFurniture = true;
        LockGuard.enter("starting");
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        LockGuard.lift(() -> {});

        guilds.ready = false;
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        guilds.ready = true;
        ownerIdentity.when(OwnerIdentity::available).thenReturn(false);
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        ownerIdentity.when(OwnerIdentity::available).thenReturn(true);

        try (var helper = mockStatic(net.tfminecraft.thievery.steal.FurnitureLockHelper.class)) {
            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.quarantinePath(furniture))
                    .thenReturn(temp.resolve("furniture-1"));

            // Unreadable, unowned, server, public
            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.character(inactiveChar),
                                    net.tfminecraft.thievery.door.LockState.PRIVATE, null), true));
            assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));

            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(null,
                                    net.tfminecraft.thievery.door.LockState.PUBLIC, null), false));
            assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));

            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.server(),
                                    net.tfminecraft.thievery.door.LockState.PRIVATE, null), false));
            assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));

            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.character(inactiveChar),
                                    net.tfminecraft.thievery.door.LockState.PUBLIC, null), false));
            assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));

            // Active account
            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.character(activeChar),
                                    net.tfminecraft.thievery.door.LockState.PRIVATE, null), false));
            assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));

            // Inactive account but active group
            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.character(inactiveChar),
                                    net.tfminecraft.thievery.door.LockState.GUILD, "active-guild"), false));
            assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));

            // Inactive account, PRIVATE -> releases
            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.character(inactiveChar),
                                    net.tfminecraft.thievery.door.LockState.PRIVATE, null), false));
            assertTrue(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
            helper.verify(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.write(
                    eq(furniture), eq(new net.tfminecraft.thievery.door.Lock(null,
                            net.tfminecraft.thievery.door.LockState.PUBLIC, null))));

            // Inactive account, disbanded GUILD, null world -> also releases
            when(furniture.getLoc()).thenReturn(new org.bukkit.Location(null, 10, 64, 10));
            helper.when(() -> net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture))
                    .thenReturn(new net.tfminecraft.thievery.steal.FurnitureLockHelper.FurnitureLock(
                            new net.tfminecraft.thievery.door.Lock(LockOwner.character(inactiveChar),
                                    net.tfminecraft.thievery.door.LockState.GUILD, "gone-guild"), false));
            assertTrue(LockInactivityPass.releaseFurnitureIfInactive(furniture, clock, lookup));
        }

        // Public 1-arg wrapper delegates
        Parameters.inactivityUnlockEnabled = false;
        assertFalse(LockInactivityPass.releaseFurnitureIfInactive(furniture));
    }
}

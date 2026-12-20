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
}

package net.tfminecraft.thievery.owner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.Mockito.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import net.tfminecraft.thievery.testsupport.FakeGuilds;

class LockGroupPassTest {
    @TempDir Path temp;
    LockStores stores;
    Logger log;
    FakeGuilds guilds;
    final Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:30:05Z"), ZoneOffset.UTC);
    static final long BEFORE = LockGroups.BOUND_SINCE - 100;
    final UUID guilded = UUID.randomUUID();
    final UUID loner = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        stores = new LockStores(temp.resolve("data"), temp.resolve("door-data"), temp.resolve("entities"),
                temp.resolve("migrations"));
        log = mock(Logger.class);
        guilds = FakeGuilds.install().founded("realm", BEFORE).member(guilded, "inc", "realm");
    }

    Path put(String name, String json) throws IOException {
        Path path = temp.resolve(name);
        Files.createDirectories(path.getParent());
        Files.writeString(path, json);
        return path;
    }

    static String record(UUID owner, String kind, String state, String extra) {
        return "{\"owner\":\"" + owner + "\",\"ownerKind\":\"" + kind + "\",\"lockState\":\"" + state + "\"" + extra + "}";
    }

    LockGroupPass.Outcome run(boolean apply) {
        return LockGroupPass.run(stores, log, clock, apply);
    }

    String report() throws IOException {
        return Files.readString(temp.resolve("migrations/lock-groups.csv"));
    }

    @Test
    void onlyProvenFactionLocksAreCompletedAndEverythingElseIsReportedUntouched() throws Exception {
        String bareJson = record(guilded, "CHARACTER", "FACTION", ",\"lockGroup\":\"realm\",\"accessMap\":{},\"future\":7");
        Path bare = put("data/0_0/1_64_1.json", bareJson);
        Path display = put("entities/" + UUID.randomUUID() + ".json",
                record(loner, "CHARACTER", "FACTION", ",\"lockGroup\":\"realm\""));
        List<Path> kept = List.of(
                put("data/0_0/1_64_2.json", record(guilded, "CHARACTER", "GUILD", "")),
                put("data/0_0/1_64_3.json", record(guilded, "CHARACTER", "FACTION", ",\"lockGroup\":\"old-realm\"")),
                put("data/0_0/1_64_4.json", record(guilded, "CHARACTER", "PRIVATE", "")),
                put("data/0_0/1_64_5.json", record(new UUID(0, 0), "SERVER", "PRIVATE", "")),
                put("data/0_0/1_64_6.json", "{\"owner\":\"" + guilded + "\",\"lockState\":\"FACTION\"}"),
                put("data/0_0/1_64_7.json", record(guilded, "CHARACTER", "GUILD", ",\"lockGroup\":\"inc\"")),
                put("data/0_0/1_64_8.json", record(guilded, "CHARACTER", "GUILD", ",\"lockGroup\":\"gone\"")),
                put("data/0_0/1_64_9.json", record(guilded, "CHARACTER", "FACTION",
                        ",\"lockGroup\":\"realm\",\"lockGroupFounded\":5")),
                put("entities/broken.json", "{broken"),
                put("door-data/0_0/1_64_1.json", "{\"ownerUUID\":\"" + guilded
                        + "\",\"ownerKind\":\"CHARACTER\",\"lockState\":\"FACTION\"}"));
        List<String> before = new ArrayList<>();
        for (Path path : kept) {
            before.add(Files.readString(path));
        }
        LockGroupPass.Outcome expected = new LockGroupPass.Outcome(2, 1, 1, 3, 0, 1);

        // The preview writes the report and nothing else.
        assertEquals(expected, LockGroupPass.preview(stores, log).orElseThrow());
        assertEquals(bareJson, Files.readString(bare));
        assertTrue(report().contains("would complete as realm@" + BEFORE), report());
        assertFalse(Files.exists(temp.resolve("migrations/backup")));
        verify(log).info(contains("(preview): 2 completed"));

        assertEquals(expected, run(true));
        String rewritten = Files.readString(bare);
        assertTrue(rewritten.contains("\"lockGroup\":\"realm\""), rewritten);
        assertTrue(rewritten.contains("\"lockGroupFounded\":" + BEFORE), rewritten);
        assertTrue(rewritten.contains("\"future\":7"), "fields this jar does not know survive");
        assertEquals("realm@" + BEFORE, LockRecords.decodeEntity(Files.readAllBytes(display)).group());
        for (int i = 0; i < kept.size(); i++) {
            assertEquals(before.get(i), Files.readString(kept.get(i)));
        }
        String report = report();
        assertTrue(report.contains("data/0_0/1_64_1.json,FACTION," + guilded + ",realm,completed as realm@"), report);
        assertTrue(report.contains("data/0_0/1_64_2.json,GUILD," + guilded + ",,unbound: follows its owner"), report);
        assertTrue(report.contains("old-realm,gone: this group no longer exists"), report);
        assertTrue(report.contains(",gone,gone: this group no longer exists"), report);
        assertTrue(report.contains("entities/broken.json,,,,unreadable"), report);
        assertTrue(report.contains("realm@5,gone: another faction now uses this ID"), report);

        Path archive = temp.resolve("migrations/backup/lock-groups-20261210-123005.zip");
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
                if (entry.getName().equals("data/0_0/1_64_1.json")) {
                    assertEquals(bareJson, new String(zip.readAllBytes()));
                }
            }
        }
        assertEquals(2, names.size());
        assertTrue(names.contains("data/0_0/1_64_1.json"));

        // Idempotent: the next boot completes nothing and archives nothing.
        assertEquals(new LockGroupPass.Outcome(0, 3, 1, 3, 0, 1), LockGroupPass.run(stores, log));
        try (var listed = Files.list(archive.getParent())) {
            assertEquals(1, listed.count());
        }
    }

    @Test
    void aFactionThatReusesANameNeverReceivesOlderLocks() throws Exception {
        String json = record(guilded, "CHARACTER", "FACTION", ",\"lockGroup\":\"realm\"");
        Path path = put("data/0_0/1_64_1.json", json);
        guilds.founded("realm", LockGroups.BOUND_SINCE + 5).member(guilded, "inc", "realm");
        assertEquals(new LockGroupPass.Outcome(0, 0, 0, 1, 0, 0), run(true));
        assertEquals(json, Files.readString(path));
        assertTrue(report().contains("unclear: a newer faction uses this ID"));
    }

    @Test
    void doubleChestsWhoseHalvesDoNotGoTogetherAreListedOnce() throws Exception {
        String inc = ",\"lockGroup\":\"inc\"";
        try {
            pair(1, record(guilded, "CHARACTER", "GUILD", inc), record(loner, "CHARACTER", "GUILD", inc));
            pair(2, record(guilded, "CHARACTER", "GUILD", inc), record(guilded, "CHARACTER", "PUBLIC", ""));
            pair(3, record(guilded, "CHARACTER", "PRIVATE", ""), record(guilded, "CHARACTER", "GUILD", ""));
            pair(4, record(guilded, "CHARACTER", "PRIVATE", ""), record(loner, "CHARACTER", "PUBLIC", ""));
            pair(5, record(guilded, "CHARACTER", "GUILD", ""), record(loner, "CHARACTER", "GUILD", ""));
            pair(6, record(guilded, "CHARACTER", "GUILD", ""), record(guilded, "CHARACTER", "GUILD", ""));
            pair(7, record(guilded, "CHARACTER", "GUILD", inc), record(guilded, "CHARACTER", "GUILD", ""));
            put("data/0_0/1_64_9.json", record(guilded, "CHARACTER", "GUILD", inc));
            assertEquals(4, run(true).conflicting());
            verify(log).info(contains("0 unreadable, 4 double chests with mismatched halves"));
            String report = report();
            assertEquals(4, report.lines().filter(line -> line.contains("halves do not match")).count(), report);
            assertTrue(report.contains("1_64_2.json,GUILD," + guilded + ",inc,halves do not match: 2_64_2.json is PUBLIC "
                    + guilded + " null"), report);
        } finally {
            OwnedLocks.clear();
        }
    }

    // Two container records the server has seen as one double chest.
    void pair(int z, String left, String right) throws IOException {
        String leftName = "1_64_" + z + ".json";
        String rightName = "2_64_" + z + ".json";
        for (String[] half : new String[][] { { leftName, left, rightName }, { rightName, right, leftName } }) {
            Path path = put("data/0_0/" + half[0], half[1]);
            OwnedLocks.refresh(LockStores.Store.CONTAINERS, path, "world");
            OwnedLocks.seen(OwnedLocks.get(path).orElseThrow(), "world", "Chest", half[2]);
        }
    }

    @Test
    void anEstateMoveKeepsTheGroupSoTheGroupsStorageStaysWithIt() {
        byte[] bound = "{\"ownerUUID\":\"x\",\"lockGroup\":\"realm\",\"lockGroupFounded\":5,\"future\":7}"
                .getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String rewritten = new String(LockRecords.rewriteOwner(bound, "ownerUUID", LockOwner.server()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertTrue(rewritten.contains("\"lockGroup\":\"realm\",\"lockGroupFounded\":5"), rewritten);
        assertTrue(rewritten.contains("\"future\":7"), rewritten);
    }

    @Test
    void nothingRunsWhileSimpleFactionsCannotAnswer() throws Exception {
        String json = record(guilded, "CHARACTER", "FACTION", ",\"lockGroup\":\"realm\"");
        Path faction = put("data/0_0/1_64_1.json", json);
        guilds.ready = false;
        assertEquals(LockGroupPass.Outcome.NONE, run(true));
        assertEquals(json, Files.readString(faction));
        verify(log).info(contains("SimpleFactions cannot answer yet"));
    }

    @Test
    void anEmptyStoreLogsNothingAtStartupAndAPreviewStillRefreshesTheReport() throws Exception {
        assertEquals(LockGroupPass.Outcome.NONE, run(true));
        verifyNoInteractions(log);
        assertEquals(LockGroupPass.Outcome.NONE, run(false));
        assertEquals("file,state,owner,group,finding\n", report());
    }

    @Test
    void aFileGoneBeforeItIsReadIsSkipped() throws Exception {
        Path faction = put("data/0_0/1_64_1.json", record(guilded, "CHARACTER", "FACTION", ""));
        try (var writer = mockStatic(LockFileWriter.class, CALLS_REAL_METHODS)) {
            writer.when(() -> LockFileWriter.readIfExists(faction)).thenReturn(null);
            assertEquals(LockGroupPass.Outcome.NONE, run(true));
        }
    }

    @Test
    void aFailingPassLeavesTheLocksAsStoredAndSaysSo() throws Exception {
        String json = record(guilded, "CHARACTER", "FACTION", ",\"lockGroup\":\"realm\"");
        Path faction = put("data/0_0/1_64_1.json", json);
        Files.writeString(temp.resolve("migrations"), "a file where the directory should be");
        assertNull(run(true));
        assertEquals(json, Files.readString(faction), "no backup, no change");
        verify(log).warning(contains("the pass stopped"));

        LockStores broken = mock(LockStores.class);
        when(broken.files()).thenThrow(new IllegalStateException("disk gone"));
        assertTrue(LockGroupPass.preview(broken, log).isEmpty());
        verify(log, times(2)).warning(contains("the pass stopped"));
        verify(log, never()).info(anyString());
    }
}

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

class LockGroupFillTest {
    @TempDir Path temp;
    LockStores stores;
    Logger log;
    FakeGuilds guilds;
    final Clock clock = Clock.fixed(Instant.parse("2026-12-10T12:30:05Z"), ZoneOffset.UTC);
    final UUID guilded = UUID.randomUUID();
    final UUID loner = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        stores = new LockStores(temp.resolve("data"), temp.resolve("door-data"), temp.resolve("entities"),
                temp.resolve("migrations"));
        log = mock(Logger.class);
        guilds = FakeGuilds.install().member(guilded, "inc", "realm");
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

    @Test
    void guildAndFactionLocksWithoutAGroupAreBoundToTheOwnersGroupOnceWithABackup() throws Exception {
        String factionJson = record(guilded, "CHARACTER", "FACTION", ",\"accessMap\":{},\"future\":7");
        Path faction = put("data/0_0/1_64_1.json", factionJson);
        Path guild = put("entities/" + UUID.randomUUID() + ".json", record(guilded, "CHARACTER", "GUILD", ""));
        String lonerJson = record(loner, "CHARACTER", "GUILD", "");
        Path lonely = put("data/0_0/1_64_2.json", lonerJson);
        String boundJson = record(guilded, "CHARACTER", "FACTION", ",\"lockGroup\":\"old-realm\"");
        Path bound = put("data/0_0/1_64_3.json", boundJson);
        String privateJson = record(guilded, "CHARACTER", "PRIVATE", "");
        Path closed = put("data/0_0/1_64_4.json", privateJson);
        String serverJson = record(new UUID(0, 0), "SERVER", "PRIVATE", "");
        Path server = put("data/0_0/1_64_5.json", serverJson);
        String legacyJson = "{\"owner\":\"" + guilded + "\",\"lockState\":\"FACTION\"}";
        Path legacy = put("data/0_0/1_64_6.json", legacyJson);
        Path garbage = put("entities/broken.json", "{broken");
        String doorJson = "{\"ownerUUID\":\"" + guilded + "\",\"ownerKind\":\"CHARACTER\",\"lockState\":\"FACTION\"}";
        Path door = put("door-data/0_0/1_64_1.json", doorJson);

        assertEquals(new LockGroupFill.Outcome(2, 1, 1), LockGroupFill.run(stores, log, clock));

        String rewritten = Files.readString(faction);
        assertTrue(rewritten.contains("\"lockGroup\":\"realm\""), rewritten);
        assertTrue(rewritten.contains("\"future\":7"), "fields this jar does not know survive");
        assertEquals("inc", LockRecords.decodeEntity(Files.readAllBytes(guild)).group());
        assertEquals(lonerJson, Files.readString(lonely));
        assertEquals(boundJson, Files.readString(bound));
        assertEquals(privateJson, Files.readString(closed));
        assertEquals(serverJson, Files.readString(server));
        assertEquals(legacyJson, Files.readString(legacy));
        assertEquals("{broken", Files.readString(garbage));
        assertEquals(doorJson, Files.readString(door));

        Path archive = temp.resolve("migrations/backup/lock-groups-20261210-123005.zip");
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(Files.newInputStream(archive))) {
            for (var entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
                if (entry.getName().equals("data/0_0/1_64_1.json")) {
                    assertEquals(factionJson, new String(zip.readAllBytes()));
                }
            }
        }
        assertEquals(2, names.size());
        assertTrue(names.contains("data/0_0/1_64_1.json"));
        verify(log).info(contains("bound 2 guild and faction locks"));
        verify(log).info(contains("1 guild and faction locks follow an owner who has no guild"));

        // Idempotent: the next boot binds nothing new and archives nothing.
        clearInvocations(log);
        assertEquals(new LockGroupFill.Outcome(0, 1, 1), LockGroupFill.run(stores, log));
        verify(log, never()).info(contains("Lock groups: bound"));
        try (var listed = Files.list(archive.getParent())) {
            assertEquals(1, listed.count());
        }
    }

    @Test
    void anEstateMoveDropsTheDeadOwnersGroupSoTheHeirsIsBoundNext() {
        byte[] bound = "{\"ownerUUID\":\"x\",\"lockGroup\":\"dead-guild\",\"future\":7}".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        String rewritten = new String(LockRecords.rewriteOwner(bound, "ownerUUID", LockOwner.server()),
                java.nio.charset.StandardCharsets.UTF_8);
        assertFalse(rewritten.contains("lockGroup"), rewritten);
        assertTrue(rewritten.contains("\"future\":7"), rewritten);
    }

    @Test
    void nothingRunsWhileSimpleFactionsCannotAnswer() throws Exception {
        String json = record(guilded, "CHARACTER", "FACTION", "");
        Path faction = put("data/0_0/1_64_1.json", json);
        guilds.ready = false;
        assertEquals(new LockGroupFill.Outcome(0, 0, 0), LockGroupFill.run(stores, log, clock));
        assertEquals(json, Files.readString(faction));
        verify(log).info(contains("SimpleFactions cannot answer yet"));
    }

    @Test
    void anEmptyStoreLogsNothing() throws Exception {
        assertEquals(new LockGroupFill.Outcome(0, 0, 0), LockGroupFill.run(stores, log, clock));
        verifyNoInteractions(log);
    }

    @Test
    void aFileGoneBeforeItIsReadIsSkipped() throws Exception {
        Path faction = put("data/0_0/1_64_1.json", record(guilded, "CHARACTER", "FACTION", ""));
        try (var writer = mockStatic(LockFileWriter.class, CALLS_REAL_METHODS)) {
            writer.when(() -> LockFileWriter.readIfExists(faction)).thenReturn(null);
            assertEquals(new LockGroupFill.Outcome(0, 0, 0), LockGroupFill.run(stores, log, clock));
        }
    }

    @Test
    void aFailingPassLeavesTheLocksFollowingTheirOwnerAndSaysSo() throws Exception {
        String json = record(guilded, "CHARACTER", "FACTION", "");
        Path faction = put("data/0_0/1_64_1.json", json);
        put("data/0_0/1_64_2.json", record(loner, "CHARACTER", "GUILD", ""));
        Files.writeString(temp.resolve("migrations"), "a file where the directory should be");
        assertEquals(new LockGroupFill.Outcome(0, 1, 0), LockGroupFill.run(stores, log, clock));
        assertEquals(json, Files.readString(faction));
        verify(log).warning(contains("the pass stopped"));

        LockStores broken = mock(LockStores.class);
        when(broken.files()).thenThrow(new IllegalStateException("disk gone"));
        assertEquals(new LockGroupFill.Outcome(0, 0, 0), LockGroupFill.run(broken, log, clock));
        verify(log, times(2)).warning(contains("the pass stopped"));
        verify(log, never()).info(anyString());
    }
}

package net.tfminecraft.thievery.publictake;

import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class PublicTakeLedgerTest {
    static final long MINUTE = 60_000L;
    static final long HOUR = 60 * MINUTE;
    static final long WINDOW = 24 * HOUR;
    static final double ALLOWANCE = 90;
    final UUID owner = UUID.randomUUID();
    final UUID thief = UUID.randomUUID();
    final UUID other = UUID.randomUUID();
    @TempDir Path temp;

    @Test
    void takesArePooledPerOwnerAcrossOutsidersOverARollingWindow() {
        PublicTakeLedger ledger = new PublicTakeLedger();
        long now = 1_000 * HOUR;
        assertEquals(90, ledger.available(owner, thief, ALLOWANCE, WINDOW, now));
        ledger.take(owner, thief, 30, now);
        ledger.take(owner, other, 20, now + 10);
        assertEquals(50, ledger.used(owner, WINDOW, now));
        assertEquals(40, ledger.remaining(owner, ALLOWANCE, WINDOW, now));
        assertEquals(40, ledger.available(owner, other, ALLOWANCE, WINDOW, now));
        assertEquals(90, ledger.remaining(UUID.randomUUID(), ALLOWANCE, WINDOW, now), "each owner has their own pool");
        ledger.take(owner, thief, 60, now + HOUR);
        assertEquals(0, ledger.remaining(owner, ALLOWANCE, WINDOW, now + HOUR), "never below zero");
        // The first minute ages out a full window after its last millisecond.
        assertEquals(110, ledger.used(owner, WINDOW, now + WINDOW - 1));
        assertEquals(60, ledger.used(owner, WINDOW, now / MINUTE * MINUTE + MINUTE + WINDOW));
        assertEquals(0, ledger.used(owner, WINDOW, now + 2 * WINDOW));
        assertFalse(ledger.owners().contains(owner), "an empty pool is dropped");
        ledger.take(owner, thief, 0, now);
        assertEquals(0, ledger.used(owner, WINDOW, now));
    }

    @Test
    void creditIsSpentBeforeThePoolAndDepositsNeverRefundIt() {
        PublicTakeLedger ledger = new PublicTakeLedger();
        long now = 500 * HOUR;
        ledger.take(owner, other, 60, now);
        ledger.deposit(owner, thief, 70);
        ledger.deposit(owner, thief, 0);
        assertEquals(70, ledger.credit(owner, thief));
        assertEquals(100, ledger.available(owner, thief, ALLOWANCE, WINDOW, now), "70 credit plus 30 left");
        assertEquals(30, ledger.available(owner, other, ALLOWANCE, WINDOW, now), "credit is per outsider");
        ledger.take(owner, thief, 100, now);
        assertEquals(0, ledger.credit(owner, thief));
        assertEquals(90, ledger.used(owner, WINDOW, now));
        ledger.deposit(owner, other, 50);
        assertEquals(90, ledger.used(owner, WINDOW, now), "a deposit leaves the pool alone");
        ledger.take(owner, other, 20, now);
        assertEquals(30, ledger.credit(owner, other));
        assertEquals(90, ledger.used(owner, WINDOW, now), "covered by credit alone");
        assertEquals(Map.of(other, 30.0), ledger.credits(owner));
        ledger.wipeCredit(owner, other);
        ledger.wipeCredit(owner, other);
        assertEquals(Map.of(), ledger.credits(owner));
        ledger.deposit(owner, thief, 5);
        ledger.wipeCredits(owner);
        ledger.wipeCredits(owner);
        assertEquals(0, ledger.credit(owner, thief));
    }

    @Test
    void theWaitIsUntilEnoughOfTheOldestValueAgesOut() {
        PublicTakeLedger ledger = new PublicTakeLedger();
        long start = 100 * HOUR;
        ledger.take(owner, other, 40, start);
        ledger.take(owner, other, 40, start + 2 * HOUR);
        long now = start + 3 * HOUR;
        assertEquals(0, ledger.waitFor(owner, thief, 10, ALLOWANCE, WINDOW, now), "10 is left");
        // 30 needs the first 40 to age out.
        assertEquals(start + MINUTE + WINDOW - now, ledger.waitFor(owner, thief, 30, ALLOWANCE, WINDOW, now));
        // 60 needs both.
        assertEquals(start + 2 * HOUR + MINUTE + WINDOW - now, ledger.waitFor(owner, thief, 60, ALLOWANCE, WINDOW, now));
        assertEquals(-1, ledger.waitFor(owner, thief, 91, ALLOWANCE, WINDOW, now), "more than the allowance never fits");
        ledger.deposit(owner, thief, 20);
        assertEquals(0, ledger.waitFor(owner, thief, 30, ALLOWANCE, WINDOW, now), "credit counts");
        assertEquals(start + 2 * HOUR + MINUTE + WINDOW - now, ledger.waitFor(owner, thief, 100, ALLOWANCE, WINDOW, now),
                "credit lifts what can ever fit");
        // Over the allowance (a take bigger than what was left), the excess ages out first.
        ledger.take(owner, other, 50, now);
        assertEquals(start + 2 * HOUR + MINUTE + WINDOW - now,
                ledger.waitFor(owner, other, 10, ALLOWANCE, WINDOW, now));
        // When even the last minute is needed, that minute decides.
        assertEquals(now / MINUTE * MINUTE + MINUTE + WINDOW - now,
                ledger.waitFor(owner, other, 90, ALLOWANCE, WINDOW, now));
    }

    @Test
    void poolsClearAndResetWithoutTouchingCredit() {
        PublicTakeLedger ledger = new PublicTakeLedger();
        long now = 10 * HOUR;
        assertEquals(0, ledger.clearsIn(owner, WINDOW, now));
        ledger.take(owner, other, 10, now);
        ledger.take(owner, other, 10, now + 30 * MINUTE);
        assertEquals((now + 30 * MINUTE) / MINUTE * MINUTE + MINUTE + WINDOW - now, ledger.clearsIn(owner, WINDOW, now));
        ledger.deposit(owner, thief, 5);
        ledger.resetPool(owner);
        ledger.resetPool(owner);
        assertEquals(0, ledger.used(owner, WINDOW, now));
        assertEquals(5, ledger.credit(owner, thief));
        UUID second = UUID.randomUUID();
        ledger.take(second, other, 10, now);
        assertEquals(2, ledger.owners().size());
        ledger.resetAllPools();
        ledger.resetAllPools();
        assertEquals(List.of(owner), ledger.owners());
    }

    @Test
    void theLedgerRoundTripsAndSavesOnlyWhenChanged() throws IOException {
        Path file = temp.resolve("nested/public-takes.json");
        PublicTakeLedger ledger = PublicTakeLedger.load(file);
        assertFalse(ledger.dirty());
        ledger.saveIfDirty(file);
        assertFalse(Files.exists(file), "nothing to save");
        long now = 50 * HOUR;
        ledger.take(owner, other, 12.5, now);
        ledger.take(owner, other, 7.5, now + 5 * MINUTE);
        ledger.deposit(owner, thief, 3);
        assertTrue(ledger.dirty());
        ledger.saveIfDirty(file);
        assertFalse(ledger.dirty());
        String saved = Files.readString(file);
        ledger.saveIfDirty(file);
        assertEquals(saved, Files.readString(file));

        PublicTakeLedger loaded = PublicTakeLedger.load(file);
        assertEquals(20, loaded.used(owner, WINDOW, now + 10 * MINUTE));
        assertEquals(3, loaded.credit(owner, thief));
        assertFalse(loaded.dirty());
        loaded.used(owner, WINDOW, now + 2 * WINDOW);
        assertTrue(loaded.dirty(), "pruning is a change");

        Files.writeString(file, "{\"version\":1,\"pools\":{\"" + owner + "\":[]},\"credits\":{\"" + owner + "\":{}}}");
        assertTrue(PublicTakeLedger.load(file).owners().isEmpty());
    }

    @Test
    void aBrokenOrNewerFileIsRefusedSoItIsNeverOverwritten() throws IOException {
        Path file = temp.resolve("public-takes.json");
        for (String json : new String[] { "{broken", "[]", "{\"version\":1}", "{\"version\":1,\"pools\":{\"x\":[[1,2]]},\"credits\":{}}" }) {
            Files.writeString(file, json);
            IOException error = assertThrows(IOException.class, () -> PublicTakeLedger.load(file), json);
            assertTrue(error.getMessage().contains("unreadable"), error.getMessage());
        }
        Files.writeString(file, "{\"version\":2,\"pools\":{},\"credits\":{}}");
        IOException newer = assertThrows(IOException.class, () -> PublicTakeLedger.load(file));
        assertTrue(newer.getMessage().contains("newer Thievery"));
    }
}

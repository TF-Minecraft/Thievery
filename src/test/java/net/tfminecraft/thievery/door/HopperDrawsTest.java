package net.tfminecraft.thievery.door;

import static org.junit.jupiter.api.Assertions.*;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.testsupport.FactionFixture;

class HopperDrawsTest {

    @Test
    void membershipIsAskedAgainAfterAFewSeconds() {
        UUID member = UUID.randomUUID();
        Lock lock = new Lock(LockOwner.character(member), LockState.GUILD, "inc");
        AtomicLong clock = new AtomicLong();
        try (FactionFixture factions = new FactionFixture()) {
            factions.guilds.member(member, "inc", null).member(UUID.randomUUID(), "inc", null);
            HopperDraws draws = new HopperDraws(clock::get);
            assertTrue(draws.allows(lock));
            assertTrue(draws.allows(new Lock(lock.owner(), LockState.PRIVATE, null)));
            factions.guilds.leave(member);
            clock.set(HopperDraws.KEPT_MS - 1);
            assertTrue(draws.allows(lock));
            clock.set(HopperDraws.KEPT_MS);
            assertFalse(draws.allows(lock));
        }
    }
}

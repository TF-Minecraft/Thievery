package net.tfminecraft.thievery.door;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGuilds;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.testsupport.FactionFixture;

class LockAccessTest {
    private final UUID account = UUID.randomUUID();
    private final UUID kira = UUID.randomUUID();
    private final UUID alt = UUID.randomUUID();
    private final UUID stranger = UUID.randomUUID();
    private final LockOwner kiraLock = LockOwner.character(kira);
    private Player player;
    private FactionFixture identity;

    @BeforeEach
    void setUp() {
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(account);
        identity = new FactionFixture();
        identity.plays(player, kira);
    }

    @AfterEach
    void tearDown() {
        identity.close();
    }

    @Test
    void publicAndUnownedLocksAreOpenToEveryoneEvenWithoutACharacter() {
        identity.plays(player, null);
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.PUBLIC));
        assertTrue(LockAccess.canAccess(player, null, LockState.PRIVATE));
        assertTrue(LockAccess.canAccess(player, LockOwner.server(), LockState.PUBLIC));
    }

    @Test
    void onlyTheOwningCharactersCurrentSessionOwnsAPrivateLock() {
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.PRIVATE));
        assertTrue(LockAccess.isOwner(player, kiraLock));
        // The same account on another character is a stranger.
        identity.plays(player, alt);
        assertFalse(LockAccess.canAccess(player, kiraLock, LockState.PRIVATE));
        assertFalse(LockAccess.isOwner(player, kiraLock));
        // No current session owns nothing.
        identity.plays(player, null);
        assertFalse(LockAccess.isOwner(player, kiraLock));
        assertFalse(LockAccess.isOwner(player, null));
    }

    @Test
    void serverLegacyUnresolvedAndUnreadableOwnersDenyEveryoneOnNonPublicLocks() {
        for (LockOwner owner : new LockOwner[] { LockOwner.server(), LockOwner.legacy(account),
                LockOwner.unresolved(account), LockOwner.unreadable() }) {
            identity.guilds.member(account, "g1", "f1").member(kira, "g1", "f1");
            for (LockState state : new LockState[] { LockState.PRIVATE, LockState.GUILD, LockState.FACTION }) {
                assertFalse(LockAccess.canAccess(player, owner, state), owner + " " + state);
            }
            assertFalse(LockAccess.isOwner(player, owner));
            assertFalse(LockAccess.sharesLockGuild(player, owner));
        }
    }

    @Test
    void guildLocksCompareIncarnationsOfTheOwnersLockGuildAndTheOpenersCharacter() {
        identity.guilds.member(stranger, "inc-1", "realm").member(kira, "inc-1", "realm");
        LockOwner strangerLock = LockOwner.character(stranger);
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
        assertTrue(LockAccess.sharesLockGuild(player, strangerLock));
        // A recreated guild has a new incarnation, so it inherits nothing.
        identity.guilds.member(kira, "inc-2", "realm");
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
        assertFalse(LockAccess.sharesLockGuild(player, strangerLock));
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.FACTION));
        // The alt's guild is what counts when the alt is played.
        identity.guilds.member(alt, "inc-1", "realm");
        identity.plays(player, alt);
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
    }

    @Test
    void factionLocksNeedBothGuildsInTheSameFaction() {
        LockOwner strangerLock = LockOwner.character(stranger);
        identity.guilds.member(stranger, "a", "realm-1").member(kira, "b", "realm-2");
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION));
        identity.guilds.member(kira, "b", "realm-1");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.FACTION));
        identity.guilds.member(stranger, "a", null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION));
        identity.guilds.member(stranger, "a", "realm-1").member(kira, "b", null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION));
    }

    @Test
    void aDeadOwnersGuildLockFollowsTheGuildTheyDiedIn() {
        // lockGuild answers for the dead from the death-guild index; Thievery only compares incarnations.
        identity.guilds.member(stranger, "died-in", "realm").member(kira, "died-in", "realm");
        assertTrue(LockAccess.canAccess(player, LockOwner.character(stranger), LockState.GUILD));
        identity.guilds.leave(stranger);
        assertFalse(LockAccess.canAccess(player, LockOwner.character(stranger), LockState.GUILD));
    }

    @Test
    void missingGuildsUnavailableLookupsAndNoSessionDeny() {
        LockOwner strangerLock = LockOwner.character(stranger);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
        identity.guilds.member(stranger, "g", "f");
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
        identity.guilds.member(kira, "g", "f");
        identity.guilds.ready = false;
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
        assertFalse(LockAccess.sharesLockGuild(player, strangerLock));
        identity.guilds.ready = true;
        identity.plays(player, null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.GUILD));
        // Degraded: SimpleFactions has no lockGuild.
        identity.plays(player, kira);
        LockGuildBridge.set(LockGuilds.UNAVAILABLE);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION));
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.FACTION));
    }

    @Test
    void sharingAGuildNeedsBothSidesInOne() {
        LockOwner strangerLock = LockOwner.character(stranger);
        assertFalse(LockAccess.sharesLockGuild(player, null));
        assertFalse(LockAccess.sharesLockGuild(player, strangerLock));
        identity.guilds.member(stranger, "g", null);
        assertFalse(LockAccess.sharesLockGuild(player, strangerLock));
    }
    @Test
    void ungroupedPublicPrivateAndNonCharacterLocksIgnoreTheStoredGroup() {
        LockOwner strangerLock = LockOwner.character(stranger);
        identity.guilds.member(stranger, "g", "f").member(kira, "g", "f");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.GUILD, null));
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.PUBLIC, "other"));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.PRIVATE, "g"));
        assertTrue(LockAccess.canAccess(player, null, LockState.GUILD, "other"));
        assertFalse(LockAccess.canAccess(player, LockOwner.server(), LockState.GUILD, "g"));
    }

    @Test
    void aStoredGroupOpensForItsMembersWhoeverOwnsTheLockNow() {
        LockOwner strangerLock = LockOwner.character(stranger);
        // The owner has moved to another guild and faction; the lock still belongs to the old ones.
        identity.guilds.member(stranger, "new", "realm-2").member(kira, "old", "realm-1");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.GUILD, "old"));
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm-1"));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.GUILD, "new"));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm-2"));
        // A guild without a faction, no guild or no session: not a member.
        identity.guilds.member(kira, "old", null).member(alt, "x", "realm-1");
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm-1"));
        identity.guilds.leave(kira).member(alt, "x", "realm-1");
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm-1"));
        identity.plays(player, null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm-1"));
    }

    @Test
    void anOwnerWhoLeftTheGroupIsLockedOutUntilTheGroupDisbands() {
        identity.guilds.member(kira, "new", "realm-2").member(stranger, "old", "realm-1");
        assertFalse(LockAccess.canAccess(player, kiraLock, LockState.GUILD, "old"));
        assertFalse(LockAccess.canAccess(player, kiraLock, LockState.FACTION, "realm-1"));
        assertFalse(LockAccess.controls(player, kiraLock, LockState.GUILD, "old"));
        // The last member leaves: the guild and faction are gone, so the lock falls back to its owner.
        identity.guilds.leave(stranger);
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.GUILD, "old"));
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.FACTION, "realm-1"));
        assertTrue(LockAccess.controls(player, kiraLock, LockState.FACTION, "realm-1"));
        // A stranger never gets the fallback.
        identity.plays(player, alt);
        assertFalse(LockAccess.canAccess(player, kiraLock, LockState.GUILD, "old"));
        assertFalse(LockAccess.controls(player, kiraLock, LockState.GUILD, "old"));
        // A member on record uses the lock like any member and has no say over its setting.
        identity.plays(player, kira).guilds.member(kira, "old", "realm-1");
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.GUILD, "old"));
        assertFalse(LockAccess.controls(player, kiraLock, LockState.GUILD, "old"));
    }

    @Test
    void whileLookupsCannotAnswerOnlyTheOwnerOpensAGroupLock() {
        identity.guilds.member(stranger, "g", "f").member(kira, "g", "f");
        identity.guilds.ready = false;
        assertFalse(LockAccess.canAccess(player, LockOwner.character(stranger), LockState.GUILD, "g"));
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.GUILD, "elsewhere"));
    }

    @Test
    void theStoredGroupIsTheOwnersCurrentGuildOrFaction() {
        identity.guilds.member(kira, "inc", "realm");
        assertEquals("inc", LockAccess.groupFor(kiraLock, LockState.GUILD));
        assertEquals("realm", LockAccess.groupFor(kiraLock, LockState.FACTION));
        assertNull(LockAccess.groupFor(kiraLock, LockState.PRIVATE));
        assertNull(LockAccess.groupFor(kiraLock, LockState.PUBLIC));
        assertNull(LockAccess.groupFor(null, LockState.GUILD));
        assertNull(LockAccess.groupFor(LockOwner.server(), LockState.GUILD));
        assertNull(LockAccess.groupFor(LockOwner.character(stranger), LockState.GUILD));
        identity.guilds.member(kira, "inc", null);
        assertNull(LockAccess.groupFor(kiraLock, LockState.FACTION));
        identity.guilds.ready = false;
        assertNull(LockAccess.groupFor(kiraLock, LockState.GUILD));
    }

    @Test
    void onlyTheLeaderOfTheOwningGuildOrFactionControlsAGroupLock() {
        LockOwner strangerLock = LockOwner.character(stranger);
        identity.guilds.member(stranger, "inc", "realm").leads(kira, "realm").heads(kira, "inc");
        assertTrue(LockAccess.leadsGroup(player, LockState.FACTION, "realm"));
        assertTrue(LockAccess.leadsGroup(player, LockState.GUILD, "inc"));
        assertTrue(LockAccess.controls(player, strangerLock, LockState.FACTION, "realm"));
        assertTrue(LockAccess.controls(player, kiraLock, LockState.GUILD, "inc"));
        assertFalse(LockAccess.leadsGroup(player, LockState.FACTION, "other"));
        assertFalse(LockAccess.leadsGroup(player, LockState.GUILD, "other"));
        assertFalse(LockAccess.leadsGroup(player, LockState.FACTION, null));
        assertFalse(LockAccess.leadsGroup(player, LockState.PUBLIC, "realm"));
        identity.guilds.ready = false;
        assertFalse(LockAccess.leadsGroup(player, LockState.FACTION, "realm"));
        assertFalse(LockAccess.controls(player, kiraLock, LockState.FACTION, "realm"));
        identity.guilds.ready = true;
        identity.plays(player, null);
        assertFalse(LockAccess.leadsGroup(player, LockState.FACTION, "realm"));
    }

    @Test
    void personalLocksAreTheirOwnersToChange() {
        assertTrue(LockAccess.controls(player, kiraLock, LockState.PRIVATE, null));
        assertTrue(LockAccess.controls(player, kiraLock, LockState.GUILD, null));
        assertFalse(LockAccess.controls(player, LockOwner.character(stranger), LockState.PUBLIC, null));
    }

    @Test
    void aNewerFactionReusingTheNameGetsNothing() {
        long before = java.time.Instant.parse("2026-11-01T00:00:00Z").getEpochSecond();
        long after = java.time.Instant.parse("2026-12-20T00:00:00Z").getEpochSecond();
        LockOwner strangerLock = LockOwner.character(stranger);
        identity.guilds.founded("realm", before).member(kira, "inc", "realm");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm"), "a bare older record");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm@" + before));
        assertEquals("realm@" + before, LockAccess.groupFor(kiraLock, LockState.FACTION));
        identity.guilds.founded("realm", after).member(kira, "inc", "realm");
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm"));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "realm@" + before));
    }

    // An older version that ran again wrote a bare ID for a faction founded since, and its recorded character left.
    @Test
    void aBareIdANewerFactionUsesIsNotHandedToTheRecordedCharacter() {
        long after = java.time.Instant.parse("2026-12-20T00:00:00Z").getEpochSecond();
        identity.guilds.founded("realm", after).member(stranger, "inc", "realm");
        assertFalse(LockAccess.canAccess(player, kiraLock, LockState.FACTION, "realm"));
        assertFalse(LockAccess.controls(player, kiraLock, LockState.FACTION, "realm"));
        assertFalse(LockAccess.ownerMayDraw(kiraLock, LockState.FACTION, "realm"));
        identity.guilds.member(stranger, null, null);
        assertTrue(LockAccess.canAccess(player, kiraLock, LockState.FACTION, "realm"), "no faction uses it any more");
        assertTrue(LockAccess.controls(player, kiraLock, LockState.FACTION, "realm"));
    }

    @Test
    void aCharactersOwnHoppersDrawFromAGroupOnlyWhileTheyBelongToItOrItIsGone() {
        identity.guilds.member(stranger, "inc", "realm");
        assertTrue(LockAccess.ownerMayDraw(kiraLock, LockState.PRIVATE, null));
        assertTrue(LockAccess.ownerMayDraw(LockOwner.server(), LockState.GUILD, "inc"));
        assertFalse(LockAccess.ownerMayDraw(kiraLock, LockState.GUILD, "inc"));
        assertTrue(LockAccess.ownerMayDraw(LockOwner.character(stranger), LockState.GUILD, "inc"));
        assertTrue(LockAccess.ownerMayDraw(kiraLock, LockState.GUILD, "disbanded"));
        identity.guilds.ready = false;
        assertFalse(LockAccess.ownerMayDraw(LockOwner.character(stranger), LockState.GUILD, "inc"),
                "an unknown membership draws nothing");
    }

    @Test
    void aRealmLockDrawsOnlyForTheFactionItBelongsTo() {
        identity.guilds.member(stranger, "march-guild", "march").vassal("march", "crown");
        LockOwner strangerLock = LockOwner.character(stranger);
        identity.guilds.founded("crown", 1).member(kira, "crown-guild", "crown");
        assertFalse(LockAccess.ownerMayDraw(strangerLock, LockState.REALM, "crown"),
                "the rest of the realm opens it but its hoppers do not drain it");
        assertTrue(LockAccess.ownerMayDraw(strangerLock, LockState.REALM, "march"));
    }

    @Test
    void sharingAFactionFallsBackToTheGuildWhenTheOwnerHasNone() {
        assertFalse(LockAccess.sameFaction(kira, stranger));
        identity.guilds.member(stranger, "a", null);
        assertFalse(LockAccess.sameFaction(kira, stranger));
        identity.guilds.member(kira, "a", null);
        assertTrue(LockAccess.sameFaction(kira, stranger));
        identity.guilds.member(kira, "b", "realm");
        assertFalse(LockAccess.sameFaction(kira, stranger));
        identity.guilds.member(stranger, "a", "realm");
        assertTrue(LockAccess.sameFaction(kira, stranger));
    }

    @Test
    void anUnknownSourceNeverCallsAGroupGoneOrAnyoneALeader() {
        assertTrue(LockGuilds.UNAVAILABLE.guildExists("g"));
        assertTrue(LockGuilds.UNAVAILABLE.factionExists("f"));
        assertFalse(LockGuilds.UNAVAILABLE.leadsFaction(kira, "f"));
        assertFalse(LockGuilds.UNAVAILABLE.leadsGuild(kira, "g"));
        assertTrue(LockGuilds.UNAVAILABLE.factionGroup("f").isEmpty());
    }

    @Test
    void aRealmLockOpensForEveryFactionUnderTheSameTopLiege() {
        LockOwner strangerLock = LockOwner.character(stranger);
        identity.guilds.member(stranger, "crown-guild", "crown").member(kira, "march-guild", "march")
                .member(alt, "rival-guild", "rival");
        // Unrelated factions: a realm lock is no wider than a faction lock.
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.REALM, "crown"));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.REALM));
        // A vassal opens its overlord's realm lock, and the overlord its vassal's.
        identity.guilds.vassal("march", "crown");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.REALM, "crown"));
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.REALM));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.FACTION, "crown"));
        // Sub-vassals share the realm too.
        identity.guilds.vassal("crown", "empire").member(UUID.randomUUID(), "empire-guild", "empire");
        assertTrue(LockAccess.canAccess(player, strangerLock, LockState.REALM, "crown"));
        // Breaking away from the overlord closes it.
        identity.guilds.vassal("march", null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.REALM, "crown"));
        // Only the faction it belongs to controls it, never the rest of the realm.
        identity.guilds.vassal("march", "crown").leads(kira, "march");
        assertFalse(LockAccess.controls(player, strangerLock, LockState.REALM, "crown"));
        identity.guilds.leads(kira, "crown");
        assertTrue(LockAccess.controls(player, strangerLock, LockState.REALM, "crown"));
        assertEquals("march", LockAccess.groupFor(kiraLock, LockState.REALM));
        // Without a faction on either side there is no realm to share.
        identity.guilds.member(kira, "march-guild", null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.REALM, "crown"));
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.REALM));
        identity.guilds.member(kira, "march-guild", "march").member(stranger, "crown-guild", null);
        assertFalse(LockAccess.canAccess(player, strangerLock, LockState.REALM));
        assertNull(LockAccess.groupFor(kiraLock, null));
    }
}

package net.tfminecraft.thievery.owner;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import net.tfminecraft.thievery.door.LockState;

class LockGroupsTest {

    @Test
    void aFactionGroupIsItsIdAndFoundingTimeAndABareIdHasNone() {
        assertEquals("realm@17", LockGroups.faction("realm", 17));
        assertEquals("realm", LockGroups.factionId("realm@17"));
        assertEquals(17L, LockGroups.foundedAt("realm@17"));
        assertEquals("realm", LockGroups.factionId("realm"));
        assertNull(LockGroups.foundedAt("realm"));
        assertNull(LockGroups.foundedAt("@17"), "no ID");
        assertNull(LockGroups.foundedAt("a@b"));
        assertEquals("a@b", LockGroups.factionId("a@b"));
        assertEquals("a@b", LockGroups.factionId(LockGroups.faction("a@b", 17)));
    }

    @Test
    void aBareIdOnlyNamesAFactionFoundedBeforeLocksCarriedGroups() {
        assertTrue(LockGroups.isFaction("realm", "realm", LockGroups.BOUND_SINCE - 1));
        assertFalse(LockGroups.isFaction("realm", "realm", LockGroups.BOUND_SINCE));
        assertTrue(LockGroups.isFaction("realm@17", "realm", 17));
        assertFalse(LockGroups.isFaction("realm@17", "realm", 18));
        assertFalse(LockGroups.isFaction("realm@17", "other", 17));
    }

    @Test
    void aBareIdCannotRuleOutANewerFaction() {
        assertTrue(LockGroups.mayBeFaction("realm", "realm", LockGroups.BOUND_SINCE));
        assertTrue(LockGroups.mayBeFaction("realm@17", "realm", 17));
        assertFalse(LockGroups.mayBeFaction("realm@17", "realm", 18));
        assertFalse(LockGroups.mayBeFaction("realm", "other", 17));
    }

    @Test
    void recordsKeepThePlainIdForOlderVersionsAndTheFoundingTimeBesideIt() {
        byte[] bare = ("{\"owner\":\"" + new java.util.UUID(1, 2)
                + "\",\"ownerKind\":\"CHARACTER\",\"lockState\":\"FACTION\",\"lockGroup\":\"realm\"}")
                .getBytes(StandardCharsets.UTF_8);
        byte[] full = LockRecords.withGroup(bare, "realm@17");
        String json = new String(full, StandardCharsets.UTF_8);
        assertTrue(json.contains("\"lockGroup\":\"realm\""), json);
        assertTrue(json.contains("\"lockGroupFounded\":17"), json);
        assertEquals("realm@17", LockRecords.decodeEntity(full).group());
        assertEquals(LockState.FACTION, LockRecords.decodeEntity(full).state());
        assertEquals("realm", LockRecords.decodeEntity(json.replace(":17", ":null").getBytes(StandardCharsets.UTF_8))
                .group());
        assertEquals("inc", LockRecords.decodeEntity(LockRecords.withGroup(full, "inc")).group(),
                "a new group leaves no old founding time behind");
    }
}

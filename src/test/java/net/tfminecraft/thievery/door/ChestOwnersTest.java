package net.tfminecraft.thievery.door;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.UUID;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.type.Chest;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.testsupport.FactionFixture;

class ChestOwnersTest {
    final LockOwner kira = LockOwner.character(UUID.randomUUID());
    final LockOwner rook = LockOwner.character(UUID.randomUUID());

    ContainerData half(LockOwner owner) {
        return new ContainerData(new Location(null, 0, 0, 0), owner);
    }

    @Test void aDoubleChestHasOneOwnerUnlessItsHalvesDisagree() {
        assertEquals(new ChestOwners(null, false), ChestOwners.of(half(null), half(null)));
        assertEquals(new ChestOwners(kira, false), ChestOwners.of(half(kira), half(null)));
        assertEquals(new ChestOwners(kira, false), ChestOwners.of(half(null), half(kira)));
        assertEquals(new ChestOwners(kira, false), ChestOwners.of(half(kira), half(kira)));
        assertEquals(new ChestOwners(null, true), ChestOwners.of(half(kira), half(rook)));
        assertTrue(ChestOwners.of(half(LockOwner.server()), half(kira)).diverged());
        assertEquals(kira, ChestOwners.of(half(kira), half(null)).effective());
        assertNull(ChestOwners.of(half(null), half(null)).effective());
        assertEquals(LockOwner.unreadable(), ChestOwners.of(half(kira), half(rook)).effective(), "diverged halves act for nobody");
    }

    @Test void halvesOfOneGroupGoTogetherWhoeverIsOnRecord() {
        Lock ours = new Lock(kira, LockState.FACTION, "realm");
        assertEquals(new ChestOwners(kira, false), ChestOwners.of(ours, new Lock(rook, LockState.FACTION, "realm")));
        assertTrue(ChestOwners.of(ours, new Lock(rook, LockState.FACTION, "other")).diverged());
        assertTrue(ChestOwners.of(ours, new Lock(rook, LockState.PUBLIC, null)).diverged());
    }

    @Test void attachingNeedsTheSameOwnerAPublicChestOfTheFactionOrMembershipOfTheOwningGroup() {
        try (var identity = new FactionFixture()) {
            Player player = mock(Player.class);
            identity.plays(player, kira.id());
            assertTrue(ChestMergeRules.mayAttach(player, kira, new Lock(null, LockState.PUBLIC, null)));
            assertTrue(ChestMergeRules.mayAttach(player, kira, new Lock(kira, LockState.PRIVATE, null)));
            assertTrue(ChestMergeRules.mayAttach(player, LockOwner.server(),
                    new Lock(LockOwner.server(), LockState.PRIVATE, null)));
            assertFalse(ChestMergeRules.mayAttach(player, LockOwner.server(), new Lock(kira, LockState.PRIVATE, null)));
            Lock theirs = new Lock(rook, LockState.PUBLIC, null);
            assertFalse(ChestMergeRules.mayAttach(player, kira, theirs), "a stranger's public chest");
            assertFalse(ChestMergeRules.mayAttach(player, kira, new Lock(LockOwner.server(), LockState.PUBLIC, null)));
            identity.guilds.member(kira.id(), "a", "realm").member(rook.id(), "b", "realm");
            assertTrue(ChestMergeRules.mayAttach(player, kira, theirs), "a faction mate's public chest");
            assertFalse(ChestMergeRules.mayAttach(player, kira, new Lock(rook, LockState.PRIVATE, null)));
            assertTrue(ChestMergeRules.mayAttach(player, kira, new Lock(rook, LockState.FACTION, "realm")));
            // Being on record for a group's chest gives no say once outside the group.
            identity.guilds.member(kira.id(), "c", "elsewhere");
            assertFalse(ChestMergeRules.mayAttach(player, kira, new Lock(kira, LockState.FACTION, "realm")));
        }
    }

    @Test void aPlacedChestKnowsWhichBlockItJoins() {
        World world = mock(World.class);
        for (Object[] shape : new Object[][] {
                { BlockFace.NORTH, BlockFace.EAST }, { BlockFace.EAST, BlockFace.SOUTH },
                { BlockFace.SOUTH, BlockFace.WEST }, { BlockFace.WEST, BlockFace.NORTH } }) {
            BlockFace partner = (BlockFace) shape[1];
            for (Chest.Type type : new Chest.Type[] { Chest.Type.LEFT, Chest.Type.RIGHT }) {
                BlockFace expected = type == Chest.Type.LEFT ? partner : partner.getOppositeFace();
                Block placed = mock(Block.class);
                Block joined = mock(Block.class);
                Location at = new Location(world, 1, 2, 3);
                when(joined.getLocation()).thenReturn(at);
                Chest data = mock(Chest.class);
                when(data.getType()).thenReturn(type);
                when(data.getFacing()).thenReturn((BlockFace) shape[0]);
                when(placed.getBlockData()).thenReturn(data);
                when(placed.getRelative(expected)).thenReturn(joined);
                assertEquals(at, ChestMergeRules.joinedHalf(placed), shape[0] + " " + type);
                when(data.getType()).thenReturn(Chest.Type.SINGLE);
                assertNull(ChestMergeRules.joinedHalf(placed));
            }
        }
        Block barrel = mock(Block.class);
        when(barrel.getBlockData()).thenReturn(mock(BlockData.class));
        assertNull(ChestMergeRules.joinedHalf(barrel));
    }

    @Test void newLocksBelongToTheCurrentCharacterOrTheServerForSessionlessStaff() {
        try (var identity = new net.tfminecraft.thievery.testsupport.FactionFixture()) {
            var player = org.mockito.Mockito.mock(org.bukkit.entity.Player.class);
            UUID account = UUID.randomUUID();
            org.mockito.Mockito.when(player.getUniqueId()).thenReturn(account);
            assertEquals(LockOwner.character(account), LockWriters.placementOwner(player));
            assertEquals(LockOwner.character(account), LockWriters.claimOwner(player));
            identity.plays(player, null);
            assertNull(LockWriters.placementOwner(player));
            assertNull(LockWriters.claimOwner(player));
            org.mockito.Mockito.when(player.hasPermission("thievery.admin")).thenReturn(true);
            assertEquals(LockOwner.server(), LockWriters.placementOwner(player));
            assertNull(LockWriters.claimOwner(player), "staff claims and rotations still need a character");
        }
        assertEquals(LockState.PRIVATE, LockWriters.initialState(LockOwner.server()));
        assertEquals(LockState.PRIVATE, LockWriters.initialState(kira));
    }
}

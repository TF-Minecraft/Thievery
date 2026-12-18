package net.tfminecraft.thievery.door;

import static org.mockito.Mockito.mock;

import java.util.List;
import java.util.UUID;

import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.testsupport.Said;

class LockDenialTest {

    private final Player player = mock(Player.class);
    private final LockOwner owner = LockOwner.character(UUID.randomUUID());

    @Test
    void eachSettingSaysWhoTheLockIsFor() {
        LockDenial.send(player, LockState.GUILD, true);
        Said.once(player, "members of its guild alone");
        LockDenial.send(player, LockState.REALM, true);
        Said.once(player, "outside its realm");
        LockDenial.send(player, LockState.PRIVATE, true);
        Said.once(player, "a steady hand and a pick");
    }

    @Test
    void onlyTheLeaderOfTheGroupItBelongsToMayChangeIt() {
        LockDenial.sendNotController(player, List.of(new Lock(owner, LockState.REALM, "crown")));
        Said.once(player, "This is a realm lock");
        LockDenial.sendNotController(player, List.of(new Lock(owner, LockState.GUILD, "inc")));
        Said.once(player, "This belongs to a guild");
        LockDenial.sendNotController(player, List.of(new Lock(owner, LockState.FACTION, "crown")));
        Said.once(player, "This belongs to a faction");
        LockDenial.sendNotController(player, List.of(new Lock(owner, LockState.PRIVATE, null)));
        Said.once(player, "Only the owner can change");
    }
}

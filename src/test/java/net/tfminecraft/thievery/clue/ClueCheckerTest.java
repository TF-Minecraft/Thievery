package net.tfminecraft.thievery.clue;

import static org.mockito.Mockito.*;
import static org.junit.jupiter.api.Assertions.*;
import net.tfminecraft.tlibs.feedback.MessageType;
import java.util.List;
import net.tfminecraft.rpcharacters.utils.ClueGiver;
import net.tfminecraft.rpcharacters.managers.PlayerManager;
import net.tfminecraft.thievery.testsupport.Said;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.junit.jupiter.api.Test;

class ClueCheckerTest {
    @Test void clueEligibilityDelegatesToCharactersIntegration() {
        var player=mock(Player.class); var item=mock(ItemStack.class);
        try(var clues=mockStatic(ClueGiver.class)) {
            assertFalse(ClueChecker.hasEnoughClues(player)); assertFalse(ClueChecker.isClueItem(item));
            clues.when(()->ClueGiver.hasEnoughClues(player)).thenReturn(true); clues.when(()->ClueGiver.isClueItem(item)).thenReturn(true);
            assertTrue(ClueChecker.hasEnoughClues(player)); assertTrue(ClueChecker.isClueItem(item));
        }
    }
    @Test void missingCharacterShowsCreationInstructions() {
        var player=mock(Player.class);
        try(var players=mockStatic(PlayerManager.class)) {
            ClueChecker.sendInsufficientCluesMessage(player); Said.as(MessageType.DENIED, player, "No character | Create one with /rpcharacter create"); assertEquals(1, Said.all(player).size());
            clearInvocations(player); Said.clear(); var data=mock(net.tfminecraft.rpcharacters.objects.PlayerData.class); players.when(()->PlayerManager.get(player)).thenReturn(data); ClueChecker.sendInsufficientCluesMessage(player); Said.as(MessageType.DENIED, player, "No character | Create one with /rpcharacter create"); assertEquals(1, Said.all(player).size());
        }
    }
    @Test void existingCharacterShowsCurrentAndRequiredClueCounts() {
        var player=mock(Player.class); var data=mock(net.tfminecraft.rpcharacters.objects.PlayerData.class); var character=mock(net.tfminecraft.rpcharacters.objects.RPCharacter.class);
        try(var players=mockStatic(PlayerManager.class)) {
            players.when(()->PlayerManager.get(player)).thenReturn(data); when(data.hasActiveCharacter()).thenReturn(true); when(data.getActiveCharacter()).thenReturn(character); when(character.getPlayerClues()).thenReturn(List.of("clue")); when(character.getCluesNeeded()).thenReturn(3);
            ClueChecker.sendInsufficientCluesMessage(player); Said.as(MessageType.DENIED, player, "More clues needed | You have 1/3, add some with /rpcharacter clues"); assertEquals(1, Said.all(player).size());
        }
    }
}

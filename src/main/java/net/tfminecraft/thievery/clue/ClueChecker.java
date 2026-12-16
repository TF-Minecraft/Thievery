package net.tfminecraft.thievery.clue;

import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.rpcharacters.managers.PlayerManager;
import net.tfminecraft.rpcharacters.objects.RPCharacter;
import net.tfminecraft.rpcharacters.utils.ClueGiver;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;

public final class ClueChecker {

    private ClueChecker() {}

    public static boolean hasEnoughClues(Player player) {
        return ClueGiver.hasEnoughClues(player);
    }

    public static boolean isClueItem(ItemStack item) {
        return ClueGiver.isClueItem(item);
    }

    public static void sendInsufficientCluesMessage(Player player) {
        net.tfminecraft.rpcharacters.objects.PlayerData pd = PlayerManager.get(player);
        if (pd == null || !pd.hasActiveCharacter()) {
            Texts.denied(player, "general.no-character");
            Texts.error(player, "general.no-character-chat");
            return;
        }

        RPCharacter character = pd.getActiveCharacter();
        int have = character.getPlayerClues().size();
        int need = character.getCluesNeeded();
        Texts.denied(player, "general.few-clues");
        Texts.error(player, "general.few-clues-chat", Arg.text("have", have), Arg.text("need", need));
        player.playSound(player.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
    }
}

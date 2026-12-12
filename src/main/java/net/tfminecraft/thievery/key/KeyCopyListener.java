package net.tfminecraft.thievery.key;

import java.util.HashMap;

import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.thievery.key.KeyCopyHandler;
import net.tfminecraft.thievery.key.KeyCopyHandler.CopyMetadata;
import net.tfminecraft.thievery.loader.KeyCopyLoader;
import net.tfminecraft.thievery.utils.ThieveryTexts;

public class KeyCopyListener implements Listener {

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInventoryClick(InventoryClickEvent event) {
        if (!(event.getWhoClicked() instanceof Player player)) {
            return;
        }
        if (event.getClickedInventory() == null
                || event.getClickedInventory().getType() != InventoryType.PLAYER) {
            return;
        }

        ClickType click = event.getClick();
        if (click != ClickType.LEFT && click != ClickType.RIGHT) {
            return;
        }

        ItemStack cursor = event.getCursor();
        ItemStack current = event.getCurrentItem();
        if (cursor == null || cursor.getType().isAir() || current == null || current.getType().isAir()) {
            return;
        }

        if (!craft(event, player, current, cursor, false)) craft(event, player, cursor, current, true);
    }

    private boolean craft(InventoryClickEvent event, Player player, ItemStack source, ItemStack input,
                          boolean reversed) {
        if (KeyCopyLoader.matchesMoldInput(input) && KeyCopyHandler.isMasterKey(source)) {
            event.setCancelled(true);
            handleMoldCraft(event, player, source, reversed);
        } else if (KeyCopyLoader.matchesCopyInput(input) && KeyCopyHandler.isMold(source)) {
            event.setCancelled(true);
            handlePermanentCopyCraft(event, player, source, reversed);
        } else if (KeyCopyLoader.matchesPaperInput(input) && !KeyCopyHandler.isMold(source)) {
            if (KeyCopyHandler.isPaperCopy(source)) {
                event.setCancelled(true);
                player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "You cannot copy a paper key to paper."));
            } else if (KeyCopyHandler.isMasterKey(source) || KeyCopyHandler.isPermanentCopy(source)) {
                event.setCancelled(true);
                handlePaperCraft(event, player, source, reversed);
            } else return false;
        } else return false;
        return true;
    }

    private void handleMoldCraft(InventoryClickEvent event, Player player, ItemStack masterKey,
            boolean reversed) {
        if (!KeyCopyHandler.ensureKeyInitialized(masterKey)) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "That key cannot be used for a mold."));
            return;
        }
        write(event, reversed, masterKey);

        CopyMetadata metadata = KeyCopyHandler.extractCopyMetadata(masterKey);
        if (metadata == null) {
            return;
        }

        ItemStack result = KeyCopyHandler.createMold(metadata);
        if (result == null) {
            return;
        }

        if (!deliver(event, player, result, reversed, false)) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Your inventory is full."));
            return;
        }

        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "Key mold created."));
        player.playSound(player.getLocation(), Sound.BLOCK_GRAVEL_BREAK, 1f, 1f);
    }

    private void handlePermanentCopyCraft(InventoryClickEvent event, Player player, ItemStack mold,
            boolean reversed) {
        CopyMetadata metadata = KeyCopyHandler.extractCopyMetadata(mold);
        if (metadata == null) {
            return;
        }

        ItemStack result = KeyCopyHandler.createPermanentCopy(metadata);
        if (result == null) {
            return;
        }

        if (!deliver(event, player, result, reversed, true)) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Your inventory is full."));
            return;
        }

        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "Key copy created."));
        player.playSound(player.getLocation(), Sound.BLOCK_GRAVEL_BREAK, 1f, 1f);
    }

    private void handlePaperCraft(InventoryClickEvent event, Player player, ItemStack sourceKey,
            boolean reversed) {
        if (KeyCopyHandler.isMasterKey(sourceKey) && !KeyCopyHandler.ensureKeyInitialized(sourceKey)) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "That key cannot be copied to paper."));
            return;
        }
        if (KeyCopyHandler.isMasterKey(sourceKey)) {
            write(event, reversed, sourceKey);
        }

        CopyMetadata metadata = KeyCopyHandler.extractCopyMetadata(sourceKey);
        if (metadata == null) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "That key has not been used yet."));
            return;
        }

        if (!KeyCopyHandler.canCraftPaper(player, metadata.getDoorKeyUuid())) {
            long minutes = KeyCopyHandler.getPaperCooldownRemainingMinutes(player, metadata.getDoorKeyUuid());
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "You cannot copy that key to paper for another "
                    + minutes + " minute(s)."));
            return;
        }

        ItemStack result = KeyCopyHandler.createPaperCopy(metadata);
        if (result == null) {
            return;
        }

        if (!deliver(event, player, result, reversed, false)) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Your inventory is full."));
            return;
        }

        KeyCopyHandler.recordPaperCooldown(player, metadata.getDoorKeyUuid());
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "Paper key created."));
        player.playSound(player.getLocation(), Sound.BLOCK_WOOL_BREAK, 1f, 1f);
    }

    // A copy consumes both ingredients. Molds and paper copies keep the original key.
    private boolean deliver(InventoryClickEvent event, Player player, ItemStack result, boolean reversed,
                            boolean consumeSource) {
        boolean inputOnCursor = !reversed;
        ItemStack input = reversed ? event.getCurrentItem() : event.getCursor();
        ItemStack source = reversed ? event.getCursor() : event.getCurrentItem();
        if (player.getInventory().addItem(result).isEmpty()) {
            consume(event, inputOnCursor, input);
            if (consumeSource) consume(event, reversed, source);
        } else if (input.getAmount() == 1) {
            write(event, inputOnCursor, result);
            if (consumeSource) consume(event, reversed, source);
        } else if (consumeSource && source.getAmount() == 1) {
            write(event, reversed, result);
            consume(event, inputOnCursor, input);
        } else return false;
        return true;
    }

    private void consume(InventoryClickEvent event, boolean cursor, ItemStack stack) {
        if (stack == null || stack.getType().isAir()) return;
        ItemStack rest = stack.clone();
        rest.setAmount(stack.getAmount() - 1);
        write(event, cursor, rest.getAmount() == 0 ? null : rest);
    }

    private void write(InventoryClickEvent event, boolean cursor, ItemStack item) {
        if (cursor) event.getView().setCursor(item);
        else event.setCurrentItem(item);
    }
}

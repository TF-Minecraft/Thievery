package net.tfminecraft.thievery;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import net.kyori.adventure.text.Component;
import net.tfminecraft.thievery.utils.ThieveryTexts;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerToggleSneakEvent;

/** One selection per player. Encounter state belongs to the individual managers. */
public final class Targeting implements Listener {
    public enum Mode {
        ROBBERY("Robbery"), PICKPOCKET("Pickpocket"), CLUES("Clear clues");

        private final String label;

        Mode(String label) {
            this.label = label;
        }
    }

    private record Selection(Player player, Mode mode, long expires) {}

    private final Map<UUID, Selection> selections = new HashMap<>();
    private final Predicate<UUID> busy;

    public Targeting(Predicate<UUID> busy) {
        this.busy = busy;
    }

    public boolean start(Player player, Mode mode) {
        UUID id = player.getUniqueId();
        if (unavailable(player)) return false;
        selections.put(id, new Selection(player, mode, System.currentTimeMillis() + 30_000L));
        return true;
    }

    public boolean unavailable(Player player) {
        if (busy.test(player.getUniqueId())) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Your hands are already busy."));
            return true;
        }
        return false;
    }

    public boolean awaiting(UUID id, Mode mode) {
        Selection current = selections.get(id);
        return current != null && current.mode() == mode && !busy.test(id);
    }

    public void clear(UUID id) {
        selections.remove(id);
    }

    public void cancel(Player player, Mode mode) {
        Selection current = selections.get(player.getUniqueId());
        if (current != null && current.mode() == mode) {
            clear(player.getUniqueId());
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.WARN + "Target selection cancelled."));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onSneak(PlayerToggleSneakEvent event) {
        Player player = event.getPlayer();
        Selection current = selections.get(player.getUniqueId());
        if (event.isSneaking() && current != null) cancel(player, current.mode());
    }

    public void tick(long now) {
        selections.values().removeIf(selection -> {
            Player player = selection.player();
            if (busy.test(player.getUniqueId())) return true;
            if (now >= selection.expires()) {
                player.sendMessage(ThieveryTexts.msg(ThieveryTexts.WARN + selection.mode().label + " selection expired."));
                return true;
            }
            player.sendActionBar(Component.text(selection.mode().label + " - Right-click a target or sneak to cancel"));
            return false;
        });
    }
}

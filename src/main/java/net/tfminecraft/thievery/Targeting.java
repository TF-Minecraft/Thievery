package net.tfminecraft.thievery;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.MessageType;

/** One selection per player. Encounter state belongs to the individual managers. */
public final class Targeting implements Listener {
    public enum Mode {
        ROBBERY("target.robbery"), PICKPOCKET("target.pickpocket"), CLUES("target.clues");

        private final String key;

        Mode(String key) {
            this.key = key;
        }

        private Arg label() {
            return Arg.text("action", Texts.plain(key));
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
            Texts.denied(player, "general.hands-busy");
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
            Texts.info(player, "target.cancelled");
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
                Texts.info(player, "target.expired", selection.mode().label());
                return true;
            }
            Texts.get("target.choose", MessageType.PROGRESS, selection.mode().label()).send(player);
            return false;
        });
    }
}

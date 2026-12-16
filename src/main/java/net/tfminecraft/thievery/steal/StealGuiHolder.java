package net.tfminecraft.thievery.steal;

import java.util.UUID;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

public class StealGuiHolder implements InventoryHolder {

    public enum Kind {
        ROBBERY,
        PICKPOCKET,
        CHEST
    }

    private final UUID playerId;
    private final Kind kind;
    private String shownTitle;

    public StealGuiHolder(UUID playerId, Kind kind) {
        this.playerId = playerId;
        this.kind = kind;
    }

    public UUID getPlayerId() {
        return playerId;
    }

    public Kind getKind() {
        return kind;
    }

    String getShownTitle() {
        return shownTitle;
    }

    void setShownTitle(String title) {
        shownTitle = title;
    }

    @Override
    public Inventory getInventory() {
        return null;
    }
}

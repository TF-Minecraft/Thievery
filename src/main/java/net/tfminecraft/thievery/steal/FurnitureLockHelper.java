package net.tfminecraft.thievery.steal;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;

import org.bukkit.Bukkit;
import org.bukkit.Location;

import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.door.Lock;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.estate.EstateBridge;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockQuarantine;
import net.tfminecraft.thievery.owner.OwnerClassifier;
import net.tfminecraft.thievery.owner.OwnerCodec;

/**
 * Furniture locks live in the furniture's own variables. They are read both ways until stage 7: a marked owner, or
 * a bare account UUID that is upgraded on first interaction. Unreadable variables load locked with an unresolved
 * owner, like an unreadable lock file.
 */
public final class FurnitureLockHelper {

    public static final String OWNER_KEY = "thievery.owner";
    public static final String OWNER_KIND_KEY = "thievery.ownerKind";
    public static final String LOCK_STATE_KEY = "thievery.lockState";

    public static final String LOCK_GROUP_KEY = "thievery.lockGroup";

    /** A furniture lock as read, and whether the variables were unreadable. */
    public record FurnitureLock(Lock lock, boolean unreadable) {

        /** The owner, or null if unowned. */
        public LockOwner owner() {
            return lock.owner();
        }

        public LockState state() {
            return lock.state();
        }
    }

    private FurnitureLockHelper() {}

    public static boolean isLockable(Furniture furniture) {
        return furniture != null && Parameters.isLockableFurnitureId(furniture.getId());
    }

    public static FurnitureLock read(Furniture furniture) {
        Map<String, Object> variables = furniture.getVariables();
        try {
            OwnerCodec.Stored stored = OwnerCodec.parse(text(variables.get(OWNER_KEY)), text(variables.get(OWNER_KIND_KEY)));
            String rawState = text(variables.get(LOCK_STATE_KEY));
            if (rawState == null && stored.owned()) {
                throw new IllegalArgumentException("owned furniture without a lock state");
            }
            LockState state = rawState == null ? LockState.DEFAULT : LockState.valueOf(rawState.toUpperCase(Locale.ROOT));
            return new FurnitureLock(new Lock(OwnerCodec.resolve(stored).owner(), state,
                    text(variables.get(LOCK_GROUP_KEY))), false);
        } catch (IllegalArgumentException e) {
            LockQuarantine.noteUnreadable(quarantinePath(furniture));
            return new FurnitureLock(new Lock(LockOwner.unreadable(), LockState.PRIVATE, null), true);
        }
    }

    /** How unreadable furniture is named in the staff quarantine list. */
    public static java.nio.file.Path quarantinePath(Furniture furniture) {
        return java.nio.file.Path.of("furniture", describe(furniture.getLoc()));
    }

    /** The lockable furniture piece an entity belongs to (its display or its interaction box), or null. */
    public static Furniture find(org.bukkit.entity.Entity entity) {
        for (Furniture furniture : InteractibleFurniture.getInstance().getFurnitureManager().getPlacedFurniture().values()) {
            if (isLockable(furniture) && (entity.getUniqueId().equals(furniture.getEntityId())
                    || entity.getUniqueId().equals(furniture.getInteractionEntityId()))) {
                return furniture;
            }
        }
        return null;
    }

    /** A placed piece locked to a character, for the will screen. */
    public record Owned(String id, Location location, LockState state) {}

    /**
     * The lockable pieces whose owner is marked as this character, the ones an estate moves. Pieces with
     * unreadable variables are left out; nothing is classified or written.
     */
    public static List<Owned> ownedBy(UUID characterId) {
        String owner = characterId.toString();
        List<Owned> owned = new ArrayList<>();
        for (Furniture furniture : InteractibleFurniture.getInstance().getFurnitureManager().getPlacedFurniture().values()) {
            Map<String, Object> variables = furniture.getVariables();
            if (!isLockable(furniture) || !owner.equalsIgnoreCase(text(variables.get(OWNER_KEY)))
                    || !LockOwner.Kind.CHARACTER.name().equals(text(variables.get(OWNER_KIND_KEY)))) {
                continue;
            }
            try {
                LockState state = LockState.valueOf(String.valueOf(variables.get(LOCK_STATE_KEY)).toUpperCase(Locale.ROOT));
                owned.add(new Owned(furniture.getId(), furniture.getLoc(), state));
            } catch (IllegalArgumentException e) {
                // Unreadable: it loads locked with an unresolved owner, so no estate moves it.
            }
        }
        return owned;
    }

    private static String text(Object raw) {
        return raw == null ? null : raw.toString();
    }

    private static String describe(Location location) {
        return location.getWorld().getName() + "_" + location.getBlockX() + "_" + location.getBlockY() + "_"
                + location.getBlockZ();
    }

    public static LockOwner getOwner(Furniture furniture) {
        return furniture == null ? null : read(furniture).owner();
    }

    public static LockState getLockState(Furniture furniture) {
        return furniture == null ? LockState.DEFAULT : read(furniture).state();
    }

    /**
     * The lazy upgrade on first interaction: a bare value gains its marker, a legacy account moves to its heir.
     * Nothing is written in guard mode, for unreadable variables, or when the classification is not final.
     */
    public static void upgrade(Furniture furniture) {
        if (LockGuard.guarded()) {
            return;
        }
        Map<String, Object> variables = furniture.getVariables();
        OwnerCodec.Stored stored;
        try {
            stored = OwnerCodec.parse(text(variables.get(OWNER_KEY)), text(variables.get(OWNER_KIND_KEY)));
        } catch (IllegalArgumentException e) {
            return;
        }
        if (!stored.markerless()) {
            return;
        }
        OwnerClassifier.Classification classification = OwnerClassifier.classify(stored.id());
        if (!classification.definitive()) {
            return;
        }
        switch (classification.owner().kind()) {
            case CHARACTER, SERVER -> setOwner(furniture, classification.owner());
            case LEGACY -> setOwner(furniture, LockOwner.character(classification.heir()));
            case UNRESOLVED -> { }
        }
    }

    /**
     * An estate's lazy move: a piece whose owner is a dead character with a decided estate whose guard holds goes
     * to the recipient of its part, state kept (design R10). Waiting or frozen parts, guard mode, unreadable
     * variables and any estate lookup failure leave it alone.
     */
    public static void inherit(Furniture furniture) {
        if (LockGuard.guarded()) {
            return;
        }
        Map<String, Object> variables = furniture.getVariables();
        OwnerCodec.Stored stored;
        LockState state;
        try {
            stored = OwnerCodec.parse(text(variables.get(OWNER_KEY)), text(variables.get(OWNER_KIND_KEY)));
            state = LockState.valueOf(String.valueOf(variables.get(LOCK_STATE_KEY)).toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            return;
        }
        if (stored.marker() != LockOwner.Kind.CHARACTER) {
            return;
        }
        UUID recipient;
        try {
            recipient = EstateBridge.get().ofOwner(stored.id()).map(estate -> estate.recipient(state)).orElse(null);
        } catch (RuntimeException | LinkageError e) {
            Bukkit.getLogger().log(Level.WARNING, "Could not check the estate of a furniture lock's owner.", e);
            return;
        }
        if (recipient != null) {
            setOwner(furniture, LockOwner.character(recipient));
            Bukkit.getLogger().info("Estate: furniture lock at " + describe(furniture.getLoc()) + " passed from "
                    + stored.id() + " to " + recipient + ".");
        }
    }

    public static void setOwner(Furniture furniture, LockOwner owner) {
        if (furniture == null || LockGuard.guarded()) {
            return;
        }
        putOwner(furniture.getVariables(), owner);
        persist(furniture);
    }

    /** Whether this piece still stands in the world. */
    static boolean isPlaced(Furniture furniture) {
        return InteractibleFurniture.getInstance().getFurnitureManager().getPlacedFurniture().containsValue(furniture);
    }

    /** Replaces owner, state and group together. */
    public static void write(Furniture furniture, Lock lock) {
        if (LockGuard.guarded()) {
            return;
        }
        Map<String, Object> variables = furniture.getVariables();
        putOwner(variables, lock.owner());
        variables.put(LOCK_STATE_KEY, lock.state().name());
        if (lock.group() == null) {
            variables.remove(LOCK_GROUP_KEY);
        } else {
            variables.put(LOCK_GROUP_KEY, lock.group());
        }
        persist(furniture);
    }

    private static void putOwner(Map<String, Object> variables, LockOwner owner) {
        OwnerCodec.Stored stored = OwnerCodec.store(owner);
        if (!stored.owned()) {
            variables.remove(OWNER_KEY);
            variables.remove(OWNER_KIND_KEY);
        } else {
            variables.put(OWNER_KEY, stored.id().toString());
            if (stored.marker() == null) {
                variables.remove(OWNER_KIND_KEY);
            } else {
                variables.put(OWNER_KIND_KEY, stored.marker().name());
            }
        }
    }

    public static void setLockState(Furniture furniture, LockState lockState) {
        if (furniture == null || LockGuard.guarded()) {
            return;
        }
        LockState state = lockState == null ? LockState.DEFAULT : lockState;
        furniture.getVariables().put(LOCK_STATE_KEY, state.name());
        persist(furniture);
    }

    private static void persist(Furniture furniture) {
        InteractibleFurniture.getInstance().getFurnitureManager().persistFurniture(furniture);
    }
}

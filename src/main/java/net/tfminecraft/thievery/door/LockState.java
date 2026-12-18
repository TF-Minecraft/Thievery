package net.tfminecraft.thievery.door;

/** Who may use a lock. Strictest first: callers that pick the stricter of two halves compare ordinals. */
public enum LockState {
    PRIVATE,
    GUILD,
    FACTION,
    /** Bound to a faction like FACTION, and open to every faction under the same top liege (one map colour). */
    REALM,
    PUBLIC;

    /** The state an unowned record reads as, and the one a container claimed by opening it gets. */
    public static final LockState DEFAULT = PUBLIC;

    /** The state a container, entity or display placed by a character starts in. */
    public static final LockState PLACED = PRIVATE;

    /** Whether a lock in this state can belong to a guild or faction rather than to its recorded character. */
    public boolean groupBound() {
        return this == GUILD || this == FACTION || this == REALM;
    }

    /** Whether the group a lock in this state is bound to is a faction. */
    public boolean factionBound() {
        return this == FACTION || this == REALM;
    }
}

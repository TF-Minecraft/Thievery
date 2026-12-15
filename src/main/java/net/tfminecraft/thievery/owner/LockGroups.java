package net.tfminecraft.thievery.owner;

import java.time.Instant;

import net.tfminecraft.thievery.door.LockState;

/**
 * The group a GUILD or FACTION lock is bound to, as one string. A guild is its incarnation. A faction is
 * {@code id@founded}: faction IDs come from names and are reused, so only the ID with the founding time (epoch
 * seconds) names one faction. Records bound before founding times were stored carry the bare ID.
 */
public final class LockGroups {

    /**
     * Every version that stored bare faction IDs is replaced by this one by then, and no faction's ID was reused
     * while they ran. So a bare ID means a faction that already existed; one founded later merely reuses the name.
     */
    static final long BOUND_SINCE = Instant.parse("2026-12-16T12:00:00Z").getEpochSecond();

    private static final char SEPARATOR = '@';

    private LockGroups() {}

    public static String faction(String id, long foundedAt) {
        return id + SEPARATOR + foundedAt;
    }

    /** The faction ID of a faction group, with or without its founding time. */
    public static String factionId(String group) {
        return foundedAt(group) == null ? group : group.substring(0, group.lastIndexOf(SEPARATOR));
    }

    /** The founding time a faction group carries, or null for a bare ID. */
    public static Long foundedAt(String group) {
        int at = group.lastIndexOf(SEPARATOR);
        try {
            return at < 1 ? null : Long.valueOf(group.substring(at + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Whether this group is the faction with that ID and founding time. */
    static boolean isFaction(String group, String id, long foundedAt) {
        Long founded = foundedAt(group);
        return factionId(group).equals(id) && (founded == null ? foundedAt < BOUND_SINCE : founded == foundedAt);
    }

    /**
     * Whether this group may be the faction with that ID and founding time: it is, or it is a bare ID, which cannot
     * rule out a faction founded later. An older version that runs again after then still writes bare IDs.
     */
    static boolean mayBeFaction(String group, String id, long foundedAt) {
        return group.equals(id) || isFaction(group, id, foundedAt);
    }

    /** Whether a lock belongs to a guild or faction rather than to its recorded character. */
    public static boolean communal(LockState state, String group) {
        return group != null && (state == LockState.GUILD || state == LockState.FACTION);
    }
}

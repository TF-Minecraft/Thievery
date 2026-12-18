package net.tfminecraft.thievery.owner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The guild a lock follows, from SimpleFactions' {@code lockGuild}. Values cross back as plain strings so no
 * SimpleFactions type leaves the bridge.
 */
public interface LockGuilds {

    /**
     * The guild's incarnation, its faction's ID and its faction's group ({@link LockGroups}); the last two are null
     * when the guild has no faction.
     */
    record GuildInfo(String incarnation, String factionId, String factionGroup) {}

    /** Whether lookups can answer now. While false, guild and faction locks deny and nothing is persisted. */
    boolean ready();

    /** The guild this character's locks follow: their current guild, or for the dead the guild at death. */
    Optional<GuildInfo> lockGuild(UUID characterId);

    /** Whether any member of that guild is playing now. */
    boolean anyMemberOnline(UUID characterId);

    /**
     * Whether a guild with this incarnation still exists. Only a ready source can say no, so an unknown answer
     * never counts as a disbanded guild.
     */
    default boolean guildExists(String incarnation) {
        return true;
    }

    /**
     * Whether the faction this group names may still exist. Only a ready source can say no, and not for a bare ID
     * that a newer faction uses: {@link #factionGroup} cannot tell which one was meant, so nobody gets that lock
     * as a disbanded faction's and staff decide.
     */
    default boolean factionExists(String group) {
        return true;
    }

    /**
     * The full group of the faction a stored group names, adding the founding time to a bare ID. Empty when no such
     * faction exists, when a newer faction merely reuses its ID, and while nothing can answer.
     */
    default Optional<String> factionGroup(String group) {
        return Optional.empty();
    }

    /** Resolves an active faction by ID or display name (case-insensitive) to its canonical ID. */
    default Optional<String> findFactionId(String nameOrId) {
        return Optional.empty();
    }

    /** IDs of active factions, for tab completion. */
    default List<String> factionIds() {
        return List.of();
    }

    /**
     * Whether the factions these two groups name are under the same top liege: the same colour on the map, so an
     * overlord, its vassals and theirs. A faction with no overlord heads its own realm. False when either faction is
     * unknown, a bare ID is unclear, or nothing can answer.
     */
    default boolean sameRealm(String group, String otherGroup) {
        return false;
    }

    /** Whether this character leads the faction this group names. */
    default boolean leadsFaction(UUID characterId, String group) {
        return false;
    }

    /** Whether this character leads the guild with this incarnation. */
    default boolean leadsGuild(UUID characterId, String incarnation) {
        return false;
    }

    /**
     * Whether an account offline this many whole days counts as inactive under SimpleFactions' rules. Without an
     * answer nobody is inactive.
     */
    default boolean accountInactive(int daysOffline) {
        return false;
    }

    /** Used when SimpleFactions or its {@code lockGuild} is missing: guild and faction locks deny everyone. */
    LockGuilds UNAVAILABLE = new LockGuilds() {
        @Override
        public boolean ready() {
            return false;
        }

        @Override
        public Optional<GuildInfo> lockGuild(UUID characterId) {
            return Optional.empty();
        }

        @Override
        public boolean anyMemberOnline(UUID characterId) {
            return false;
        }
    };
}

package net.tfminecraft.thievery.owner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * The guild a lock follows, from SimpleFactions' {@code lockGuild}. Values cross back as plain strings so no
 * SimpleFactions type leaves the bridge.
 */
public interface LockGuilds {

    /** The guild's incarnation and its faction's ID (null when the guild has no faction). */
    record GuildInfo(String incarnation, String factionId) {}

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

    /** Whether a faction with this ID still exists. Only a ready source can say no. */
    default boolean factionExists(String factionId) {
        return true;
    }

    /** Resolves an active faction by ID or display name (case-insensitive) to its canonical ID. */
    default Optional<String> findFactionId(String nameOrId) {
        return Optional.empty();
    }

    /** IDs of active factions, for tab completion. */
    default List<String> factionIds() {
        return List.of();
    }

    /** Whether this character leads the faction with this ID. */
    default boolean leadsFaction(UUID characterId, String factionId) {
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

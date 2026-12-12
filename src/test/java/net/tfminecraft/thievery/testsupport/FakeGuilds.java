package net.tfminecraft.thievery.testsupport;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGuilds;

/** An in-memory lockGuild source: character -> guild incarnation and faction. */
public final class FakeGuilds implements LockGuilds {
    public boolean ready = true;
    /** SimpleFactions' inactivity limit in days. */
    public int inactiveAfterDays = 28;
    private final Map<UUID, GuildInfo> guilds = new HashMap<>();
    private final Set<String> online = new HashSet<>();
    private final Map<UUID, String> leaders = new HashMap<>();

    public static FakeGuilds install() {
        FakeGuilds fake = new FakeGuilds();
        LockGuildBridge.set(fake);
        return fake;
    }

    public FakeGuilds member(UUID characterId, String incarnation, String factionId) {
        guilds.put(characterId, new GuildInfo(incarnation, factionId));
        return this;
    }

    public FakeGuilds leave(UUID characterId) {
        guilds.remove(characterId);
        return this;
    }

    public FakeGuilds online(String incarnation, boolean on) {
        if (on) online.add(incarnation); else online.remove(incarnation);
        return this;
    }

    /** Make a character the leader of a faction (null: leads none). */
    public FakeGuilds leads(UUID characterId, String factionId) {
        if (factionId == null) leaders.remove(characterId); else leaders.put(characterId, factionId);
        return this;
    }

    @Override public boolean ready() { return ready; }

    // A guild or faction exists while any character is in it, so the last member leaving disbands it.
    @Override public boolean guildExists(String incarnation) {
        return incarnation != null && guilds.values().stream().anyMatch(info -> incarnation.equals(info.incarnation()));
    }

    @Override public boolean factionExists(String factionId) {
        return factionId != null && guilds.values().stream().anyMatch(info -> factionId.equals(info.factionId()));
    }

    @Override public Optional<String> findFactionId(String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) {
            return Optional.empty();
        }
        return guilds.values().stream()
                .map(GuildInfo::factionId)
                .filter(id -> id != null && id.equalsIgnoreCase(nameOrId))
                .findFirst();
    }

    @Override public List<String> factionIds() {
        return guilds.values().stream()
                .map(GuildInfo::factionId)
                .filter(id -> id != null)
                .distinct()
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    @Override public boolean accountInactive(int daysOffline) {
        return daysOffline >= inactiveAfterDays;
    }

    @Override public boolean leadsFaction(UUID characterId, String factionId) {
        return factionId.equals(leaders.get(characterId));
    }

    @Override public Optional<GuildInfo> lockGuild(UUID characterId) {
        return Optional.ofNullable(guilds.get(characterId));
    }

    @Override public boolean anyMemberOnline(UUID characterId) {
        return lockGuild(characterId).map(info -> online.contains(info.incarnation())).orElse(false);
    }
}

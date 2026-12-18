package net.tfminecraft.thievery.testsupport;

import java.time.Instant;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGroups;
import net.tfminecraft.thievery.owner.LockGuilds;

/** An in-memory lockGuild source: character -> guild incarnation and faction. */
public final class FakeGuilds implements LockGuilds {
    public boolean ready = true;
    /** SimpleFactions' inactivity limit in days. */
    public int inactiveAfterDays = 28;
    private final Map<UUID, GuildInfo> guilds = new HashMap<>();
    private final Set<String> online = new HashSet<>();
    private final Map<UUID, String> leaders = new HashMap<>();
    private final Map<UUID, String> guildLeaders = new HashMap<>();
    private final Map<String, String> groups = new HashMap<>();
    private final Map<String, String> overlords = new HashMap<>();

    public static FakeGuilds install() {
        FakeGuilds fake = new FakeGuilds();
        LockGuildBridge.set(fake);
        return fake;
    }

    public FakeGuilds member(UUID characterId, String incarnation, String factionId) {
        guilds.put(characterId, new GuildInfo(incarnation, factionId,
                factionId == null ? null : groups.getOrDefault(factionId, factionId)));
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

    /** Gives a faction a founding time, for members added after this; without one its group is its bare ID. */
    public FakeGuilds founded(String factionId, long foundedAt) {
        groups.put(factionId, LockGroups.faction(factionId, foundedAt));
        return this;
    }

    /** Make one faction the vassal of another (null overlord: independent). */
    public FakeGuilds vassal(String factionId, String overlordId) {
        if (overlordId == null) overlords.remove(factionId); else overlords.put(factionId, overlordId);
        return this;
    }

    private String topLiege(String factionId) {
        String top = factionId;
        while (overlords.containsKey(top)) top = overlords.get(top);
        return top;
    }

    @Override public boolean sameRealm(String group, String otherGroup) {
        Optional<String> one = factionGroup(group).map(LockGroups::factionId);
        Optional<String> other = factionGroup(otherGroup).map(LockGroups::factionId);
        return one.isPresent() && other.isPresent() && topLiege(one.get()).equals(topLiege(other.get()));
    }

    /** Make a character the leader of a guild (null: leads none). */
    public FakeGuilds heads(UUID characterId, String incarnation) {
        if (incarnation == null) guildLeaders.remove(characterId); else guildLeaders.put(characterId, incarnation);
        return this;
    }

    @Override public boolean ready() { return ready; }

    // A guild or faction exists while any character is in it, so the last member leaving disbands it.
    @Override public boolean guildExists(String incarnation) {
        return incarnation != null && guilds.values().stream().anyMatch(info -> incarnation.equals(info.incarnation()));
    }

    @Override public boolean factionExists(String group) {
        return factionGroup(group).isPresent() || findFactionId(group).filter(id -> id.equals(group)).isPresent();
    }

    // A bare ID names a faction founded before locks carried groups, as in LockGroups.
    @Override public Optional<String> factionGroup(String group) {
        return guilds.values().stream().map(GuildInfo::factionGroup).filter(Objects::nonNull)
                .filter(full -> full.equals(group) || LockGroups.factionId(full).equals(group)
                        && LockGroups.foundedAt(full) < Instant.parse("2026-12-16T12:00:00Z").getEpochSecond())
                .findFirst();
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

    @Override public boolean leadsFaction(UUID characterId, String group) {
        return LockGroups.factionId(group).equals(leaders.get(characterId));
    }

    @Override public boolean leadsGuild(UUID characterId, String incarnation) {
        return incarnation.equals(guildLeaders.get(characterId));
    }

    @Override public Optional<GuildInfo> lockGuild(UUID characterId) {
        return Optional.ofNullable(guilds.get(characterId));
    }

    @Override public boolean anyMemberOnline(UUID characterId) {
        return lockGuild(characterId).map(info -> online.contains(info.incarnation())).orElse(false);
    }
}

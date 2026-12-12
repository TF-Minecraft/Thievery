package net.tfminecraft.thievery.owner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.tfminecraft.simplefactions.api.SimpleFactionsApi;
import net.tfminecraft.simplefactions.guild.Guild;
import net.tfminecraft.simplefactions.identity.Members;
import net.tfminecraft.simplefactions.inactivity.InactivityRules;
import net.tfminecraft.simplefactions.managers.FactionManager;
import net.tfminecraft.simplefactions.objects.Faction;

/** The only Thievery class that sees SimpleFactions types on the ownership paths. */
final class SimpleFactionsLockGuilds implements LockGuilds {

    @Override
    public boolean ready() {
        return SimpleFactionsApi.ready();
    }

    @Override
    public Optional<GuildInfo> lockGuild(UUID characterId) {
        if (characterId == null) {
            return Optional.empty();
        }
        return SimpleFactionsApi.lockGuild(characterId).map(guild -> new GuildInfo(guild.getIncarnation(),
                guild.getFaction() == null ? null : guild.getFaction().getId()));
    }

    @Override
    public boolean anyMemberOnline(UUID characterId) {
        if (characterId == null) {
            return false;
        }
        Optional<Guild> guild = SimpleFactionsApi.lockGuild(characterId);
        if (guild.isEmpty()) {
            return false;
        }
        for (String member : guild.get().getMembers()) {
            if (Members.online(member).isPresent()) {
                return true;
            }
        }
        return false;
    }

    @Override
    public boolean guildExists(String incarnation) {
        return incarnation != null && FactionManager.getAllGuilds().stream()
                .anyMatch(guild -> incarnation.equals(guild.getIncarnation()));
    }

    @Override
    public boolean factionExists(String factionId) {
        // A faction with no guilds left still exists.
        return factionId != null && FactionManager.factions.stream().anyMatch(faction -> factionId.equals(faction.getId()));
    }

    @Override
    public Optional<String> findFactionId(String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) {
            return Optional.empty();
        }
        for (Faction faction : FactionManager.factions) {
            if (faction != null && faction.getId() != null && faction.getId().equalsIgnoreCase(nameOrId)) {
                return Optional.of(faction.getId());
            }
        }
        for (Faction faction : FactionManager.factions) {
            if (faction != null && faction.getName() != null && faction.getName().equalsIgnoreCase(nameOrId)) {
                return Optional.of(faction.getId());
            }
        }
        return Optional.empty();
    }

    @Override
    public List<String> factionIds() {
        return FactionManager.factions.stream()
                .filter(faction -> faction != null && faction.getId() != null)
                .map(Faction::getId)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    @Override
    public boolean leadsFaction(UUID characterId, String factionId) {
        return characterId != null && factionId != null
                && SimpleFactionsApi.getByLeader(characterId).filter(faction -> factionId.equals(faction.getId()))
                        .isPresent();
    }

    // The limit is read at runtime: DAYS_UNTIL_INACTIVE is a compile-time constant and differs between versions.
    @Override
    public boolean accountInactive(int daysOffline) {
        return InactivityRules.isInactive(daysOffline);
    }
}

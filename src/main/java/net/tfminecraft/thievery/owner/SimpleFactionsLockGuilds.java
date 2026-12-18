package net.tfminecraft.thievery.owner;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import net.tfminecraft.simplefactions.api.SimpleFactionsApi;
import net.tfminecraft.simplefactions.guild.Guild;
import net.tfminecraft.simplefactions.identity.Members;
import net.tfminecraft.simplefactions.inactivity.InactivityRules;
import net.tfminecraft.simplefactions.managers.FactionManager;
import net.tfminecraft.simplefactions.managers.RelationManager;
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
        return SimpleFactionsApi.lockGuild(characterId).map(guild -> {
            Faction faction = guild.getFaction();
            return faction == null ? new GuildInfo(guild.getIncarnation(), null, null)
                    : new GuildInfo(guild.getIncarnation(), faction.getId(), groupOf(faction));
        });
    }

    private static String groupOf(Faction faction) {
        return LockGroups.faction(faction.getId(), faction.getFoundedAt());
    }

    private static boolean names(String group, Faction faction) {
        return LockGroups.isFaction(group, faction.getId(), faction.getFoundedAt());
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
    public boolean factionExists(String group) {
        return group != null && FactionManager.factions.stream().anyMatch(
                faction -> LockGroups.mayBeFaction(group, faction.getId(), faction.getFoundedAt()));
    }

    // A faction with no guilds left still exists.
    @Override
    public Optional<String> factionGroup(String group) {
        return group == null ? Optional.empty() : FactionManager.factions.stream()
                .filter(faction -> names(group, faction)).findFirst().map(SimpleFactionsLockGuilds::groupOf);
    }

    @Override
    public boolean sameRealm(String group, String otherGroup) {
        Optional<String> realm = realmOf(group);
        return realm.isPresent() && realm.equals(realmOf(otherGroup));
    }

    // The ID of the faction at the top of this one's overlord chain, lower-cased as SimpleFactions compares IDs.
    private static Optional<String> realmOf(String group) {
        if (group == null) {
            return Optional.empty();
        }
        return FactionManager.factions.stream().filter(faction -> names(group, faction)).findFirst().map(faction -> {
            String top = RelationManager.getTopLiege(faction);
            Faction root = top == null ? null : FactionManager.getByString(top);
            // An overlord chain that ends at a faction that no longer exists shares no realm through it.
            return (root == null ? faction : root).getId().toLowerCase(java.util.Locale.ROOT);
        });
    }

    @Override
    public Optional<String> findFactionId(String nameOrId) {
        if (nameOrId == null || nameOrId.isBlank()) {
            return Optional.empty();
        }
        for (Faction faction : FactionManager.factions) {
            if (nameOrId.equalsIgnoreCase(faction.getId())) {
                return Optional.of(faction.getId());
            }
        }
        for (Faction faction : FactionManager.factions) {
            if (nameOrId.equalsIgnoreCase(faction.getName())) {
                return Optional.of(faction.getId());
            }
        }
        return Optional.empty();
    }

    @Override
    public List<String> factionIds() {
        return FactionManager.factions.stream()
                .map(Faction::getId)
                .filter(java.util.Objects::nonNull)
                .sorted(String.CASE_INSENSITIVE_ORDER)
                .toList();
    }

    @Override
    public boolean leadsFaction(UUID characterId, String group) {
        return characterId != null && group != null
                && SimpleFactionsApi.getByLeader(characterId).filter(faction -> names(group, faction)).isPresent();
    }

    @Override
    public boolean leadsGuild(UUID characterId, String incarnation) {
        return characterId != null && incarnation != null && SimpleFactionsApi.getGuildByLeader(characterId)
                .filter(guild -> incarnation.equals(guild.getIncarnation())).isPresent();
    }

    // The limit is read at runtime: DAYS_UNTIL_INACTIVE is a compile-time constant and differs between versions.
    @Override
    public boolean accountInactive(int daysOffline) {
        return InactivityRules.isInactive(daysOffline);
    }
}

package net.tfminecraft.thievery.door;

import java.util.Optional;
import java.util.UUID;

import org.bukkit.entity.Player;

import net.tfminecraft.thievery.owner.LockGroups;
import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGuilds;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.OwnerIdentity;

/** Who may use a lock. Staff overrides are applied by callers. */
public final class LockAccess {

    private LockAccess() {}

    /**
     * PUBLIC and unowned locks are open to all. Otherwise the owner is the owning character's current session,
     * guild locks follow the owner's {@code lockGuild} by incarnation, faction locks the faction of that guild and
     * realm locks every faction under the same top liege as that faction.
     * Server, legacy, unresolved and unreadable owners deny everyone.
     */
    public static boolean canAccess(Player player, LockOwner owner, LockState lockState) {
        if (lockState == LockState.PUBLIC || owner == null) {
            return true;
        }
        if (isOwner(player, owner)) {
            return true;
        }
        if (lockState == LockState.PRIVATE || !owner.isCharacter()) {
            return false;
        }
        Optional<LockGuilds.GuildInfo> ownerGuild = guildOf(owner.id());
        Optional<LockGuilds.GuildInfo> openerGuild = OwnerIdentity.currentCharacter(player).flatMap(LockAccess::guildOf);
        if (ownerGuild.isEmpty() || openerGuild.isEmpty()) {
            return false;
        }
        if (lockState == LockState.GUILD) {
            return ownerGuild.get().incarnation().equals(openerGuild.get().incarnation());
        }
        if (lockState == LockState.REALM) {
            String ownerFaction = ownerGuild.get().factionGroup();
            return ownerFaction != null && openerGuild.get().factionGroup() != null
                    && LockGuildBridge.get().sameRealm(ownerFaction, openerGuild.get().factionGroup());
        }
        String ownerFaction = ownerGuild.get().factionId();
        return ownerFaction != null && ownerFaction.equals(openerGuild.get().factionId());
    }

    /**
     * Access to a lock that may carry a stored group. Without a group (or on PUBLIC and PRIVATE locks) this is
     * {@link #canAccess(Player, LockOwner, LockState)}. With one, a GUILD lock opens for characters in the guild
     * with that incarnation, a FACTION lock for characters in a guild of that faction and a REALM lock for characters
     * in a guild of any faction under the same top liege as that faction, whoever its recorded
     * character is. That character counts only as a member, or once SimpleFactions confirms the group is gone; while
     * lookups cannot answer, only they get in.
     */
    public static boolean canAccess(Player player, LockOwner owner, LockState lockState, String group) {
        if (!LockGroups.communal(lockState, group) || owner == null || !owner.isCharacter()) {
            return canAccess(player, owner, lockState);
        }
        LockGuilds guilds = LockGuildBridge.get();
        boolean owns = isOwner(player, owner);
        if (!guilds.ready()) {
            return owns;
        }
        if (OwnerIdentity.currentCharacter(player).filter(character -> inGroup(guilds, character, lockState, group))
                .isPresent()) {
            return true;
        }
        return owns && groupGone(guilds, lockState, group);
    }

    /**
     * Whether the recorded character's own hoppers may still draw from this lock: always for a personal lock, and
     * for a guild's or faction's while they are a confirmed member or the group is confirmed gone. A realm lock's draws
     * need membership of the faction it belongs to, not just of its realm.
     */
    static boolean ownerMayDraw(LockOwner owner, LockState lockState, String group) {
        LockGuilds guilds = LockGuildBridge.get();
        // A realm lock still belongs to one faction, so only that faction's members draw from it like a faction lock.
        LockState drawAs = lockState == LockState.REALM ? LockState.FACTION : lockState;
        return !LockGroups.communal(lockState, group) || !owner.isCharacter() || guilds.ready()
                && (inGroup(guilds, owner.id(), drawAs, group) || groupGone(guilds, lockState, group));
    }

    /**
     * Whether the player may choose another setting for this lock. A personal lock is its owner's.
     * One bound to a guild or faction is only its current leader's to release, or its recorded character's once
     * the group is confirmed gone. Staff are separate.
     */
    public static boolean controls(Player player, LockOwner owner, LockState lockState, String group) {
        if (!LockGroups.communal(lockState, group)) {
            return isOwner(player, owner);
        }
        LockGuilds guilds = LockGuildBridge.get();
        return guilds.ready() && (leadsGroup(player, lockState, group)
                || isOwner(player, owner) && groupGone(guilds, lockState, group));
    }

    /**
     * The group a lock in this state is bound to when it is set for this owner: the owner's guild for GUILD, their
     * faction for FACTION and REALM. Null for other states, for owners without a guild or faction, and while lookups cannot
     * answer; such a lock follows the owner.
     */
    public static String groupFor(LockOwner owner, LockState lockState) {
        if (owner == null || !owner.isCharacter() || !LockState.isGroupBound(lockState)) {
            return null;
        }
        return guildOf(owner.id())
                .map(info -> lockState == LockState.GUILD ? info.incarnation() : info.factionGroup()).orElse(null);
    }

    /** Whether the player's current character leads the guild or faction this lock is bound to. */
    public static boolean leadsGroup(Player player, LockState lockState, String group) {
        LockGuilds guilds = LockGuildBridge.get();
        return LockGroups.communal(lockState, group) && guilds.ready() && OwnerIdentity.currentCharacter(player)
                .filter(character -> lockState == LockState.GUILD ? guilds.leadsGuild(character, group)
                        : guilds.leadsFaction(character, group)).isPresent();
    }

    private static boolean inGroup(LockGuilds guilds, UUID character, LockState lockState, String group) {
        Optional<LockGuilds.GuildInfo> guild = guilds.lockGuild(character);
        if (lockState == LockState.GUILD) {
            return guild.filter(info -> group.equals(info.incarnation())).isPresent();
        }
        if (lockState == LockState.REALM) {
            return guild.filter(info -> info.factionGroup() != null && guilds.sameRealm(group, info.factionGroup()))
                    .isPresent();
        }
        // Resolved first, so a bare ID from an older record never matches a newer faction that reuses it.
        return guild.filter(info -> info.factionGroup() != null
                && guilds.factionGroup(group).filter(info.factionGroup()::equals).isPresent()).isPresent();
    }

    // Asked only of a ready source; the defaults say a group exists, so an unknown answer never counts as gone.
    private static boolean groupGone(LockGuilds guilds, LockState lockState, String group) {
        return lockState == LockState.GUILD ? !guilds.guildExists(group) : !guilds.factionExists(group);
    }

    /**
     * Whether a character shares the owner's faction, or their guild when it has no faction: the people who may join
     * a chest onto an owner's PUBLIC chest. Nobody shares a group with an owner who has none.
     */
    public static boolean sameFaction(UUID character, UUID owner) {
        Optional<LockGuilds.GuildInfo> ownerGuild = guildOf(owner);
        Optional<LockGuilds.GuildInfo> otherGuild = guildOf(character);
        if (ownerGuild.isEmpty() || otherGuild.isEmpty()) {
            return false;
        }
        String faction = ownerGuild.get().factionId();
        return faction != null ? faction.equals(otherGuild.get().factionId())
                : ownerGuild.get().incarnation().equals(otherGuild.get().incarnation());
    }

    /** Whether the player is playing the character that owns this lock right now. */
    public static boolean isOwner(Player player, LockOwner owner) {
        return owner != null && owner.isCharacter()
                && OwnerIdentity.currentCharacter(player).filter(owner.id()::equals).isPresent();
    }

    /** Whether the player's current character is in the guild the owner's locks follow (for door clues). */
    public static boolean sharesLockGuild(Player player, LockOwner owner) {
        if (owner == null || !owner.isCharacter()) {
            return false;
        }
        Optional<LockGuilds.GuildInfo> ownerGuild = guildOf(owner.id());
        Optional<LockGuilds.GuildInfo> playerGuild = OwnerIdentity.currentCharacter(player).flatMap(LockAccess::guildOf);
        return ownerGuild.isPresent() && playerGuild.isPresent()
                && ownerGuild.get().incarnation().equals(playerGuild.get().incarnation());
    }

    private static Optional<LockGuilds.GuildInfo> guildOf(UUID characterId) {
        LockGuilds guilds = LockGuildBridge.get();
        return guilds.ready() ? guilds.lockGuild(characterId) : Optional.empty();
    }
}

package net.tfminecraft.thievery.door;

import java.util.Optional;
import java.util.UUID;

import org.bukkit.entity.Player;

import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGuilds;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.OwnerIdentity;

/** Who may use a lock. Staff overrides are applied by callers. */
public final class LockAccess {

    private LockAccess() {}

    /**
     * PUBLIC and unowned locks are open to all. Otherwise the owner is the owning character's current session,
     * guild locks follow the owner's {@code lockGuild} by incarnation and faction locks the faction of that guild.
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
        String ownerFaction = ownerGuild.get().factionId();
        return ownerFaction != null && ownerFaction.equals(openerGuild.get().factionId());
    }

    /**
     * Access to a lock that may carry a stored group. Without a group (or on PUBLIC and PRIVATE locks) this is
     * {@link #canAccess(Player, LockOwner, LockState)}. With one, a GUILD lock opens for characters in the guild
     * with that incarnation and a FACTION lock for characters in a guild of that faction, whoever owns it now. The
     * owner counts only as a member, or once SimpleFactions confirms the group is gone; while lookups cannot answer,
     * only the owner gets in.
     */
    public static boolean canAccess(Player player, LockOwner owner, LockState lockState, String group) {
        if (group == null || lockState == LockState.PUBLIC || lockState == LockState.PRIVATE || owner == null
                || !owner.isCharacter()) {
            return canAccess(player, owner, lockState);
        }
        LockGuilds guilds = LockGuildBridge.get();
        boolean owns = isOwner(player, owner);
        if (!guilds.ready()) {
            return owns;
        }
        if (inGroup(player, lockState, group)) {
            return true;
        }
        return owns && groupGone(guilds, lockState, group);
    }

    /** Whether the player may change the lock: its owner while the lock still lets them in. Staff are separate. */
    public static boolean controls(Player player, LockOwner owner, LockState lockState, String group) {
        return isOwner(player, owner) && canAccess(player, owner, lockState, group);
    }

    /**
     * The group a lock in this state is bound to when its owner sets it: the guild incarnation for GUILD, the
     * faction ID for FACTION, read from the owner's lock guild. Null for other states, for owners without a guild
     * or faction, and while lookups cannot answer; such a lock follows the owner as before.
     */
    public static String groupFor(LockOwner owner, LockState lockState) {
        if (owner == null || !owner.isCharacter()
                || (lockState != LockState.GUILD && lockState != LockState.FACTION)) {
            return null;
        }
        LockGuilds guilds = LockGuildBridge.get();
        if (!guilds.ready()) {
            return null;
        }
        return guildOf(owner.id()).map(info -> lockState == LockState.GUILD ? info.incarnation() : info.factionId())
                .orElse(null);
    }

    /**
     * Whether the player may take over this lock as the leader of the faction it is bound to. Only FACTION locks
     * with a stored faction qualify, and the owner never needs to.
     */
    public static boolean leadsGroup(Player player, LockOwner owner, LockState lockState, String group) {
        if (group == null || lockState != LockState.FACTION || isOwner(player, owner)) {
            return false;
        }
        LockGuilds guilds = LockGuildBridge.get();
        return guilds.ready() && OwnerIdentity.currentCharacter(player)
                .filter(character -> guilds.leadsFaction(character, group)).isPresent();
    }

    private static boolean inGroup(Player player, LockState lockState, String group) {
        return OwnerIdentity.currentCharacter(player).flatMap(LockAccess::guildOf)
                .map(info -> group.equals(lockState == LockState.GUILD ? info.incarnation() : info.factionId()))
                .orElse(false);
    }

    // Asked only of a ready source; the defaults say a group exists, so an unknown answer never counts as gone.
    private static boolean groupGone(LockGuilds guilds, LockState lockState, String group) {
        return lockState == LockState.GUILD ? !guilds.guildExists(group) : !guilds.factionExists(group);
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

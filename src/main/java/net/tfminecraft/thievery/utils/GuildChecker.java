package net.tfminecraft.thievery.utils;

import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.cache.LockpickTargetCache;
import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGuilds;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.player.TargetKeyResolver;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;

/** Whether a lock may be picked now. Its messages never name the owner. */
public final class GuildChecker {

    private GuildChecker() {}

    public static class LockpickAccessResult {
        public enum Type { ALLOWED, WARN, DENY }
        public final Type type;
        /** Null when allowed. */
        public final Message message;
        private LockpickAccessResult(Type type, Message message) {
            this.type = type;
            this.message = message;
        }
    }

    /**
     * Unowned locks are always pickable; server, quarantined and unreadable locks never are. With
     * {@code require-owner-online}, a character's lock needs a member of its {@code lockGuild} online, or without a
     * guild the owning character in play, or an open lockpick window.
     */
    public static LockpickAccessResult checkLockpickAccess(LockOwner owner) {
        if (owner == null) return new LockpickAccessResult(LockpickAccessResult.Type.ALLOWED, null);
        if (!owner.isCharacter()) return deny("pick.unpickable");
        if (!Cache.requireOwnerOnline) {
            return new LockpickAccessResult(LockpickAccessResult.Type.ALLOWED, null);
        }
        LockGuilds guilds = LockGuildBridge.get();
        if (!guilds.ready()) return deny("pick.owners-unknown");

        String targetKey = TargetKeyResolver.forLockOwner(owner);
        boolean online = guilds.lockGuild(owner.id()).isPresent()
                ? guilds.anyMemberOnline(owner.id())
                : OwnerIdentity.playing(owner.id());
        if (online) {
            LockpickTargetCache.refresh(targetKey);
            return new LockpickAccessResult(LockpickAccessResult.Type.ALLOWED, null);
        }

        if (LockpickTargetCache.isActive(targetKey)) {
            long remainingMs = LockpickTargetCache.getRemainingMs(targetKey);
            long minutes = remainingMs / 60000;
            long seconds = (remainingMs % 60000) / 1000;
            return new LockpickAccessResult(LockpickAccessResult.Type.WARN, Texts.get("pick.owners-away-window",
                    MessageType.WARNING, Arg.text("minutes", minutes), Arg.text("seconds", seconds)));
        }
        return deny("pick.owners-away");
    }

    private static LockpickAccessResult deny(String key) {
        return new LockpickAccessResult(LockpickAccessResult.Type.DENY, Texts.get(key, MessageType.ERROR));
    }
}

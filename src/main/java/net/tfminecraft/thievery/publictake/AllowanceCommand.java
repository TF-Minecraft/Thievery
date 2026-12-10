package net.tfminecraft.thievery.publictake;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.command.CommandSender;

import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.owner.CharacterNames;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.player.GuildAccessCooldown;
import net.tfminecraft.thievery.utils.ThieveryTexts;
import net.tfminecraft.tlibs.character.CharacterInfo;

/** {@code /thievery allowance <character|uuid> [reset]}: an owner's public-take allowance and the credit held with them. */
public final class AllowanceCommand {

    static final String USAGE = "Usage: /thievery allowance <character|uuid> [reset]";

    private AllowanceCommand() {}

    public static void handle(CommandSender sender, String[] args) {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equalsIgnoreCase("reset"))) {
            say(sender, ThieveryTexts.ERROR + USAGE);
            return;
        }
        UUID owner = character(args[0]);
        if (owner == null) {
            say(sender, ThieveryTexts.ERROR + "No single character is called " + args[0]
                    + ". Use the character's UUID instead.");
            return;
        }
        PublicTakeLedger ledger = PublicTakes.get().ledger();
        String name = OwnerIdentity.info(owner).map(CharacterInfo::name).orElse(owner.toString());
        if (args.length == 2) {
            ledger.resetPool(owner);
            say(sender, ThieveryTexts.SUCCESS + "[Thievery] Reset the public-take allowance of " + ThieveryTexts.WARN
                    + name + ThieveryTexts.SUCCESS + ".");
            return;
        }
        long now = System.currentTimeMillis();
        double allowance = Cache.publicTakeAllowance;
        long window = PublicTakes.windowMillis();
        double used = ledger.used(owner, window, now);
        say(sender, ThieveryTexts.INFO + name + ": " + format(used) + " of " + format(allowance) + " taken by outsiders"
                + " in the last " + Cache.publicTakeWindowHours + " hours, " + format(ledger.remaining(owner, allowance,
                        window, now)) + " left." + (used > 0 ? " All of it is back in "
                                + GuildAccessCooldown.formatRemaining(ledger.clearsIn(owner, window, now) + 59_999L)
                                + "." : ""));
        Map<UUID, Double> credits = ledger.credits(owner);
        if (credits.isEmpty()) {
            say(sender, ThieveryTexts.MUTED + "Nobody holds deposit credit with " + name + ".");
            return;
        }
        credits.forEach((taker, value) -> say(sender, ThieveryTexts.MUTED + "  "
                + OwnerIdentity.info(taker).map(CharacterInfo::name).orElse(taker.toString()) + " may take back "
                + format(value) + "."));
    }

    private static UUID character(String spec) {
        try {
            UUID id = UUID.fromString(spec);
            if (id.toString().equalsIgnoreCase(spec)) {
                return id;
            }
        } catch (IllegalArgumentException notUuid) {
            // A name, then.
        }
        if (!CharacterNames.available()) {
            return null;
        }
        List<CharacterInfo> matches = CharacterNames.find(spec);
        return matches.size() == 1 ? matches.getFirst().ref().characterId() : null;
    }

    static String format(double value) {
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    private static void say(CommandSender sender, String text) {
        sender.sendMessage(ThieveryTexts.msg(text));
    }

}

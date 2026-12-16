package net.tfminecraft.thievery.publictake;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.bukkit.command.CommandSender;

import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.owner.CharacterNames;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.player.GuildAccessCooldown;
import net.tfminecraft.tlibs.character.CharacterInfo;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;

/** {@code /thievery allowance <character|uuid> [reset]}: an owner's public-take allowance and the credit held with them. */
public final class AllowanceCommand {

    private AllowanceCommand() {}

    public static void handle(CommandSender sender, String[] args) {
        if (args.length < 1 || args.length > 2 || (args.length == 2 && !args[1].equalsIgnoreCase("reset"))) {
            Texts.usage(sender, "allowance.usage");
            return;
        }
        UUID owner = character(args[0]);
        if (owner == null) {
            Texts.error(sender, "allowance.no-character", Arg.text("name", args[0]));
            return;
        }
        PublicTakeLedger ledger = PublicTakes.get().ledger();
        String name = OwnerIdentity.info(owner).map(CharacterInfo::name).orElse(owner.toString());
        if (args.length == 2) {
            ledger.resetPool(owner);
            Texts.staff(sender, "allowance.reset", Arg.text("name", name));
            return;
        }
        long now = System.currentTimeMillis();
        double allowance = Cache.publicTakeAllowance;
        long window = PublicTakes.windowMillis();
        double used = ledger.used(owner, window, now);
        Texts.staff(sender, used > 0 ? "allowance.status-used" : "allowance.status", Arg.text("name", name),
                Arg.text("used", format(used)), Arg.text("allowance", format(allowance)),
                Arg.text("hours", Cache.publicTakeWindowHours),
                Arg.text("left", format(ledger.remaining(owner, allowance, window, now))),
                Arg.text("time", GuildAccessCooldown.formatRemaining(ledger.clearsIn(owner, window, now) + 59_999L)));
        Map<UUID, Double> credits = ledger.credits(owner);
        if (credits.isEmpty()) {
            Texts.list(sender, "allowance.no-credit", Arg.text("name", name));
            return;
        }
        credits.forEach((taker, value) -> Texts.list(sender, "allowance.credit",
                Arg.text("name", OwnerIdentity.info(taker).map(CharacterInfo::name).orElse(taker.toString())),
                Arg.text("value", format(value))));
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
}

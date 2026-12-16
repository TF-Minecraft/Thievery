package net.tfminecraft.thievery.command;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import net.tfminecraft.thievery.loader.PickpocketLoader;
import net.tfminecraft.thievery.player.PickpocketManager;
import net.tfminecraft.thievery.player.TraitChecker;
import net.tfminecraft.thievery.utils.Texts;

public class PickpocketCommand implements CommandExecutor, TabCompleter {

    private final PickpocketManager pickpocketManager;

    public PickpocketCommand(PickpocketManager pickpocketManager) {
        this.pickpocketManager = pickpocketManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "general.players-only");
            return true;
        }

        if (args.length == 0) {
            Texts.list(player, "command.pickpocket");
            return true;
        }

        if (args[0].equalsIgnoreCase("cancel")) {
            pickpocketManager.cancelTarget(player);
            return true;
        }

        if (args[0].equalsIgnoreCase("start")) {
            if (!TraitChecker.hasTraits(player, PickpocketLoader.getTraits())) {
                TraitChecker.sendMissingTraitMessage(player, "pickpocket");
                return true;
            }
            pickpocketManager.startAwaitingTarget(player);
            return true;
        }

        Texts.list(player, "command.pickpocket");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            String prefix = args[0].toLowerCase(Locale.ROOT);
            if ("cancel".startsWith(prefix)) options.add("cancel");
            if ("start".startsWith(prefix)) {
                options.add("start");
            }
            return options;
        }
        return Collections.emptyList();
    }
}

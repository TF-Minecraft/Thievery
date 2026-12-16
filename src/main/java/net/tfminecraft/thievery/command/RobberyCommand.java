package net.tfminecraft.thievery.command;

import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;

import net.tfminecraft.thievery.loader.RobberyLoader;
import net.tfminecraft.thievery.robbery.RobberyManager;
import net.tfminecraft.thievery.player.TraitChecker;
import net.tfminecraft.thievery.utils.Texts;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

public class RobberyCommand implements CommandExecutor, TabCompleter {

    private final RobberyManager robberyManager;

    public RobberyCommand(RobberyManager robberyManager) {
        this.robberyManager = robberyManager;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "general.players-only");
            return true;
        }

        if (args.length == 0) {
            Texts.list(player, "command.robbery");
            return true;
        }

        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args[0].equalsIgnoreCase("cancel")) {
            robberyManager.cancelTarget(player);
            return true;
        }

        if (sub.equals("start")) {
            if (!TraitChecker.hasTraits(player, RobberyLoader.getTraits())) {
                TraitChecker.sendMissingTraitMessage(player, "robbery");
                return true;
            }
            robberyManager.startAwaitingTarget(player);
            return true;
        }

        if (sub.equals("accept")) {
            if (args.length == 1) robberyManager.showRequests(player);
            else robberyManager.acceptRobbery(player, args[1]);
            return true;
        }

        Texts.list(player, "command.robbery");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            String prefix = args[0].toLowerCase(Locale.ROOT);
            for (String option : List.of("start", "accept", "cancel")) {
                if (option.startsWith(prefix)) {
                    options.add(option);
                }
            }
            return options;
        }
        return Collections.emptyList();
    }
}

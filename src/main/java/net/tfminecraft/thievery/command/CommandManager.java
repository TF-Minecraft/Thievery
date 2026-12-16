package net.tfminecraft.thievery.command;

import net.tfminecraft.thievery.publictake.AllowanceCommand;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.clue.ClearCluesManager;
import net.tfminecraft.thievery.door.ContainerManager;
import net.tfminecraft.thievery.door.FactionLockTutorial;
import net.tfminecraft.thievery.player.CooldownResetService;
import net.tfminecraft.thievery.player.InventoryManager;
import net.tfminecraft.thievery.player.RiskSetService;
import net.tfminecraft.thievery.category.ItemValue;
import net.tfminecraft.thievery.key.KeychainHandler;
import net.tfminecraft.thievery.player.TraitChecker;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.Channel;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

public class CommandManager implements CommandExecutor, TabCompleter {

    private final ContainerManager containerManager;
    private final InventoryManager inventoryManager;
    private final CooldownResetService cooldownResetService;
    private final RiskSetService riskSetService;
    private final ClearCluesManager clearCluesManager;
    private final LockAdminCommand lockAdminCommand;

    public CommandManager(ContainerManager containerManager, InventoryManager inventoryManager,
            CooldownResetService cooldownResetService, RiskSetService riskSetService,
            ClearCluesManager clearCluesManager, LockAdminCommand lockAdminCommand) {
        this.containerManager = containerManager;
        this.inventoryManager = inventoryManager;
        this.cooldownResetService = cooldownResetService;
        this.riskSetService = riskSetService;
        this.clearCluesManager = clearCluesManager;
        this.lockAdminCommand = lockAdminCommand;
    }

    // Existing configuration identifies offline profiles by player name, not UUID.
    @SuppressWarnings("deprecation")
    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("dismissfactionlock")) {
            if (!(sender instanceof Player player)) {
                Texts.error(sender, "general.players-only");
                return true;
            }
            FactionLockTutorial.dismiss(player);
            Texts.success(player, "lock.faction-warning-dismissed");
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("itemvalue")) {
            if (!sender.hasPermission("thievery.admin")) {
                Texts.error(sender, "general.no-permission");
                return true;
            }
            if (!(sender instanceof Player player)) {
                Texts.error(sender, "general.players-only");
                return true;
            }
            ItemStack item = player.getInventory().getItemInMainHand();
            ItemValue.buildReport(item).forEach(line -> line.send(player));
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("reload")) {
            if (!sender.hasPermission("thievery.admin")) {
                Texts.error(sender, "general.no-permission");
                return true;
            }
            if (sender instanceof Player player) {
                Thievery.getInstance().reloadMessage(player);
            } else {
                Thievery.getInstance().reload();
                Texts.staff(sender, "staff.reloaded");
            }
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("allowance")) {
            if (!sender.hasPermission("thievery.admin")) {
                Texts.error(sender, "general.no-permission");
                return true;
            }
            AllowanceCommand.handle(sender, Arrays.copyOfRange(args, 1, args.length));
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("locks")) {
            lockAdminCommand.handle(sender, Arrays.copyOfRange(args, 1, args.length));
            return true;
        }

        if (args.length >= 2 && args[0].equalsIgnoreCase("resetcooldowns")) {
            if (!sender.hasPermission("thievery.admin")) {
                Texts.error(sender, "general.no-permission");
                return true;
            }
            if (LockGuard.guarded()) {
                // Cooldowns live in the lock files, which stay frozen until locks are ready.
                Texts.get("general.locks-starting", MessageType.DENIED).on(Channel.CHAT).send(sender);
                return true;
            }
            if (args[1].equalsIgnoreCase("all")) {
                cooldownResetService.resetAll();
                Texts.staff(sender, "staff.cooldowns-reset", Arg.text("player", Texts.plain("staff.everyone")));
                return true;
            }
            OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
            cooldownResetService.resetForPlayer(target.getUniqueId());
            Texts.staff(sender, "staff.cooldowns-reset",
                    Arg.text("player", CooldownResetService.resolveTargetName(args[1])));
            return true;
        }

        if (args.length >= 3 && args[0].equalsIgnoreCase("setrisk")) {
            if (!sender.hasPermission("thievery.admin")) {
                Texts.error(sender, "general.no-permission");
                return true;
            }
            double risk;
            try {
                risk = Double.parseDouble(args[2]);
            } catch (NumberFormatException e) {
                Texts.error(sender, "staff.risk-invalid");
                return true;
            }
            if (!Double.isFinite(risk) || risk < 0.0 || risk > 1.0) {
                Texts.error(sender, "staff.risk-range");
                return true;
            }
            if (args[1].equalsIgnoreCase("all")) {
                riskSetService.setForAll(risk);
                Texts.staff(sender, "staff.risk-set", Arg.text("risk", RiskSetService.formatRisk(risk)),
                        Arg.text("player", Texts.plain("staff.everyone")));
                return true;
            }
            OfflinePlayer target = Bukkit.getOfflinePlayer(args[1]);
            riskSetService.setForPlayer(target.getUniqueId(), risk);
            Texts.staff(sender, "staff.risk-set", Arg.text("risk", RiskSetService.formatRisk(risk)),
                    Arg.text("player", CooldownResetService.resolveTargetName(args[1])));
            return true;
        }

        if (args.length >= 1 && args[0].equalsIgnoreCase("clearclues")) {
            if (!(sender instanceof Player player)) {
                Texts.error(sender, "general.players-only");
                return true;
            }
            if (args.length == 2 && args[1].equalsIgnoreCase("cancel")) clearCluesManager.cancelTarget(player);
            else clearCluesManager.startAwaiting(player);
            return true;
        }

        if (!(sender instanceof Player player)) {
            Texts.error(sender, "general.players-only");
            return true;
        }

        if (args.length == 0) {
            if (player.hasPermission("thievery.admin")) {
                Texts.list(player, "staff.help");
            }
            if (LockAdminCommand.canBulkUnlock(player)) {
                Texts.list(player, "staff.help-unlock");
            }
            Texts.list(player, "command.storage");
            Texts.list(player, "command.loadout");
            Texts.list(player, "command.clearclues");
            return true;
        }

        if (args[0].equalsIgnoreCase("storage")) {
            net.tfminecraft.thievery.publictake.PublicTakes.showControls(player);
            return true;
        }

        if (args[0].equalsIgnoreCase("loadout")) {
            if (!TraitChecker.hasLoadoutTraits(player)) {
                TraitChecker.sendMissingTraitMessage(player);
                return true;
            }
            inventoryManager.openLoadout(player);
            return true;
        }

        if (args[0].equalsIgnoreCase("feedback")) {
            if (!player.hasPermission("thievery.admin")) {
                Texts.error(player, "general.no-permission");
                return true;
            }
            UUID uuid = player.getUniqueId();
            boolean current = containerManager.getFeedbackState(uuid);
            containerManager.setFeedbackState(uuid, !current);
            Texts.staff(player, current ? "staff.feedback-off" : "staff.feedback-on");
            return true;
        }

        if (args[0].equalsIgnoreCase("keychain")) {
            if (!player.hasPermission("thievery.admin")) {
                Texts.error(player, "general.no-permission");
                return true;
            }
            ItemStack keychain = KeychainHandler.createKeychain();
            HashMap<Integer, ItemStack> leftovers = player.getInventory().addItem(keychain);
            if (!leftovers.isEmpty()) {
                player.getWorld().dropItemNaturally(player.getLocation(), keychain);
            }
            Texts.staff(player, "staff.keychain");
            return true;
        }

        if (args[0].equalsIgnoreCase("testpick")) {
            if (!player.hasPermission("thievery.admin")) {
                Texts.error(player, "general.no-permission");
                return true;
            }
            if (args.length >= 2 && args[1].equalsIgnoreCase("pocket")) {
                // No mark: the ring plays on its own and nothing opens.
                Thievery.getInstance().getLockMinigameManager().startPickpocket(player, null,
                        () -> Texts.staff(player, "staff.pocket-picked"));
                return true;
            }
            if (args.length >= 2) {
                Texts.usage(player, "staff.testpick-usage");
                return true;
            }
            containerManager.testPick(player, player.getTargetBlockExact(5));
            return true;
        }

        Texts.error(player, "command.unknown");
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            options.add("loadout");
            options.add("clearclues");
            options.add("storage");
            if (sender.hasPermission("thievery.admin")) {
                options.add("feedback");
                options.add("reload");
                options.add("resetcooldowns");
                options.add("setrisk");
                options.add("itemvalue");
                options.add("keychain");
                options.add("testpick");
                options.add("locks");
                options.add("allowance");
            } else if (LockAdminCommand.canBulkUnlock(sender)) {
                options.add("locks");
            }
            String prefix = args[0].toLowerCase(Locale.ROOT);
            return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
        }

        if (args.length >= 2 && args[0].equalsIgnoreCase("locks") && LockAdminCommand.canBulkUnlock(sender)) {
            return LockAdminCommand.complete(sender, Arrays.copyOfRange(args, 1, args.length));
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("clearclues")) {
            return "cancel".startsWith(args[1].toLowerCase(Locale.ROOT)) ? List.of("cancel") : List.of();
        }

        if (args.length == 2 && args[0].equalsIgnoreCase("testpick") && sender.hasPermission("thievery.admin")) {
            String prefix = args[1].toLowerCase(Locale.ROOT);
            return List.of("pocket").stream().filter(option -> option.startsWith(prefix)).collect(Collectors.toList());
        }

        if (args.length == 2 && (args[0].equalsIgnoreCase("resetcooldowns") || args[0].equalsIgnoreCase("setrisk"))
                && sender.hasPermission("thievery.admin")) {
            List<String> options = new ArrayList<>();
            options.add("all");
            String prefix = args[1].toLowerCase(Locale.ROOT);
            for (Player online : Bukkit.getOnlinePlayers()) {
                if (online.getName().toLowerCase(Locale.ROOT).startsWith(prefix)) {
                    options.add(online.getName());
                }
            }
            return options.stream()
                    .filter(option -> option.toLowerCase(Locale.ROOT).startsWith(prefix))
                    .collect(Collectors.toList());
        }

        if (args.length == 3 && args[0].equalsIgnoreCase("setrisk")
                && sender.hasPermission("thievery.admin")) {
            List<String> options = new ArrayList<>();
            options.add("0");
            options.add("0.5");
            options.add("1");
            String prefix = args[2].toLowerCase(Locale.ROOT);
            return options.stream()
                    .filter(option -> option.startsWith(prefix))
                    .collect(Collectors.toList());
        }

        return Collections.emptyList();
    }
}

package net.tfminecraft.thievery.command;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.DoubleChestInventory;

import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.clue.ClearCluesResolver;
import net.tfminecraft.thievery.door.ContainerData;
import net.tfminecraft.thievery.door.ContainerDataManager;
import net.tfminecraft.thievery.door.DoorData;
import net.tfminecraft.thievery.door.DoorDataManager;
import net.tfminecraft.thievery.door.EntityLockData;
import net.tfminecraft.thievery.door.EntityLockDataManager;
import net.tfminecraft.thievery.door.Lock;
import net.tfminecraft.thievery.door.LockAccess;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.owner.CharacterNames;
import net.tfminecraft.thievery.owner.LockAudit;
import net.tfminecraft.thievery.owner.LockBulkUnlocker;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockFileWriter;
import net.tfminecraft.thievery.owner.LockGroupPass;
import net.tfminecraft.thievery.owner.LockGroups;
import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockOwnerNames;
import net.tfminecraft.thievery.owner.LockQuarantine;
import net.tfminecraft.thievery.owner.LockStores;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.steal.DisplayStealManager;
import net.tfminecraft.thievery.steal.FurnitureLockHelper;
import net.tfminecraft.thievery.utils.ThieveryTexts;
import net.tfminecraft.tlibs.character.CharacterInfo;
import net.tfminecraft.tlibs.character.CharacterStatus;

/**
 * {@code /thievery locks quarantine}, {@code /thievery locks setowner} ({@code thievery.admin}),
 * and {@code /thievery locks unlock} ({@code thievery.admin} or {@code thievery.locks.unlock}).
 */
public final class LockAdminCommand {

    public static final String BULK_UNLOCK_PERMISSION = "thievery.locks.unlock";
    static final String UNLOCK_USAGE = "Usage: /thievery locks unlock <owner|faction> <target> [radius <blocks>] [dryrun]";
    static final String USAGE = "Usage: /thievery locks quarantine | /thievery locks groups | /thievery locks setowner <character|uuid|server>"
            + " | /thievery locks unlock <owner|faction> <target> [radius <blocks>] [dryrun]";
    private static final int SHOWN = 8;
    private static final int MAX_AMBIGUOUS = 5;

    private final Path auditFile;
    private final Logger log;
    private final Supplier<LockStores> storesSupplier;
    private final ContainerDataManager containers = new ContainerDataManager();
    private final DoorDataManager doors = new DoorDataManager();

    public LockAdminCommand(Path auditFile, Logger log) {
        this(auditFile, log, () -> LockStores.defaults(Thievery.getInstance().getDataFolder()));
    }

    LockAdminCommand(Path auditFile, Logger log, Supplier<LockStores> storesSupplier) {
        this.auditFile = auditFile;
        this.log = log;
        this.storesSupplier = storesSupplier;
    }

    public static boolean canBulkUnlock(CommandSender sender) {
        return sender.hasPermission("thievery.admin") || sender.hasPermission(BULK_UNLOCK_PERMISSION);
    }

    /** {@code args} start after "locks". */
    public void handle(CommandSender sender, String[] args) {
        if (args.length >= 1 && args[0].equalsIgnoreCase("unlock")) {
            if (!canBulkUnlock(sender)) {
                msg(sender, ThieveryTexts.ERROR + "You don't have permission to use this command.");
                return;
            }
            bulkUnlock(sender, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (!sender.hasPermission("thievery.admin")) {
            if (sender.hasPermission(BULK_UNLOCK_PERMISSION)) {
                msg(sender, ThieveryTexts.ERROR + UNLOCK_USAGE);
            } else {
                msg(sender, ThieveryTexts.ERROR + "You don't have permission to use this command.");
            }
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("quarantine")) {
            quarantine(sender);
            return;
        }
        if (args.length >= 1 && args[0].equalsIgnoreCase("groups")) {
            groups(sender);
            return;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("setowner")) {
            setOwner(sender, args[1]);
            return;
        }
        msg(sender, ThieveryTexts.ERROR + USAGE);
    }

    public static List<String> complete(String[] args) {
        return complete(true, true, args);
    }

    public static List<String> complete(CommandSender sender, String[] args) {
        return complete(sender.hasPermission("thievery.admin"), canBulkUnlock(sender), args);
    }

    private static List<String> complete(boolean admin, boolean unlock, String[] args) {
        if (args.length == 1) {
            List<String> options = new ArrayList<>();
            if (admin) {
                options.add("groups");
                options.add("quarantine");
                options.add("setowner");
            }
            if (unlock) {
                options.add("unlock");
            }
            return filter(options, args[0]);
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("setowner") && admin) {
            var options = new LinkedHashSet<String>();
            options.add("server");
            if (OwnerIdentity.available()) {
                for (Player online : Bukkit.getOnlinePlayers()) {
                    OwnerIdentity.currentCharacter(online).flatMap(OwnerIdentity::info)
                            .filter(info -> info.status() == CharacterStatus.ALIVE)
                            .ifPresent(info -> {
                                UUID id = info.ref().characterId();
                                options.add(id.toString());
                                String name = info.name();
                                if (name.isBlank() || name.chars().anyMatch(Character::isWhitespace)
                                        || name.equalsIgnoreCase("server") || parseUuid(name) != null
                                        || !CharacterNames.available()) return;
                                List<CharacterInfo> matches = CharacterNames.find(name);
                                if (matches.size() == 1 && matches.getFirst().ref().characterId().equals(id)) options.add(name);
                            });
                }
            }
            return filter(new ArrayList<>(options), args[1]);
        }
        if (args[0].equalsIgnoreCase("unlock") && unlock) {
            return completeUnlock(Arrays.copyOfRange(args, 1, args.length));
        }
        return List.of();
    }

    private static List<String> completeUnlock(String[] args) {
        if (args.length == 1) {
            return filter(List.of("owner", "faction"), args[0]);
        }
        if (args.length == 2) {
            if (args[0].equalsIgnoreCase("owner")) {
                var options = new LinkedHashSet<String>();
                for (Player online : Bukkit.getOnlinePlayers()) {
                    options.add(online.getName());
                    if (OwnerIdentity.available()) {
                        OwnerIdentity.currentCharacter(online).flatMap(OwnerIdentity::info).ifPresent(info -> {
                            String name = info.name();
                            if (!name.isBlank() && name.chars().noneMatch(Character::isWhitespace)) {
                                options.add(name);
                            }
                        });
                    }
                }
                return filter(new ArrayList<>(options), args[1]);
            }
            if (args[0].equalsIgnoreCase("faction")) {
                if (LockGuildBridge.get().ready()) {
                    return filter(LockGuildBridge.get().factionIds(), args[1]);
                }
                return List.of();
            }
            return List.of();
        }
        String prev = args[args.length - 2];
        if (prev.equalsIgnoreCase("radius")) {
            return filter(List.of("16", "32", "64", "100"), args[args.length - 1]);
        }
        boolean hasRadius = false;
        boolean hasDryRun = false;
        for (int i = 2; i < args.length - 1; i++) {
            if (args[i].equalsIgnoreCase("radius")) {
                hasRadius = true;
            } else if (isDryRunFlag(args[i])) {
                hasDryRun = true;
            }
        }
        List<String> options = new ArrayList<>();
        if (!hasRadius) options.add("radius");
        if (!hasDryRun) options.add("dryrun");
        return filter(options, args[args.length - 1]);
    }

    private static boolean isDryRunFlag(String token) {
        return token.equalsIgnoreCase("dryrun") || token.equalsIgnoreCase("--dry-run")
                || token.equalsIgnoreCase("preview");
    }

    private void bulkUnlock(CommandSender sender, String[] args) {
        if (args.length < 2) {
            msg(sender, ThieveryTexts.ERROR + UNLOCK_USAGE);
            return;
        }
        String modeArg = args[0].toLowerCase(Locale.ROOT);
        if (!modeArg.equals("owner") && !modeArg.equals("faction")) {
            msg(sender, ThieveryTexts.ERROR + UNLOCK_USAGE);
            return;
        }
        String targetSpec = args[1];

        Double radius = null;
        boolean dryRun = false;
        for (int i = 2; i < args.length; i++) {
            String token = args[i];
            if (isDryRunFlag(token)) {
                dryRun = true;
            } else if (token.equalsIgnoreCase("radius")) {
                if (radius != null || i + 1 >= args.length) {
                    msg(sender, ThieveryTexts.ERROR + UNLOCK_USAGE);
                    return;
                }
                String rawRadius = args[++i];
                try {
                    double parsed = Double.parseDouble(rawRadius);
                    if (!Double.isFinite(parsed) || parsed <= 0) {
                        msg(sender, ThieveryTexts.ERROR + "Radius must be a positive number.");
                        return;
                    }
                    radius = parsed;
                } catch (NumberFormatException e) {
                    msg(sender, ThieveryTexts.ERROR + "Invalid radius: " + rawRadius + ".");
                    return;
                }
            } else {
                msg(sender, ThieveryTexts.ERROR + "Unknown option: " + token + ". " + UNLOCK_USAGE);
                return;
            }
        }

        LockBulkUnlocker.RadiusScope scope = null;
        if (radius != null) {
            if (!(sender instanceof Player player)) {
                msg(sender, ThieveryTexts.ERROR + "Radius scoping requires running the command in game.");
                return;
            }
            scope = LockBulkUnlocker.RadiusScope.around(player.getLocation(), radius);
        }

        if (!dryRun && LockGuard.guarded()) {
            msg(sender, ThieveryTexts.ERROR + LockGuard.STARTING);
            return;
        }

        LockBulkUnlocker.Target target = modeArg.equals("owner")
                ? resolveBulkOwner(sender, targetSpec)
                : resolveBulkFaction(sender, targetSpec);
        if (target == null) {
            return;
        }

        LockBulkUnlocker.Result result;
        try {
            result = new LockBulkUnlocker(storesSupplier.get(), log).run(sender, target, scope, dryRun);
        } catch (LockBulkUnlocker.GuardedException e) {
            msg(sender, ThieveryTexts.ERROR + e.getMessage());
            return;
        } catch (IOException e) {
            log.warning("Bulk lock unlock failed: " + e.getMessage());
            msg(sender, ThieveryTexts.ERROR + "[Thievery] Could not scan lock files: " + e.getMessage());
            return;
        }

        String scopeNote = scope == null ? "" : " (" + scope.describe() + ")";
        if (dryRun) {
            if (result.total() == 0) {
                msg(sender, ThieveryTexts.WARN + "[Thievery] [Dry Run] No matching locks found for "
                        + target.label() + scopeNote + ".");
            } else {
                msg(sender, ThieveryTexts.ACCENT + "[Thievery] [Dry Run] Would unlock " + ThieveryTexts.WARN
                        + result.total() + ThieveryTexts.ACCENT + " lock(s) for " + ThieveryTexts.WARN
                        + target.label() + ThieveryTexts.ACCENT + scopeNote + ": " + result.breakdown() + ".");
                for (String sample : result.samples()) {
                    msg(sender, ThieveryTexts.MUTED + "  " + sample);
                }
                if (result.total() > result.samples().size()) {
                    msg(sender, ThieveryTexts.MUTED + "  ...and " + (result.total() - result.samples().size()) + " more.");
                }
            }
        } else {
            if (result.total() == 0) {
                msg(sender, ThieveryTexts.WARN + "[Thievery] No matching locks found for "
                        + target.label() + scopeNote + ".");
            } else {
                msg(sender, ThieveryTexts.SUCCESS + "[Thievery] Unlocked " + ThieveryTexts.WARN + result.total()
                        + ThieveryTexts.SUCCESS + " lock(s) for " + ThieveryTexts.WARN + target.label()
                        + ThieveryTexts.SUCCESS + scopeNote + ": " + result.breakdown() + ".");
            }
            audit(sender, "bulk-unlocked " + result.total() + " lock(s) (" + result.breakdown() + ") for "
                    + target.label() + scopeNote);
        }

        if (result.skippedActiveGroupLocks() > 0) {
            msg(sender, ThieveryTexts.MUTED + "Skipped " + result.skippedActiveGroupLocks()
                    + " active guild/faction lock(s).");
        }
        if (result.skippedUnloadedDisplays() > 0) {
            msg(sender, ThieveryTexts.MUTED + "Skipped " + result.skippedUnloadedDisplays()
                    + " unloaded display lock(s) (radius requires loaded entities).");
        }
        if (result.unreadableSkipped() > 0) {
            msg(sender, ThieveryTexts.MUTED + "Skipped " + result.unreadableSkipped()
                    + " unreadable lock file(s) (see /thievery locks quarantine).");
        }
    }

    private LockBulkUnlocker.Target resolveBulkOwner(CommandSender sender, String spec) {
        boolean isAdmin = sender.hasPermission("thievery.admin");
        var guilds = LockGuildBridge.get();
        UUID id = parseUuid(spec);
        if (id != null) {
            if (LockOwner.server().id().equals(id)) {
                if (!isAdmin) {
                    msg(sender, ThieveryTexts.ERROR + "Server locks cannot be bulk-unlocked by helpers.");
                    return null;
                }
                return LockBulkUnlocker.Target.owner(Set.of(id), "the server");
            }
            Optional<CharacterInfo> info = OwnerIdentity.info(id);
            if (info.isPresent()) {
                if (!isAdmin && !LockBulkUnlocker.isCharacterOrphaned(id, guilds)) {
                    msg(sender, ThieveryTexts.ERROR + LockOwnerNames.staffLabel(LockOwner.character(id))
                            + " is an active living character. Helpers can only bulk-unlock orphaned (dead, missing,"
                            + " banned, or inactive) owners.");
                    return null;
                }
                return LockBulkUnlocker.Target.owner(Set.of(id),
                        "owner " + LockOwnerNames.staffLabel(LockOwner.character(id)));
            }
            Optional<List<CharacterInfo>> accountChars = OwnerIdentity.accountCharacters(id);
            if (accountChars.isPresent() && !accountChars.get().isEmpty()) {
                return resolveAccountOwner(sender, id, Bukkit.getOfflinePlayer(id).getName(),
                        accountChars.get(), isAdmin, guilds);
            }
            if (!isAdmin && !LockBulkUnlocker.isAccountOrphaned(id, guilds)) {
                msg(sender, ThieveryTexts.ERROR + "Owner " + id
                        + " could not be confirmed dead, missing, banned, or inactive."
                        + " Only admins can bulk-unlock unverified UUIDs.");
                return null;
            }
            return LockBulkUnlocker.Target.owner(Set.of(id), "owner UUID " + id);
        }

        if (CharacterNames.available()) {
            List<CharacterInfo> matches = CharacterNames.find(spec);
            if (matches.size() == 1) {
                UUID charId = matches.getFirst().ref().characterId();
                if (!isAdmin && !LockBulkUnlocker.isCharacterOrphaned(charId, guilds)) {
                    msg(sender, ThieveryTexts.ERROR + LockOwnerNames.staffLabel(LockOwner.character(charId))
                            + " is an active living character. Helpers can only bulk-unlock orphaned (dead, missing,"
                            + " banned, or inactive) owners.");
                    return null;
                }
                return LockBulkUnlocker.Target.owner(Set.of(charId),
                        "owner " + LockOwnerNames.staffLabel(LockOwner.character(charId)));
            }
            if (matches.size() > 1) {
                msg(sender, ThieveryTexts.ERROR + "Multiple living characters are named " + spec
                        + ". Use the character's UUID instead:");
                matches.stream().limit(MAX_AMBIGUOUS).forEach(info -> {
                    UUID charId = info.ref().characterId();
                    msg(sender, ThieveryTexts.MUTED + "  "
                            + LockOwnerNames.staffLabel(LockOwner.character(charId)) + " - " + charId);
                });
                if (matches.size() > MAX_AMBIGUOUS) {
                    msg(sender, ThieveryTexts.MUTED + "  ...and " + (matches.size() - MAX_AMBIGUOUS) + " more.");
                }
                return null;
            }
        }

        // Avoid blocking Mojang HTTP lookup on the main thread: check online and cached players only.
        OfflinePlayer offline = Bukkit.getPlayerExact(spec);
        if (offline == null) {
            offline = Bukkit.getOfflinePlayerIfCached(spec);
        }
        if (offline != null) {
            UUID accountId = offline.getUniqueId();
            Optional<List<CharacterInfo>> accountChars = OwnerIdentity.accountCharacters(accountId);
            List<CharacterInfo> chars = accountChars.orElse(List.of());
            String name = offline.getName() == null ? spec : offline.getName();
            if (!chars.isEmpty()) {
                return resolveAccountOwner(sender, accountId, name, chars, isAdmin, guilds);
            }
            if (!isAdmin && !LockBulkUnlocker.isAccountOrphaned(accountId, guilds)) {
                msg(sender, ThieveryTexts.ERROR + "Player " + name
                        + " is not banned or inactive. Helpers can only bulk-unlock orphaned owners.");
                return null;
            }
            return LockBulkUnlocker.Target.owner(Set.of(accountId), "player " + name);
        }

        msg(sender, ThieveryTexts.ERROR + "No living character or cached player named " + spec
                + ". For dead/missing characters, use their Minecraft username or character UUID.");
        return null;
    }

    private LockBulkUnlocker.Target resolveAccountOwner(CommandSender sender, UUID accountId, String accountName,
            List<CharacterInfo> chars, boolean isAdmin, net.tfminecraft.thievery.owner.LockGuilds guilds) {
        boolean accountOrphaned = LockBulkUnlocker.isAccountOrphaned(accountId, guilds);
        Set<UUID> ids = new LinkedHashSet<>();
        if (isAdmin || accountOrphaned) {
            ids.add(accountId);
        }
        int matchedChars = 0;
        for (CharacterInfo ch : chars) {
            UUID cid = ch.ref().characterId();
            if (isAdmin || accountOrphaned || !ch.alive()) {
                ids.add(cid);
                matchedChars++;
            }
        }
        String display = accountName == null ? accountId.toString() : accountName;
        if (ids.isEmpty()) {
            msg(sender, ThieveryTexts.ERROR + "Player " + display
                    + " has no orphaned (dead, missing, banned, or inactive) characters."
                    + " Only admins can bulk-unlock active owners' locks.");
            return null;
        }
        return LockBulkUnlocker.Target.owner(ids, "player " + display + " (" + matchedChars + " character(s))");
    }

    private LockBulkUnlocker.Target resolveBulkFaction(CommandSender sender, String spec) {
        boolean isAdmin = sender.hasPermission("thievery.admin");
        if (LockGuildBridge.get().ready()) {
            Optional<String> canonical = LockGuildBridge.get().findFactionId(spec);
            if (canonical.isPresent()) {
                if (!isAdmin) {
                    msg(sender, ThieveryTexts.ERROR + "Faction '" + canonical.get()
                            + "' is still active. Helpers can only bulk-unlock disbanded factions.");
                    return null;
                }
                return LockBulkUnlocker.Target.faction(canonical.get(), "faction " + canonical.get());
            }
            msg(sender, ThieveryTexts.MUTED + "[Thievery] No active faction matches '" + spec
                    + "'; scanning stored disbanded faction locks.");
            return LockBulkUnlocker.Target.faction(spec, "disbanded faction " + spec);
        }
        if (!isAdmin) {
            msg(sender, ThieveryTexts.ERROR + "SimpleFactions is unavailable."
                    + " Only admins can bulk-unlock faction locks right now.");
            return null;
        }
        msg(sender, ThieveryTexts.WARN + "[Thievery] SimpleFactions is unavailable; matching stored faction lock tags only.");
        return LockBulkUnlocker.Target.faction(spec, "faction " + spec);
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }

    // Checks every guild and faction lock against its group and changes nothing.
    private void groups(CommandSender sender) {
        if (!LockGuildBridge.get().ready()) {
            msg(sender, ThieveryTexts.ERROR + "SimpleFactions is unavailable, so lock groups cannot be checked now.");
            return;
        }
        LockFileWriter.flush();
        Optional<LockGroupPass.Outcome> outcome = LockGroupPass.preview(storesSupplier.get(), log);
        if (outcome.isEmpty()) {
            msg(sender, ThieveryTexts.ERROR + "The check failed. The server log says why.");
            return;
        }
        audit(sender, "checked the lock groups");
        msg(sender, ThieveryTexts.ACCENT + "[Thievery] Lock groups (nothing changed): " + ThieveryTexts.WARN
                + outcome.get().describe() + ".");
        msg(sender, ThieveryTexts.MUTED + "The full list is in plugins/Thievery/migrations/" + LockGroupPass.REPORT
                + ".");
    }

    private void quarantine(CommandSender sender) {
        LockQuarantine.Snapshot snapshot = LockQuarantine.snapshot();
        audit(sender, "listed the lock quarantine");
        msg(sender, ThieveryTexts.ACCENT + "[Thievery] Locks: " + ThieveryTexts.WARN + LockGuard.mode()
                + (LockGuard.guarded() ? ThieveryTexts.ERROR + " (" + LockGuard.reason() + ")" : ""));
        if (LockGuildBridge.degraded()) {
            msg(sender, ThieveryTexts.ERROR + "Guild and faction locks deny everyone: SimpleFactions lockGuild is missing.");
        }
        msg(sender, ThieveryTexts.WARN + snapshot.quarantined().size() + " quarantined, " + snapshot.unreadable().size()
                + " unreadable, " + snapshot.missing().size() + " missing after replay, " + snapshot.diverged().size()
                + " double chests with two owners.");
        for (Map.Entry<String, Integer> owner : snapshot.perOwner().entrySet()) {
            msg(sender, ThieveryTexts.MUTED + "  " + ownerLabel(owner.getKey()) + ": " + owner.getValue());
        }
        list(sender, "Quarantined", snapshot.quarantined());
        list(sender, "Unreadable", snapshot.unreadable());
        list(sender, "Missing after replay", snapshot.missing());
        List<LockQuarantine.Entry> diverged = new ArrayList<>();
        snapshot.diverged().forEach(where -> diverged.add(new LockQuarantine.Entry(where, null, "two owners")));
        list(sender, "Two owners", diverged);
    }

    private static String ownerLabel(String stored) {
        try {
            return LockOwnerNames.staffLabel(LockOwner.unresolved(UUID.fromString(stored)));
        } catch (IllegalArgumentException e) {
            return stored;
        }
    }

    private static void list(CommandSender sender, String title, List<LockQuarantine.Entry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        msg(sender, ThieveryTexts.ACCENT + title + ":");
        entries.stream().limit(SHOWN).forEach(entry -> msg(sender, ThieveryTexts.MUTED + "  " + entry.path()
                + " (" + entry.reason() + ")"));
        if (entries.size() > SHOWN) {
            msg(sender, ThieveryTexts.MUTED + "  ...and " + (entries.size() - SHOWN)
                    + " more in plugins/Thievery/migrations/quarantine.json");
        }
    }

    private void setOwner(CommandSender sender, String spec) {
        if (!(sender instanceof Player player)) {
            msg(sender, ThieveryTexts.ERROR + "Look at the lock in game to set its owner.");
            return;
        }
        if (LockGuard.guarded()) {
            msg(player, ThieveryTexts.ERROR + LockGuard.STARTING);
            return;
        }
        LockOwner owner = parseOwner(player, spec);
        if (owner == null) {
            return;
        }
        Block block = player.getTargetBlockExact(5);
        Optional<ClearCluesResolver.ClearCluesTarget> target = ClearCluesResolver.resolve(block);
        if (target.isPresent() && target.get().getKind() == ClearCluesResolver.Kind.DOOR) {
            setDoorOwner(player, target.get().getCanonicalLocation(), owner);
            return;
        }
        if (target.isPresent()) {
            setContainerOwner(player, (Container) block.getState(), owner);
            return;
        }
        Entity entity = player.getTargetEntity(5);
        if (DisplayStealManager.isLockableDisplay(entity)) {
            setEntityOwner(player, entity, owner);
            return;
        }
        Furniture furniture = entity == null || !Cache.interactibleFurniture ? null : FurnitureLockHelper.find(entity);
        if (furniture != null) {
            setFurnitureOwner(player, furniture, owner);
            return;
        }
        msg(player, ThieveryTexts.ERROR + "Look at a container, locked door or lockable display within 5 blocks.");
    }

    private LockOwner parseOwner(Player player, String spec) {
        if (spec.equalsIgnoreCase("server")) {
            return LockOwner.server();
        }
        UUID id = parseUuid(spec);
        if (id != null) {
            Optional<CharacterInfo> info = OwnerIdentity.info(id);
            if (info.isEmpty()) {
                msg(player, ThieveryTexts.ERROR + "No character has the ID " + spec + ".");
                return null;
            }
            CharacterStatus status = info.get().status();
            if (status != CharacterStatus.ALIVE) {
                // Nobody can play a dead or missing owner, and a dead one's locks pass through their estate.
                msg(player, ThieveryTexts.ERROR + info.get().name() + (status == CharacterStatus.DEAD ? " is dead."
                        : " is missing.") + " Give the lock to a living character.");
                return null;
            }
            return LockOwner.character(id);
        }
        if (!CharacterNames.available()) {
            msg(player, ThieveryTexts.ERROR + "Character names need TLibs 2.5.0. Use the character's UUID instead.");
            return null;
        }
        List<CharacterInfo> matches = CharacterNames.find(spec);
        if (matches.size() != 1) {
            msg(player, ThieveryTexts.ERROR + "No single living character is called " + spec
                    + ". Use the character's UUID instead.");
            return null;
        }
        return LockOwner.character(matches.getFirst().ref().characterId());
    }

    private static UUID parseUuid(String spec) {
        try {
            UUID id = UUID.fromString(spec);
            return id.toString().equalsIgnoreCase(spec) ? id : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private void setContainerOwner(Player player, Container container, LockOwner owner) {
        List<Location> halves = new ArrayList<>();
        // Each lookup of a double chest builds a fresh combined inventory with its own viewer list; the halves
        // themselves track everyone who has the chest open.
        Set<HumanEntity> viewers = new LinkedHashSet<>(container.getInventory().getViewers());
        if (container.getInventory() instanceof DoubleChestInventory inventory) {
            DoubleChest doubleChest = (DoubleChest) inventory.getHolder(false);
            for (Chest side : List.of((Chest) doubleChest.getLeftSide(false), (Chest) doubleChest.getRightSide(false))) {
                halves.add(side.getLocation());
                viewers.addAll(side.getBlockInventory().getViewers());
            }
            LockQuarantine.resolved(where(halves.get(0)) + " / " + where(halves.get(1)),
                    containers.getFileForLocation(halves.get(0)).toPath());
        } else {
            halves.add(container.getLocation());
        }
        for (Location half : halves) {
            ContainerData data = containers.loadContainerData(half);
            String before = LockOwnerNames.staffLabel(data.getOwner());
            data.setOwner(owner);
            if (owner.isServer()) {
                data.setLockState(LockState.PRIVATE);
            }
            // A guild or faction lock is bound again to the new owner's group.
            data.setLockGroup(regroup(owner, data.getLockState(), data.getLockGroup()));
            containers.saveContainerData(data);
            LockQuarantine.resolved(where(half), containers.getFileForLocation(half).toPath());
            done(player, "container at " + where(half), before, owner, true);
        }
        // Open views were decided for the old owner (public takes count against them); reopening decides afresh.
        for (HumanEntity viewer : viewers) {
            viewer.closeInventory();
        }
    }

    // The new owner's group. While SimpleFactions cannot name it, a lock keeps the group it has.
    private static String regroup(LockOwner owner, LockState state, String group) {
        return LockGroups.communal(state, group) && !LockGuildBridge.get().ready() ? group
                : LockAccess.groupFor(owner, state);
    }

    private void setDoorOwner(Player player, Location canonical, LockOwner owner) {
        DoorData data = doors.loadDoorData(canonical);
        if (data == null) {
            msg(player, ThieveryTexts.ERROR + "That door is not locked.");
            return;
        }
        if (data.getKey() == null || Double.isNaN(data.getStrength())) {
            msg(player, ThieveryTexts.ERROR + "This door's record has lost its key or strength. Break the door in"
                    + " Creative to remove the lock.");
            return;
        }
        String before = LockOwnerNames.staffLabel(data.getOwner());
        data.setOwner(owner);
        doors.saveDoorData(data);
        LockQuarantine.resolved(where(canonical), doors.getFileForLocation(canonical).toPath());
        done(player, "door at " + where(canonical), before, owner, false);
    }

    private void setEntityOwner(Player player, Entity entity, LockOwner owner) {
        EntityLockDataManager entities = new EntityLockDataManager();
        EntityLockData data = entities.load(entity.getUniqueId());
        String before = LockOwnerNames.staffLabel(data.getOwner());
        data.setOwner(owner);
        if (owner.isServer()) {
            data.setLockState(LockState.PRIVATE);
        }
        data.setLockGroup(regroup(owner, data.getLockState(), data.getLockGroup()));
        entities.save(data);
        LockQuarantine.resolved(where(entity.getLocation()), entities.getFile(entity.getUniqueId()).toPath());
        done(player, "display " + entity.getUniqueId(), before, owner, true);
    }

    // Unreadable furniture variables become a PRIVATE lock for the new owner; readable ones keep their state.
    private void setFurnitureOwner(Player player, Furniture furniture, LockOwner owner) {
        FurnitureLockHelper.FurnitureLock lock = FurnitureLockHelper.read(furniture);
        String before = LockOwnerNames.staffLabel(lock.owner());
        LockState state = owner.isServer() ? LockState.PRIVATE : lock.state();
        FurnitureLockHelper.write(furniture, new Lock(owner, state, regroup(owner, state, lock.lock().group())));
        LockQuarantine.resolved(where(furniture.getLoc()), FurnitureLockHelper.quarantinePath(furniture));
        done(player, "furniture at " + where(furniture.getLoc()), before, owner, true);
    }

    // Server locks are always PRIVATE, so a lock handed to the server never stays open to everyone.
    private void done(Player player, String what, String before, LockOwner owner, boolean hasState) {
        String after = LockOwnerNames.staffLabel(owner);
        String privated = owner.isServer() && hasState ? " Server locks are PRIVATE, so it is now PRIVATE." : "";
        msg(player, ThieveryTexts.SUCCESS + "[Thievery] The " + what + " now belongs to " + ThieveryTexts.WARN + after
                + ThieveryTexts.SUCCESS + " (was " + before + ")." + privated);
        audit(player, "set the owner of the " + what + " from " + before + " to " + after);
    }

    private void audit(CommandSender sender, String action) {
        LockAudit.record(auditFile, log, sender.getName(), action);
    }

    private static String where(Location location) {
        return location.getWorld().getName() + " " + location.getBlockX() + " " + location.getBlockY() + " "
                + location.getBlockZ();
    }

    private static void msg(CommandSender sender, String raw) {
        sender.sendMessage(ThieveryTexts.msg(raw));
    }
}

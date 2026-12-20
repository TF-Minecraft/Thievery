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
import net.tfminecraft.thievery.owner.LockInactivityPass;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockOwnerNames;
import net.tfminecraft.thievery.owner.LockQuarantine;
import net.tfminecraft.thievery.owner.LockStores;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.steal.DisplayStealManager;
import net.tfminecraft.thievery.steal.FurnitureLockHelper;
import net.tfminecraft.tlibs.character.CharacterInfo;
import net.tfminecraft.tlibs.character.CharacterStatus;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.Channel;

/**
 * {@code /thievery locks quarantine}, {@code /thievery locks setowner} ({@code thievery.admin}),
 * and {@code /thievery locks unlock} ({@code thievery.admin} or {@code thievery.locks.unlock}).
 */
public final class LockAdminCommand {

    public static final String BULK_UNLOCK_PERMISSION = "thievery.locks.unlock";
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
                Texts.error(sender, "general.no-permission");
                return;
            }
            bulkUnlock(sender, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (!sender.hasPermission("thievery.admin")) {
            if (sender.hasPermission(BULK_UNLOCK_PERMISSION)) {
                Texts.usage(sender, "unlock.usage");
            } else {
                Texts.error(sender, "general.no-permission");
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
        if (args.length >= 1 && args[0].equalsIgnoreCase("inactivity")) {
            inactivity(sender, Arrays.copyOfRange(args, 1, args.length));
            return;
        }
        if (args.length >= 2 && args[0].equalsIgnoreCase("setowner")) {
            setOwner(sender, args[1]);
            return;
        }
        Texts.usage(sender, "locks.usage");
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
                options.add("inactivity");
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
        if (args[0].equalsIgnoreCase("inactivity") && admin && args.length == 2) {
            return filter(List.of("dryrun"), args[1]);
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
            Texts.usage(sender, "unlock.usage");
            return;
        }
        String modeArg = args[0].toLowerCase(Locale.ROOT);
        if (!modeArg.equals("owner") && !modeArg.equals("faction")) {
            Texts.usage(sender, "unlock.usage");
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
                    Texts.usage(sender, "unlock.usage");
                    return;
                }
                String rawRadius = args[++i];
                try {
                    double parsed = Double.parseDouble(rawRadius);
                    if (!Double.isFinite(parsed) || parsed <= 0) {
                        Texts.error(sender, "unlock.radius-positive");
                        return;
                    }
                    radius = parsed;
                } catch (NumberFormatException e) {
                    Texts.error(sender, "unlock.radius-invalid", Arg.text("radius", rawRadius));
                    return;
                }
            } else {
                Texts.usage(sender, "unlock.unknown-option", Arg.text("option", token));
                return;
            }
        }

        LockBulkUnlocker.RadiusScope scope = null;
        if (radius != null) {
            if (!(sender instanceof Player player)) {
                Texts.error(sender, "unlock.radius-in-game");
                return;
            }
            scope = LockBulkUnlocker.RadiusScope.around(player.getLocation(), radius);
        }

        if (!dryRun && LockGuard.guarded()) {
            sayStarting(sender);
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
            sayStarting(sender);
            return;
        } catch (IOException e) {
            log.warning("Bulk lock unlock failed: " + e.getMessage());
            Texts.error(sender, "unlock.failed", Arg.text("reason", e.getMessage()));
            return;
        }

        String scopeNote = scope == null ? "" : " (" + scope.describe() + ")";
        Arg count = Arg.text("count", result.total());
        Arg scoped = Arg.text("target", target.label() + scopeNote);
        if (result.total() == 0) {
            Texts.staff(sender, dryRun ? "unlock.none-dry" : "unlock.none", scoped);
        } else {
            Texts.staff(sender, dryRun ? "unlock.would" : "unlock.done", count, scoped,
                    Arg.text("details", result.breakdown()));
        }
        if (!dryRun) {
            audit(sender, "bulk-unlocked " + result.total() + " lock(s) (" + result.breakdown() + ") for "
                    + target.label() + scopeNote);
        } else if (result.total() > 0) {
            for (String sample : result.samples()) {
                Texts.list(sender, "unlock.sample", Arg.text("lock", sample));
            }
            more(sender, "locks.more", result.total() - result.samples().size());
        }

        if (result.skippedActiveGroupLocks() > 0) {
            Texts.list(sender, "unlock.skipped-groups", Arg.text("count", result.skippedActiveGroupLocks()));
        }
        if (result.skippedUnloadedDisplays() > 0) {
            Texts.list(sender, "unlock.skipped-displays", Arg.text("count", result.skippedUnloadedDisplays()));
        }
        if (result.unreadableSkipped() > 0) {
            Texts.list(sender, "unlock.skipped-unreadable", Arg.text("count", result.unreadableSkipped()));
        }
    }

    private static void more(CommandSender sender, String key, int left) {
        if (left > 0) {
            Texts.list(sender, key, Arg.text("count", left));
        }
    }

    private LockBulkUnlocker.Target resolveBulkOwner(CommandSender sender, String spec) {
        boolean isAdmin = sender.hasPermission("thievery.admin");
        var guilds = LockGuildBridge.get();
        UUID id = parseUuid(spec);
        if (id != null) {
            if (LockOwner.server().id().equals(id)) {
                if (!isAdmin) {
                    Texts.error(sender, "unlock.server-locks");
                    return null;
                }
                return LockBulkUnlocker.Target.owner(Set.of(id), "the server");
            }
            Optional<CharacterInfo> info = OwnerIdentity.info(id);
            if (info.isPresent()) {
                if (!isAdmin && !LockBulkUnlocker.isCharacterOrphaned(id, guilds)) {
                    Texts.error(sender, "unlock.owner-active",
                            Arg.text("owner", LockOwnerNames.staffLabel(LockOwner.character(id))));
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
                Texts.error(sender, "unlock.owner-unverified", Arg.text("owner", id));
                return null;
            }
            return LockBulkUnlocker.Target.owner(Set.of(id), "owner UUID " + id);
        }

        if (CharacterNames.available()) {
            List<CharacterInfo> matches = CharacterNames.find(spec);
            if (matches.size() == 1) {
                UUID charId = matches.getFirst().ref().characterId();
                if (!isAdmin && !LockBulkUnlocker.isCharacterOrphaned(charId, guilds)) {
                    Texts.error(sender, "unlock.owner-active",
                            Arg.text("owner", LockOwnerNames.staffLabel(LockOwner.character(charId))));
                    return null;
                }
                return LockBulkUnlocker.Target.owner(Set.of(charId),
                        "owner " + LockOwnerNames.staffLabel(LockOwner.character(charId)));
            }
            if (matches.size() > 1) {
                Texts.error(sender, "unlock.owner-ambiguous", Arg.text("name", spec));
                matches.stream().limit(MAX_AMBIGUOUS).forEach(info -> {
                    UUID charId = info.ref().characterId();
                    Texts.list(sender, "unlock.owner-match", Arg.text("id", charId),
                            Arg.text("owner", LockOwnerNames.staffLabel(LockOwner.character(charId))));
                });
                more(sender, "locks.more", matches.size() - MAX_AMBIGUOUS);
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
                Texts.error(sender, "unlock.player-active", Arg.text("name", name));
                return null;
            }
            return LockBulkUnlocker.Target.owner(Set.of(accountId), "player " + name);
        }

        Texts.error(sender, "unlock.nobody", Arg.text("name", spec));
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
            Texts.error(sender, "unlock.player-no-orphans", Arg.text("name", display));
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
                    Texts.error(sender, "unlock.faction-active", Arg.text("faction", canonical.get()));
                    return null;
                }
                return LockBulkUnlocker.Target.faction(canonical.get(), "faction " + canonical.get());
            }
            Texts.staff(sender, "unlock.faction-gone", Arg.text("faction", spec));
            return LockBulkUnlocker.Target.faction(spec, "disbanded faction " + spec);
        }
        if (!isAdmin) {
            Texts.error(sender, "unlock.factions-unavailable");
            return null;
        }
        Texts.staff(sender, "unlock.factions-tags-only");
        return LockBulkUnlocker.Target.faction(spec, "faction " + spec);
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(option -> option.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }

    // Checks every guild and faction lock against its group and changes nothing.
    private void groups(CommandSender sender) {
        if (!LockGuildBridge.get().ready()) {
            Texts.error(sender, "locks.groups-unavailable");
            return;
        }
        LockFileWriter.flush();
        Optional<LockGroupPass.Outcome> outcome = LockGroupPass.preview(storesSupplier.get(), log);
        if (outcome.isEmpty()) {
            Texts.error(sender, "locks.groups-failed");
            return;
        }
        audit(sender, "checked the lock groups");
        Texts.staff(sender, "locks.groups", Arg.text("result", outcome.get().describe()));
        Texts.list(sender, "locks.groups-file", Arg.text("file", LockGroupPass.REPORT));
    }

    private void inactivity(CommandSender sender, String[] args) {
        boolean dryRun = false;
        if (args.length == 1 && isDryRunFlag(args[0])) {
            dryRun = true;
        } else if (args.length > 0) {
            Texts.usage(sender, "locks.usage");
            return;
        }
        if (!dryRun && LockGuard.guarded()) {
            sayStarting(sender);
            return;
        }
        if (!OwnerIdentity.available() || !LockGuildBridge.get().ready()) {
            Texts.error(sender, "locks.inactivity-unavailable");
            return;
        }
        LockFileWriter.flush();
        Optional<LockInactivityPass.Outcome> outcome = LockInactivityPass.runCommand(storesSupplier.get(), log, !dryRun);
        if (outcome.isEmpty()) {
            Texts.error(sender, "locks.inactivity-failed");
            return;
        }
        LockInactivityPass.Outcome result = outcome.get();
        if (dryRun) {
            audit(sender, "previewed inactivity lock unlock (" + result.describe() + ")");
        } else {
            audit(sender, "ran inactivity lock unlock (" + result.describe() + ")");
        }
        String key = result.total() == 0 ? "locks.inactivity-none"
                : (dryRun ? "locks.inactivity-dry" : "locks.inactivity-done");
        Texts.staff(sender, key, Arg.text("result", result.describe()));
        Texts.list(sender, "locks.inactivity-file", Arg.text("file", LockInactivityPass.REPORT));
    }

    private void quarantine(CommandSender sender) {
        LockQuarantine.Snapshot snapshot = LockQuarantine.snapshot();
        audit(sender, "listed the lock quarantine");
        Texts.staff(sender, LockGuard.guarded() ? "locks.quarantine-guarded" : "locks.quarantine",
                Arg.text("mode", LockGuard.mode()), Arg.text("reason", LockGuard.reason()));
        if (LockGuildBridge.degraded()) {
            Texts.error(sender, "locks.quarantine-degraded");
        }
        Texts.list(sender, "locks.quarantine-counts", Arg.text("quarantined", snapshot.quarantined().size()),
                Arg.text("unreadable", snapshot.unreadable().size()), Arg.text("missing", snapshot.missing().size()),
                Arg.text("diverged", snapshot.diverged().size()));
        for (Map.Entry<String, Integer> owner : snapshot.perOwner().entrySet()) {
            Texts.list(sender, "locks.quarantine-owner", Arg.text("owner", ownerLabel(owner.getKey())),
                    Arg.text("count", owner.getValue()));
        }
        list(sender, "locks.list-quarantined", snapshot.quarantined());
        list(sender, "locks.list-unreadable", snapshot.unreadable());
        list(sender, "locks.list-missing", snapshot.missing());
        List<LockQuarantine.Entry> diverged = new ArrayList<>();
        snapshot.diverged().forEach(where -> diverged.add(new LockQuarantine.Entry(where, null, Texts.plain("locks.two-owners"))));
        list(sender, "locks.list-diverged", diverged);
    }

    private static String ownerLabel(String stored) {
        try {
            return LockOwnerNames.staffLabel(LockOwner.unresolved(UUID.fromString(stored)));
        } catch (IllegalArgumentException e) {
            return stored;
        }
    }

    private static void list(CommandSender sender, String key, List<LockQuarantine.Entry> entries) {
        if (entries.isEmpty()) {
            return;
        }
        Texts.list(sender, key);
        entries.stream().limit(SHOWN).forEach(entry -> Texts.list(sender, "locks.list-entry", Arg.text("path", entry.path()),
                Arg.text("reason", entry.reason())));
        more(sender, "locks.list-more", entries.size() - SHOWN);
    }

    private void setOwner(CommandSender sender, String spec) {
        if (!(sender instanceof Player player)) {
            Texts.error(sender, "locks.in-game-only");
            return;
        }
        if (LockGuard.guarded()) {
            sayStarting(player);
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
        Texts.error(player, "locks.no-target");
    }

    private LockOwner parseOwner(Player player, String spec) {
        if (spec.equalsIgnoreCase("server")) {
            return LockOwner.server();
        }
        UUID id = parseUuid(spec);
        if (id != null) {
            Optional<CharacterInfo> info = OwnerIdentity.info(id);
            if (info.isEmpty()) {
                Texts.error(player, "locks.no-such-id", Arg.text("id", spec));
                return null;
            }
            CharacterStatus status = info.get().status();
            if (status != CharacterStatus.ALIVE) {
                // Nobody can play a dead or missing owner, and a dead one's locks pass through their estate.
                Texts.error(player, status == CharacterStatus.DEAD ? "locks.owner-dead" : "locks.owner-missing",
                        Arg.text("name", info.get().name()));
                return null;
            }
            return LockOwner.character(id);
        }
        if (!CharacterNames.available()) {
            Texts.error(player, "locks.names-unavailable");
            return null;
        }
        List<CharacterInfo> matches = CharacterNames.find(spec);
        if (matches.size() != 1) {
            Texts.error(player, "locks.no-single-character", Arg.text("name", spec));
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
            Texts.error(player, "locks.door-open");
            return;
        }
        if (data.getKey() == null || Double.isNaN(data.getStrength())) {
            Texts.error(player, "locks.door-broken");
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
        Texts.staff(player, owner.isServer() && hasState ? "locks.owner-set-server" : "locks.owner-set",
                Arg.text("lock", what), Arg.text("owner", after), Arg.text("before", before));
        audit(player, "set the owner of the " + what + " from " + before + " to " + after);
    }

    private void audit(CommandSender sender, String action) {
        LockAudit.record(auditFile, log, sender.getName(), action);
    }

    private static String where(Location location) {
        return location.getWorld().getName() + " " + location.getBlockX() + " " + location.getBlockY() + " "
                + location.getBlockZ();
    }

    // A command's answer stays in chat, where the console reads it too.
    private static void sayStarting(CommandSender sender) {
        Texts.get("general.locks-starting", MessageType.DENIED).on(Channel.CHAT).send(sender);
    }
}

package net.tfminecraft.thievery.owner;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Container;
import org.bukkit.entity.HumanEntity;

import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.door.ContainerDataManager;
import net.tfminecraft.thievery.door.Lock;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.steal.FurnitureLockHelper;
import net.tfminecraft.tlibs.character.CharacterInfo;

/**
 * Automatically unlocks locks whose owning Minecraft account has been offline past the inactivity threshold
 * (SimpleFactions' {@code DAYS_UNTIL_INACTIVE}, 28 days by default, or {@code inactivity-unlock.days}).
 *
 * <p>Runs at startup after {@link LockMigration} (estates) and {@link LockGroupPass}, and on demand via
 * {@code /thievery locks inactivity [dryrun]}. Containers, doors and displays are unlocked by deleting their lock
 * file (leaving the block, its contents and the door intact, just unowned), matching {@link LockBulkUnlocker}.
 * Active {@code GUILD}, {@code FACTION} and {@code REALM} locks stay protected even if the recorded owner is
 * inactive. Dead characters' locks are handled by estates, not by death alone: only account inactivity qualifies.
 *
 * <p>Originals of every deleted file are archived first to {@code migrations/backup/inactivity-unlock-<time>.zip},
 * and findings are written to {@code migrations/inactivity-unlock.csv}.
 */
public final class LockInactivityPass {

    private static final long DAY_MS = 86_400_000L;
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private static final Pattern BLOCK_FILE = Pattern.compile("^(-?\\d+)_(-?\\d+)_(-?\\d+)\\.json$");
    public static final String REPORT = "inactivity-unlock.csv";

    /** What the pass unlocked (or would unlock) and what it left alone. */
    public record Outcome(
            int containers,
            int doors,
            int displays,
            int skippedActiveGroup,
            int skippedActivePartner,
            int unreadable) {

        public static final Outcome NONE = new Outcome(0, 0, 0, 0, 0, 0);

        public int total() {
            return containers + doors + displays;
        }

        public String breakdown() {
            return containers + " container(s), " + doors + " door(s), " + displays + " display(s)";
        }

        public String describe() {
            return total() + " lock(s) (" + breakdown() + ")"
                    + (skippedActiveGroup == 0 ? "" : ", " + skippedActiveGroup + " active group lock(s) kept")
                    + (skippedActivePartner == 0 ? "" : ", " + skippedActivePartner + " paired with an active half kept")
                    + (unreadable == 0 ? "" : ", " + unreadable + " unreadable");
        }
    }

    /** Which stores to scan and what threshold to use. {@code daysOverride <= 0} delegates to SimpleFactions. */
    public record Options(
            int daysOverride,
            boolean containers,
            boolean doors,
            boolean displays) {

        public static Options fromParameters() {
            return new Options(
                    Parameters.inactivityUnlockDays,
                    Parameters.inactivityUnlockContainers,
                    Parameters.inactivityUnlockDoors,
                    Parameters.inactivityUnlockDisplays);
        }
    }

    /** Offline activity of a Minecraft account. Unknown or online accounts fail closed (never unlock). */
    public record AccountStatus(boolean online, long lastSeenMs) {
        public static final AccountStatus ONLINE = new AccountStatus(true, 0L);
        public static final AccountStatus UNKNOWN = new AccountStatus(false, 0L);

        public static AccountStatus offlineSince(long lastSeenMs) {
            return lastSeenMs > 0 ? new AccountStatus(false, lastSeenMs) : UNKNOWN;
        }
    }

    @FunctionalInterface
    public interface AccountActivity {
        AccountStatus status(UUID accountId);

        static AccountActivity bukkit() {
            return accountId -> {
                if (Bukkit.getServer() == null) {
                    return AccountStatus.UNKNOWN;
                }
                OfflinePlayer player = Bukkit.getOfflinePlayer(accountId);
                if (player == null || player.isOnline()) {
                    return AccountStatus.ONLINE;
                }
                return AccountStatus.offlineSince(player.getLastSeen());
            };
        }
    }

    private record Pending(LockStores.StoreFile file, byte[] bytes, LockState state, UUID owner, String group,
            long daysOffline) {}

    private record Coords(int x, int y, int z) {}

    private LockInactivityPass() {}

    /** Startup pass: respects {@code inactivity-unlock.enabled} and {@code inactivity-unlock.dry-run}. */
    public static Outcome runStartup(LockStores stores, Logger log) {
        if (!Parameters.inactivityUnlockEnabled) {
            return Outcome.NONE;
        }
        return run(stores, log, Clock.systemUTC(), !Parameters.inactivityUnlockDryRun,
                Options.fromParameters(), AccountActivity.bukkit());
    }

    /** On-demand pass for {@code /thievery locks inactivity [dryrun]}; returns null if the pass failed. */
    public static Optional<Outcome> runCommand(LockStores stores, Logger log, boolean apply) {
        return Optional.ofNullable(run(stores, log, Clock.systemUTC(), apply,
                Options.fromParameters(), AccountActivity.bukkit()));
    }

    static Outcome run(LockStores stores, Logger log, Clock clock, boolean apply, Options options,
            AccountActivity accounts) {
        LockGuilds guilds = LockGuildBridge.get();
        if (!OwnerIdentity.available()) {
            log.info("Inactivity unlock: character identity is unavailable, so no locks were checked.");
            return Outcome.NONE;
        }
        if (!guilds.ready()) {
            log.info("Inactivity unlock: SimpleFactions is not ready, so no locks were checked.");
            return Outcome.NONE;
        }
        long nowMs = clock.millis();
        Map<UUID, Long> inactiveDaysCache = new HashMap<>();
        List<Pending> candidates = new ArrayList<>();
        Set<String> lockedContainerNames = new HashSet<>();
        Map<String, Pending> containerCandidates = new HashMap<>();
        StringBuilder report = new StringBuilder("store,file,state,owner,group,days_offline,action\n");
        int skippedActiveGroup = 0;
        int unreadable = 0;

        try {
            for (LockStores.StoreFile file : stores.files()) {
                if (file.store() == LockStores.Store.CONTAINERS && !options.containers()) {
                    continue;
                }
                if (file.store() == LockStores.Store.DOORS && !options.doors()) {
                    continue;
                }
                if (file.store() == LockStores.Store.ENTITIES && !options.displays()) {
                    continue;
                }
                byte[] bytes = LockFileWriter.readIfExists(file.path());
                if (bytes == null) {
                    continue;
                }

                OwnerCodec.Stored owner;
                LockState state;
                String group;
                try {
                    if (file.store() == LockStores.Store.CONTAINERS) {
                        LockRecords.Container rec = LockRecords.decodeContainer(bytes);
                        owner = rec.owner();
                        state = rec.state();
                        group = rec.group();
                    } else if (file.store() == LockStores.Store.ENTITIES) {
                        LockRecords.Entity rec = LockRecords.decodeEntity(bytes);
                        owner = rec.owner();
                        state = rec.state();
                        group = rec.group();
                    } else {
                        LockRecords.Door rec = LockRecords.decodeDoor(bytes);
                        owner = rec.owner();
                        state = null;
                        group = null;
                    }
                } catch (IllegalArgumentException e) {
                    if (file.store() == LockStores.Store.CONTAINERS) {
                        lockedContainerNames.add(file.path().getFileName().toString());
                    }
                    unreadable++;
                    appendLine(report, file.store(), file.name(), "", "", "", "", "unreadable");
                    continue;
                }

                if (file.store() == LockStores.Store.CONTAINERS && owner.owned() && state != LockState.PUBLIC) {
                    lockedContainerNames.add(file.path().getFileName().toString());
                }

                if (!owner.owned() || owner.marker() != LockOwner.Kind.CHARACTER) {
                    continue;
                }
                if (state == LockState.PUBLIC) {
                    continue;
                }

                Long daysOffline = inactiveDays(owner.id(), guilds, nowMs, options.daysOverride(),
                        accounts, inactiveDaysCache);
                if (daysOffline == null) {
                    continue;
                }

                if (state != null && state != LockState.PRIVATE && isGroupActive(owner.id(), state, group, guilds)) {
                    skippedActiveGroup++;
                    appendLine(report, file.store(), file.name(), state.name(), owner.id().toString(),
                            group == null ? "" : group, Long.toString(daysOffline), "kept: active group");
                    continue;
                }

                Pending item = new Pending(file, bytes, state, owner.id(), group, daysOffline);
                if (file.store() == LockStores.Store.CONTAINERS) {
                    containerCandidates.put(file.path().getFileName().toString(), item);
                } else {
                    candidates.add(item);
                }
            }

            // Never leave a known double chest half-locked: if the partner exists in the store and is not eligible,
            // keep this half too.
            int skippedActivePartner = 0;
            List<Pending> pending = new ArrayList<>(candidates.size() + containerCandidates.size());
            for (Map.Entry<String, Pending> entry : containerCandidates.entrySet()) {
                String name = entry.getKey();
                Pending item = entry.getValue();
                String partner = OwnedLocks.get(item.file().path()).map(OwnedLocks.Lock::partner).orElse(null);
                if (partner != null && !partner.equals(name) && lockedContainerNames.contains(partner)
                        && !containerCandidates.containsKey(partner)) {
                    skippedActivePartner++;
                    appendLine(report, LockStores.Store.CONTAINERS, item.file().name(),
                            item.state().name(), item.owner().toString(),
                            item.group() == null ? "" : item.group(),
                            Long.toString(item.daysOffline()), "kept: locked double-chest partner");
                    continue;
                }
                pending.add(item);
            }
            pending.addAll(candidates);

            int containers = 0;
            int doors = 0;
            int displays = 0;
            String action = apply ? "unlocked" : "would unlock";
            for (Pending item : pending) {
                switch (item.file().store()) {
                    case CONTAINERS -> containers++;
                    case DOORS -> doors++;
                    case ENTITIES -> displays++;
                }
                appendLine(report, item.file().store(), item.file().name(),
                        item.state() == null ? "DOOR" : item.state().name(),
                        item.owner().toString(),
                        item.group() == null ? "" : item.group(),
                        Long.toString(item.daysOffline()), action);
            }

            Outcome outcome = new Outcome(containers, doors, displays, skippedActiveGroup,
                    skippedActivePartner, unreadable);

            if (apply && !pending.isEmpty()) {
                Path archive = archive(stores, pending, clock);
                for (Pending item : pending) {
                    deleteLock(item.file());
                }
                log.info("Inactivity unlock: originals of " + pending.size() + " lock(s) are in "
                        + archive.getFileName() + ".");
            }

            if (!apply || !outcome.equals(Outcome.NONE)) {
                Files.createDirectories(stores.migrations());
                DurableFiles.write(stores.migrations().resolve(REPORT),
                        report.toString().getBytes(StandardCharsets.UTF_8), true);
                log.info("Inactivity unlock" + (apply ? ": " : " (dry-run): ") + outcome.describe()
                        + ". See migrations/" + REPORT + ".");
            }
            return outcome;
        } catch (IOException | RuntimeException e) {
            log.warning("Inactivity unlock: the pass stopped (" + e + "). Unreached locks stay as stored and are"
                    + " checked again at the next restart.");
            return null;
        }
    }

    /**
     * Releases a lockable furniture piece on interaction/break when its owner's account is past the inactivity
     * threshold and its group (if any) is no longer active. Mirrors {@link FurnitureLockHelper#inherit(Furniture)}.
     */
    public static boolean releaseFurnitureIfInactive(Furniture furniture) {
        return releaseFurnitureIfInactive(furniture, Clock.systemUTC(), AccountActivity.bukkit());
    }

    static boolean releaseFurnitureIfInactive(Furniture furniture, Clock clock, AccountActivity accounts) {
        if (!Parameters.inactivityUnlockEnabled || Parameters.inactivityUnlockDryRun
                || !Parameters.inactivityUnlockFurniture || LockGuard.guarded() || furniture == null) {
            return false;
        }
        LockGuilds guilds = LockGuildBridge.get();
        if (!OwnerIdentity.available() || !guilds.ready()) {
            return false;
        }
        FurnitureLockHelper.FurnitureLock lock = FurnitureLockHelper.read(furniture);
        if (lock.unreadable() || lock.owner() == null || !lock.owner().isCharacter()
                || lock.state() == LockState.PUBLIC) {
            return false;
        }
        Long daysOffline = inactiveDays(lock.owner().id(), guilds, clock.millis(),
                Parameters.inactivityUnlockDays, accounts, new HashMap<>());
        if (daysOffline == null) {
            return false;
        }
        if (lock.state() != LockState.PRIVATE
                && isGroupActive(lock.owner().id(), lock.state(), lock.lock().group(), guilds)) {
            return false;
        }
        FurnitureLockHelper.write(furniture, new Lock(null, LockState.PUBLIC, null));
        if (furniture.getLoc() != null) {
            String where = (furniture.getLoc().getWorld() == null ? "?" : furniture.getLoc().getWorld().getName())
                    + " " + furniture.getLoc().getBlockX() + " " + furniture.getLoc().getBlockY()
                    + " " + furniture.getLoc().getBlockZ();
            LockQuarantine.resolved(where, FurnitureLockHelper.quarantinePath(furniture));
        }
        return true;
    }

    /**
     * Returns whole days offline if the character's owning account is confirmed inactive, or {@code null} otherwise.
     * Unknown or online accounts fail closed (null). Never unlocks on character death alone.
     */
    private static Long inactiveDays(UUID characterId, LockGuilds guilds, long nowMs, int daysOverride,
            AccountActivity accounts, Map<UUID, Long> cache) {
        if (cache.containsKey(characterId)) {
            return cache.get(characterId);
        }
        Long result = computeInactiveDays(characterId, guilds, nowMs, daysOverride, accounts);
        cache.put(characterId, result);
        return result;
    }

    private static Long computeInactiveDays(UUID characterId, LockGuilds guilds, long nowMs, int daysOverride,
            AccountActivity accounts) {
        Optional<CharacterInfo> info = OwnerIdentity.info(characterId);
        if (info.isEmpty()) {
            return null;
        }
        UUID accountId = info.get().ref().ownerId();
        if (accountId == null) {
            return null;
        }
        AccountStatus status = accounts.status(accountId);
        if (status == null || status.online() || status.lastSeenMs() <= 0L) {
            return null;
        }
        long daysOffline = Math.max(0L, nowMs - status.lastSeenMs()) / DAY_MS;
        boolean inactive = daysOverride > 0
                ? daysOffline >= daysOverride
                : guilds.accountInactive((int) Math.min(Integer.MAX_VALUE, daysOffline));
        return inactive ? daysOffline : null;
    }

    private static boolean isGroupActive(UUID characterId, LockState state, String group, LockGuilds guilds) {
        if (!guilds.ready()) {
            return true;
        }
        if (group != null) {
            return state == LockState.GUILD ? guilds.guildExists(group) : guilds.factionExists(group);
        }
        Optional<LockGuilds.GuildInfo> info = guilds.lockGuild(characterId);
        if (info.isEmpty()) {
            return false;
        }
        if (state == LockState.GUILD) {
            return guilds.guildExists(info.get().incarnation());
        }
        String factionGroup = info.get().factionGroup();
        return factionGroup != null && guilds.factionExists(factionGroup);
    }

    private static void deleteLock(LockStores.StoreFile file) {
        Path path = file.path();
        String worldName = OwnedLocks.get(path).map(OwnedLocks.Lock::world).orElse(null);
        if (file.store() == LockStores.Store.CONTAINERS) {
            Coords c = parseBlockCoords(path.getFileName().toString());
            if (c != null) {
                closeLoadedContainerViewers(worldName, c);
                ContainerDataManager.evictOwnerCache(c.x(), c.y(), c.z());
            }
            LockFileWriter.delete(path, "Failed to inactivity-unlock container " + file.name() + ": ", () -> {
                if (c != null) {
                    ContainerDataManager.evictOwnerCache(c.x(), c.y(), c.z());
                }
                OwnedLocks.refresh(LockStores.Store.CONTAINERS, path, worldName);
            });
            OwnedLocks.refresh(LockStores.Store.CONTAINERS, path, worldName);
        } else {
            LockFileWriter.delete(path, "Failed to inactivity-unlock " + file.store() + " " + file.name() + ": ",
                    () -> OwnedLocks.refresh(file.store(), path, worldName));
            OwnedLocks.refresh(file.store(), path, worldName);
        }
        LockQuarantine.resolved(file.name(), path);
    }

    private static void closeLoadedContainerViewers(String worldName, Coords c) {
        if (worldName == null || Bukkit.getServer() == null) {
            return;
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null || !world.isChunkLoaded(c.x() >> 4, c.z() >> 4)) {
            return;
        }
        Block block = world.getBlockAt(c.x(), c.y(), c.z());
        if (!(block.getState() instanceof Container container)) {
            return;
        }
        for (HumanEntity viewer : new ArrayList<>(container.getInventory().getViewers())) {
            viewer.closeInventory();
        }
    }

    private static Coords parseBlockCoords(String fileName) {
        if (fileName == null) {
            return null;
        }
        Matcher m = BLOCK_FILE.matcher(fileName);
        if (!m.matches()) {
            return null;
        }
        try {
            return new Coords(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)),
                    Integer.parseInt(m.group(3)));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static void appendLine(StringBuilder report, LockStores.Store store, String file, String state,
            String owner, String group, String daysOffline, String action) {
        report.append(csv(store.name())).append(',')
                .append(csv(file)).append(',')
                .append(csv(state)).append(',')
                .append(csv(owner)).append(',')
                .append(csv(group)).append(',')
                .append(csv(daysOffline)).append(',')
                .append(csv(action)).append('\n');
    }

    private static String csv(String value) {
        if (value == null) {
            return "";
        }
        if (value.indexOf(',') < 0 && value.indexOf('"') < 0
                && value.indexOf('\n') < 0 && value.indexOf('\r') < 0) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    private static Path archive(LockStores stores, List<Pending> pending, Clock clock) throws IOException {
        Path dir = stores.migrations().resolve("backup");
        Files.createDirectories(dir);
        Path archive = dir.resolve("inactivity-unlock-" + LocalDateTime.now(clock).format(STAMP) + ".zip");
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(out)) {
            for (Pending entry : pending) {
                zip.putNextEntry(new ZipEntry(entry.file().name()));
                zip.write(entry.bytes());
                zip.closeEntry();
            }
        }
        DurableFiles.write(archive, out.toByteArray(), true);
        return archive;
    }
}

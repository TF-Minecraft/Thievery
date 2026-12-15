package net.tfminecraft.thievery.owner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.OfflinePlayer;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.Container;
import org.bukkit.block.DoubleChest;
import org.bukkit.block.data.Openable;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.inventory.DoubleChestInventory;

import net.tfminecraft.interactiblefurniture.InteractibleFurniture;
import net.tfminecraft.interactiblefurniture.furniture.Furniture;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.door.ContainerDataManager;
import net.tfminecraft.thievery.door.Lock;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.door.LockStateLog;
import net.tfminecraft.thievery.steal.FurnitureLockHelper;
import net.tfminecraft.tlibs.character.CharacterInfo;

/**
 * Bulk-unlocks orphaned private, keyed, or faction locks across all four lock stores (containers, doors, display
 * entities, and InteractibleFurniture) with optional radius scoping and dry-run preview.
 */
public final class LockBulkUnlocker {

    public static final int MAX_SAMPLES = 8;
    private static final long DAY_MS = 86_400_000L;

    /** Thrown when {@link LockGuard} is active during a non-dry-run bulk unlock. */
    public static final class GuardedException extends IllegalStateException {
        public GuardedException() {
            super(LockGuard.STARTING);
        }
    }

    public enum Mode {
        OWNER,
        FACTION
    }

    public record Target(Mode mode, Set<UUID> ownerIds, String factionId, String label) {
        public static Target owner(Set<UUID> ownerIds, String label) {
            return new Target(Mode.OWNER, Set.copyOf(ownerIds), null, label);
        }

        public static Target faction(String factionId, String label) {
            return new Target(Mode.FACTION, Set.of(), factionId, label);
        }
    }

    public record RadiusScope(World world, double x, double y, double z, double radius) {
        public static RadiusScope around(Location center, double radius) {
            return new RadiusScope(center.getWorld(), center.getX(), center.getY(), center.getZ(), radius);
        }

        boolean containsBlock(int bx, int by, int bz) {
            double dx = (bx + 0.5) - x;
            double dy = (by + 0.5) - y;
            double dz = (bz + 0.5) - z;
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }

        boolean containsLocation(Location loc) {
            if (loc == null || !world.equals(loc.getWorld())) {
                return false;
            }
            double dx = loc.getX() - x;
            double dy = loc.getY() - y;
            double dz = loc.getZ() - z;
            return dx * dx + dy * dy + dz * dz <= radius * radius;
        }

        public String describe() {
            return "radius " + formatRadius(radius) + " at " + world.getName() + " "
                    + (int) Math.floor(x) + " " + (int) Math.floor(y) + " " + (int) Math.floor(z);
        }

        private static String formatRadius(double r) {
            return r == Math.rint(r) ? Long.toString((long) r) : Double.toString(r);
        }
    }

    public record Result(
            boolean dryRun,
            int containers,
            int doors,
            int displays,
            int furniture,
            int skippedActiveGroupLocks,
            int skippedUnloadedDisplays,
            int unreadableSkipped,
            List<String> samples) {

        public int total() {
            return containers + doors + displays + furniture;
        }

        public String breakdown() {
            return containers + " container(s), " + doors + " door(s), "
                    + displays + " display(s), " + furniture + " furniture";
        }
    }

    private record Coords(int x, int y, int z) {}

    private record ContainerMatch(Path path, Coords coords, LockState state) {}

    private record DoorMatch(Path path, Coords coords) {}

    private record DisplayMatch(Path path, UUID entityId, LockState state, Location loadedLocation) {}

    private record FurnitureMatch(Furniture furniture, LockState state) {}

    private final LockStores stores;
    private final Logger log;

    public LockBulkUnlocker(LockStores stores, Logger log) {
        this.stores = stores;
        this.log = log;
    }

    /**
     * Scans all lock stores and, unless {@code dryRun} is true, unlocks every matching lock.
     * Caller must verify {@link LockGuard#guarded()} is false before invoking with {@code dryRun == false}.
     */
    public Result run(CommandSender actor, Target target, RadiusScope scope, boolean dryRun) throws IOException {
        if (!dryRun && LockGuard.guarded()) {
            throw new GuardedException();
        }
        LockFileWriter.flush();
        LockGuilds guilds = LockGuildBridge.get();
        Map<UUID, Boolean> orphanCache = new HashMap<>();

        Map<Path, ContainerMatch> matchedContainers = new LinkedHashMap<>();
        List<DoorMatch> matchedDoors = new ArrayList<>();
        List<DisplayMatch> matchedDisplays = new ArrayList<>();
        List<FurnitureMatch> matchedFurniture = new ArrayList<>();

        int skippedActiveGroup = 0;
        int skippedUnloadedDisplays = 0;
        int unreadableSkipped = 0;

        // Track all container files that match the target (ignoring radius) so double-chest partners straddling
        // a radius edge can be unlocked together without leaving half-locked chests.
        Map<Path, ContainerMatch> allMatchingContainers = scope != null ? new LinkedHashMap<>() : null;

        for (LockStores.StoreFile file : stores.files()) {
            byte[] bytes = LockFileWriter.read(file.path());
            if (file.store() == LockStores.Store.CONTAINERS) {
                    Coords coords = parseBlockCoords(file.path().getFileName().toString());
                    if (coords == null) {
                        continue;
                    }
                    LockRecords.Container record;
                    try {
                        record = LockRecords.decodeContainer(bytes);
                    } catch (IllegalArgumentException e) {
                        unreadableSkipped++;
                        continue;
                    }
                    MatchOutcome outcome = matchStateLock(target, record.owner(), record.state(), record.group(), guilds, orphanCache);
                    if (outcome == MatchOutcome.SKIP_ACTIVE_GROUP) {
                        if (inBlockScope(LockStores.Store.CONTAINERS, file.path(), coords, scope)) {
                            skippedActiveGroup++;
                        }
                        continue;
                    }
                    if (outcome != MatchOutcome.MATCH) {
                        continue;
                    }
                    ContainerMatch match = new ContainerMatch(file.path(), coords, record.state());
                    if (allMatchingContainers != null) {
                        allMatchingContainers.put(file.path().toAbsolutePath().normalize(), match);
                    }
                    if (inBlockScope(LockStores.Store.CONTAINERS, file.path(), coords, scope)) {
                        matchedContainers.put(file.path().toAbsolutePath().normalize(), match);
                    }
            } else if (file.store() == LockStores.Store.DOORS) {
                    Coords coords = parseBlockCoords(file.path().getFileName().toString());
                    if (coords == null) {
                        continue;
                    }
                    LockRecords.Door record;
                    try {
                        record = LockRecords.decodeDoor(bytes);
                    } catch (IllegalArgumentException e) {
                        unreadableSkipped++;
                        continue;
                    }
                    if (!matchDoorLock(target, record.owner(), guilds, orphanCache)) {
                        continue;
                    }
                    if (inBlockScope(LockStores.Store.DOORS, file.path(), coords, scope)) {
                        matchedDoors.add(new DoorMatch(file.path(), coords));
                    }
            } else {
                    UUID entityId = parseEntityUuid(file.path().getFileName().toString());
                    if (entityId == null) {
                        continue;
                    }
                    LockRecords.Entity record;
                    try {
                        record = LockRecords.decodeEntity(bytes);
                    } catch (IllegalArgumentException e) {
                        unreadableSkipped++;
                        continue;
                    }
                    MatchOutcome outcome = matchStateLock(target, record.owner(), record.state(), record.group(), guilds, orphanCache);
                    if (outcome == MatchOutcome.SKIP_ACTIVE_GROUP) {
                        Entity entity = scope == null ? null : Bukkit.getEntity(entityId);
                        if (scope == null || (entity != null && scope.containsLocation(entity.getLocation()))) {
                            skippedActiveGroup++;
                        }
                        continue;
                    }
                    if (outcome != MatchOutcome.MATCH) {
                        continue;
                    }
                    Entity loaded = Bukkit.getEntity(entityId);
                    if (scope != null) {
                        if (loaded == null) {
                            skippedUnloadedDisplays++;
                            continue;
                        }
                        if (!scope.containsLocation(loaded.getLocation())) {
                            continue;
                        }
                    }
                matchedDisplays.add(new DisplayMatch(file.path(), entityId, record.state(),
                        loaded == null ? null : loaded.getLocation()));
            }
        }

        // If radius scoping matched one half of a loaded double chest, include its matching partner half too.
        if (scope != null && !matchedContainers.isEmpty()) {
            includeLoadedDoubleChestPartners(scope.world(), matchedContainers, allMatchingContainers);
        }

        // Scan placed InteractibleFurniture when the soft-dependency is active.
        if (Cache.interactibleFurniture) {
            for (Furniture furniture : placedFurniture()) {
                if (!FurnitureLockHelper.isLockable(furniture)) {
                    continue;
                }
                FurnitureLockHelper.FurnitureLock lock = FurnitureLockHelper.read(furniture);
                if (lock.unreadable()) {
                    unreadableSkipped++;
                    continue;
                }
                if (lock.owner() == null) {
                    continue;
                }
                OwnerCodec.Stored stored = OwnerCodec.store(lock.owner());
                MatchOutcome outcome = matchStateLock(target, stored, lock.state(), lock.lock().group(), guilds, orphanCache);
                if (outcome == MatchOutcome.SKIP_ACTIVE_GROUP) {
                    if (scope == null || scope.containsLocation(furniture.getLoc())) {
                        skippedActiveGroup++;
                    }
                    continue;
                }
                if (outcome != MatchOutcome.MATCH) {
                    continue;
                }
                if (scope != null && !scope.containsLocation(furniture.getLoc())) {
                    continue;
                }
                matchedFurniture.add(new FurnitureMatch(furniture, lock.state()));
            }
        }

        List<String> samples = collectSamples(matchedContainers.values(), matchedDoors, matchedDisplays, matchedFurniture);

        if (!dryRun) {
            Player playerActor = actor instanceof Player p ? p : null;
            for (ContainerMatch match : matchedContainers.values()) {
                unlockContainer(playerActor, scope, match);
            }
            for (DoorMatch match : matchedDoors) {
                unlockDoor(scope, match);
            }
            for (DisplayMatch match : matchedDisplays) {
                unlockDisplay(playerActor, match);
            }
            for (FurnitureMatch match : matchedFurniture) {
                unlockFurniture(match);
            }
        }

        return new Result(
                dryRun,
                matchedContainers.size(),
                matchedDoors.size(),
                matchedDisplays.size(),
                matchedFurniture.size(),
                skippedActiveGroup,
                skippedUnloadedDisplays,
                unreadableSkipped,
                samples);
    }

    private enum MatchOutcome {
        NO_MATCH,
        MATCH,
        SKIP_ACTIVE_GROUP
    }

    private static MatchOutcome matchStateLock(Target target, OwnerCodec.Stored owner, LockState state, String group,
            LockGuilds guilds, Map<UUID, Boolean> orphanCache) {
        if (state == LockState.PUBLIC || !owner.owned()) {
            return MatchOutcome.NO_MATCH;
        }
        if (target.mode() == Mode.OWNER) {
            if (!target.ownerIds().contains(owner.id())) {
                return MatchOutcome.NO_MATCH;
            }
            if (state == LockState.PRIVATE) {
                return MatchOutcome.MATCH;
            }
            // For GUILD or FACTION locks owned by the target: only unlock if the group is gone (disbanded).
            // Active group-bound locks remain usable by their guild/faction and are skipped to prevent data exposure.
            if (isGroupActive(owner, state, group, guilds)) {
                return MatchOutcome.SKIP_ACTIVE_GROUP;
            }
            return MatchOutcome.MATCH;
        }

        // Mode.FACTION:
        // 1. Always match FACTION-state locks explicitly bound to this faction ID (handles disbanded factions).
        if (state == LockState.FACTION && group != null
                && LockGroups.factionId(group).equalsIgnoreCase(target.factionId())) {
            return MatchOutcome.MATCH;
        }
        // Never unlock a lock explicitly bound to another faction.
        if (state == LockState.FACTION && group != null) {
            return MatchOutcome.NO_MATCH;
        }
        // 2. For PRIVATE/unbound-FACTION/disbanded-GUILD locks owned by members of this faction, only match
        //    if the owner is orphaned (dead, missing, banned, or inactive) so active players' personal storage
        //    and active guild chests are never exposed. Check faction membership first to avoid offline-player IO
        //    on unrelated locks.
        if (owner.marker() == LockOwner.Kind.CHARACTER && guilds.ready()) {
            Optional<LockGuilds.GuildInfo> info = guilds.lockGuild(owner.id());
            if (info.isPresent() && info.get().factionId() != null
                    && info.get().factionId().equalsIgnoreCase(target.factionId())
                    && orphanCache.computeIfAbsent(owner.id(), id -> isCharacterOrphaned(id, guilds))) {
                if (state == LockState.GUILD && isGroupActive(owner, state, group, guilds)) {
                    return MatchOutcome.SKIP_ACTIVE_GROUP;
                }
                return MatchOutcome.MATCH;
            }
        }
        return MatchOutcome.NO_MATCH;
    }

    private static boolean matchDoorLock(Target target, OwnerCodec.Stored owner, LockGuilds guilds,
            Map<UUID, Boolean> orphanCache) {
        if (!owner.owned()) {
            return false;
        }
        if (target.mode() == Mode.OWNER) {
            return target.ownerIds().contains(owner.id());
        }
        // In faction mode, only unlock keyed doors of orphaned (dead/missing/banned/inactive) members.
        if (owner.marker() == LockOwner.Kind.CHARACTER && guilds.ready()) {
            boolean inFaction = guilds.lockGuild(owner.id())
                    .map(LockGuilds.GuildInfo::factionId)
                    .filter(id -> id.equalsIgnoreCase(target.factionId()))
                    .isPresent();
            return inFaction && orphanCache.computeIfAbsent(owner.id(), id -> isCharacterOrphaned(id, guilds));
        }
        return false;
    }

    /** Whether a character is confirmed orphaned: dead, missing, or on a banned/inactive account. Unknown fails safe (false). */
    public static boolean isCharacterOrphaned(UUID characterId, LockGuilds guilds) {
        Optional<CharacterInfo> info = OwnerIdentity.info(characterId);
        if (info.isEmpty()) {
            // Unknown (e.g. quarantined/unreadable account or unavailable provider) must never be treated as orphaned.
            return false;
        }
        if (!info.get().alive()) {
            return true;
        }
        return isAccountOrphaned(info.get().ref().ownerId(), guilds);
    }

    /** Whether a Minecraft account is orphaned: banned, or offline past SimpleFactions' inactivity threshold. */
    public static boolean isAccountOrphaned(UUID accountId, LockGuilds guilds) {
        OfflinePlayer account = Bukkit.getOfflinePlayer(accountId);
        if (account.isBanned()) {
            return true;
        }
        if (account.isOnline()) {
            return false;
        }
        long lastSeen = account.getLastSeen();
        if (lastSeen <= 0 || !guilds.ready()) {
            return false;
        }
        long daysOffline = Math.max(0L, System.currentTimeMillis() - lastSeen) / DAY_MS;
        return guilds.accountInactive((int) Math.min(Integer.MAX_VALUE, daysOffline));
    }

    private static boolean isGroupActive(OwnerCodec.Stored owner, LockState state, String group, LockGuilds guilds) {
        if (!guilds.ready()) {
            // Cannot confirm disbanded while SimpleFactions is unavailable: fail safe and skip.
            return true;
        }
        if (group != null) {
            return state == LockState.GUILD ? guilds.guildExists(group) : guilds.factionExists(group);
        }
        if (owner.marker() != LockOwner.Kind.CHARACTER) {
            return false;
        }
        Optional<LockGuilds.GuildInfo> info = guilds.lockGuild(owner.id());
        if (info.isEmpty()) {
            return false;
        }
        if (state == LockState.GUILD) {
            return guilds.guildExists(info.get().incarnation());
        }
        return guilds.factionExists(info.get().factionGroup());
    }

    private static boolean inBlockScope(LockStores.Store store, Path path, Coords coords, RadiusScope scope) {
        if (scope == null) {
            return true;
        }
        if (!scope.containsBlock(coords.x(), coords.y(), coords.z())) {
            return false;
        }
        Optional<OwnedLocks.Lock> indexed = OwnedLocks.get(path);
        if (indexed.isPresent() && indexed.get().world() != null) {
            return indexed.get().world().equals(scope.world().getName());
        }
        // Lock files store no world. When the chunk is loaded in the scope's world, require the block there to
        // actually be a matching container/door so a same-coordinate lock from another world is not matched.
        if (scope.world().isChunkLoaded(coords.x() >> 4, coords.z() >> 4)) {
            return blockMatchesStore(scope.world(), coords, store);
        }
        return false;
    }

    private static boolean blockMatchesStore(World world, Coords c, LockStores.Store store) {
        Block block = world.getBlockAt(c.x(), c.y(), c.z());
        return store == LockStores.Store.CONTAINERS
                ? block.getState() instanceof Container
                : block.getBlockData() instanceof Openable;
    }

    private void includeLoadedDoubleChestPartners(World world, Map<Path, ContainerMatch> matched,
            Map<Path, ContainerMatch> allMatching) {
        List<ContainerMatch> snapshot = new ArrayList<>(matched.values());
        for (ContainerMatch match : snapshot) {
            // 1. Expand indexed double-chest partners even when their chunk is unloaded, validating adjacency and world.
            Optional<OwnedLocks.Lock> indexed = OwnedLocks.get(match.path());
            if (indexed.isPresent() && indexed.get().partner() != null) {
                Coords partnerCoords = parseBlockCoords(indexed.get().partner());
                if (partnerCoords != null && isHorizontallyAdjacent(match.coords(), partnerCoords)) {
                    Path partnerPath = containerPath(partnerCoords.x(), partnerCoords.y(), partnerCoords.z())
                            .toAbsolutePath().normalize();
                    Optional<OwnedLocks.Lock> partnerIndexed = OwnedLocks.get(partnerPath);
                    boolean sameWorld = partnerIndexed.isEmpty() || partnerIndexed.get().world() == null
                            || partnerIndexed.get().world().equals(world.getName());
                    ContainerMatch partner = sameWorld ? allMatching.get(partnerPath) : null;
                    if (partner != null) {
                        matched.putIfAbsent(partnerPath, partner);
                    }
                }
            }
            // 2. Also inspect loaded double chests in case the pair was not sighted in OwnedLocks yet.
            int cx = match.coords().x() >> 4;
            int cz = match.coords().z() >> 4;
            if (!world.isChunkLoaded(cx, cz)) {
                continue;
            }
            Block block = world.getBlockAt(match.coords().x(), match.coords().y(), match.coords().z());
            if (!(block.getState() instanceof Container container)
                    || !(container.getInventory() instanceof DoubleChestInventory dcInv)) {
                continue;
            }
            DoubleChest dc = (DoubleChest) dcInv.getHolder(false);
            for (Chest side : List.of((Chest) dc.getLeftSide(false), (Chest) dc.getRightSide(false))) {
                Location sideLoc = side.getLocation();
                Path sidePath = containerPath(sideLoc.getBlockX(), sideLoc.getBlockY(), sideLoc.getBlockZ())
                        .toAbsolutePath().normalize();
                ContainerMatch partner = allMatching.get(sidePath);
                if (partner != null) {
                    matched.putIfAbsent(sidePath, partner);
                }
            }
        }
    }

    private Path containerPath(int x, int y, int z) {
        return stores.root(LockStores.Store.CONTAINERS)
                .resolve((x >> 4) + "_" + (z >> 4))
                .resolve(x + "_" + y + "_" + z + ".json");
    }

    private void unlockContainer(Player playerActor, RadiusScope scope, ContainerMatch match) {
        Coords c = match.coords();
        World world = resolveBlockWorld(LockStores.Store.CONTAINERS, match.path(), c, scope);
        String worldName = world == null ? null : world.getName();
        closeLoadedContainerViewers(world, c);
        ContainerDataManager.evictOwnerCache(c.x(), c.y(), c.z());
        LockFileWriter.delete(match.path(), "Failed to bulk-unlock container " + match.path() + ": ", () -> {
            ContainerDataManager.evictOwnerCache(c.x(), c.y(), c.z());
            OwnedLocks.refresh(LockStores.Store.CONTAINERS, match.path(), worldName);
        });
        OwnedLocks.refresh(LockStores.Store.CONTAINERS, match.path(), worldName);
        String where = (worldName == null ? "?" : worldName) + " " + c.x() + " " + c.y() + " " + c.z();
        LockQuarantine.resolved(where, match.path());
        if (playerActor != null && world != null) {
            LockStateLog.record(playerActor, new Location(world, c.x(), c.y(), c.z()), LockState.PUBLIC, true);
        }
    }

    private void unlockDoor(RadiusScope scope, DoorMatch match) {
        Coords c = match.coords();
        World world = resolveBlockWorld(LockStores.Store.DOORS, match.path(), c, scope);
        String worldName = world == null ? null : world.getName();
        LockFileWriter.delete(match.path(), "Failed to bulk-unlock door " + match.path() + ": ",
                () -> OwnedLocks.refresh(LockStores.Store.DOORS, match.path(), worldName));
        OwnedLocks.refresh(LockStores.Store.DOORS, match.path(), worldName);
        String where = (worldName == null ? "?" : worldName) + " " + c.x() + " " + c.y() + " " + c.z();
        LockQuarantine.resolved(where, match.path());
    }

    private void unlockDisplay(Player playerActor, DisplayMatch match) {
        LockFileWriter.delete(match.path(), "Failed to bulk-unlock display " + match.entityId() + ": ",
                () -> OwnedLocks.refresh(LockStores.Store.ENTITIES, match.path(), null));
        OwnedLocks.refresh(LockStores.Store.ENTITIES, match.path(), null);
        String where = match.loadedLocation() != null
                ? formatLocation(match.loadedLocation())
                : "display " + match.entityId();
        LockQuarantine.resolved(where, match.path());
        if (playerActor != null && match.loadedLocation() != null) {
            LockStateLog.record(playerActor, match.loadedLocation(), LockState.PUBLIC, true);
        }
    }

    private void unlockFurniture(FurnitureMatch match) {
        Furniture furniture = match.furniture();
        FurnitureLockHelper.write(furniture, new Lock(null, LockState.PUBLIC, null));
        LockQuarantine.resolved(formatLocation(furniture.getLoc()), FurnitureLockHelper.quarantinePath(furniture));
    }

    private static World resolveBlockWorld(LockStores.Store store, Path path, Coords coords, RadiusScope scope) {
        Optional<OwnedLocks.Lock> indexed = OwnedLocks.get(path);
        if (indexed.isPresent() && indexed.get().world() != null) {
            return Bukkit.getWorld(indexed.get().world());
        }
        if (scope != null) {
            return scope.world();
        }
        return null;
    }

    private static void closeLoadedContainerViewers(World world, Coords c) {
        if (world == null || !world.isChunkLoaded(c.x() >> 4, c.z() >> 4)) {
            return;
        }
        Block block = world.getBlockAt(c.x(), c.y(), c.z());
        if (!(block.getState() instanceof Container container)) {
            return;
        }
        Set<HumanEntity> viewers = new LinkedHashSet<>(container.getInventory().getViewers());
        if (container.getInventory() instanceof DoubleChestInventory dcInv) {
            DoubleChest dc = (DoubleChest) dcInv.getHolder(false);
            viewers.addAll(((Chest) dc.getLeftSide(false)).getBlockInventory().getViewers());
            viewers.addAll(((Chest) dc.getRightSide(false)).getBlockInventory().getViewers());
        }
        for (HumanEntity viewer : viewers) {
            viewer.closeInventory();
        }
    }

    private Collection<Furniture> placedFurniture() {
        try {
            return InteractibleFurniture.getInstance().getFurnitureManager().getPlacedFurniture().values();
        } catch (RuntimeException | LinkageError e) {
            log.warning("Could not read InteractibleFurniture locks during bulk unlock: " + e.getMessage());
            return List.of();
        }
    }

    private static List<String> collectSamples(Collection<ContainerMatch> containers, List<DoorMatch> doors,
            List<DisplayMatch> displays, List<FurnitureMatch> furniture) {
        List<String> samples = new ArrayList<>();
        for (ContainerMatch match : containers) {
            addSample(samples, "container " + match.coords().x() + " " + match.coords().y() + " " + match.coords().z()
                    + " (" + match.state().name().toLowerCase(Locale.ROOT) + ")");
        }
        for (DoorMatch match : doors) {
            addSample(samples, "door " + match.coords().x() + " " + match.coords().y() + " " + match.coords().z() + " (keyed)");
        }
        for (DisplayMatch match : displays) {
            String at = match.loadedLocation() != null ? " at " + formatLocation(match.loadedLocation()) : "";
            addSample(samples, "display " + match.entityId() + at + " (" + match.state().name().toLowerCase(Locale.ROOT) + ")");
        }
        for (FurnitureMatch match : furniture) {
            addSample(samples, "furniture " + match.furniture().getId() + " at " + formatLocation(match.furniture().getLoc())
                    + " (" + match.state().name().toLowerCase(Locale.ROOT) + ")");
        }
        return samples;
    }

    private static void addSample(List<String> samples, String entry) {
        if (samples.size() < MAX_SAMPLES) {
            samples.add(entry);
        }
    }

    private static String formatLocation(Location loc) {
        return loc.getWorld().getName() + " " + loc.getBlockX() + " " + loc.getBlockY() + " " + loc.getBlockZ();
    }

    private static boolean isHorizontallyAdjacent(Coords a, Coords b) {
        return a.y() == b.y() && Math.abs(a.x() - b.x()) + Math.abs(a.z() - b.z()) == 1;
    }

    static Coords parseBlockCoords(String fileName) {
        if (!fileName.endsWith(".json")) {
            return null;
        }
        String stem = fileName.substring(0, fileName.length() - ".json".length());
        String[] parts = stem.split("_");
        if (parts.length != 3) {
            return null;
        }
        try {
            return new Coords(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static UUID parseEntityUuid(String fileName) {
        String stem = fileName.substring(0, fileName.length() - ".json".length());
        try {
            return UUID.fromString(stem);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}

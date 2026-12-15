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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import net.tfminecraft.thievery.door.LockState;

/**
 * Checks every GUILD and FACTION container and display lock against SimpleFactions, at startup after the lock pass
 * and on {@code /thievery locks groups}. The startup pass adds the founding time to FACTION locks that carry a bare
 * faction ID, where {@link LockGroups#BOUND_SINCE} proves which faction was meant. Nothing else is changed:
 *
 * <ul>
 * <li>unbound locks (written before locks carried a group) keep following their owner. Their owner's guild today
 * says nothing about the group they were meant for, so only the owner or staff bind them;</li>
 * <li>locks whose group is gone, or whose faction ID a newer faction reuses, stay bound to the old group. With a
 * bare ID that a newer faction uses nobody can tell which was meant, so it stays closed until staff decide;</li>
 * <li>double chests whose halves belong to different groups are only listed. Chests are paired from what the running
 * server has seen, so the command finds them and the startup pass does not.</li>
 * </ul>
 *
 * <p>Every finding and every change goes to {@code migrations/lock-groups.csv}, and the original bytes of each
 * rewritten file are archived first to {@code migrations/backup/lock-groups-<time>.zip}. The pass is idempotent.
 */
public final class LockGroupPass {

    /** How many locks a pass completed with a founding time (or would), and what it left alone. */
    public record Outcome(int completed, int bound, int unbound, int orphaned, int conflicting, int unreadable) {

        static final Outcome NONE = new Outcome(0, 0, 0, 0, 0, 0);

        public String describe() {
            return completed + " completed with their faction's founding time, " + bound + " already bound, " + unbound
                    + " unbound (they follow their owner), " + orphaned + " bound to a group that is gone or unclear, "
                    + unreadable + " unreadable"
                    + (conflicting == 0 ? "" : ", " + conflicting + " double chests with mismatched halves");
        }
    }

    private record Pending(LockStores.StoreFile file, byte[] bytes, String group) {}

    private record Entry(OwnerCodec.Stored owner, LockState state, String group) {
        boolean grouped() {
            return state == LockState.GUILD || state == LockState.FACTION;
        }

        // Halves that a chest can be used by: one owner and setting, or one group whoever is on record.
        boolean fits(Entry other) {
            return state == other.state && Objects.equals(group, other.group)
                    && (LockGroups.communal(state, group) || owner.equals(other.owner));
        }
    }

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    public static final String REPORT = "lock-groups.csv";

    private LockGroupPass() {}

    /** The startup pass. */
    public static Outcome run(LockStores stores, Logger log) {
        return run(stores, log, Clock.systemUTC(), true);
    }

    /** The same checks and report without changing any lock; empty when the checks failed. */
    public static Optional<Outcome> preview(LockStores stores, Logger log) {
        return Optional.ofNullable(run(stores, log, Clock.systemUTC(), false));
    }

    // Null when the pass failed.
    static Outcome run(LockStores stores, Logger log, Clock clock, boolean apply) {
        LockGuilds guilds = LockGuildBridge.get();
        if (!guilds.ready()) {
            log.info("Lock groups: SimpleFactions cannot answer yet, so no guild or faction lock was checked.");
            return Outcome.NONE;
        }
        List<Pending> pending = new ArrayList<>();
        Map<String, Entry> containers = new HashMap<>();
        Map<String, Path> paths = new HashMap<>();
        StringBuilder report = new StringBuilder("file,state,owner,group,finding\n");
        int bound = 0;
        int unbound = 0;
        int orphaned = 0;
        int unreadable = 0;
        try {
            for (LockStores.StoreFile file : stores.files()) {
                if (file.store() == LockStores.Store.DOORS) {
                    continue;
                }
                byte[] bytes = LockFileWriter.readIfExists(file.path());
                if (bytes == null) {
                    continue;
                }
                Entry entry;
                try {
                    entry = decode(file.store(), bytes);
                } catch (IllegalArgumentException e) {
                    unreadable++;
                    report.append(file.name()).append(",,,,unreadable\n");
                    continue;
                }
                if (entry.owner().marker() != LockOwner.Kind.CHARACTER) {
                    continue;
                }
                if (file.store() == LockStores.Store.CONTAINERS) {
                    String name = file.path().getFileName().toString();
                    containers.put(name, entry);
                    paths.put(name, file.path());
                }
                if (!entry.grouped()) {
                    continue;
                }
                if (entry.group() == null) {
                    unbound++;
                    line(report, file.name(), entry, "unbound: follows its owner");
                    continue;
                }
                Optional<String> current = entry.state() == LockState.FACTION ? guilds.factionGroup(entry.group())
                        : Optional.of(entry.group()).filter(guilds::guildExists);
                if (current.isEmpty()) {
                    orphaned++;
                    line(report, file.name(), entry, orphan(guilds, entry));
                } else if (current.get().equals(entry.group())) {
                    bound++;
                } else {
                    pending.add(new Pending(file, bytes, current.get()));
                    line(report, file.name(), entry, (apply ? "completed as " : "would complete as ") + current.get());
                }
            }
            int conflicting = conflicts(containers, paths, report);
            Outcome outcome = new Outcome(pending.size(), bound, unbound, orphaned, conflicting, unreadable);
            if (apply && !pending.isEmpty()) {
                Path archive = archive(stores, pending, clock);
                // Not forced to disk one by one: thousands would take minutes, and the forced archive has the originals.
                for (Pending change : pending) {
                    LockFileWriter.write(change.file().path(), LockRecords.withGroup(change.bytes(), change.group()),
                            false, "Failed to complete the lock group of " + change.file().name() + ": ", null);
                }
                log.info("Lock groups: originals of " + pending.size() + " locks are in " + archive.getFileName() + ".");
            }
            if (!apply || !outcome.equals(Outcome.NONE)) {
                Files.createDirectories(stores.migrations());
                DurableFiles.write(stores.migrations().resolve(REPORT),
                        report.toString().getBytes(StandardCharsets.UTF_8), true);
                log.info("Lock groups" + (apply ? ": " : " (preview): ") + outcome.describe() + ". See migrations/"
                        + REPORT + ".");
            }
            return outcome;
        } catch (IOException | RuntimeException e) {
            log.warning("Lock groups: the pass stopped (" + e + "). Locks it did not reach keep their group as stored"
                    + " and are checked again at the next restart.");
            return null;
        }
    }

    private static Entry decode(LockStores.Store store, byte[] bytes) {
        if (store == LockStores.Store.CONTAINERS) {
            LockRecords.Container record = LockRecords.decodeContainer(bytes);
            return new Entry(record.owner(), record.state(), record.group());
        }
        LockRecords.Entity record = LockRecords.decodeEntity(bytes);
        return new Entry(record.owner(), record.state(), record.group());
    }

    private static String orphan(LockGuilds guilds, Entry entry) {
        if (entry.state() == LockState.FACTION && guilds.factionExists(entry.group())) {
            return "unclear: a newer faction uses this ID, staff decide who owns it";
        }
        return entry.state() == LockState.FACTION && guilds.findFactionId(LockGroups.factionId(entry.group())).isPresent()
                ? "gone: another faction now uses this ID" : "gone: this group no longer exists";
    }

    // Counts each double chest the server has seen whose halves do not go together, when a group is involved.
    private static int conflicts(Map<String, Entry> containers, Map<String, Path> paths, StringBuilder report) {
        int conflicting = 0;
        for (Map.Entry<String, Entry> container : containers.entrySet()) {
            String name = container.getKey();
            Entry entry = container.getValue();
            String partner = OwnedLocks.get(paths.get(name)).map(OwnedLocks.Lock::partner).orElse(null);
            Entry other = containers.get(partner);
            if (other == null || name.compareTo(partner) > 0 || !entry.grouped() && !other.grouped()
                    || entry.fits(other)) {
                continue;
            }
            conflicting++;
            line(report, name, entry, "halves do not match: " + partner + " is " + other.state() + " "
                    + other.owner().id() + " " + other.group());
        }
        return conflicting;
    }

    private static void line(StringBuilder report, String file, Entry entry, String finding) {
        report.append(file).append(',').append(entry.state()).append(',').append(entry.owner().id()).append(',')
                .append(entry.group() == null ? "" : entry.group()).append(',').append(finding).append('\n');
    }

    private static Path archive(LockStores stores, List<Pending> pending, Clock clock) throws IOException {
        Path dir = stores.migrations().resolve("backup");
        Files.createDirectories(dir);
        Path archive = dir.resolve("lock-groups-" + LocalDateTime.now(clock).format(STAMP) + ".zip");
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

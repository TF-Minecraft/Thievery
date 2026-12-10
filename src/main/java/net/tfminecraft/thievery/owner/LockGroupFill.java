package net.tfminecraft.thievery.owner;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import net.tfminecraft.thievery.door.LockAccess;
import net.tfminecraft.thievery.door.LockState;

/**
 * Binds each GUILD or FACTION container and display lock written before lock groups to its owner's current group,
 * at startup after the lock pass. A lock bound this way stays with that guild or faction when its owner leaves.
 *
 * <p>Only records without a group are touched, so the pass is idempotent: an interrupted pass finishes on the next
 * boot, and an unbound record keeps following its owner, as it did before. Owners without a guild or faction stay
 * unbound and are retried every boot. Nothing runs while SimpleFactions cannot answer. The original bytes of every
 * file it rewrites are archived first to {@code migrations/backup/lock-groups-<time>.zip}.
 */
public final class LockGroupFill {

    /** What a pass did: locks bound, locks left following an owner without a group, and files it could not read. */
    public record Outcome(int bound, int unbound, int unreadable) {}

    private record Pending(LockStores.StoreFile file, byte[] bytes, String group) {}

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    private LockGroupFill() {}

    public static Outcome run(LockStores stores, Logger log) {
        return run(stores, log, Clock.systemUTC());
    }

    static Outcome run(LockStores stores, Logger log, Clock clock) {
        if (!LockGuildBridge.get().ready()) {
            log.info("Lock groups: SimpleFactions cannot answer yet, so guild and faction locks without a group keep"
                    + " following their owner until a restart binds them.");
            return new Outcome(0, 0, 0);
        }
        long started = System.nanoTime();
        List<Pending> pending = new ArrayList<>();
        int unbound = 0;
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
                Unbound record = unbound(file.store(), bytes);
                if (record == null) {
                    continue;
                }
                if (record.unreadable()) {
                    unreadable++;
                    continue;
                }
                String group = LockAccess.groupFor(record.owner(), record.state());
                if (group == null) {
                    unbound++;
                } else {
                    pending.add(new Pending(file, bytes, group));
                }
            }
            if (!pending.isEmpty()) {
                Path archive = archive(stores, pending, clock);
                for (Pending entry : pending) {
                    LockFileWriter.write(entry.file().path(), LockRecords.withGroup(entry.bytes(), entry.group()), true,
                            "Failed to bind the lock group of " + entry.file().name() + ": ", null);
                }
                log.info("Lock groups: bound " + pending.size() + " guild and faction locks to their group, in "
                        + (System.nanoTime() - started) / 1_000_000 + " ms (originals in " + archive.getFileName()
                        + ").");
            }
        } catch (IOException | RuntimeException e) {
            log.warning("Lock groups: the pass stopped (" + e + "). Locks it did not reach keep following their owner"
                    + " and are bound at the next restart.");
            return new Outcome(0, unbound, unreadable);
        }
        if (unbound > 0) {
            log.info("Lock groups: " + unbound + " guild and faction locks follow an owner who has no guild or faction;"
                    + " they are bound once the owner joins one and the server restarts.");
        }
        return new Outcome(pending.size(), unbound, unreadable);
    }

    private record Unbound(LockOwner owner, LockState state, boolean unreadable) {}

    // A GUILD or FACTION character lock without a group, or null when the record needs nothing.
    private static Unbound unbound(LockStores.Store store, byte[] bytes) {
        OwnerCodec.Stored stored;
        LockState state;
        String group;
        try {
            if (store == LockStores.Store.CONTAINERS) {
                LockRecords.Container record = LockRecords.decodeContainer(bytes);
                stored = record.owner();
                state = record.state();
                group = record.group();
            } else {
                LockRecords.Entity record = LockRecords.decodeEntity(bytes);
                stored = record.owner();
                state = record.state();
                group = record.group();
            }
        } catch (IllegalArgumentException e) {
            return new Unbound(null, null, true);
        }
        if (group != null || (state != LockState.GUILD && state != LockState.FACTION)
                || stored.marker() != LockOwner.Kind.CHARACTER) {
            return null;
        }
        return new Unbound(LockOwner.character(stored.id()), state, false);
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

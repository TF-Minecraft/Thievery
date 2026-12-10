package net.tfminecraft.thievery.publictake;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.tfminecraft.thievery.owner.DurableFiles;

/**
 * What outsiders have taken from each owning character's PUBLIC containers, and what each outsider may take back.
 *
 * <p>Takes are pooled per owner over a rolling window: value taken in each minute, nothing about the items. Credit is
 * per outsider per owner: the value they put into that owner's containers, spent before the pool. Everything runs on
 * the main thread.
 */
public final class PublicTakeLedger {

    static final int VERSION = 1;
    private static final long MINUTE = 60_000L;
    // Credit or a minute's value below this is rounding noise.
    static final double EPSILON = 1e-6;

    private record Entry(long minute, double value) {}

    private final Map<UUID, Deque<Entry>> pools = new HashMap<>();
    private final Map<UUID, Map<UUID, Double>> credits = new HashMap<>();
    private boolean dirty;

    /** The value an outsider may still take from this owner right now: their credit plus what is left in the pool. */
    public double available(UUID owner, UUID taker, double allowance, long windowMillis, long now) {
        return credit(owner, taker) + remaining(owner, allowance, windowMillis, now);
    }

    /** What is left of the owner's pool, never below zero. */
    public double remaining(UUID owner, double allowance, long windowMillis, long now) {
        return Math.max(0, allowance - used(owner, windowMillis, now));
    }

    /** The value taken from this owner inside the window. */
    public double used(UUID owner, long windowMillis, long now) {
        Deque<Entry> pool = pools.get(owner);
        if (pool == null) {
            return 0;
        }
        prune(owner, pool, windowMillis, now);
        double total = 0;
        for (Entry entry : pool) {
            total += entry.value();
        }
        return total;
    }

    public double credit(UUID owner, UUID taker) {
        Map<UUID, Double> byTaker = credits.get(owner);
        return byTaker == null ? 0 : byTaker.getOrDefault(taker, 0.0);
    }

    /** Every outsider's credit with this owner. */
    public Map<UUID, Double> credits(UUID owner) {
        return Map.copyOf(credits.getOrDefault(owner, Map.of()));
    }

    /**
     * Records a take: credit first, the rest to the pool. The caller has checked {@link #available}; a take worth
     * more is still recorded in full, so the pool can go over the allowance but never lets anything more out.
     */
    public void take(UUID owner, UUID taker, double value, long now) {
        if (value <= 0) {
            return;
        }
        double credit = credit(owner, taker);
        double fromCredit = Math.min(credit, value);
        setCredit(owner, taker, credit - fromCredit);
        double rest = value - fromCredit;
        if (rest > EPSILON) {
            long minute = now / MINUTE;
            Deque<Entry> pool = pools.computeIfAbsent(owner, id -> new ArrayDeque<>());
            Entry last = pool.peekLast();
            if (last != null && last.minute() == minute) {
                pool.pollLast();
                pool.addLast(new Entry(minute, last.value() + rest));
            } else {
                pool.addLast(new Entry(minute, rest));
            }
        }
        dirty = true;
    }

    /** Credits an outsider's deposit with this owner. Deposits never refund the pool. */
    public void deposit(UUID owner, UUID depositor, double value) {
        if (value > 0) {
            setCredit(owner, depositor, credit(owner, depositor) + value);
        }
    }

    /**
     * How long until an outsider may take something worth {@code value}: zero when they may now, or -1 when the pool
     * could never cover it even once everything taken has aged out.
     */
    public long waitFor(UUID owner, UUID taker, double value, double allowance, long windowMillis, long now) {
        double need = value - available(owner, taker, allowance, windowMillis, now);
        if (need <= EPSILON) {
            return 0;
        }
        if (value - credit(owner, taker) > allowance + EPSILON) {
            return -1;
        }
        // The value that has to age out, oldest minute first. The pool exists: without one the value fits or never does.
        double target = (value - credit(owner, taker)) - (allowance - used(owner, windowMillis, now));
        double freed = 0;
        Iterator<Entry> entries = pools.get(owner).iterator();
        Entry entry;
        do {
            entry = entries.next();
            freed += entry.value();
            // target never exceeds what the pool holds, so the oldest entries always cover it.
        } while (freed < target - EPSILON);
        return (entry.minute() + 1) * MINUTE + windowMillis - now;
    }

    /** How long until everything taken from this owner has left the window; zero when nothing has. */
    public long clearsIn(UUID owner, long windowMillis, long now) {
        if (used(owner, windowMillis, now) <= 0) {
            return 0;
        }
        return (pools.get(owner).peekLast().minute() + 1) * MINUTE + windowMillis - now;
    }

    public void wipeCredit(UUID owner, UUID taker) {
        if (credit(owner, taker) > 0) {
            setCredit(owner, taker, 0);
        }
    }

    public void wipeCredits(UUID owner) {
        if (credits.remove(owner) != null) {
            dirty = true;
        }
    }

    /** Clears an owner's pool; credit stays, since outsiders earned it. */
    public void resetPool(UUID owner) {
        if (pools.remove(owner) != null) {
            dirty = true;
        }
    }

    public void resetAllPools() {
        if (!pools.isEmpty()) {
            pools.clear();
            dirty = true;
        }
    }

    /** Owners with a pool or credit on record. */
    public List<UUID> owners() {
        java.util.Set<UUID> all = new java.util.HashSet<>(pools.keySet());
        all.addAll(credits.keySet());
        return List.copyOf(all);
    }

    public boolean dirty() {
        return dirty;
    }

    private void setCredit(UUID owner, UUID taker, double value) {
        Map<UUID, Double> byTaker = credits.computeIfAbsent(owner, id -> new HashMap<>());
        if (value > EPSILON) {
            byTaker.put(taker, value);
        } else {
            byTaker.remove(taker);
            if (byTaker.isEmpty()) {
                credits.remove(owner);
            }
        }
        dirty = true;
    }

    // Drops minutes that have left the window; a minute counts until its last millisecond has.
    private void prune(UUID owner, Deque<Entry> pool, long windowMillis, long now) {
        Iterator<Entry> entries = pool.iterator();
        while (entries.hasNext()) {
            Entry entry = entries.next();
            if ((entry.minute() + 1) * MINUTE + windowMillis > now) {
                break;
            }
            entries.remove();
            dirty = true;
        }
        if (pool.isEmpty()) {
            pools.remove(owner);
        }
    }

    /** Writes the ledger if it changed since the last save or load. */
    public void saveIfDirty(Path file) throws IOException {
        if (!dirty) {
            return;
        }
        Files.createDirectories(file.toAbsolutePath().getParent());
        DurableFiles.write(file, toJson().toString().getBytes(StandardCharsets.UTF_8), true);
        dirty = false;
    }

    JsonObject toJson() {
        JsonObject root = new JsonObject();
        root.addProperty("version", VERSION);
        JsonObject poolJson = new JsonObject();
        pools.forEach((owner, pool) -> {
            JsonArray entries = new JsonArray();
            for (Entry entry : pool) {
                JsonArray pair = new JsonArray();
                pair.add(entry.minute());
                pair.add(entry.value());
                entries.add(pair);
            }
            poolJson.add(owner.toString(), entries);
        });
        root.add("pools", poolJson);
        JsonObject creditJson = new JsonObject();
        credits.forEach((owner, byTaker) -> {
            JsonObject takers = new JsonObject();
            byTaker.forEach((taker, value) -> takers.addProperty(taker.toString(), value));
            creditJson.add(owner.toString(), takers);
        });
        root.add("credits", creditJson);
        return root;
    }

    /** Reads a saved ledger; a missing file is an empty one. A broken file throws, so it is never overwritten. */
    public static PublicTakeLedger load(Path file) throws IOException {
        PublicTakeLedger ledger = new PublicTakeLedger();
        if (!Files.exists(file)) {
            return ledger;
        }
        try {
            JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
            if (root.get("version").getAsInt() > VERSION) {
                throw new IOException("public-takes file is from a newer Thievery: " + file);
            }
            for (Map.Entry<String, JsonElement> owner : root.getAsJsonObject("pools").entrySet()) {
                Deque<Entry> pool = new ArrayDeque<>();
                for (JsonElement element : owner.getValue().getAsJsonArray()) {
                    JsonArray pair = element.getAsJsonArray();
                    pool.addLast(new Entry(pair.get(0).getAsLong(), pair.get(1).getAsDouble()));
                }
                if (!pool.isEmpty()) {
                    ledger.pools.put(UUID.fromString(owner.getKey()), pool);
                }
            }
            for (Map.Entry<String, JsonElement> owner : root.getAsJsonObject("credits").entrySet()) {
                Map<UUID, Double> byTaker = new HashMap<>();
                for (Map.Entry<String, JsonElement> taker : owner.getValue().getAsJsonObject().entrySet()) {
                    byTaker.put(UUID.fromString(taker.getKey()), taker.getValue().getAsDouble());
                }
                if (!byTaker.isEmpty()) {
                    ledger.credits.put(UUID.fromString(owner.getKey()), byTaker);
                }
            }
        } catch (RuntimeException e) {
            throw new IOException("public-takes file is unreadable: " + file + " (" + e + ")", e);
        }
        return ledger;
    }
}

package net.tfminecraft.thievery.door;

import java.util.HashMap;
import java.util.Map;
import java.util.function.LongSupplier;

/**
 * Whether the character on record for a lock may still draw from it with their own hoppers. Hoppers ask many times a
 * second and the answer needs a faction lookup, so it is kept for a few seconds.
 */
final class HopperDraws {

    static final long KEPT_MS = 5_000;

    private final LongSupplier clock;
    private final Map<Lock, Boolean> answers = new HashMap<>();
    private long clearAt = Long.MIN_VALUE;

    HopperDraws(LongSupplier clock) {
        this.clock = clock;
    }

    boolean allows(Lock lock) {
        if (!lock.communal()) {
            return true;
        }
        long now = clock.getAsLong();
        if (now >= clearAt) {
            answers.clear();
            clearAt = now + KEPT_MS;
        }
        return answers.computeIfAbsent(lock, key -> LockAccess.ownerMayDraw(key.owner(), key.state(), key.group()));
    }
}

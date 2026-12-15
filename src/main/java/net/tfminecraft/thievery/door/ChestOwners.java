package net.tfminecraft.thievery.door;

import net.tfminecraft.thievery.owner.LockOwner;

/** The owner of a double chest, read from both halves. */
public record ChestOwners(LockOwner owner, boolean diverged) {

    /**
     * Both halves unowned gives no owner. Halves with two different owners are diverged and act for nobody, unless
     * the same guild or faction owns both; the left one is then on record for the chest.
     */
    public static ChestOwners of(Lock left, Lock right) {
        if (left.owned() && right.owned() && !left.owner().equals(right.owner()) && !left.sharesGroup(right)) {
            return new ChestOwners(null, true);
        }
        return new ChestOwners(left.owned() ? left.owner() : right.owner(), false);
    }

    public static ChestOwners of(ContainerData left, ContainerData right) {
        return of(left.lock(), right.lock());
    }

    /** The owner picks and clues are keyed to: diverged halves count as an unresolved, unpickable owner. */
    public LockOwner effective() {
        return diverged ? LockOwner.unreadable() : owner;
    }
}

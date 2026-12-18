package net.tfminecraft.thievery.door;

/** Multipliers on the chest steal bases. Omitted config keys stay at these identity values. */
public record LockTypeProfile(
        double budgetMultiplier,
        double riskMultiplier,
        boolean criticalRisk,
        double breakChanceMultiplier) {

    public static final LockTypeProfile IDENTITY = new LockTypeProfile(1.0, 1.0, true, 1.0);
    /** The realm lock's profile when the config has none, as on a server upgraded with its old config.yml. */
    public static final LockTypeProfile REALM_DEFAULT = new LockTypeProfile(4.0, 0.35, false, 0.35);

    public LockTypeProfile {
        budgetMultiplier = Math.max(0.0, budgetMultiplier);
        riskMultiplier = Math.max(0.0, riskMultiplier);
        breakChanceMultiplier = Math.max(0.0, breakChanceMultiplier);
    }
}

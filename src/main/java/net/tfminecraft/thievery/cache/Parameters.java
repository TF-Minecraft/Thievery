package net.tfminecraft.thievery.cache;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.bukkit.Material;
import org.bukkit.entity.EntityType;

import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.door.LockTypeProfile;

/**
 * Central tuning parameters for the door locking and lockpicking system.
 */
public final class Parameters {

    private Parameters() {}

    public static double lockpickMaxReduction = 0.5;

    /** Minimum lockpick strength as a fraction of door lock strength (e.g. 0.5 = 50%). */
    public static double lockpickMinLockStrengthRatio = 0.5;

    public static long lockpickFailCooldownMs = 60_000L;

    public static int barLength = 20;
    public static int maxSuccessSlots = 3;
    public static int minBreakSlots = 3;
    public static int maxBreakSlots = 19;

    public static double baseBarSpeed = 2.5;
    public static double dexSpeedReductionPerLevel = 0.02;
    public static double minBarSpeed = 0.4;
    public static double speedJitterFraction = 0.3;
    public static double randomFlipChance = 0.03;

    public static String lockpickAttribute = "dexterity";

    public static double chestBaseSuccessChance = 1.0;

    /** Share of a chest's slots hiding seized pins at a 100% break chance; better picks and Dexterity lower it. */
    public static double chestSeizedDensity = 0.3;

    /** Extra seized pins for each slip on the lockpick ring. */
    public static int chestSeizedPerSlip = 1;

    /** Lockpick ring that must be solved before the chest probe menu opens. */
    public static boolean chestMinigameEnabled = true;
    public static double chestMinigamePrepareSeconds = 1.0;
    public static double chestMinigameFailBreakChance = 0.5;

    public static int chestDialTumblers = 4;
    /** Share of the ring the green zone covers for the first tumbler. */
    public static double chestDialZoneWidth = 0.14;
    /** How much each set tumbler narrows the zone, as a share of its first width. */
    public static double chestDialZoneShrinkPerTumbler = 0.15;
    public static double chestDialMinLapSeconds = 1.44;
    public static double chestDialMaxLapSeconds = 2.08;
    public static double chestDialLapSecondsPerDexterity = 0.008;
    /** Slips that fail the ring. */
    public static int chestDialMistakesToFail = 1;
    /** Reverse the sweep after each set tumbler, like a combination lock. */
    public static boolean chestDialAlternate = true;
    public static int chestDialMaxLagTicks = 6;

    /** Judge lockpick clicks against the frame the thief saw, going back their usual ping. */
    public static boolean lagCompensationEnabled = true;
    /** The furthest back a click is judged, whatever the ping. */
    public static long lagMaxRewindMs = 300L;
    /** Seconds of once-a-second ping samples whose median is a player's usual ping. */
    public static int lagPingWindowSeconds = 30;
    /** Extra rewind for the client's own input delay, added to the ping before the cap. */
    public static long lagClientInputDelayMs = 0L;
    /** Write every judged click to logs/minigame-timing.log. */
    public static boolean lagDebugLog = false;
    /** How far in front of the eyes the ring floats, in blocks. */
    public static double chestDialDistance = 2.4;

    public static double maxSuccessChance = 0.95;

    public static double doorMaxDistance = 3.0;

    public static long doorUnlockWindowMs = 60L * 60L * 1000L;

    public static Set<Material> excludedContainerMaterials = EnumSet.of(Material.ENDER_CHEST);

    public static Set<String> lockableFurnitureIds = new HashSet<>();
    public static Set<EntityType> lockableEntityTypes = EnumSet.noneOf(EntityType.class);
    public static double displayLockStrength = 0.5;

    /** Automatic unlocking of locks whose owning account has been offline past the inactivity threshold. */
    public static boolean inactivityUnlockEnabled = true;
    public static boolean inactivityUnlockDryRun = false;
    /** 0 delegates to SimpleFactions' DAYS_UNTIL_INACTIVE (28 days); positive values override it. */
    public static int inactivityUnlockDays = 0;
    public static boolean inactivityUnlockContainers = true;
    public static boolean inactivityUnlockDoors = true;
    public static boolean inactivityUnlockDisplays = true;
    public static boolean inactivityUnlockFurniture = true;

    private static final Map<LockState, LockTypeProfile> lockTypeProfiles = new EnumMap<>(LockState.class);

    static {
        clearLockTypeProfiles();
    }

    /** Forgets configured profiles. The realm lock keeps its easy default, so it never falls back to identity. */
    public static void clearLockTypeProfiles() {
        lockTypeProfiles.clear();
        lockTypeProfiles.put(LockState.REALM, LockTypeProfile.REALM_DEFAULT);
    }

    public static void putLockTypeProfile(LockState state, LockTypeProfile profile) {
        if (state == null || profile == null) {
            return;
        }
        lockTypeProfiles.put(state, profile);
    }

    public static LockTypeProfile lockTypeProfile(LockState state) {
        if (state == null) {
            return LockTypeProfile.IDENTITY;
        }
        return lockTypeProfiles.getOrDefault(state, LockTypeProfile.IDENTITY);
    }

    public static boolean isLockableFurnitureId(String furnitureId) {
        if (furnitureId == null || furnitureId.isBlank()) {
            return false;
        }
        return lockableFurnitureIds.contains(furnitureId.toLowerCase(Locale.ROOT));
    }

    public static boolean isLockableEntityType(EntityType type) {
        return type != null && lockableEntityTypes.contains(type);
    }
}

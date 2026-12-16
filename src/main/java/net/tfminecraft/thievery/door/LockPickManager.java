package net.tfminecraft.thievery.door;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.scheduler.BukkitRunnable;

import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.player.PlayerData;
import net.tfminecraft.thievery.door.DoorLockpick.DoorProximityAnchor;
import net.tfminecraft.thievery.door.DoorLockpick.ProximityAnchor;
import net.tfminecraft.thievery.player.RiskCalculator;
import net.tfminecraft.thievery.timing.FrameHistory;
import net.tfminecraft.thievery.timing.LagCompensation;
import net.tfminecraft.thievery.utils.EvilRpPlays;
import net.tfminecraft.thievery.utils.Texts;

public class LockPickManager {

    public enum SessionKind {
        DOOR,
        DISPLAY
    }

    /**
     * NOT_READY: the click was made before the thief could have seen the bar (it arrived before the first frame,
     * once their ping is taken off). It does nothing and costs nothing; the attempt carries on.
     */
    public enum SelectResult {
        SUCCESS, FAIL, BREAK, NOT_IN_SESSION, NOT_READY
    }

    private final Random random;

    private final Map<UUID, LockpickSession> sessions = new HashMap<>();
    private final Map<UUID, Map<String, Long>> cooldownExpiry = new HashMap<>();

    private static class LockpickSession {
        final ProximityAnchor anchor;
        final SessionKind kind;
        final String targetId;
        final char[] layout;
        final double lockpickStrength;
        final int dexterity;
        final Runnable onProximityLost;
        double position = 0;
        final double speed;
        int direction = 1;
        BukkitRunnable task;
        /** The slot the cursor was drawn on in each title sent. */
        final FrameHistory frames = new FrameHistory();

        LockpickSession(ProximityAnchor anchor, SessionKind kind, String targetId,
                char[] layout, double speed, double lockpickStrength, int dexterity, Runnable onProximityLost) {
            this.anchor = anchor;
            this.kind = kind;
            this.targetId = targetId;
            this.layout = layout;
            this.speed = speed;
            this.lockpickStrength = lockpickStrength;
            this.dexterity = dexterity;
            this.onProximityLost = onProximityLost;
        }
    }

    public LockPickManager() {
        this(new Random());
    }

    LockPickManager(Random random) {
        this.random = random;
    }

    public void startDoorSession(Player player, Location doorLoc, double effectiveStrength, int dexterity,
            double lockpickStrength) {
        DoorProximityAnchor anchor = new DoorLockpick.DoorProximityAnchor(doorLoc);
        startSession(player, anchor, SessionKind.DOOR, DoorLockpick.doorTargetId(doorLoc), effectiveStrength, dexterity,
                lockpickStrength, null);
    }

    public void startSession(Player player, ProximityAnchor anchor, SessionKind kind, String targetId,
            double effectiveStrength, int dexterity, double lockpickStrength, Runnable onProximityLost) {
        cancelSession(player.getUniqueId(), true);
        EvilRpPlays.record(player);

        int barLength = Parameters.barLength;
        int successCount = Math.max(1,
                (int) Math.round(1 + (Parameters.maxSuccessSlots - 1) * (1.0 - effectiveStrength)));
        int breakCount = (int) Math.round(
                Parameters.minBreakSlots + (Parameters.maxBreakSlots - Parameters.minBreakSlots) * effectiveStrength);
        if (successCount + breakCount > barLength) {
            breakCount = barLength - successCount;
        }
        int failCount = barLength - successCount - breakCount;

        double debuffFactor = getDebuffFactor(player.getUniqueId(), targetId);
        int debuffBreaks = (int) Math.round(failCount * debuffFactor);
        failCount -= debuffBreaks;
        breakCount += debuffBreaks;

        List<Character> layoutList = new ArrayList<>(barLength);
        for (int i = 0; i < successCount; i++) {
            layoutList.add('s');
        }
        for (int i = 0; i < breakCount; i++) {
            layoutList.add('b');
        }
        for (int i = 0; i < failCount; i++) {
            layoutList.add('f');
        }
        Collections.shuffle(layoutList, random);

        char[] layout = new char[barLength];
        for (int i = 0; i < barLength; i++) {
            layout[i] = layoutList.get(i);
        }

        // The cursor starts off the success slots, so the first frame (where a macro's quick second click lands)
        // is on a success slot no more often than chance.
        List<Integer> startIndices = new ArrayList<>();
        for (int i = 0; i < barLength; i++) {
            if (layout[i] != 's') {
                startIndices.add(i);
            }
        }
        double startPosition = startIndices.isEmpty() ? 0
                : startIndices.get(random.nextInt(startIndices.size()));

        double speed = Math.max(Parameters.minBarSpeed,
                Parameters.baseBarSpeed * (1.0 - dexterity * Parameters.dexSpeedReductionPerLevel));

        UUID uuid = player.getUniqueId();
        LockpickSession session = new LockpickSession(anchor, kind, targetId, layout, speed,
                lockpickStrength, dexterity, onProximityLost);
        session.position = startPosition;

        String leftEdge = Texts.legacy("pick.bar.left");
        String rightEdge = Texts.legacy("pick.bar.right");
        String breakBar = Texts.legacy("pick.bar.break");
        String successBar = Texts.legacy("pick.bar.good");
        String failBar = Texts.legacy("pick.bar.bad");
        String currentBar = Texts.legacy("pick.bar.cursor");
        BukkitRunnable task = new BukkitRunnable() {
            // Keep the existing legacy text representation, formatting, and exact-string comparisons.
            @SuppressWarnings("deprecation")
            @Override
            public void run() {
                if (!player.isOnline()) {
                    cancelSession(uuid, false);
                    return;
                }

                if (!session.anchor.isInRange(player)) {
                    cancelSession(uuid, true);
                    player.sendTitle("", "", 0, 1, 0);
                    session.anchor.onOutOfRange(player);
                    if (session.onProximityLost != null) {
                        session.onProximityLost.run();
                    }
                    return;
                }

                if (random.nextDouble() < Parameters.randomFlipChance) {
                    session.direction *= -1;
                }

                double jitter = (random.nextDouble() * 2 - 1) * Parameters.baseBarSpeed
                        * Parameters.speedJitterFraction;
                double tickSpeed = Math.max(Parameters.minBarSpeed, session.speed + jitter);

                session.position += tickSpeed * session.direction;

                if (session.position >= barLength - 1) {
                    session.position = barLength - 1;
                    session.direction = -1;
                } else if (session.position <= 0) {
                    session.position = 0;
                    session.direction = 1;
                }

                int currentSlot = (int) Math.round(session.position);

                StringBuilder bar = new StringBuilder(leftEdge);
                for (int i = 0; i < barLength; i++) {
                    if (i == currentSlot) {
                        bar.append(currentBar);
                    } else {
                        bar.append(switch (session.layout[i]) {
                            case 's' -> successBar;
                            case 'b' -> breakBar;
                            default -> failBar;
                        });
                    }
                }
                bar.append(rightEdge);

                PlayerData thiefData = Thievery.getPlayerManager().get(uuid);
                thiefData.applyRiskDecay(session.dexterity);
                double risk = thiefData.getRisk();
                double critical = RiskCalculator.computeCritical(risk, session.dexterity, session.lockpickStrength);
                String riskTitle = RiskCalculator.formatRiskTitle(risk, critical, Texts::legacy);

                player.sendTitle(riskTitle, bar.toString(), 0, 3, 0);
                session.frames.record(LagCompensation.now(), currentSlot);
            }
        };

        session.task = task;
        sessions.put(uuid, session);
        task.runTaskTimer(Thievery.getInstance(), 0L, 1L);
    }

    public SelectResult handleSelect(Player player) {
        UUID uuid = player.getUniqueId();
        LockpickSession session = sessions.get(uuid);
        if (session == null) {
            return SelectResult.NOT_IN_SESSION;
        }

        // Judge the frame the thief was looking at when they clicked: the latest one sent their ping ago.
        // Before the first frame nothing has been seen, so a click then is NOT_READY, whatever the ping.
        LagCompensation.Rewind rewind = LagCompensation.rewind(player);
        long now = LagCompensation.now();
        int back = session.frames.framesBack(now - rewind.millis());
        SelectResult result = result(session, back);
        LagCompensation.judged(player, gameName(session), rewind, back, result.name(),
                () -> result(session, session.frames.framesBack(now)).name());
        if (result == SelectResult.NOT_READY) {
            return result;
        }
        cancelSession(uuid, result != SelectResult.SUCCESS);
        return result;
    }

    /** The result of a click on the frame {@code back} frames before the newest; slots come from this layout. */
    private static SelectResult result(LockpickSession session, int back) {
        if (back < 0) {
            return SelectResult.NOT_READY;
        }
        return switch (session.layout[(int) session.frames.value(back)]) {
            case 's' -> SelectResult.SUCCESS;
            case 'b' -> SelectResult.BREAK;
            default -> SelectResult.FAIL;
        };
    }

    private static String gameName(LockpickSession session) {
        return session.kind == SessionKind.DOOR ? "door" : "display";
    }

    public void cancelSession(UUID uuid) {
        cancelSession(uuid, false);
    }

    // Keep the existing legacy text representation, formatting, and exact-string comparisons.
    @SuppressWarnings("deprecation")
    public void cancelSession(UUID uuid, boolean penalize) {
        LockpickSession session = sessions.remove(uuid);
        if (session == null) {
            return;
        }
        session.task.cancel();
        if (penalize) {
            applyCooldown(uuid, session.targetId);
        }
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            player.sendTitle("", "", 0, 1, 0);
        }
    }

    public boolean isInSession(UUID uuid) {
        return sessions.containsKey(uuid);
    }

    public SessionKind getSessionKind(UUID uuid) {
        LockpickSession session = sessions.get(uuid);
        return session != null ? session.kind : null;
    }

    public String getSessionTargetId(UUID uuid) {
        LockpickSession session = sessions.get(uuid);
        return session != null ? session.targetId : null;
    }

    public boolean isOnCooldown(UUID uuid, Location doorLocation) {
        return isOnCooldown(uuid, DoorLockpick.doorTargetId(doorLocation));
    }

    public boolean isOnCooldown(UUID uuid, String targetId) {
        return getDebuffFactor(uuid, targetId) > 0;
    }

    public double getDebuffFactor(UUID uuid, Location doorLocation) {
        return getDebuffFactor(uuid, DoorLockpick.doorTargetId(doorLocation));
    }

    public double getDebuffFactor(UUID uuid, String targetId) {
        if (targetId == null || targetId.isEmpty()) {
            return 0.0;
        }
        Map<String, Long> targetMap = cooldownExpiry.get(uuid);
        if (targetMap == null) {
            return 0.0;
        }
        Long expiry = targetMap.get(targetId);
        if (expiry == null) {
            return 0.0;
        }
        long remaining = expiry - System.currentTimeMillis();
        if (remaining <= 0) {
            return 0.0;
        }
        return remaining / (double) Parameters.lockpickFailCooldownMs;
    }

    public long getCooldownRemainingSeconds(UUID uuid, Location doorLocation) {
        return getCooldownRemainingSeconds(uuid, DoorLockpick.doorTargetId(doorLocation));
    }

    public long getCooldownRemainingSeconds(UUID uuid, String targetId) {
        if (targetId == null || targetId.isEmpty()) {
            return 0;
        }
        Map<String, Long> targetMap = cooldownExpiry.get(uuid);
        if (targetMap == null) {
            return 0;
        }
        Long expiry = targetMap.get(targetId);
        if (expiry == null) {
            return 0;
        }
        return Math.max(0, (expiry - System.currentTimeMillis()) / 1000);
    }

    public void applyCooldown(UUID uuid, String targetId) {
        if (targetId == null || targetId.isEmpty()) {
            return;
        }
        cooldownExpiry
                .computeIfAbsent(uuid, ignored -> new HashMap<>())
                .put(targetId, System.currentTimeMillis() + Parameters.lockpickFailCooldownMs);
    }

    public void clearCooldown(UUID uuid) {
        if (uuid != null) {
            cooldownExpiry.remove(uuid);
        }
    }

    public void clearAllCooldowns() {
        cooldownExpiry.clear();
    }
}

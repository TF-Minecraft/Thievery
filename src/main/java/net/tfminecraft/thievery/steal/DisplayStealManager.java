package net.tfminecraft.thievery.steal;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.Locale;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Hanging;
import org.bukkit.entity.ItemFrame;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPlaceEvent;
import org.bukkit.event.hanging.HangingBreakByEntityEvent;
import org.bukkit.event.hanging.HangingBreakEvent;
import org.bukkit.event.hanging.HangingPlaceEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.thievery.player.TraitChecker;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.clue.ClueChecker;
import net.tfminecraft.thievery.clue.ClueDropper;
import net.tfminecraft.thievery.database.Database;
import net.tfminecraft.thievery.door.DoorLockpick;
import net.tfminecraft.thievery.door.EntityLockData;
import net.tfminecraft.thievery.door.EntityLockDataManager;
import net.tfminecraft.thievery.door.FactionLockTutorial;
import net.tfminecraft.thievery.door.LockAccess;
import net.tfminecraft.thievery.door.LockDenial;
import net.tfminecraft.thievery.door.LockPickManager;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.door.LockStateLog;
import net.tfminecraft.thievery.door.LockWriters;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockOwnerNames;
import net.tfminecraft.thievery.player.LockpickDefinition;
import net.tfminecraft.thievery.player.PlayerData;
import net.tfminecraft.thievery.player.RiskCalculator;
import net.tfminecraft.thievery.player.RiskSource;
import net.tfminecraft.thievery.utils.GuildChecker;
import net.tfminecraft.thievery.utils.ThieveryTexts;
import net.tfminecraft.thievery.utils.ToolResolver;

public class DisplayStealManager implements Listener {

    private static final EquipmentSlot[] ARMOR_STAND_SLOTS = {
            EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET,
            EquipmentSlot.HAND, EquipmentSlot.OFF_HAND
    };

    private final EntityLockDataManager lockDataManager = new EntityLockDataManager();
    private final LockPickManager lockPickManager;

    public DisplayStealManager(LockPickManager lockPickManager) {
        this.lockPickManager = lockPickManager;
    }

    // Keep the existing legacy text representation, formatting, and exact-string comparisons.
    @SuppressWarnings("deprecation")
    static void notifyLockStateChange(Player player, LockState lockState) {
        String displayState = formatLockState(lockState);
        player.sendTitle(
                ThieveryTexts.msg(ThieveryTexts.ACCENT + "Lock State"),
                ThieveryTexts.msg(ThieveryTexts.WARN + displayState), 5, 30, 10);
        player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1.0f, 1.0f);
        FactionLockTutorial.onLockState(player, lockState);
    }

    // Staff keep the placer as owner, so guild and faction locks still follow the placer's
    // membership. Skip the faction tutorial because it describes the staff member's own faction.
    @SuppressWarnings("deprecation")
    static void notifyStaffLockStateChange(Player player, LockOwner owner, LockState lockState) {
        String displayState = formatLockState(lockState);
        player.sendTitle(
                ThieveryTexts.msg(ThieveryTexts.ACCENT + "Lock State"),
                ThieveryTexts.msg(ThieveryTexts.WARN + displayState), 5, 30, 10);
        player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1.0f, 1.0f);
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.WARN + "Staff override: lock owned by "
                + LockOwnerNames.staffLabel(owner) + " is now " + displayState + "."));
    }

    static void notifyStaffBypass(Player player) {
        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Bypassing lock due to staff"));
    }

    static String formatLockState(LockState lockState) {
        String value = lockState.name().toLowerCase(Locale.ROOT);
        return Character.toUpperCase(value.charAt(0)) + value.substring(1);
    }

    static boolean canUse(Player player, LockOwner owner, LockState lockState, boolean notifyBypass) {
        return canUse(player, LockAccess.canAccess(player, owner, lockState), notifyBypass);
    }

    // An entity lock, with the group it may be bound to.
    private static boolean canUse(Player player, EntityLockData data, boolean notifyBypass) {
        return canUse(player, data.canAccess(player), notifyBypass);
    }

    private static boolean canUse(Player player, boolean access, boolean notifyBypass) {
        if (access) {
            return true;
        }
        if (player.hasPermission("thievery.admin")) {
            if (notifyBypass) {
                notifyStaffBypass(player);
            }
            return true;
        }
        return false;
    }

    // Every lockable display can be picked, so the hint depends only on whether the player was using it.
    static void denyAccess(Player player, LockState lockState, boolean pickable) {
        LockDenial.send(player, lockState, pickable);
    }

    static void denyNotOwner(Player player) {
        LockDenial.sendNotOwner(player);
    }

    public static boolean isLockableDisplay(Entity entity) {
        if (entity == null || !Parameters.isLockableEntityType(entity.getType())) {
            return false;
        }
        return !(entity instanceof ArmorStand stand) || !stand.isInvisible();
    }

    // CoreProtect drops interactions on air, so log display lock changes on the block holding the display.
    static Location supportLocation(Entity entity) {
        Block block = entity.getLocation().getBlock();
        if (entity instanceof Hanging hanging) {
            return block.getRelative(hanging.getAttachedFace()).getLocation();
        }
        return block.getRelative(BlockFace.DOWN).getLocation();
    }

    /**
     * Sneak-break on a display: claims an unowned one for the current character, rotates the owner's own lock, or
     * lets staff rotate any owned lock. Refused in guard mode, and claims need a current character.
     */
    static void applyToggle(Player player, java.util.function.Supplier<Location> location, LockOwner owner,
            java.util.function.Consumer<LockOwner> claim, java.util.function.Supplier<LockState> rotate) {
        applyToggle(player, location, owner, claim, rotate, LockAccess.isOwner(player, owner), false);
    }

    /**
     * As above, with the decisions a group-bound lock makes: {@code controls} whether the player may rotate it, and
     * {@code leads} whether they take it over as the leader of its faction (the claim then hands it to them).
     */
    static void applyToggle(Player player, java.util.function.Supplier<Location> location, LockOwner owner,
            java.util.function.Consumer<LockOwner> claim, java.util.function.Supplier<LockState> rotate,
            boolean controls, boolean leads) {
        if (LockGuard.guarded()) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        if (owner == null) {
            LockOwner character = LockWriters.claimOwner(player);
            if (character == null) {
                player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockWriters.NEED_CHARACTER));
                return;
            }
            claim.accept(character);
            notifyLockStateChange(player, LockState.DEFAULT);
            return;
        }
        if (owner.id() == null) {
            // Unreadable: nobody rotates it; staff replace it with setowner.
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR
                    + "This lock's record is unreadable. Use /thievery locks setowner to replace it."));
            return;
        }
        if (controls) {
            LockState next = rotate.get();
            LockStateLog.record(player, location.get(), next, false);
            notifyLockStateChange(player, next);
            return;
        }
        if (leads) {
            claim.accept(LockWriters.claimOwner(player));
            Bukkit.getLogger().info("[Thievery] " + player.getName() + " took over the faction lock on the display at "
                    + location.get() + " as faction leader.");
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.INFO + "You take charge of this lock for your faction."));
            return;
        }
        if (player.hasPermission("thievery.admin")) {
            LockState next = rotate.get();
            LockStateLog.record(player, location.get(), next, true);
            notifyStaffLockStateChange(player, owner, next);
            return;
        }
        denyNotOwner(player);
    }

    void handleLockpick(Player player, Entity entity, LockOwner owner, LockState lockState,
            List<DisplayLoot.DisplaySlot> slots) {
        handleLockpick(player, entity, owner, lockState, null, slots);
    }

    // With the group an entity lock may be bound to; furniture has none.
    void handleLockpick(Player player, Entity entity, LockOwner owner, LockState lockState, String group,
            List<DisplayLoot.DisplaySlot> slots) {
        if (player == null || entity == null || !entity.isValid()) {
            return;
        }
        if (LockGuard.guarded()) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        String targetId = DoorLockpick.entityTargetId(entity.getUniqueId());
        UUID uuid = player.getUniqueId();
        if (lockPickManager.isInSession(uuid) && targetId.equals(lockPickManager.getSessionTargetId(uuid))) {
            handleSelectResult(player, entity, owner, slots, lockPickManager.handleSelect(player));
            return;
        }
        startLockpicking(player, entity, owner, lockState, group, slots);
    }

    private void startLockpicking(Player player, Entity entity, LockOwner owner, LockState lockState, String group,
            List<DisplayLoot.DisplaySlot> slots) {
        if (!TraitChecker.hasLockpickingTraits(player)) {
            return;
        }
        if (canUse(player, LockAccess.canAccess(player, owner, lockState, group), false) && !Cache.debugAllowOwnChest) {
            LockDenial.sendAlreadyOpen(player);
            return;
        }
        if (!ClueChecker.hasEnoughClues(player)) {
            ClueChecker.sendInsufficientCluesMessage(player);
            return;
        }
        GuildChecker.LockpickAccessResult access = GuildChecker.checkLockpickAccess(owner);
        if (access.type == GuildChecker.LockpickAccessResult.Type.DENY) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + access.message));
            return;
        }
        if (access.type == GuildChecker.LockpickAccessResult.Type.WARN) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.WARN + access.message));
        }

        String targetId = DoorLockpick.entityTargetId(entity.getUniqueId());
        if (lockPickManager.isOnCooldown(player.getUniqueId(), targetId)) {
            long seconds = lockPickManager.getCooldownRemainingSeconds(player.getUniqueId(), targetId);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR
                    + "You must wait " + seconds + "s before lockpicking this again."));
            return;
        }

        ItemStack held = player.getInventory().getItemInMainHand();
        LockpickDefinition lockpickDef = ToolResolver.resolveLockpick(held);
        if (lockpickDef == null) {
            return;
        }
        double lockpickStrength = lockpickDef.getStrength();
        double requiredStrength = Parameters.displayLockStrength * Parameters.lockpickMinLockStrengthRatio;
        if (lockpickStrength < requiredStrength) {
            int requiredPercent = (int) Math.round(Parameters.lockpickMinLockStrengthRatio * 100);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Your lockpick is too weak for this lock."
                    + " You need a pick at least " + requiredPercent + "% as strong as the lock."));
            return;
        }

        PlayerData thiefData = Thievery.getPlayerManager().get(player.getUniqueId());
        if (!DisplayLoot.hasAnything(slots, thiefData, lockpickDef.getCapacity())) {
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Nothing here is worth stealing."));
            return;
        }

        double effectiveStrength = Parameters.displayLockStrength
                * (1.0 - Math.min(1.0, lockpickStrength) * Parameters.lockpickMaxReduction);
        int dexterity = RiskCalculator.getDexterity(player);
        thiefData.addRiskGain(dexterity, lockpickStrength, RiskSource.DOOR);
        Database.savePlayerData(thiefData);

        player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + "Walk away to cancel."));
        lockPickManager.startSession(player, new DoorLockpick.EntityProximityAnchor(entity),
                LockPickManager.SessionKind.DISPLAY, targetId, effectiveStrength, dexterity, lockpickStrength, null);
    }

    // Keep the existing legacy text representation, formatting, and exact-string comparisons.
    @SuppressWarnings("deprecation")
    private void handleSelectResult(Player player, Entity entity, LockOwner owner, List<DisplayLoot.DisplaySlot> slots,
            LockPickManager.SelectResult result) {
        if (result == LockPickManager.SelectResult.NOT_READY) {
            // Clicked before the bar could have been seen: nothing happens and the attempt carries on.
            return;
        }
        int dexterity = RiskCalculator.getDexterity(player);
        double lockpickStrength = ToolResolver.getLockpickStrength(player.getInventory().getItemInMainHand());
        org.bukkit.Location loc = entity.getLocation();
        switch (result) {
            case SUCCESS -> {
                LockpickDefinition def = ToolResolver.resolveLockpick(player.getInventory().getItemInMainHand());
                int capacity = def != null ? def.getCapacity() : 30;
                PlayerData thiefData = Thievery.getPlayerManager().get(player.getUniqueId());
                DisplayLoot.dump(player, slots, new StealBudget(capacity), thiefData);
                player.sendTitle(ThieveryTexts.msg(ThieveryTexts.SUCCESS + "Picked!"), "", 5, 40, 10);
                loc.getWorld().playSound(loc, Sound.BLOCK_WOODEN_DOOR_OPEN, 0.15f, 1.2f);
                ClueDropper.tryDropDoorClue(player, loc, owner, dexterity, lockpickStrength);
            }
            case FAIL -> {
                player.sendTitle(ThieveryTexts.msg(ThieveryTexts.ERROR + "Failed!"), "", 5, 40, 10);
                loc.getWorld().playSound(loc, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 4.5f, 0.8f);
                ClueDropper.tryDropDoorClue(player, loc, owner, dexterity, lockpickStrength);
            }
            case BREAK -> {
                ItemStack held = player.getInventory().getItemInMainHand();
                if (held.getAmount() > 1) {
                    held.setAmount(held.getAmount() - 1);
                } else {
                    player.getInventory().setItemInMainHand(null);
                }
                player.sendTitle(ThieveryTexts.msg(ThieveryTexts.ERROR + "Lockpick broke!"), "", 5, 40, 10);
                loc.getWorld().playSound(loc, Sound.BLOCK_IRON_TRAPDOOR_OPEN, 4.5f, 0.8f);
                loc.getWorld().playSound(loc, Sound.ENTITY_ITEM_BREAK, 4.5f, 1f);
                ClueDropper.tryDropDoorClue(player, loc, owner, dexterity, lockpickStrength);
            }
            default -> {}
        }
    }

    static List<DisplayLoot.DisplaySlot> slotsForEntity(Entity entity) {
        List<DisplayLoot.DisplaySlot> slots = new ArrayList<>();
        if (entity instanceof ArmorStand stand) {
            EntityEquipment equipment = stand.getEquipment();
            if (equipment == null) {
                return slots;
            }
            for (EquipmentSlot slot : ARMOR_STAND_SLOTS) {
                slots.add(new ArmorStandSlot(stand, slot));
            }
            return slots;
        }
        if (entity instanceof ItemFrame frame) {
            slots.add(new ItemFrameSlot(frame));
        }
        return slots;
    }

    private static final class ArmorStandSlot implements DisplayLoot.DisplaySlot {
        private final ArmorStand stand;
        private final EquipmentSlot slot;

        ArmorStandSlot(ArmorStand stand, EquipmentSlot slot) {
            this.stand = stand;
            this.slot = slot;
        }

        @Override
        public ItemStack get() {
            return stand.getEquipment() != null ? stand.getEquipment().getItem(slot) : null;
        }

        @Override
        public boolean take(ItemStack taken) {
            EntityEquipment equipment = stand.getEquipment();
            if (equipment == null) {
                return false;
            }
            ItemStack current = equipment.getItem(slot);
            if (current == null || current.getType().isAir()) {
                return false;
            }
            if (current.getAmount() <= taken.getAmount()) {
                equipment.setItem(slot, null);
            } else {
                ItemStack remaining = current.clone();
                remaining.setAmount(current.getAmount() - taken.getAmount());
                equipment.setItem(slot, remaining);
            }
            return true;
        }
    }

    private static final class ItemFrameSlot implements DisplayLoot.DisplaySlot {
        private final ItemFrame frame;

        ItemFrameSlot(ItemFrame frame) {
            this.frame = frame;
        }

        @Override
        public ItemStack get() {
            return frame.getItem();
        }

        @Override
        public boolean take(ItemStack taken) {
            ItemStack current = frame.getItem();
            if (current == null || current.getType().isAir()) {
                return false;
            }
            if (current.getAmount() <= taken.getAmount()) {
                frame.setItem(null);
            } else {
                ItemStack remaining = current.clone();
                remaining.setAmount(current.getAmount() - taken.getAmount());
                frame.setItem(remaining);
            }
            return true;
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onEntityPlace(EntityPlaceEvent event) {
        LockGuard.failClosed(event, "a display placement", () -> stampPlaced(event, event.getEntity(), event.getPlayer()));
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingPlace(HangingPlaceEvent event) {
        LockGuard.failClosed(event, "a display placement", () -> stampPlaced(event, event.getEntity(), event.getPlayer()));
    }

    // A placed display belongs to the placer's character, the server for staff without one, or nobody.
    private void stampPlaced(org.bukkit.event.Cancellable event, Entity entity, Player player) {
        if (player == null || !isLockableDisplay(entity)) {
            return;
        }
        if (LockGuard.guarded()) {
            event.setCancelled(true);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        EntityLockData data = lockDataManager.load(entity.getUniqueId());
        LockOwner owner = LockWriters.placementOwner(player);
        if (data.getOwner() != null || owner == null) {
            return;
        }
        data.setOwner(owner);
        data.setLockState(LockWriters.initialState(owner));
        lockDataManager.save(data);
        notifyLockStateChange(player, data.getLockState());
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onEntityDamage(EntityDamageByEntityEvent event) {
        LockGuard.failClosed(event, "a display hit", () -> handleDamage(event));
    }

    private void handleDamage(EntityDamageByEntityEvent event) {
        Entity entity = event.getEntity();
        if (!isLockableDisplay(entity) || entity instanceof Hanging) {
            return;
        }
        if (!(event.getDamager() instanceof Player player)) {
            return;
        }
        EntityLockData data = lockDataManager.load(entity.getUniqueId());
        if (player.isSneaking()) {
            event.setCancelled(true);
            toggle(player, entity, data);
            return;
        }
        if (LockGuard.guarded()) {
            event.setCancelled(true);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        if (!canUse(player, data, true)) {
            event.setCancelled(true);
            denyAccess(player, data.getLockState(), false);
        }
    }

    private void toggle(Player player, Entity entity, EntityLockData data) {
        boolean leads = data.getOwner() != null && data.isLedBy(player);
        applyToggle(player, () -> supportLocation(entity), data.getOwner(), owner -> {
            data.setOwner(owner);
            if (!leads) {
                data.setLockState(LockState.DEFAULT);
                data.setLockGroup(null);
            }
            lockDataManager.save(data);
        }, () -> {
            LockState next = data.rotateLockState();
            lockDataManager.save(data);
            return next;
        }, data.isControlledBy(player), leads);
    }

    // In guard mode an owned, non-PUBLIC display stays shut to everyone but staff.
    private static boolean deniedDuringGuard(Player player, EntityLockData data) {
        return LockGuard.guarded() && data.getOwner() != null && data.getLockState() != LockState.PUBLIC
                && !player.hasPermission(LockWriters.STAFF);
    }

    @EventHandler(ignoreCancelled = true)
    public void onArmorStandManipulate(PlayerArmorStandManipulateEvent event) {
        LockGuard.failClosed(event, "an armour stand use", () -> handleManipulate(event));
    }

    private void handleManipulate(PlayerArmorStandManipulateEvent event) {
        Entity entity = event.getRightClicked();
        if (!isLockableDisplay(entity)) {
            return;
        }
        Player player = event.getPlayer();
        if (ToolResolver.isLockpick(player.getInventory().getItemInMainHand())) {
            event.setCancelled(true);
            EntityLockData data = lockDataManager.load(entity.getUniqueId());
            handleLockpick(player, entity, data.getOwner(), data.getLockState(), data.getLockGroup(),
                    slotsForEntity(entity));
            return;
        }
        EntityLockData data = lockDataManager.load(entity.getUniqueId());
        if (deniedDuringGuard(player, data)) {
            event.setCancelled(true);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        if (!canUse(player, data, true)) {
            event.setCancelled(true);
            denyAccess(player, data.getLockState(), true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onInteractEntity(PlayerInteractEntityEvent event) {
        LockGuard.failClosed(event, "a display use", () -> handleInteract(event));
    }

    private void handleInteract(PlayerInteractEntityEvent event) {
        Entity entity = event.getRightClicked();
        if (!isLockableDisplay(entity)) {
            return;
        }
        if (entity.getType() == EntityType.ARMOR_STAND) {
            return;
        }
        Player player = event.getPlayer();
        if (ToolResolver.isLockpick(player.getInventory().getItemInMainHand())) {
            event.setCancelled(true);
            EntityLockData data = lockDataManager.load(entity.getUniqueId());
            handleLockpick(player, entity, data.getOwner(), data.getLockState(), data.getLockGroup(),
                    slotsForEntity(entity));
            return;
        }
        EntityLockData data = lockDataManager.load(entity.getUniqueId());
        if (deniedDuringGuard(player, data)) {
            event.setCancelled(true);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        if (!canUse(player, data, false)) {
            event.setCancelled(true);
            denyAccess(player, data.getLockState(), true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHangingBreak(HangingBreakByEntityEvent event) {
        LockGuard.failClosed(event, "a display break", () -> handleHangingBreak(event));
    }

    private void handleHangingBreak(HangingBreakByEntityEvent event) {
        Entity entity = event.getEntity();
        if (!isLockableDisplay(entity)) {
            return;
        }
        if (!(event.getRemover() instanceof Player player)) {
            return;
        }
        EntityLockData data = lockDataManager.load(entity.getUniqueId());
        if (player.isSneaking()) {
            event.setCancelled(true);
            toggle(player, entity, data);
            return;
        }
        if (LockGuard.guarded()) {
            event.setCancelled(true);
            player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
            return;
        }
        if (!canUse(player, data, true)) {
            event.setCancelled(true);
            denyAccess(player, data.getLockState(), false);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onSupportBlockBreak(BlockBreakEvent event) {
        LockGuard.failClosed(event, "a display support break", () -> handleSupportBreak(event));
    }

    private void handleSupportBreak(BlockBreakEvent event) {
        Block block = event.getBlock();
        Player player = event.getPlayer();
        for (Entity nearby : block.getWorld().getNearbyEntities(
                block.getLocation().add(0.5, 0.5, 0.5), 1.6, 1.6, 1.6)) {
            if (!(nearby instanceof Hanging hanging) || !Parameters.isLockableEntityType(hanging.getType())) {
                continue;
            }
            Block attached = hanging.getLocation().getBlock().getRelative(hanging.getAttachedFace());
            if (!attached.equals(block)) {
                continue;
            }
            if (LockGuard.guarded()) {
                event.setCancelled(true);
                player.sendMessage(ThieveryTexts.msg(ThieveryTexts.ERROR + LockGuard.STARTING));
                return;
            }
            EntityLockData data = lockDataManager.load(hanging.getUniqueId());
            if (!canUse(player, data, true)) {
                event.setCancelled(true);
                denyAccess(player, data.getLockState(), false);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onLockableDeath(EntityDeathEvent event) {
        Entity entity = event.getEntity();
        if (!isLockableDisplay(entity)) {
            return;
        }
        lockDataManager.delete(entity.getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHangingRemoved(HangingBreakEvent event) {
        Entity entity = event.getEntity();
        if (!isLockableDisplay(entity)) {
            return;
        }
        lockDataManager.delete(entity.getUniqueId());
    }
}

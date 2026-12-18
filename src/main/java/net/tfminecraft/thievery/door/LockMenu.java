package net.tfminecraft.thievery.door;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;

import net.kyori.adventure.text.Component;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockOwnerNames;
import net.tfminecraft.thievery.owner.LockQuarantine;
import net.tfminecraft.thievery.utils.Texts;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;

/**
 * The lock menu, opened by a sneaking left-click on a container or display: one button per setting. Handing a lock
 * to a guild, faction or realm, or taking it back, needs a second click on a separate button.
 *
 * <p>The lock is read again on every click. If it changed since the menu opened, or the player lost the right to
 * change it, nothing is written.
 */
public final class LockMenu implements Listener {

    /** What the menu changes: a container with both its halves, an entity or a furniture piece. */
    public interface Target {

        /** The lock as it stands now, or null when the block or display is gone. */
        Reading read();

        /** Writes the same owner, state and group to every part. */
        void write(Lock lock);

        /** The block staff logs name for this lock. */
        Location location();
    }

    /** The parts of a target and the locks on those that are owned. */
    public record Reading(List<Location> parts, List<Lock> locks) {}

    /** Why the player may change the lock: it is theirs, they lead the group that owns it, or they are staff. */
    enum Role { OWNER, LEADER, STAFF }

    /** One button: already set, refused for a reason, or leading to a new lock. */
    record Choice(boolean current, Message refusal, Lock result, boolean confirm) {

        private static final Choice CURRENT = new Choice(true, null, null, false);

        private static Choice refused(String key, Arg... args) {
            return new Choice(false, Texts.get(key, MessageType.ERROR, args), null, false);
        }
    }

    /** An open menu. */
    static final class View implements InventoryHolder {
        private final Target target;
        private final Reading reading;
        private final Role role;
        private final Inventory inventory;
        private LockState pending;
        private Lock offered;
        private boolean done;

        View(Target target, Reading reading, Role role) {
            this.target = target;
            this.reading = reading;
            this.role = role;
            this.inventory = Bukkit.createInventory(this, 18, Texts.get("lock.menu.title", MessageType.INFO).onLightBackground().component());
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    static final Map<Integer, LockState> BUTTONS = Map.of(0, LockState.PRIVATE, 2, LockState.GUILD,
            4, LockState.FACTION, 6, LockState.REALM, 8, LockState.PUBLIC);
    static final int CONFIRM = 13;
    private static final double REACH_SQUARED = 64;

    /** Opens the menu for whoever may change the lock, and tells everyone else why they may not. */
    public static void open(Player player, Target target) {
        if (LockGuard.guarded()) {
            Texts.denied(player, "general.locks-starting");
            return;
        }
        Reading reading = target.read();
        if (reading == null || reading.locks().isEmpty()) {
            LockDenial.sendNotOwner(player);
            return;
        }
        List<Lock> locks = reading.locks();
        if (ChestOwners.of(locks.getFirst(), locks.getLast()).diverged()) {
            LockQuarantine.noteDiverged(ContainerManager.describe(reading.parts().getFirst()) + " / "
                    + ContainerManager.describe(reading.parts().getLast()));
            Texts.error(player, player.hasPermission(LockWriters.STAFF) ? "lock.two-owners" : "lock.not-owner");
            return;
        }
        Role role = role(player, locks);
        if (role == null) {
            LockDenial.sendNotController(player, locks);
            return;
        }
        if (locks.getFirst().owner().id() == null) {
            Texts.error(player, "lock.unreadable");
            return;
        }
        View view = new View(target, reading, role);
        render(player, view);
        player.openInventory(view.getInventory());
    }

    /** The player's standing with every part, or null when they may not change them. */
    static Role role(Player player, List<Lock> locks) {
        if (locks.stream().allMatch(lock -> lock.isControlledBy(player))) {
            return locks.stream().anyMatch(lock -> LockAccess.leadsGroup(player, lock.state(), lock.group()))
                    ? Role.LEADER : Role.OWNER;
        }
        return player.hasPermission(LockWriters.STAFF) ? Role.STAFF : null;
    }

    /**
     * What choosing a setting would do. A leader takes the lock into their own name and may bind it again from
     * there. Staff leave the recorded character in place, so a guild or faction setting binds that character's group.
     */
    static Choice choice(Player player, Role role, List<Lock> locks, LockState state) {
        boolean communal = locks.stream().anyMatch(Lock::communal);
        boolean toGroup = state.groupBound();
        if (role != Role.OWNER && locks.stream().allMatch(lock -> lock.communal() && lock.state() == state)) {
            return Choice.CURRENT;
        }
        if (role == Role.LEADER && toGroup) {
            return Choice.refused("lock.release-first");
        }
        LockOwner owner = role == Role.LEADER ? LockWriters.claimOwner(player) : locks.getFirst().owner();
        String group = LockAccess.groupFor(owner, state);
        if (toGroup && group == null) {
            return Choice.refused(role == Role.STAFF ? "lock.owner-no-group" : "lock.no-group",
                    Arg.text("group", group(state)));
        }
        Lock result = new Lock(owner, state, group);
        return locks.stream().allMatch(result::equals) ? Choice.CURRENT
                : new Choice(false, null, result, communal || toGroup);
    }

    @EventHandler
    public void onClick(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder(false) instanceof View view)) {
            return;
        }
        event.setCancelled(true);
        int slot = event.getRawSlot();
        LockState state = slot == CONFIRM ? view.pending : BUTTONS.get(slot);
        if (state != null && !view.done) {
            choose((Player) event.getWhoClicked(), view, state, slot == CONFIRM);
        }
    }

    @EventHandler
    public void onDrag(InventoryDragEvent event) {
        if (event.getView().getTopInventory().getHolder(false) instanceof View) {
            event.setCancelled(true);
        }
    }

    private static void choose(Player player, View view, LockState state, boolean confirmed) {
        if (!stillValid(player, view)) {
            Texts.error(player, "lock.changed");
            close(player, view);
            return;
        }
        Choice choice = choice(player, view.role, view.reading.locks(), state);
        if (choice.current()) {
            return;
        }
        if (choice.refusal() != null) {
            choice.refusal().send(player);
            return;
        }
        if (confirmed && !choice.result().equals(view.offered)) {
            // The player's guild or faction is another one than when they chose it.
            Texts.error(player, "lock.changed");
            close(player, view);
            return;
        }
        if (choice.confirm() && !confirmed) {
            view.pending = state;
            view.offered = choice.result();
            render(player, view);
            return;
        }
        close(player, view);
        Lock before = view.reading.locks().getFirst();
        Location at = view.target.location();
        view.target.write(choice.result());
        LockStateLog.record(player, at, state, view.role == Role.STAFF);
        Bukkit.getLogger().info("[Thievery] " + player.getName() + " (" + word(view.role) + ") changed the lock at "
                + ContainerManager.describe(at) + " from " + describe(before) + " to " + describe(choice.result())
                + ".");
        if (view.role == Role.STAFF) {
            show(player, state);
            // The faction warning describes the staff member's own faction, so staff never get it.
            Texts.staff(player, "lock.staff-override",
                    Arg.text("owner", LockOwnerNames.staffLabel(before.owner())), Arg.text("state", title(state)));
            return;
        }
        announce(player, state);
        if (choice.result().communal()) {
            Texts.info(player, state == LockState.REALM ? "lock.given-to-realm" : "lock.given-to-group",
                    Arg.text("group", group(state)));
        } else if (view.role == Role.LEADER) {
            Texts.info(player, "lock.taken-back");
        }
    }

    // Within reach, unchanged since the menu opened, and still the player's to change.
    private static boolean stillValid(Player player, View view) {
        Location at = view.target.location();
        return !LockGuard.guarded() && player.getWorld().equals(at.getWorld())
                && player.getLocation().distanceSquared(at) <= REACH_SQUARED
                && view.reading.equals(view.target.read())
                && role(player, view.reading.locks()) == view.role;
    }

    private static String describe(Lock lock) {
        return lock.state() + " of " + lock.owner().id() + (lock.communal() ? " bound to " + lock.group() : "");
    }

    // Inventories may not be closed while their click is handled.
    private static void close(Player player, View view) {
        view.done = true;
        Bukkit.getScheduler().runTask(Thievery.getInstance(), () -> player.closeInventory());
    }

    private static void render(Player player, View view) {
        Inventory inventory = view.getInventory();
        BUTTONS.forEach((slot, state) -> inventory.setItem(slot, button(player, view, state)));
        if (view.pending == null) {
            return;
        }
        String about = view.pending == LockState.REALM ? "lock.menu.confirm-realm"
                : view.pending.groupBound() ? "lock.menu.confirm-group" : "lock.menu.confirm-release";
        inventory.setItem(CONFIRM, item(Material.LIME_DYE, text("lock.menu.confirm", view.pending),
                text(about, view.pending).itemLines()));
    }

    private static ItemStack button(Player player, View view, LockState state) {
        Choice choice = choice(player, view.role, view.reading.locks(), state);
        List<Component> lore = new ArrayList<>(text("lock.menu.about-" + word(state), state).itemLines());
        lore.add(Component.empty());
        if (choice.current()) {
            lore.add(text("lock.menu.current", state).item());
        } else if (choice.refusal() != null) {
            lore.add(choice.refusal().item());
        } else {
            lore.add(Texts.button("click", Arg.text("action", "choose")).item());
        }
        return item(switch (state) {
            case PRIVATE -> Material.TRIPWIRE_HOOK;
            case GUILD -> Material.BELL;
            case FACTION -> Material.WHITE_BANNER;
            case REALM -> Material.GOLDEN_HELMET;
            case PUBLIC -> Material.OAK_DOOR;
        }, text("lock.menu.name", state), lore);
    }

    private static Message text(String key, LockState state) {
        return Texts.get(key, MessageType.INFO, Arg.text("state", title(state)), Arg.text("group", group(state)));
    }

    private static ItemStack item(Material material, Message name, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(name.item());
            meta.lore(lore);
        });
        return item;
    }

    private static String word(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** A setting as players read it: {@code Faction}. */
    public static String title(LockState state) {
        return Texts.plain("lock.state." + word(state));
    }

    /** The group a setting binds to, inside a sentence: {@code faction}. A realm lock belongs to a faction. */
    private static String group(LockState state) {
        return title(state == LockState.REALM ? LockState.FACTION : state).toLowerCase(Locale.ROOT);
    }

    /** The action bar text and sound a player gets for a new setting, and the faction or realm lock's warning. */
    public static void announce(Player player, LockState state) {
        show(player, state);
        FactionLockTutorial.onLockState(player, state);
    }

    private static void show(Player player, LockState state) {
        Texts.success(player, "lock.set", Arg.text("state", title(state)));
        player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1.0f, 1.0f);
    }
}

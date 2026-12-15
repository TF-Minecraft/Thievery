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
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockOwnerNames;
import net.tfminecraft.thievery.owner.LockQuarantine;
import net.tfminecraft.thievery.utils.ThieveryTexts;

/**
 * The lock menu, opened by a sneaking left-click on a container or display: one button per setting. Handing a lock
 * to a guild or faction, or taking it back, needs a second click on a separate button.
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
    record Choice(boolean current, String refusal, Lock result, boolean confirm) {

        private static final Choice CURRENT = new Choice(true, null, null, false);

        private static Choice refused(String reason) {
            return new Choice(false, reason, null, false);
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
            this.inventory = Bukkit.createInventory(this, 18, Component.text("Who may use this?"));
        }

        @Override
        public Inventory getInventory() {
            return inventory;
        }
    }

    static final Map<Integer, LockState> BUTTONS = Map.of(1, LockState.PRIVATE, 3, LockState.GUILD,
            5, LockState.FACTION, 7, LockState.PUBLIC);
    static final int CONFIRM = 13;
    private static final double REACH_SQUARED = 64;

    static final String CHANGED = "This lock has changed. Try again.";
    static final String RELEASE_FIRST = "Take it into your own keeping first.";
    static final String UNREADABLE = "This lock's record is unreadable. Use /thievery locks setowner to replace it.";
    static final String DIVERGED = "The halves of this chest have different owners. Use /thievery locks setowner first.";

    /** Opens the menu for whoever may change the lock, and tells everyone else why they may not. */
    public static void open(Player player, Target target) {
        if (LockGuard.guarded()) {
            say(player, ThieveryTexts.ERROR + LockGuard.STARTING);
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
            say(player, ThieveryTexts.ERROR
                    + (player.hasPermission(LockWriters.STAFF) ? DIVERGED : LockDenial.NOT_OWNER));
            return;
        }
        Role role = role(player, locks);
        if (role == null) {
            LockDenial.sendNotController(player, locks);
            return;
        }
        if (locks.getFirst().owner().id() == null) {
            say(player, ThieveryTexts.ERROR + UNREADABLE);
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
        boolean toGroup = state == LockState.GUILD || state == LockState.FACTION;
        if (role != Role.OWNER && locks.stream().allMatch(lock -> lock.communal() && lock.state() == state)) {
            return Choice.CURRENT;
        }
        if (role == Role.LEADER && toGroup) {
            return Choice.refused(RELEASE_FIRST);
        }
        LockOwner owner = role == Role.LEADER ? LockWriters.claimOwner(player) : locks.getFirst().owner();
        String group = LockAccess.groupFor(owner, state);
        if (toGroup && group == null) {
            return Choice.refused((role == Role.STAFF ? "Its owner has no " : "You have no ") + word(state) + ".");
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
            say(player, ThieveryTexts.ERROR + CHANGED);
            close(player, view);
            return;
        }
        Choice choice = choice(player, view.role, view.reading.locks(), state);
        if (choice.current()) {
            return;
        }
        if (choice.refusal() != null) {
            say(player, ThieveryTexts.ERROR + choice.refusal());
            return;
        }
        if (confirmed && !choice.result().equals(view.offered)) {
            // The player's guild or faction is another one than when they chose it.
            say(player, ThieveryTexts.ERROR + CHANGED);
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
            say(player, ThieveryTexts.WARN + "Staff override: lock owned by "
                    + LockOwnerNames.staffLabel(before.owner()) + " is now " + title(state) + ".");
            return;
        }
        announce(player, state);
        if (choice.result().communal()) {
            say(player, ThieveryTexts.INFO + "This now belongs to your " + word(state)
                    + ". Only its leader can take it back.");
        } else if (view.role == Role.LEADER) {
            say(player, ThieveryTexts.INFO + "You take this into your own keeping.");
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
        boolean toGroup = view.pending == LockState.GUILD || view.pending == LockState.FACTION;
        inventory.setItem(CONFIRM, item(Material.LIME_DYE, "Confirm: " + title(view.pending), NamedTextColor.GREEN,
                toGroup ? List.of(line("You hand this to the whole " + word(view.pending) + ".", NamedTextColor.GRAY),
                        line("Only its leader can take it back.", NamedTextColor.GRAY))
                        : List.of(line("The group gives this up.", NamedTextColor.GRAY),
                                line("Its members lose their say over it.", NamedTextColor.GRAY))));
    }

    private static ItemStack button(Player player, View view, LockState state) {
        Choice choice = choice(player, view.role, view.reading.locks(), state);
        List<Component> lore = new ArrayList<>();
        for (String text : explain(state)) {
            lore.add(line(text, NamedTextColor.GRAY));
        }
        lore.add(Component.empty());
        if (choice.current()) {
            lore.add(line("Current setting", NamedTextColor.GREEN));
        } else if (choice.refusal() != null) {
            lore.add(line(choice.refusal(), NamedTextColor.RED));
        } else {
            lore.add(line("Click to choose", NamedTextColor.YELLOW));
        }
        return item(switch (state) {
            case PRIVATE -> Material.TRIPWIRE_HOOK;
            case GUILD -> Material.BELL;
            case FACTION -> Material.WHITE_BANNER;
            case PUBLIC -> Material.OAK_DOOR;
        }, title(state), NamedTextColor.GOLD, lore);
    }

    private static List<String> explain(LockState state) {
        return switch (state) {
            case PRIVATE -> List.of("Only the owner can use or break it.");
            case GUILD, FACTION -> List.of("Belongs to the " + word(state) + ", not to one member.",
                    "Every member can use, sort and break it.", "It stays theirs when members leave or die.");
            case PUBLIC -> List.of("Anyone can use it. Outsiders can only", "carry off so much from stored goods.");
        };
    }

    private static ItemStack item(Material material, String name, NamedTextColor colour, List<Component> lore) {
        ItemStack item = new ItemStack(material);
        item.editMeta(meta -> {
            meta.displayName(line(name, colour));
            meta.lore(lore);
        });
        return item;
    }

    private static Component line(String text, NamedTextColor colour) {
        return Component.text(text, colour).decoration(TextDecoration.ITALIC, false);
    }

    private static String word(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    /** A setting as players read it: {@code Faction}. */
    public static String title(LockState state) {
        return state.name().charAt(0) + word(state).substring(1);
    }

    /** The title and sound a player gets for a new setting, and the faction lock's warning. */
    public static void announce(Player player, LockState state) {
        show(player, state);
        FactionLockTutorial.onLockState(player, state);
    }

    @SuppressWarnings("deprecation")
    private static void show(Player player, LockState state) {
        player.sendTitle(ThieveryTexts.msg(ThieveryTexts.ACCENT + "Lock State"),
                ThieveryTexts.msg(ThieveryTexts.WARN + title(state)), 5, 30, 10);
        player.playSound(player.getLocation(), Sound.BLOCK_IRON_TRAPDOOR_OPEN, 1.0f, 1.0f);
    }

    private static void say(Player player, String text) {
        player.sendMessage(ThieveryTexts.msg(text));
    }
}

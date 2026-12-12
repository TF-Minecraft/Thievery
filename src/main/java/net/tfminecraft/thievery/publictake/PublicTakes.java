package net.tfminecraft.thievery.publictake;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.door.ChestOwners;
import net.tfminecraft.thievery.door.ContainerData;
import net.tfminecraft.thievery.door.LockAccess;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockGuilds;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.player.GuildAccessCooldown;
import net.tfminecraft.thievery.utils.ThieveryTexts;

/**
 * The public-take allowance. Anyone may open an owned PUBLIC container, but only its owner, the owner's faction (or
 * guild, for an owner without a faction) and staff take freely. Everyone else shares one value allowance per owning
 * character over a rolling window, plus whatever they deposited with that owner themselves. An owner whose account
 * has been away longer than SimpleFactions' inactivity limit has no allowance.
 *
 * <p>Withdrawals go straight to the player. A cursor can only deposit, so rearranging
 * a stack in hand cannot quietly spend the shared allowance.
 */
public final class PublicTakes implements Listener {

    static final String CREDIT = "Having contributed to these stores, you may take a little more without drawing suspicion.";
    static final String LIMIT = "You have carried away as much as you dare for now. Come back in ";
    static final String NEVER = "Something so valuable would hardly go missing unnoticed.";
    static final String UNKNOWN = "You cannot quite judge its worth. Best leave it where it is.";
    static final String BLOCKED = "You cannot take from these stores.";
    static final String NO_DEPOSIT = "You cannot leave anything in these stores.";
    public static final String NO_BREAKING = "You cannot dismantle another's stores while they hold anything.";

    private static final long DAY = 24L * 60L * 60L * 1000L;
    // Container kinds whose deposits earn no credit: they feed machines, not stores.
    private static final Set<Material> NO_CREDIT = Set.of(Material.DROPPER, Material.DISPENSER, Material.HOPPER,
            Material.CRAFTER);
    // Inventories a deposit may go into: plain grids, where any slot takes any item.
    private static final Set<InventoryType> GRIDS = Set.of(InventoryType.CHEST, InventoryType.BARREL,
            InventoryType.SHULKER_BOX, InventoryType.DISPENSER, InventoryType.DROPPER, InventoryType.HOPPER);

    private static PublicTakes active = new PublicTakes(null, new PublicTakeLedger(), System::currentTimeMillis, null);

    /** Where a player stands towards an owner's PUBLIC containers. */
    enum Kind { FREE, OUTSIDER, BLOCKED }

    record Standing(Kind kind, UUID taker) {
        static final Standing FREE = new Standing(Kind.FREE, null);
        static final Standing BLOCKED = new Standing(Kind.BLOCKED, null);
    }

    // An outsider's open view: the container's own inventory, its owner (null when the halves disagree) and type.
    record Session(Inventory top, UUID owner, Material type) {}

    private final Path file;
    private final PublicTakeLedger ledger;
    private final LongSupplier clock;
    private final Logger log;
    private final Set<UUID> introduced = new java.util.HashSet<>();
    private final Map<UUID, Long> nextCreditHint = new HashMap<>();
    private final Map<UUID, Session> sessions = new HashMap<>();
    // The saved ledger could not be read: outsiders take nothing until it is fixed, so no spent allowance returns.
    private final boolean broken;

    PublicTakes(Path file, PublicTakeLedger ledger, LongSupplier clock, Logger log) {
        this(file, ledger, clock, log, false);
    }

    private PublicTakes(Path file, PublicTakeLedger ledger, LongSupplier clock, Logger log, boolean broken) {
        this.file = file;
        this.ledger = ledger;
        this.clock = clock;
        this.log = log;
        this.broken = broken;
    }

    public static PublicTakes get() {
        return active;
    }

    static void install(PublicTakes takes) {
        active = takes;
    }

    /**
     * Loads the ledger saved at {@code file} and makes it the active one. A broken file is left alone, nothing is
     * saved over it, and outsiders take nothing until it is fixed.
     */
    public static PublicTakes open(Path file, Logger log) {
        PublicTakes takes;
        try {
            takes = new PublicTakes(file, PublicTakeLedger.load(file), System::currentTimeMillis, log);
        } catch (IOException e) {
            log.log(Level.SEVERE, "Public takes: " + e.getMessage() + ". Outsiders take nothing from public"
                    + " containers until the file is fixed or removed and the server restarts.", e);
            takes = new PublicTakes(null, new PublicTakeLedger(), System::currentTimeMillis, log, true);
        }
        install(takes);
        return takes;
    }

    public PublicTakeLedger ledger() {
        return ledger;
    }

    /** Saves the ledger if it changed; failures are logged and retried at the next save. */
    public void save() {
        if (file == null) {
            return;
        }
        try {
            ledger.saveIfDirty(file);
        } catch (IOException e) {
            log.log(Level.WARNING, "Public takes: could not save " + file + ".", e);
        }
    }

    /** Resets the allowance of every character on this account; part of {@code /thievery resetcooldowns}. */
    public void resetAccount(UUID account) {
        for (UUID owner : ledger.owners()) {
            if (OwnerIdentity.info(owner).filter(info -> account.equals(info.ref().ownerId())).isPresent()) {
                ledger.resetPool(owner);
            }
        }
    }

    static long windowMillis() {
        return Cache.publicTakeWindowHours * 60L * 60L * 1000L;
    }

    /**
     * Called once an opening is allowed and any claim is made. When every owned half is PUBLIC and the player is not
     * staff, the view is watched until it closes; it is guarded while the player takes under the allowance.
     */
    public void watch(Player player, Inventory top, Material type, ContainerData... halves) {
        if (halves[0].isControlledBy(player)) {
            hint(player, "Container access: " + halves[0].getLockState().name().toLowerCase(java.util.Locale.ROOT));
        }
        if (!Cache.publicTakesEnabled) {
            return;
        }
        for (ContainerData half : halves) {
            if (half.isOwned() && half.getLockState() != LockState.PUBLIC) {
                return;
            }
        }
        ChestOwners owners = halves.length == 2 ? ChestOwners.of(halves[0], halves[1])
                : ChestOwners.of(halves[0].getOwner(), null);
        if (player.hasPermission("thievery.admin")) {
            return;
        }
        if (owners.diverged()) {
            // Legacy halves with two owners: nobody can say whose allowance a take uses, so nobody but staff takes,
            // not even the owner of one half from the other.
            sessions.put(player.getUniqueId(), new Session(top, null, type));
            return;
        }
        LockOwner owner = owners.owner();
        if (owner == null || !owner.isCharacter()) {
            return;
        }
        // Everyone else is watched, free takers too: each click asks again, so someone who leaves the owner's
        // faction while the view is open is limited from the next click on.
        Session session = new Session(top, owner.id(), type);
        sessions.put(player.getUniqueId(), session);
        if (plain(session) && standing(player, owner.id()).kind() == Kind.OUTSIDER
                && introduced.add(player.getUniqueId())) {
            say(player, ThieveryTexts.WARN + "These stores belong to another. Taking too much may draw attention.");
            say(player, ThieveryTexts.MUTED + "Use /storage for public chest and barrel controls.");
        }
    }

    private boolean plain(Session session) {
        return session.top().getType() == InventoryType.CHEST || session.top().getType() == InventoryType.BARREL;
    }

    public static void showControls(Player player) {
        say(player, ThieveryTexts.WARN + "Container locks " + ThieveryTexts.MUTED
                + "Sneak and left-click your container to cycle through Private (you), Guild (your guild), "
                + "Faction (your faction) and Public (anyone). New containers start public.");
        say(player, ThieveryTexts.WARN + "Public storage " + ThieveryTexts.MUTED
                + "Others can take your belongings. Outsiders share a limit across the same owner's stores. "
                + "Contributing goods can let you take more from that owner's public stores.");
        say(player, ThieveryTexts.WARN + "Public chests and barrels (/storage) "
                + ThieveryTexts.MUTED + "Left-click takes a stack, right takes half, Shift-right takes one. "
                + "Items go straight into your inventory. Hold items to place them, right-click to place one, "
                + "or Shift-click your stack to deposit it.");
    }

    /** Whether the player takes from this owner's PUBLIC containers under the allowance (or not at all). */
    Standing standing(Player player, UUID owner) {
        if (!Cache.publicTakesEnabled || LockAccess.isOwner(player, LockOwner.character(owner))
                || player.hasPermission("thievery.admin")) {
            return Standing.FREE;
        }
        Optional<UUID> taker = OwnerIdentity.currentCharacter(player);
        if (taker.isEmpty()) {
            return Standing.BLOCKED;
        }
        if (sameGroup(taker.get(), owner)) {
            // A faction-mate's earlier deposits came back into their own faction's hands.
            ledger.wipeCredit(owner, taker.get());
            return Standing.FREE;
        }
        if (abandoned(owner)) {
            ledger.wipeCredits(owner);
            return Standing.FREE;
        }
        return broken ? Standing.BLOCKED : new Standing(Kind.OUTSIDER, taker.get());
    }

    // The owner's faction, or their guild when it has no faction; nobody shares a group with an owner who has none.
    private static boolean sameGroup(UUID taker, UUID owner) {
        LockGuilds guilds = LockGuildBridge.get();
        if (!guilds.ready()) {
            return false;
        }
        Optional<LockGuilds.GuildInfo> ownerGuild = guilds.lockGuild(owner);
        Optional<LockGuilds.GuildInfo> takerGuild = guilds.lockGuild(taker);
        if (ownerGuild.isEmpty() || takerGuild.isEmpty()) {
            return false;
        }
        String faction = ownerGuild.get().factionId();
        return faction != null ? faction.equals(takerGuild.get().factionId())
                : ownerGuild.get().incarnation().equals(takerGuild.get().incarnation());
    }

    /**
     * Whether the owner's whole account has been offline at least SimpleFactions' inactivity limit. Anything unknown
     * (no character record, never seen, no SimpleFactions answer) keeps the allowance.
     */
    boolean abandoned(UUID owner) {
        Optional<UUID> account = OwnerIdentity.info(owner).map(info -> info.ref().ownerId());
        if (account.isEmpty()) {
            return false;
        }
        OfflinePlayer player = Bukkit.getOfflinePlayer(account.get());
        long lastSeen = player.getLastSeen();
        if (player.isOnline() || lastSeen <= 0) {
            return false;
        }
        long days = Math.max(0, clock.getAsLong() - lastSeen) / DAY;
        return LockGuildBridge.get().accountInactive((int) Math.min(Integer.MAX_VALUE, days));
    }

    /** Whether breaking this owned PUBLIC container would carry off stores past the allowance. */
    public boolean blocksBreak(Player player, Inventory inventory, ContainerData... halves) {
        if (!Cache.publicTakesEnabled || inventory.isEmpty()) {
            return false;
        }
        for (ContainerData half : halves) {
            LockOwner owner = half.getOwner();
            if (owner != null && owner.isCharacter() && half.getLockState() == LockState.PUBLIC
                    && standing(player, owner.id()).kind() != Kind.FREE) {
                return true;
            }
        }
        return false;
    }

    /** Whether a hopper minecart may pull from this container: never from an owned one while the allowance is on. */
    public static boolean minecartMayPullFromOwned() {
        return !Cache.publicTakesEnabled;
    }

    // Late, so a plugin that already refused the click keeps it refused: nothing moves then.
    @EventHandler(priority = EventPriority.HIGHEST)
    public void onClick(InventoryClickEvent event) {
        Session session = session(event.getWhoClicked(), event.getView().getTopInventory());
        if (session == null || event.isCancelled()) {
            return;
        }
        Player player = (Player) event.getWhoClicked();
        Standing standing = session.owner() == null ? Standing.BLOCKED : standing(player, session.owner());
        if (standing.kind() == Kind.FREE) {
            // They joined the owner's faction, or the owner went inactive, since they opened it.
            return;
        }
        ClickType click = event.getClick();
        int raw = event.getRawSlot();
        boolean bottom = raw >= session.top().getSize();
        boolean quick = click == ClickType.SHIFT_LEFT || click == ClickType.SHIFT_RIGHT;
        // A double-click in the player's inventory can also collect from the container.
        if (bottom && !quick && click != ClickType.DOUBLE_CLICK && click != ClickType.UNKNOWN
                && event.getAction() != org.bukkit.event.inventory.InventoryAction.COLLECT_TO_CURSOR) return;
        event.setCancelled(true);
        if (raw < 0) return;
        if (bottom) {
            if (quick && event.getClickedInventory() != null) {
                deposit(player, session, standing, event.getClickedInventory(), event.getSlot());
            }
            return;
        }
        if (!plain(session)) {
            if (click == ClickType.LEFT || click == ClickType.SHIFT_LEFT) {
                take(player, session, standing, raw, ClickType.LEFT);
            }
            return;
        }
        if (quick) {
            take(player, session, standing, raw, click);
        } else if (click == ClickType.LEFT || click == ClickType.RIGHT) {
            ItemStack cursor = event.getCursor();
            if (empty(cursor)) take(player, session, standing, raw, click);
            else place(event, player, session, standing, cursor, raw);
        }
    }

    private static boolean empty(ItemStack stack) {
        return stack == null || stack.getType().isAir();
    }

    private void place(InventoryClickEvent event, Player player, Session session, Standing standing,
                       ItemStack cursor, int slot) {
        if (standing.kind() == Kind.BLOCKED) {
            say(player, ThieveryTexts.ERROR + NO_DEPOSIT);
            return;
        }
        ItemStack existing = session.top().getItem(slot);
        int count = empty(existing) ? 0 : existing.getAmount();
        int capacity = Math.min(cursor.getMaxStackSize(), session.top().getMaxStackSize()) - count;
        if (capacity <= 0 || count > 0 && !cursor.isSimilar(existing)) {
            hint(player, "Choose an empty slot or a matching stack with room.");
            return;
        }
        int moved = event.getClick() == ClickType.RIGHT ? 1 : Math.min(capacity, cursor.getAmount());
        double unit = PublicTakeValue.unit(cursor);
        ItemStack placed = cursor.clone();
        placed.setAmount(count + moved);
        ItemStack rest = cursor.clone();
        rest.setAmount(cursor.getAmount() - moved);
        session.top().setItem(slot, placed);
        event.getView().setCursor(rest.getAmount() == 0 ? null : rest);
        credit(player, session, standing, unit, moved);
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onDrag(InventoryDragEvent event) {
        Session session = session(event.getWhoClicked(), event.getView().getTopInventory());
        if (session == null) return;
        Player player = (Player) event.getWhoClicked();
        Standing standing = session.owner() == null ? Standing.BLOCKED : standing(player, session.owner());
        if (standing.kind() == Kind.FREE) return;
        int size = session.top().getSize();
        if (event.getRawSlots().stream().allMatch(slot -> slot >= size)) return;
        if (standing.kind() == Kind.BLOCKED || !plain(session)
                || event.getRawSlots().stream().anyMatch(slot -> slot >= size)) {
            event.setCancelled(true);
            hint(player, "Drag within one inventory at a time.");
        }
    }

    // Owners move items natively. Observe the result without cancelling or replaying a transfer.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnerClick(InventoryClickEvent event) {
        Inventory top = event.getView().getTopInventory();
        Session session = session(event.getWhoClicked(), top);
        if (session == null || !plain(session)) return;
        Player player = (Player) event.getWhoClicked();
        if (event.getRawSlot() >= top.getSize()) {
            if (event.isShiftClick()) observeDeposit(player, session, event.getCurrentItem());
            return;
        }
        switch (event.getAction()) {
            case PLACE_ALL, PLACE_SOME, PLACE_ONE, SWAP_WITH_CURSOR ->
                    observeDeposit(player, session, event.getCursor());
            case HOTBAR_SWAP, HOTBAR_MOVE_AND_READD -> observeDeposit(player, session,
                    event.getHotbarButton() < 0 ? player.getInventory().getItemInOffHand()
                            : player.getInventory().getItem(event.getHotbarButton()));
            default -> { }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOwnerDrag(InventoryDragEvent event) {
        Inventory top = event.getView().getTopInventory();
        Session session = session(event.getWhoClicked(), top);
        if (session != null && plain(session) && event.getRawSlots().stream().anyMatch(slot -> slot < top.getSize())) {
            observeDeposit((Player) event.getWhoClicked(), session, event.getOldCursor());
        }
    }

    private void observeDeposit(Player player, Session session, ItemStack item) {
        UUID owner = session.owner();
        if (owner == null || !LockAccess.isOwner(player, LockOwner.character(owner)) || empty(item)) return;
        NamespacedKey key = NamespacedKey.fromString("thievery:public_warning_" + owner);
        long now = clock.getAsLong();
        long last = player.getPersistentDataContainer().getOrDefault(key, PersistentDataType.LONG, 0L);
        if (last != 0 && now - last < DAY) return;
        ItemStack sample = item.clone();
        int before = count(session.top(), sample);
        Bukkit.getScheduler().runTask(Thievery.getInstance(), () -> {
            if (!player.isOnline() || !LockAccess.isOwner(player, LockOwner.character(owner))
                    || count(session.top(), sample) <= before) return;
            var data = player.getPersistentDataContainer();
            if (data.getOrDefault(key, PersistentDataType.LONG, 0L) != last) return;
            data.set(key, PersistentDataType.LONG, now);
            say(player, ThieveryTexts.WARN + "You leave your belongings within easy reach of passing hands."
                    + " Perhaps it would be wise to secure them.");
            if (last == 0) say(player, ThieveryTexts.MUTED
                    + "Sneak and left-click your container to change its lock. Use /storage for more information.");
        });
    }

    private static int count(Inventory top, ItemStack sample) {
        int total = 0;
        for (ItemStack stack : top.getStorageContents()) {
            if (stack != null && sample.isSimilar(stack)) total += stack.getAmount();
        }
        return total;
    }

    // Paper computes the new cursor before the drag and applies the slot writes after the event.
    // Only a successful, container-only distribution may earn credit.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void afterDrag(InventoryDragEvent event) {
        Session session = session(event.getWhoClicked(), event.getView().getTopInventory());
        if (session == null || session.owner() == null || !plain(session)
                || event.getRawSlots().stream().anyMatch(slot -> slot >= session.top().getSize())) return;
        Player player = (Player) event.getWhoClicked();
        Standing standing = standing(player, session.owner());
        if (standing.kind() != Kind.OUTSIDER) return;
        ItemStack old = event.getOldCursor();
        int moved = old.getAmount() - (empty(event.getCursor()) ? 0 : event.getCursor().getAmount());
        if (moved > 0) credit(player, session, standing, PublicTakeValue.unit(old), moved);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        sessions.remove(event.getPlayer().getUniqueId());
        introduced.remove(event.getPlayer().getUniqueId());
        nextCreditHint.remove(event.getPlayer().getUniqueId());
    }

    private Session session(HumanEntity who, Inventory top) {
        Session session = sessions.get(who.getUniqueId());
        // Inventory wrappers compare by the container behind them.
        return session != null && session.top().equals(top) && who instanceof Player ? session : null;
    }

    private void take(Player player, Session session, Standing standing, int slot, ClickType click) {
        ItemStack stack = session.top().getItem(slot);
        if (stack == null || stack.getType().isAir()) {
            return;
        }
        if (standing.kind() == Kind.BLOCKED) {
            say(player, ThieveryTexts.ERROR + BLOCKED);
            return;
        }
        double unit = PublicTakeValue.unit(stack);
        if (unit < 0) {
            say(player, ThieveryTexts.ERROR + UNKNOWN);
            return;
        }
        long now = clock.getAsLong();
        double allowance = Cache.publicTakeAllowance;
        double available = ledger.available(session.owner(), standing.taker(), allowance, windowMillis(), now);
        int amount = stack.getAmount();
        int requested = switch (click) {
            case RIGHT -> (amount + 1) / 2;
            case SHIFT_RIGHT -> 1;
            default -> amount;
        };
        int allowed = unit <= 0 ? requested
                : (int) Math.min(requested, Math.floor(available / unit + PublicTakeLedger.EPSILON));
        if (allowed <= 0) {
            refuse(player, session.owner(), standing.taker(), unit, now);
            return;
        }
        ItemStack moving = stack.clone();
        moving.setAmount(allowed);
        int left = player.getInventory().addItem(moving).values().stream().mapToInt(ItemStack::getAmount).sum();
        int moved = allowed - left;
        if (moved <= 0) {
            hint(player, "Your inventory is full.");
            return;
        }
        ledger.take(session.owner(), standing.taker(), unit * moved, now);
        ItemStack rest = stack.clone();
        rest.setAmount(amount - moved);
        session.top().setItem(slot, amount == moved ? null : rest);
        if (moved < requested) hint(player, "Took " + moved + " of " + requested
                + (left > 0 ? " (inventory full)." : " (withdrawal limit)."));
        if (allowed < requested && left == 0) {
            refuse(player, session.owner(), standing.taker(), unit, now);
        }
    }

    private void refuse(Player player, UUID owner, UUID taker, double unit, long now) {
        long wait = ledger.waitFor(owner, taker, unit, Cache.publicTakeAllowance, windowMillis(), now);
        if (wait < 0) {
            say(player, ThieveryTexts.WARN + NEVER);
            return;
        }
        // Rounded up, so the wait never reads as zero minutes.
        say(player, ThieveryTexts.WARN + LIMIT + GuildAccessCooldown.formatRemaining(wait + 59_999L) + ".");
    }

    private void deposit(Player player, Session session, Standing standing, Inventory from, int slot) {
        ItemStack stack = from.getItem(slot);
        if (empty(stack)) return;
        if (!GRIDS.contains(session.top().getType())) {
            hint(player, "This container cannot accept deposits.");
            return;
        }
        if (standing.kind() == Kind.BLOCKED) {
            // Nothing could be credited back, so nothing goes in.
            say(player, ThieveryTexts.ERROR + NO_DEPOSIT);
            return;
        }
        int amount = stack.getAmount();
        double unit = PublicTakeValue.unit(stack);
        int left = session.top().addItem(stack.clone()).values().stream().mapToInt(ItemStack::getAmount).sum();
        int moved = amount - left;
        if (moved <= 0) {
            hint(player, "This container is full.");
            return;
        }
        ItemStack rest = stack.clone();
        rest.setAmount(left);
        from.setItem(slot, left == 0 ? null : rest);
        credit(player, session, standing, unit, moved);
        if (left > 0) hint(player, "Deposited " + moved + " of " + amount + " (container full).");
    }

    private void credit(Player player, Session session, Standing standing, double unit, int moved) {
        // Only outsiders get here: free viewers click natively and blocked ones never deposit.
        if (!Cache.publicTakeCredit || NO_CREDIT.contains(session.type())) {
            return;
        }
        if (unit > 0) {
            ledger.deposit(session.owner(), standing.taker(), unit * moved);
            long now = clock.getAsLong();
            if (now >= nextCreditHint.getOrDefault(player.getUniqueId(), Long.MIN_VALUE)) {
                nextCreditHint.put(player.getUniqueId(), now + 5000);
                hint(player, CREDIT);
            }
        }
    }

    private static void hint(Player player, String text) {
        player.sendActionBar(net.kyori.adventure.text.Component.text(text));
    }

    private static void say(Player player, String text) {
        player.sendMessage(ThieveryTexts.msg(text));
    }

    /** Test hook: the open sessions. */
    Map<UUID, Session> sessions() {
        return sessions;
    }
}

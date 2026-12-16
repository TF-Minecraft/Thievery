package net.tfminecraft.thievery.publictake;

import static net.tfminecraft.thievery.testsupport.FactionFixture.co;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.NamespacedKey;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import net.tfminecraft.thievery.cache.Cache;
import net.tfminecraft.thievery.door.ContainerData;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.testsupport.FactionFixture;
import net.tfminecraft.thievery.testsupport.Said;

class PublicTakesTest {
    static final long DAY = 24L * 60 * 60 * 1000;
    @TempDir Path temp;
    FactionFixture identity;
    MockedStatic<Bukkit> bukkit;
    MockedStatic<PublicTakeValue> values;
    OfflinePlayer ownerAccount;
    final long[] now = { 400 * DAY };
    PublicTakeLedger ledger;
    PublicTakes takes;
    Logger log;
    Player thief;
    PlayerInventory pockets;
    UUID owner = UUID.randomUUID();
    UUID thiefChar;
    Inventory top;
    final Map<Integer, ItemStack> chest = new HashMap<>();
    final Map<Integer, ItemStack> held = new HashMap<>();
    int pocketRoom = Integer.MAX_VALUE;
    int chestRoom = Integer.MAX_VALUE;
    boolean savedEnabled, savedCredit;
    double savedAllowance;
    int savedWindow;

    @BeforeEach
    void setUp() {
        savedEnabled = Cache.publicTakesEnabled;
        savedCredit = Cache.publicTakeCredit;
        savedAllowance = Cache.publicTakeAllowance;
        savedWindow = Cache.publicTakeWindowHours;
        Cache.publicTakesEnabled = true;
        Cache.publicTakeCredit = true;
        Cache.publicTakeAllowance = 90;
        Cache.publicTakeWindowHours = 24;
        identity = new FactionFixture();
        bukkit = mockStatic(Bukkit.class);
        ownerAccount = mock(OfflinePlayer.class);
        when(ownerAccount.getLastSeen()).thenReturn(now[0] - DAY);
        bukkit.when(() -> Bukkit.getOfflinePlayer(owner)).thenReturn(ownerAccount);
        values = mockStatic(PublicTakeValue.class);
        values.when(() -> PublicTakeValue.unit(any())).thenAnswer(call -> {
            ItemStack item = call.getArgument(0);
            return switch (item.getType()) {
                case DIAMOND -> 10.0;
                case NETHERITE_BLOCK -> 100.0;
                case PAPER -> 0.0;
                case BEDROCK -> PublicTakeValue.UNKNOWN;
                default -> 1.0;
            };
        });
        ledger = new PublicTakeLedger();
        log = mock(Logger.class);
        takes = new PublicTakes(temp.resolve("public-takes.json"), ledger, () -> now[0], log);
        thief = mock(Player.class);
        thiefChar = UUID.randomUUID();
        when(thief.getUniqueId()).thenReturn(thiefChar);
        pockets = mock(PlayerInventory.class);
        when(thief.getInventory()).thenReturn(pockets);
        when(pockets.addItem(any(ItemStack[].class))).thenAnswer(call -> fit(call.getArgument(0), true));
        when(pockets.getItem(anyInt())).thenAnswer(call -> held.get((int) call.getArgument(0)));
        doAnswer(call -> held.put(call.getArgument(0), call.getArgument(1))).when(pockets).setItem(anyInt(), any());
        top = mock(Inventory.class);
        when(top.getSize()).thenReturn(27);
        when(top.getType()).thenReturn(InventoryType.CHEST);
        when(top.getItem(anyInt())).thenAnswer(call -> chest.get((int) call.getArgument(0)));
        doAnswer(call -> chest.put(call.getArgument(0), call.getArgument(1))).when(top).setItem(anyInt(), any());
        when(top.addItem(any(ItemStack[].class))).thenAnswer(call -> fit(call.getArgument(0), false));
    }

    @AfterEach
    void tearDown() {
        values.close();
        bukkit.close();
        identity.close();
        Cache.publicTakesEnabled = savedEnabled;
        Cache.publicTakeCredit = savedCredit;
        Cache.publicTakeAllowance = savedAllowance;
        Cache.publicTakeWindowHours = savedWindow;
        PublicTakes.install(new PublicTakes(null, new PublicTakeLedger(), System::currentTimeMillis, null));
    }

    // Fits up to the room left, returning what did not fit like Inventory.addItem.
    private HashMap<Integer, ItemStack> fit(ItemStack item, boolean intoPockets) {
        int room = intoPockets ? pocketRoom : chestRoom;
        int fits = Math.min(room, item.getAmount());
        if (intoPockets) pocketRoom -= fits; else chestRoom -= fits;
        HashMap<Integer, ItemStack> left = new HashMap<>();
        if (fits < item.getAmount()) {
            left.put(0, stack(item.getType(), item.getAmount() - fits));
        }
        return left;
    }

    /** A stack whose amount can change, as far as these rules look at it. */
    static ItemStack stack(Material type, int amount) {
        ItemStack item = mock(ItemStack.class);
        int[] count = { amount };
        when(item.getType()).thenAnswer(call -> count[0] == 0 ? Material.AIR : type);
        when(item.getAmount()).thenAnswer(call -> count[0]);
        doAnswer(call -> count[0] = call.getArgument(0)).when(item).setAmount(anyInt());
        when(item.clone()).thenAnswer(call -> stack(type, count[0]));
        return item;
    }

    ContainerData publicChest(UUID ownerId) {
        ContainerData data = new ContainerData(new Location(null, 0, 64, 0), ownerId == null ? null : co(ownerId));
        data.setLockState(LockState.PUBLIC);
        return data;
    }

    InventoryClickEvent click(ClickType type, int raw, Inventory clicked, int slot) {
        InventoryClickEvent event = mock(InventoryClickEvent.class);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        when(event.getView()).thenReturn(view);
        when(event.getWhoClicked()).thenReturn(thief);
        when(event.getClick()).thenReturn(type);
        when(event.getRawSlot()).thenReturn(raw);
        when(event.getClickedInventory()).thenReturn(clicked);
        when(event.getSlot()).thenReturn(slot);
        return event;
    }

    InventoryClickEvent takeClick(int slot) {
        return click(ClickType.SHIFT_LEFT, slot, top, slot);
    }

    InventoryClickEvent depositClick(int slot) {
        return click(ClickType.SHIFT_LEFT, 27 + slot, pockets, slot);
    }

    void open() {
        takes.watch(thief, top, Material.CHEST, publicChest(owner));
        assertTrue(takes.sessions().containsKey(thiefChar), "an outsider's view is guarded");
    }

    @Test
    void theOwnerTheirFactionAndStaffTakeFreelyAndEveryoneElseUnderTheAllowance() {
        assertEquals(PublicTakes.Kind.OUTSIDER, takes.standing(thief, owner).kind());
        assertEquals(thiefChar, takes.standing(thief, owner).taker());
        // Faction-mates in another guild.
        identity.guilds.member(owner, "a", "realm").member(thiefChar, "b", "realm");
        ledger.deposit(owner, thiefChar, 5);
        assertEquals(PublicTakes.Standing.FREE, takes.standing(thief, owner));
        assertEquals(0, ledger.credit(owner, thiefChar), "credit goes once they are exempt");
        identity.guilds.member(thiefChar, "b", "elsewhere");
        assertEquals(PublicTakes.Kind.OUTSIDER, takes.standing(thief, owner).kind());
        // An owner without a faction: their guild counts.
        identity.guilds.member(owner, "a", null).member(thiefChar, "a", "elsewhere");
        assertEquals(PublicTakes.Kind.FREE, takes.standing(thief, owner).kind());
        identity.guilds.member(thiefChar, "c", null);
        assertEquals(PublicTakes.Kind.OUTSIDER, takes.standing(thief, owner).kind());
        identity.guilds.leave(thiefChar);
        assertEquals(PublicTakes.Kind.OUTSIDER, takes.standing(thief, owner).kind());
        identity.guilds.member(thiefChar, "a", null).leave(owner);
        assertEquals(PublicTakes.Kind.OUTSIDER, takes.standing(thief, owner).kind(), "an owner alone shares nothing");
        identity.guilds.member(owner, "a", null);
        identity.guilds.ready = false;
        assertEquals(PublicTakes.Kind.OUTSIDER, takes.standing(thief, owner).kind(), "unknown membership is limited");
        identity.guilds.ready = true;
        // The owner, staff, no character, and the allowance switched off.
        assertEquals(PublicTakes.Kind.FREE, takes.standing(thief, thiefChar).kind());
        when(thief.hasPermission("thievery.admin")).thenReturn(true);
        assertEquals(PublicTakes.Kind.FREE, takes.standing(thief, owner).kind());
        when(thief.hasPermission("thievery.admin")).thenReturn(false);
        identity.plays(thief, null);
        assertEquals(PublicTakes.Standing.BLOCKED, takes.standing(thief, owner));
        Cache.publicTakesEnabled = false;
        assertEquals(PublicTakes.Kind.FREE, takes.standing(thief, owner).kind());
    }

    @Test
    void anOwnerWhoseAccountIsAwayPastTheInactivityLimitHasNoAllowance() {
        ledger.deposit(owner, thiefChar, 5);
        assertFalse(takes.abandoned(owner));
        when(ownerAccount.getLastSeen()).thenReturn(now[0] - 27 * DAY - 1);
        assertFalse(takes.abandoned(owner), "27 whole days");
        when(ownerAccount.getLastSeen()).thenReturn(now[0] - 28 * DAY);
        assertTrue(takes.abandoned(owner));
        assertEquals(PublicTakes.Kind.FREE, takes.standing(thief, owner).kind());
        assertEquals(0, ledger.credit(owner, thiefChar), "credit with an abandoned owner is gone");
        when(ownerAccount.isOnline()).thenReturn(true);
        assertFalse(takes.abandoned(owner));
        when(ownerAccount.isOnline()).thenReturn(false);
        when(ownerAccount.getLastSeen()).thenReturn(0L);
        assertFalse(takes.abandoned(owner), "never seen is unknown");
        when(ownerAccount.getLastSeen()).thenReturn(now[0] + DAY);
        assertFalse(takes.abandoned(owner), "a clock behind the record counts as just seen");
        when(ownerAccount.getLastSeen()).thenReturn(1L);
        now[0] = Long.MAX_VALUE;
        assertTrue(takes.abandoned(owner), "days are capped, not overflowed");
        identity.identity().when(() -> OwnerIdentity.info(owner)).thenReturn(Optional.empty());
        assertFalse(takes.abandoned(owner), "no character record");
    }

    @Test
    void everyoneButStaffIsWatchedOnFullyPublicCharacterOwnedContainers() {
        Cache.publicTakesEnabled = false;
        takes.watch(thief, top, Material.CHEST, publicChest(owner));
        Cache.publicTakesEnabled = true;
        ContainerData locked = publicChest(owner);
        locked.setLockState(LockState.GUILD);
        takes.watch(thief, top, Material.CHEST, locked);
        takes.watch(thief, top, Material.CHEST, publicChest(null));
        ContainerData server = publicChest(owner);
        server.setOwner(LockOwner.server());
        takes.watch(thief, top, Material.CHEST, server);
        when(thief.hasPermission("thievery.admin")).thenReturn(true);
        takes.watch(thief, top, Material.CHEST, publicChest(owner));
        when(thief.hasPermission("thievery.admin")).thenReturn(false);
        assertTrue(takes.sessions().isEmpty());
        takes.watch(thief, top, Material.CHEST, publicChest(null), publicChest(owner));
        assertEquals(owner, takes.sessions().get(thiefChar).owner());
        takes.watch(thief, top, Material.CHEST, publicChest(thiefChar));
        assertEquals(thiefChar, takes.sessions().get(thiefChar).owner(), "even the owner is watched");
    }

    @Test
    void aFreeTakerWhoLeavesTheFactionMidViewIsLimitedFromTheNextClick() {
        identity.guilds.member(owner, "a", "realm").member(thiefChar, "b", "realm");
        takes.watch(thief, top, Material.CHEST, publicChest(owner));
        chest.put(0, stack(Material.DIAMOND, 20));
        InventoryClickEvent native1 = takeClick(0);
        takes.onClick(native1);
        verify(native1, never()).setCancelled(true);
        identity.guilds.member(thiefChar, "b", "elsewhere");
        InventoryClickEvent limited = takeClick(0);
        takes.onClick(limited);
        verify(limited).setCancelled(true);
        assertEquals(11, chest.get(0).getAmount());
    }

    @Test
    void aClickAnotherPluginRefusedMovesNothing() {
        open();
        chest.put(0, stack(Material.DIAMOND, 2));
        InventoryClickEvent refused = takeClick(0);
        when(refused.isCancelled()).thenReturn(true);
        takes.onClick(refused);
        assertEquals(2, chest.get(0).getAmount());
        assertEquals(0, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
    }

    @Test
    void halvesWithTwoOwnersLetOutsidersTakeNothing() {
        UUID second = UUID.randomUUID();
        takes.watch(thief, top, Material.CHEST, publicChest(owner), publicChest(second));
        assertNull(takes.sessions().get(thiefChar).owner());
        chest.put(0, stack(Material.STONE, 1));
        InventoryClickEvent take = takeClick(0);
        takes.onClick(take);
        verify(take).setCancelled(true);
        Said.once(thief, "You can't take from these stores.");
        assertNotNull(chest.get(0));
        // Nothing goes in either: no credit could ever come back out.
        held.put(3, stack(Material.DIAMOND, 2));
        takes.onClick(depositClick(3));
        assertEquals(2, held.get(3).getAmount());
        Said.once(thief, "You can't leave anything in these stores.");
        InventoryDragEvent drag = drag();
        takes.onDrag(drag);
        verify(drag).setCancelled(true);
        takes.sessions().clear();
        takes.watch(thief, top, Material.CHEST, publicChest(thiefChar), publicChest(second));
        assertNull(takes.sessions().get(thiefChar).owner(), "owning one half gives nothing of the other");
        takes.sessions().clear();
        when(thief.hasPermission("thievery.admin")).thenReturn(true);
        takes.watch(thief, top, Material.CHEST, publicChest(owner), publicChest(second));
        assertTrue(takes.sessions().isEmpty(), "staff are not limited");
    }

    @Test
    void takesMoveWhatTheAllowanceAndPocketsAllowAndSayWhenToComeBack() {
        open();
        chest.put(0, stack(Material.DIAMOND, 16));
        takes.onClick(takeClick(0));
        assertEquals(7, chest.get(0).getAmount(), "9 diamonds at 10 fill the 90");
        assertEquals(90, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
        Said.once(thief, "You have carried away as much as you dare for now. Come back in 1 day(s), 0 hour(s), and 1 minute(s).");
        takes.onClick(takeClick(0));
        assertEquals(7, chest.get(0).getAmount());
        Said.times(2, thief, "You have carried away as much as you dare for now. Come back in");
        // Worth-nothing items move freely; unknown ones never; a single item past the allowance never fits.
        chest.put(1, stack(Material.PAPER, 64));
        takes.onClick(takeClick(1));
        assertNull(chest.get(1));
        chest.put(2, stack(Material.BEDROCK, 1));
        takes.onClick(takeClick(2));
        Said.once(thief, "You can't quite judge its worth");
        chest.put(3, stack(Material.NETHERITE_BLOCK, 1));
        takes.onClick(takeClick(3));
        Said.once(thief, "Something so valuable would hardly go missing unnoticed");
        takes.onClick(takeClick(4));
        assertEquals(90, ledger.used(owner, PublicTakes.windowMillis(), now[0]), "an empty slot moves nothing");
    }

    @Test
    void fullPocketsMoveNothingAndPartlyFullOnesChargeOnlyWhatMoved() {
        open();
        chest.put(0, stack(Material.STONE, 10));
        pocketRoom = 0;
        takes.onClick(takeClick(0));
        assertEquals(10, chest.get(0).getAmount());
        assertEquals(0, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
        pocketRoom = 4;
        takes.onClick(takeClick(0));
        assertEquals(6, chest.get(0).getAmount());
        assertEquals(4, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
        // The allowance cut it short, but the pockets did too: no limit message.
        Cache.publicTakeAllowance = 6;
        pocketRoom = 1;
        takes.onClick(takeClick(0));
        assertEquals(5, chest.get(0).getAmount());
        Said.times(0, thief, "You have carried away as much as you dare for now. Come back in");
    }

    @Test
    void publicWarningsFollowSuccessfulNativeOwnerDepositsOnly() {
        var scheduler = mock(BukkitScheduler.class);
        bukkit.when(Bukkit::getScheduler).thenReturn(scheduler);
        var tasks = new java.util.ArrayList<Runnable>();
        doAnswer(call -> { tasks.add(call.getArgument(1)); return null; })
                .when(scheduler).runTask(any(), any(Runnable.class));
        var data = mock(PersistentDataContainer.class);
        when(thief.getPersistentDataContainer()).thenReturn(data);
        var key = NamespacedKey.fromString("thievery:public_warning_" + thiefChar);
        when(data.getOrDefault(key, PersistentDataType.LONG, 0L)).thenReturn(0L);
        var click = depositClick(0);
        var drag = drag();
        takes.onOwnerClick(click);
        takes.onOwnerDrag(drag);
        open();
        when(click.isShiftClick()).thenReturn(true);
        takes.onOwnerClick(click);
        takes.sessions().put(thiefChar, new PublicTakes.Session(top, null, Material.CHEST));
        takes.onOwnerClick(click);
        takes.watch(thief, top, Material.CHEST, publicChest(thiefChar));
        takes.onOwnerClick(click);
        when(top.getType()).thenReturn(InventoryType.HOPPER);
        takes.onOwnerClick(click);
        takes.onOwnerDrag(drag);
        when(top.getType()).thenReturn(InventoryType.CHEST);
        when(drag.getRawSlots()).thenReturn(java.util.Set.of(28));
        takes.onOwnerDrag(drag);
        takes.onOwnerClick(depositClick(1));
        var hotbar = takeClick(0);
        when(hotbar.getAction()).thenReturn(InventoryAction.PICKUP_ALL);
        takes.onOwnerClick(hotbar);
        when(hotbar.getAction()).thenReturn(InventoryAction.HOTBAR_SWAP);
        when(hotbar.getHotbarButton()).thenReturn(-1, 0);
        takes.onOwnerClick(hotbar);
        takes.onOwnerClick(hotbar);
        assertTrue(tasks.isEmpty());

        ItemStack item = stack(Material.DIAMOND, 3);
        when(item.clone()).thenReturn(item);
        when(item.isSimilar(item)).thenReturn(true);
        when(click.getCurrentItem()).thenReturn(item);
        ItemStack other = stack(Material.STONE, 1);
        when(top.getStorageContents()).thenReturn(new ItemStack[] {null, other});
        takes.onOwnerClick(click);
        Runnable check = tasks.getFirst();
        check.run(); // disconnected
        when(thief.isOnline()).thenReturn(true);
        identity.plays(thief, owner);
        check.run();
        identity.plays(thief, thiefChar);
        check.run(); // no room
        verify(data, never()).set(any(), any(), any());
        when(top.getStorageContents()).thenReturn(new ItemStack[] {item});
        check.run();
        verify(data).set(key, PersistentDataType.LONG, now[0]);
        when(data.getOrDefault(key, PersistentDataType.LONG, 0L)).thenReturn(now[0]);
        check.run(); // two callbacks on one tick
        takes.onOwnerClick(click);
        assertEquals(1, tasks.size());
        now[0] += DAY;
        when(top.getStorageContents()).thenReturn(new ItemStack[0]);
        when(drag.getRawSlots()).thenReturn(java.util.Set.of(0));
        when(drag.getOldCursor()).thenReturn(item);
        takes.onOwnerDrag(drag);
        when(hotbar.getAction()).thenReturn(InventoryAction.PLACE_ONE);
        when(hotbar.getCursor()).thenReturn(item);
        takes.onOwnerClick(hotbar);
        assertEquals(3, tasks.size());
        when(top.getStorageContents()).thenReturn(new ItemStack[] {item});
        tasks.get(1).run();
        Said.times(2, thief, "passing hands");
        Said.once(thief, "Sneak and left-click");
    }

    @Test
    void depositsEarnCreditForWhatTheContainerAccepted() {
        open();
        held.put(8, stack(Material.AIR, 1));
        chest.put(8, stack(Material.AIR, 1));
        takes.onClick(depositClick(8));
        takes.onClick(takeClick(8));
        assertEquals(0, ledger.credit(owner, thiefChar), "air moves nothing either way");
        held.put(5, stack(Material.DIAMOND, 7));
        chestRoom = 5;
        takes.onClick(depositClick(5));
        assertEquals(2, held.get(5).getAmount(), "two did not fit");
        assertEquals(50, ledger.credit(owner, thiefChar));
        // The credit then pays for a take before the pool.
        chest.put(0, stack(Material.DIAMOND, 14));
        takes.onClick(takeClick(0));
        assertEquals(0, chest.get(0) == null ? 0 : chest.get(0).getAmount(), "50 credit + 90 pool = 14 diamonds");
        assertEquals(90, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
        // Nothing accepted, nothing in the slot, or a worthless item: no credit.
        chestRoom = 0;
        takes.onClick(depositClick(5));
        assertEquals(2, held.get(5).getAmount());
        takes.onClick(depositClick(6));
        chestRoom = 64;
        held.put(7, stack(Material.PAPER, 3));
        takes.onClick(depositClick(7));
        assertEquals(0, ledger.credit(owner, thiefChar));
        assertNull(held.get(7));
        takes.onClick(depositClick(5));
        Said.once(thief, "Having contributed to these stores");
        now[0] += 5000;
        held.put(6, stack(Material.DIAMOND, 1));
        takes.onClick(depositClick(6));
        Said.times(2, thief, "Having contributed to these stores");
    }

    @Test
    void machinesAndOddInventoriesTakeNoCreditOrNoDeposits() {
        takes.watch(thief, top, Material.HOPPER, publicChest(owner));
        held.put(0, stack(Material.DIAMOND, 1));
        takes.onClick(depositClick(0));
        assertNull(held.get(0));
        assertEquals(0, ledger.credit(owner, thiefChar), "a hopper feeds machines");
        Cache.publicTakeCredit = false;
        takes.watch(thief, top, Material.CHEST, publicChest(owner));
        held.put(0, stack(Material.DIAMOND, 1));
        takes.onClick(depositClick(0));
        assertEquals(0, ledger.credit(owner, thiefChar), "credit switched off");
        when(top.getType()).thenReturn(InventoryType.FURNACE);
        held.put(0, stack(Material.DIAMOND, 1));
        takes.onClick(depositClick(0));
        assertNotNull(held.get(0), "a furnace slot is not a store");
        InventoryClickEvent outside = click(ClickType.SHIFT_LEFT, 30, null, 3);
        takes.onClick(outside);
        verify(outside).setCancelled(true);
    }

    @Test
    void everyOtherClickAndEveryDragIsRefused() {
        open();
        chest.put(0, stack(Material.STONE, 1));
        for (ClickType type : new ClickType[] { ClickType.NUMBER_KEY, ClickType.SWAP_OFFHAND,
                ClickType.DOUBLE_CLICK, ClickType.DROP, ClickType.CONTROL_DROP, ClickType.MIDDLE }) {
            InventoryClickEvent event = click(type, 0, top, 0);
            takes.onClick(event);
            verify(event).setCancelled(true);
        }
        InventoryClickEvent outside = click(ClickType.LEFT, -999, null, -999);
        takes.onClick(outside);
        verify(outside).setCancelled(true);
        assertEquals(1, chest.get(0).getAmount());
        InventoryDragEvent drag = drag();
        takes.onDrag(drag);
        verify(drag).setCancelled(true);
        when(drag.getView().getTopInventory()).thenReturn(mock(Inventory.class));
        InventoryDragEvent elsewhere = drag;
        clearInvocations(elsewhere);
        takes.onDrag(elsewhere);
        verify(elsewhere, never()).setCancelled(true);
        identity.guilds.member(owner, "a", "realm").member(thiefChar, "b", "realm");
        InventoryDragEvent free = drag();
        takes.onDrag(free);
        verify(free, never()).setCancelled(true);
    }

    private InventoryDragEvent drag() {
        InventoryDragEvent drag = mock(InventoryDragEvent.class);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        when(drag.getView()).thenReturn(view);
        when(drag.getRawSlots()).thenReturn(java.util.Set.of(0, 27));
        when(drag.getWhoClicked()).thenReturn(thief);
        return drag;
    }

    @Test
    void otherViewsOtherPeopleAndLaterFreedomPassThrough() {
        InventoryClickEvent unwatched = takeClick(0);
        takes.onClick(unwatched);
        verify(unwatched, never()).setCancelled(true);
        open();
        InventoryClickEvent elsewhere = takeClick(0);
        when(elsewhere.getView().getTopInventory()).thenReturn(mock(Inventory.class));
        takes.onClick(elsewhere);
        verify(elsewhere, never()).setCancelled(true);
        HumanEntity notAPlayer = mock(HumanEntity.class);
        when(notAPlayer.getUniqueId()).thenReturn(thiefChar);
        InventoryClickEvent odd = takeClick(0);
        when(odd.getWhoClicked()).thenReturn(notAPlayer);
        takes.onClick(odd);
        verify(odd, never()).setCancelled(true);
        // Joined the owner's faction since opening: back to the normal inventory.
        identity.guilds.member(owner, "a", "realm").member(thiefChar, "b", "realm");
        InventoryClickEvent free = takeClick(0);
        takes.onClick(free);
        verify(free, never()).setCancelled(true);
    }

    @Test
    void closingOrLeavingEndsTheGuardedView() {
        open();
        InventoryCloseEvent close = mock(InventoryCloseEvent.class);
        when(close.getPlayer()).thenReturn(thief);
        takes.onClose(close);
        assertTrue(takes.sessions().isEmpty());
        open();
        PlayerQuitEvent quit = mock(PlayerQuitEvent.class);
        when(quit.getPlayer()).thenReturn(thief);
        takes.onQuit(quit);
        assertTrue(takes.sessions().isEmpty());
    }

    @Test
    void outsidersCannotBreakOwnedPublicStoresThatHoldAnything() {
        Inventory full = mock(Inventory.class);
        assertTrue(takes.blocksBreak(thief, full, publicChest(owner)));
        assertTrue(takes.blocksBreak(thief, full, publicChest(null), publicChest(owner)));
        Inventory empty = mock(Inventory.class);
        when(empty.isEmpty()).thenReturn(true);
        assertFalse(takes.blocksBreak(thief, empty, publicChest(owner)));
        ContainerData locked = publicChest(owner);
        locked.setLockState(LockState.FACTION);
        assertFalse(takes.blocksBreak(thief, full, locked), "the lock decides there");
        ContainerData server = publicChest(owner);
        server.setOwner(LockOwner.server());
        assertFalse(takes.blocksBreak(thief, full, server));
        assertFalse(takes.blocksBreak(thief, full, publicChest(thiefChar)));
        Cache.publicTakesEnabled = false;
        assertFalse(takes.blocksBreak(thief, full, publicChest(owner)));
        assertTrue(PublicTakes.minecartMayPullFromOwned());
        Cache.publicTakesEnabled = true;
        assertFalse(PublicTakes.minecartMayPullFromOwned());
    }

    @Test
    void theLedgerLoadsSavesAndSurvivesABrokenFile() throws Exception {
        Path file = temp.resolve("data/public-takes.json");
        PublicTakes opened = PublicTakes.open(file, log);
        assertSame(opened, PublicTakes.get());
        opened.ledger().take(owner, thiefChar, 10, System.currentTimeMillis());
        opened.save();
        assertTrue(Files.readString(file).contains(owner.toString()));
        assertEquals(10, PublicTakes.open(file, log).ledger().used(owner, PublicTakes.windowMillis(), System.currentTimeMillis()));

        Files.writeString(file, "{broken");
        when(ownerAccount.getLastSeen()).thenReturn(System.currentTimeMillis()); // open() runs on the real clock
        PublicTakes fallback = PublicTakes.open(file, log);
        verify(log).log(eq(Level.SEVERE), contains("Outsiders take nothing from public containers"), any(Exception.class));
        assertEquals(PublicTakes.Standing.BLOCKED, fallback.standing(thief, owner), "no spent allowance comes back");
        assertEquals(PublicTakes.Kind.FREE, fallback.standing(thief, thiefChar).kind());
        fallback.ledger().take(owner, thiefChar, 10, 0);
        fallback.save();
        assertEquals("{broken", Files.readString(file), "a broken file is never overwritten");

        Path directory = temp.resolve("taken");
        Files.createDirectories(directory.resolve("public-takes.json/inner"));
        PublicTakes blocked = new PublicTakes(directory.resolve("public-takes.json"), new PublicTakeLedger(), () -> 0L, log);
        blocked.ledger().deposit(owner, thiefChar, 1);
        blocked.save();
        verify(log).log(eq(Level.WARNING), contains("could not save"), any(Exception.class));
    }

    @Test
    void resettingAnAccountClearsTheAllowanceOfItsCharactersOnly() {
        UUID account = UUID.randomUUID();
        UUID alt = UUID.randomUUID();
        UUID stranger = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(owner))
                .thenReturn(Optional.of(FactionFixture.info(owner, account, net.tfminecraft.tlibs.character.CharacterStatus.ALIVE)));
        identity.identity().when(() -> OwnerIdentity.info(alt))
                .thenReturn(Optional.of(FactionFixture.info(alt, account, net.tfminecraft.tlibs.character.CharacterStatus.DEAD)));
        for (UUID id : new UUID[] { owner, alt, stranger }) {
            ledger.take(id, thiefChar, 10, now[0]);
        }
        identity.identity().when(() -> OwnerIdentity.info(stranger)).thenReturn(Optional.empty());
        takes.resetAccount(account);
        assertEquals(0, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
        assertEquals(0, ledger.used(alt, PublicTakes.windowMillis(), now[0]));
        assertEquals(10, ledger.used(stranger, PublicTakes.windowMillis(), now[0]));
    }

    @Test
    void directSplitAndSingleTakeChargeOnlyTheRequestedAmount() {
        open();
        chest.put(0, stack(Material.STONE, 9));
        takes.onClick(click(ClickType.RIGHT, 0, top, 0));
        assertEquals(4, chest.get(0).getAmount());
        takes.onClick(click(ClickType.SHIFT_RIGHT, 0, top, 0));
        assertEquals(3, chest.get(0).getAmount());
        assertEquals(6, ledger.used(owner, PublicTakes.windowMillis(), now[0]));
        for (ClickType type : new ClickType[]{ClickType.RIGHT, ClickType.LEFT, ClickType.NUMBER_KEY}) {
            var personal = click(type, 27, pockets, 0);
            takes.onClick(personal);
            verify(personal, never()).setCancelled(true);
        }
        var indirect = click(ClickType.LEFT, 27, pockets, 0);
        when(indirect.getAction()).thenReturn(org.bukkit.event.inventory.InventoryAction.COLLECT_TO_CURSOR);
        takes.onClick(indirect);
        verify(indirect).setCancelled(true);
        var collect = click(ClickType.DOUBLE_CLICK, 27, pockets, 0);
        takes.onClick(collect);
        verify(collect).setCancelled(true);
    }

    @Test
    void cursorDepositsMergeWithoutSwappingOrOvercrediting() {
        open();
        ItemStack cursor = stack(Material.DIAMOND, 3);
        when(cursor.getMaxStackSize()).thenReturn(64);
        when(top.getMaxStackSize()).thenReturn(64);
        var one = click(ClickType.RIGHT, 1, top, 1);
        when(one.getCursor()).thenReturn(cursor);
        takes.onClick(one);
        assertEquals(1, chest.get(1).getAmount());
        verify(one.getView()).setCursor(org.mockito.ArgumentMatchers.argThat(item -> item.getAmount() == 2));
        var all = click(ClickType.LEFT, 1, top, 1);
        when(all.getCursor()).thenReturn(cursor);
        takes.onClick(all);
        assertEquals(1, chest.get(1).getAmount());
        when(cursor.isSimilar(chest.get(1))).thenReturn(true);
        takes.onClick(all);
        verify(all.getView()).setCursor(null);
        assertEquals(4, chest.get(1).getAmount());
        assertEquals(40, ledger.credit(owner, thiefChar));
        chest.put(1, stack(Material.STONE, 64));
        takes.onClick(all);
        assertEquals(64, chest.get(1).getAmount());
    }

    @Test
    void dragCreditUsesOnlyWhatLeftTheCursor() {
        open();
        InventoryDragEvent drag = drag();
        when(drag.getRawSlots()).thenReturn(java.util.Set.of(27, 28));
        takes.onDrag(drag);
        takes.afterDrag(drag);
        when(drag.getRawSlots()).thenReturn(java.util.Set.of(0, 1));
        org.mockito.Mockito.doReturn(stack(Material.DIAMOND, 3)).when(drag).getOldCursor();
        org.mockito.Mockito.doReturn(stack(Material.DIAMOND, 1)).when(drag).getCursor();
        takes.onDrag(drag);
        verify(drag, never()).setCancelled(true);
        takes.afterDrag(drag);
        assertEquals(20, ledger.credit(owner, thiefChar));
        when(drag.getCursor()).thenReturn(null);
        takes.afterDrag(drag);
        assertEquals(50, ledger.credit(owner, thiefChar));
    }


    @Test
    void specialContainersAndBlockedViewersKeepTheirRestrictions() {
        var drag = drag();
        takes.afterDrag(drag);
        takes.watch(thief, top, Material.CHEST, publicChest(owner), publicChest(java.util.UUID.randomUUID()));
        var one = click(ClickType.RIGHT, 1, top, 1);
        org.mockito.Mockito.doReturn(stack(Material.STONE, 2)).when(one).getCursor();
        takes.onClick(one);
        takes.afterDrag(drag);
        Said.once(thief, "You can't leave anything in these stores.");
        when(top.getType()).thenReturn(InventoryType.BARREL);
        open();
        takes.onClick(click(ClickType.UNKNOWN, 27, pockets, 0));
        when(top.getType()).thenReturn(InventoryType.FURNACE);
        takes.afterDrag(drag);
        takes.onDrag(drag);
        chest.put(0, stack(Material.STONE, 5));
        takes.onClick(click(ClickType.RIGHT, 0, top, 0));
        assertEquals(5, chest.get(0).getAmount());
        takes.onClick(click(ClickType.LEFT, 0, top, 0));
        assertNull(chest.get(0));
        takes.onClick(takeClick(0));
        when(top.getType()).thenReturn(InventoryType.CHEST);
        when(drag.getRawSlots()).thenReturn(java.util.Set.of(0));
        org.mockito.Mockito.doReturn(stack(Material.STONE, 1)).when(drag).getOldCursor();
        org.mockito.Mockito.doReturn(stack(Material.STONE, 1)).when(drag).getCursor();
        takes.afterDrag(drag);
        takes.watch(thief, top, Material.CHEST, publicChest(thiefChar));
        takes.afterDrag(drag);
    }

}

package net.tfminecraft.thievery.door;

import static net.tfminecraft.thievery.door.LockMenuClicks.click;
import static net.tfminecraft.thievery.door.LockMenuClicks.opened;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.thievery.TestInventories;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.testsupport.FactionFixture;
import net.tfminecraft.thievery.testsupport.Said;

class LockMenuTest {
    static final int PRIVATE = 0;
    static final int GUILD = 2;
    static final int FACTION = 4;
    static final int REALM = 6;
    static final int PUBLIC = 8;

    final UUID me = UUID.randomUUID();
    final UUID other = UUID.randomUUID();
    final LockOwner mine = LockOwner.character(me);
    final LockOwner theirs = LockOwner.character(other);
    final List<Lock> written = new ArrayList<>();
    Player player;
    World world;
    Location at;
    LockMenu.Reading reading;
    FactionFixture factions;
    MockedStatic<Thievery> plugin;
    MockedStatic<LockStateLog> log;
    MockedStatic<FactionLockTutorial> tutorial;

    final LockMenu.Target target = new LockMenu.Target() {
        @Override public LockMenu.Reading read() { return reading; }
        @Override public void write(Lock lock) { written.add(lock); }
        @Override public Location location() { return at; }
    };

    @BeforeEach
    void setUp() {
        world = MockBukkit.mock().addSimpleWorld("menu");
        at = new Location(world, 4, 64, 0);
        factions = new FactionFixture();
        Thievery instance = mock(Thievery.class);
        when(instance.isEnabled()).thenReturn(true);
        plugin = mockStatic(Thievery.class);
        plugin.when(Thievery::getInstance).thenReturn(instance);
        log = mockStatic(LockStateLog.class);
        tutorial = mockStatic(FactionLockTutorial.class);
        player = mock(Player.class);
        when(player.getName()).thenReturn("Kira");
        when(player.getUniqueId()).thenReturn(me);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        lock(new Lock(mine, LockState.PRIVATE, null));
    }

    @AfterEach
    void tearDown() {
        tutorial.close();
        log.close();
        plugin.close();
        factions.close();
        MockBukkit.unmock();
    }

    void lock(Lock... locks) {
        reading = new LockMenu.Reading(List.of(at, at.clone().add(1, 0, 0)), List.of(locks));
    }

    Inventory open() {
        LockMenu.open(player, target);
        return opened(player);
    }

    static String text(Inventory menu, int slot) {
        var meta = menu.getItem(slot).getItemMeta();
        var plain = PlainTextComponentSerializer.plainText();
        StringBuilder text = new StringBuilder(plain.serialize(meta.displayName()));
        meta.lore().forEach(line -> text.append('|').append(plain.serialize(line)));
        return text.toString();
    }

    void refused(String line) {
        LockMenu.open(player, target);
        verify(player, never()).openInventory(any(Inventory.class));
        assertEquals(List.of(line), Said.all(player));
        clearInvocations(player);
        Said.clear();
    }

    @Test
    void theMenuShowsTheFiveSettingsWithTheCurrentOneAndWhatIsOutOfReach() {
        factions.guilds.member(me, "inc", null);
        Inventory menu = open();
        assertTrue(text(menu, PRIVATE).startsWith("Private|") && text(menu, PRIVATE).endsWith("Current setting"));
        assertTrue(text(menu, GUILD).startsWith("Guild|") && text(menu, GUILD).endsWith("Click to choose"));
        assertTrue(text(menu, FACTION).endsWith("You have no faction."));
        assertTrue(text(menu, REALM).startsWith("Realm|") && text(menu, REALM).endsWith("You have no faction."));
        assertTrue(text(menu, PUBLIC).startsWith("Public|"));
        assertNull(menu.getItem(LockMenu.CONFIRM));
        click(player, menu, PRIVATE);
        click(player, menu, FACTION);
        Said.once(player, "You have no faction");
        assertTrue(written.isEmpty());
    }

    @Test
    void handingALockToAGroupNeedsASecondClickElsewhere() {
        factions.guilds.member(me, "inc", "realm");
        Inventory menu = open();
        click(player, menu, LockMenu.CONFIRM);
        click(player, menu, GUILD);
        click(player, menu, GUILD);
        assertTrue(written.isEmpty(), "a double click confirms nothing");
        assertTrue(text(menu, LockMenu.CONFIRM).startsWith("Confirm: Guild|You hand this to the whole guild."));
        click(player, menu, FACTION);
        assertEquals(Material.LIME_DYE, menu.getItem(LockMenu.CONFIRM).getType());
        click(player, menu, LockMenu.CONFIRM);
        assertEquals(List.of(new Lock(mine, LockState.FACTION, "realm")), written);
        log.verify(() -> LockStateLog.record(player, at, LockState.FACTION, false));
        Said.once(player, "This now belongs to your faction. Only its leader can take it back");
        // Clicks in the moment before the menu closes do nothing.
        click(player, menu, PUBLIC);
        assertEquals(1, written.size());
        MockBukkit.getMock().getScheduler().performTicks(1);
        verify(player).closeInventory();
    }

    @Test
    void aRealmLockBelongsToTheFactionAndNeedsConfirming() {
        factions.guilds.member(me, "inc", "realm");
        Inventory menu = open();
        click(player, menu, REALM);
        assertTrue(written.isEmpty());
        assertTrue(text(menu, LockMenu.CONFIRM).startsWith("Confirm: Realm|You hand this to your faction and share it"));
        click(player, menu, LockMenu.CONFIRM);
        assertEquals(List.of(new Lock(mine, LockState.REALM, "realm")), written);
        Said.once(player, "This now belongs to your faction and is shared with its realm");
        tutorial.verify(() -> FactionLockTutorial.onLockState(player, LockState.REALM));
    }

    @Test
    void confirmingAfterMovingToAnotherGuildHandsItToNobody() {
        factions.guilds.member(me, "inc", null);
        Inventory menu = open();
        click(player, menu, GUILD);
        factions.guilds.member(me, "other", null);
        click(player, menu, LockMenu.CONFIRM);
        assertTrue(written.isEmpty());
        Said.once(player, "This lock has changed. Try again");
    }

    @Test
    void personalChangesNeedNoConfirmation() {
        Inventory menu = open();
        click(player, menu, PUBLIC);
        assertEquals(List.of(new Lock(mine, LockState.PUBLIC, null)), written);
    }

    @Test
    void anUnboundGroupLockCanBeBoundAtTheSameSetting() {
        factions.guilds.member(me, "inc", "realm");
        lock(new Lock(mine, LockState.GUILD, null));
        Inventory menu = open();
        click(player, menu, GUILD);
        click(player, menu, LockMenu.CONFIRM);
        assertEquals(List.of(new Lock(mine, LockState.GUILD, "inc")), written);
    }

    @Test
    void aLeaderReleasesIntoTheirOwnKeepingOnly() {
        factions.guilds.member(me, "inc", "realm").heads(me, "inc");
        lock(new Lock(theirs, LockState.GUILD, "inc"), new Lock(mine, LockState.GUILD, "inc"));
        Inventory menu = open();
        assertTrue(text(menu, GUILD).endsWith("Current setting"));
        click(player, menu, GUILD);
        click(player, menu, FACTION);
        Said.once(player, "Take it into your own keeping first");
        click(player, menu, PUBLIC);
        assertTrue(text(menu, LockMenu.CONFIRM).contains("The group gives this up."));
        click(player, menu, LockMenu.CONFIRM);
        assertEquals(List.of(new Lock(mine, LockState.PUBLIC, null)), written);
        Said.once(player, "You take this into your own keeping");
    }

    @Test
    void onceAGroupIsGoneTheCharacterOnRecordHasTheLockBack() {
        factions.guilds.member(me, "new", "elsewhere");
        lock(new Lock(mine, LockState.FACTION, "realm"));
        Inventory menu = open();
        assertTrue(text(menu, FACTION).endsWith("Click to choose"));
        click(player, menu, PRIVATE);
        click(player, menu, LockMenu.CONFIRM);
        assertEquals(List.of(new Lock(mine, LockState.PRIVATE, null)), written);
    }

    @Test
    void staffKeepTheCharacterOnRecordAndItsGroup() {
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        lock(new Lock(theirs, LockState.PRIVATE, null));
        Inventory menu = open();
        click(player, menu, GUILD);
        Said.once(player, "Its owner has no guild");
        factions.guilds.member(other, "their-inc", null);
        click(player, menu, GUILD);
        click(player, menu, LockMenu.CONFIRM);
        assertEquals(List.of(new Lock(theirs, LockState.GUILD, "their-inc")), written);
        log.verify(() -> LockStateLog.record(player, at, LockState.GUILD, true));
        Said.once(player, "is now Guild");
        // A bound lock shows as current to staff even when its character belongs elsewhere now.
        lock(new Lock(theirs, LockState.GUILD, "older"));
        assertTrue(text(open(), GUILD).endsWith("Current setting"));
    }

    @Test
    void everyoneElseIsToldWhyNot() {
        reading = null;
        refused("Only the owner can change this lock.");
        lock();
        refused("Only the owner can change this lock.");
        lock(new Lock(theirs, LockState.PRIVATE, null));
        refused("Only the owner can change this lock.");
        factions.guilds.member(other, "inc", "realm").member(me, "inc", "realm");
        lock(new Lock(mine, LockState.GUILD, "inc"));
        refused("This belongs to a guild. Only the guild's leader can change its lock.");
        lock(new Lock(mine, LockState.FACTION, "realm"));
        refused("This belongs to a faction. Only the faction's leader can change its lock.");
        lock(new Lock(mine, LockState.PRIVATE, null), new Lock(theirs, LockState.PRIVATE, null));
        refused("Only the owner can change this lock.");
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        refused("The halves of this chest have different owners. Use /thievery locks setowner first.");
        lock(new Lock(LockOwner.unreadable(), LockState.PRIVATE, null));
        refused("This lock's record is unreadable. Use /thievery locks setowner to replace it.");
        LockGuard.enter("test");
        refused("Starting up | Locks will be ready shortly");
    }

    @Test
    void nothingIsWrittenOnceTheLockThePlayerOrTheirStandingChanged() {
        Lock before = new Lock(mine, LockState.PRIVATE, null);
        stale(() -> lock(new Lock(mine, LockState.PUBLIC, null)), () -> lock(before));
        stale(() -> reading = null, () -> lock(before));
        stale(() -> factions.plays(player, other), () -> factions.plays(player, me));
        stale(() -> when(player.getLocation()).thenReturn(new Location(world, 40, 64, 0)),
                () -> when(player.getLocation()).thenReturn(new Location(world, 0, 64, 0)));
        World away = mock(World.class);
        stale(() -> when(player.getWorld()).thenReturn(away), () -> when(player.getWorld()).thenReturn(world));
        stale(() -> LockGuard.enter("test"), () -> {});
    }

    void stale(Runnable change, Runnable undo) {
        Inventory menu = open();
        change.run();
        click(player, menu, PUBLIC);
        assertTrue(written.isEmpty());
        Said.once(player, "This lock has changed. Try again");
        undo.run();
        clearInvocations(player); Said.clear();
    }

    @Test
    void clicksAndDragsNeverMoveItemsInTheMenuAndOtherMenusAreLeftAlone() {
        Inventory menu = open();
        verify(click(player, menu, 0)).setCancelled(true);
        Inventory chest = Bukkit.createInventory(null, 9);
        verify(click(player, chest, PUBLIC), never()).setCancelled(true);
        for (Inventory top : List.of(menu, chest)) {
            InventoryDragEvent drag = mock(InventoryDragEvent.class, RETURNS_DEEP_STUBS);
            Inventory looked = TestInventories.withHolderLookup(top);
            when(drag.getView().getTopInventory()).thenReturn(looked);
            new LockMenu().onDrag(drag);
            verify(drag, top == menu ? times(1) : never()).setCancelled(true);
        }
        assertTrue(written.isEmpty());
    }
}

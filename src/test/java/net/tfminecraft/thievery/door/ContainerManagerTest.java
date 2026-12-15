package net.tfminecraft.thievery.door;

import static net.tfminecraft.thievery.door.LockMenuClicks.pick;
import static net.tfminecraft.thievery.testsupport.FactionFixture.co;
import net.tfminecraft.thievery.owner.LockOwner;

import net.tfminecraft.thievery.testsupport.FactionFixture;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;
import java.util.*;
import net.tfminecraft.rpcharacters.grave.GraveManager;
import net.tfminecraft.thievery.utils.ToolResolver;
import net.tfminecraft.thievery.TestInventories;
import net.tfminecraft.tlibs.character.*;
import org.bukkit.plugin.ServicePriority;
import org.bukkit.*;
import org.bukkit.block.*;
import org.bukkit.entity.*;
import org.bukkit.event.block.*;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.*;
import org.junit.jupiter.api.*;
import org.mockito.ArgumentCaptor;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.*;

class ContainerManagerTest {
    private FactionFixture stage5Factions;
    @BeforeEach void factionReady() { stage5Factions = new FactionFixture(); }
    @AfterEach void closeFactionFixture() { stage5Factions.close(); }

    World world; Player player; ContainerManager manager; ContainerDataManager storage; Map<Location,ContainerData> data; LockMinigameManager minigames;
    MockedStatic<net.tfminecraft.thievery.Thievery> plugin;
    MockedConstruction<ContainerDataManager> construction; MockedStatic<GraveManager> graves; MockedStatic<ToolResolver> tools; MockedStatic<FactionLockTutorial> tutorial;
    @BeforeEach void setup() {
        MockBukkit.mock();
        var instance=mock(net.tfminecraft.thievery.Thievery.class); when(instance.isEnabled()).thenReturn(true); when(instance.getName()).thenReturn("Thievery"); when(instance.namespace()).thenReturn("thievery");
        plugin=mockStatic(net.tfminecraft.thievery.Thievery.class); plugin.when(net.tfminecraft.thievery.Thievery::getInstance).thenReturn(instance);
        // Solve the pin minigame straight away unless a test captures it.
        minigames=mock(LockMinigameManager.class); when(minigames.start(any(),any(),any())).thenAnswer(call->{((java.util.function.IntConsumer)call.getArgument(2)).accept(0); return true;}); when(minigames.start(any(),any(),anyBoolean(),any())).thenAnswer(call->{((java.util.function.IntConsumer)call.getArgument(3)).accept(0); return true;}); when(instance.getLockMinigameManager()).thenReturn(minigames);
        world=MockBukkit.getMock().addSimpleWorld("containers"); data=new HashMap<>();
        construction=mockConstruction(ContainerDataManager.class,(mock,context)-> {
            when(mock.loadContainerData(any())).thenAnswer(call->data.computeIfAbsent(call.getArgument(0),ContainerData::new));
            when(mock.getOwner(any())).thenAnswer(call->data.computeIfAbsent(call.getArgument(0),ContainerData::new).getOwner());
            when(mock.getLock(any())).thenAnswer(call->{var lock=data.computeIfAbsent(call.getArgument(0),ContainerData::new); return lock.lock();});
            doAnswer(call->{ContainerData saved=call.getArgument(0); data.put(saved.getLocation(),saved); return null;}).when(mock).saveContainerData(any());
        }); manager=new ContainerManager(); storage=construction.constructed().getFirst();
        player=mock(Player.class,RETURNS_DEEP_STUBS); when(player.getUniqueId()).thenReturn(UUID.randomUUID()); when(player.getName()).thenReturn("thief"); when(player.getLocation()).thenReturn(new Location(world,0,64,0)); when(player.getInventory().getItemInMainHand()).thenReturn(new ItemStack(Material.STICK));
        graves=mockStatic(GraveManager.class,RETURNS_DEEP_STUBS); tools=mockStatic(ToolResolver.class); tutorial=mockStatic(FactionLockTutorial.class);
    }
    @AfterEach void close() { tutorial.close(); tools.close(); graves.close(); construction.close(); plugin.close(); MockBukkit.unmock(); }
    Block block(int x,Material type) { var block=world.getBlockAt(x,64,0); block.setType(type); return block; }
    ContainerData lock(Block block,UUID owner) { var lock=new ContainerData(block.getLocation(),co(owner)); lock.setLockState(LockState.PRIVATE); data.put(block.getLocation(),lock); return lock; }
    PlayerInteractEvent interact(Block block,Action action) { var event=mock(PlayerInteractEvent.class); when(event.getPlayer()).thenReturn(player); when(event.getClickedBlock()).thenReturn(block); when(event.getAction()).thenReturn(action); return event; }
    InventoryOpenEvent open(Inventory inventory) { var event=mock(InventoryOpenEvent.class); when(event.getPlayer()).thenReturn(player); when(event.getInventory()).thenReturn(inventory); return event; }
    @Test void feedbackDefaultsOffAndAdminJoinsEnableIt() {
        assertFalse(manager.getFeedbackState(player.getUniqueId())); var event=mock(PlayerJoinEvent.class); when(event.getPlayer()).thenReturn(player); manager.onPlayerJoin(event); assertFalse(manager.getFeedbackState(player.getUniqueId()));
        when(player.hasPermission("thievery.admin")).thenReturn(true); manager.onPlayerJoin(event); assertTrue(manager.getFeedbackState(player.getUniqueId())); manager.setFeedbackState(player.getUniqueId(),false); assertFalse(manager.getFeedbackState(player.getUniqueId())); manager.onPlayerJoin(event); assertFalse(manager.getFeedbackState(player.getUniqueId()), "an admin who turned feedback off keeps it off at the next join"); manager.setFeedbackState(player.getUniqueId(),true); manager.onPlayerJoin(event); assertTrue(manager.getFeedbackState(player.getUniqueId()));
    }
    @Test void openingUnclaimedContainerClaimsItButPrivateLocksRequireAccessOrStaff() {
        var block=block(0,Material.BARREL); var inventory=TestInventories.withHolderLookup(((Container)block.getState()).getInventory()); var event=open(inventory); manager.onInventoryOpen(event); assertEquals(co(player.getUniqueId()),data.get(block.getLocation()).getOwner()); verify(event,never()).setCancelled(true);
        var privateData=lock(block,UUID.randomUUID()); clearInvocations(storage); manager.onInventoryOpen(event); verify(event).setCancelled(true); verify(storage,never()).saveContainerData(any());
        when(player.hasPermission("thievery.admin")).thenReturn(true); clearInvocations(event); manager.onInventoryOpen(event); verify(event,never()).setCancelled(true); verify(player).sendMessage("§cBypassing lock due to staff"); assertNotEquals(co(player.getUniqueId()),privateData.getOwner());
        var unrelated=open(mock(Inventory.class)); manager.onInventoryOpen(unrelated); verify(unrelated,never()).setCancelled(true);
        when(unrelated.getPlayer()).thenReturn(mock(HumanEntity.class)); manager.onInventoryOpen(unrelated);
    }
    @Test void rightClickAccessGuardDoesNotInterceptLockpickToolsOrNoncontainers() {
        var barrel=block(0,Material.BARREL); lock(barrel,UUID.randomUUID()); var event=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(event); verify(event).setCancelled(true);
        clearInvocations(event); when(player.hasPermission("thievery.admin")).thenReturn(true); manager.onContainerRightClickAccessCheck(event); verify(event,never()).setCancelled(true); verify(player,never()).sendMessage("§cBypassing lock due to staff");
        when(player.hasPermission("thievery.admin")).thenReturn(false); tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true); manager.onContainerRightClickAccessCheck(event); verify(event,never()).setCancelled(true);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(false); graves.when(()->GraveManager.get().isGrave(barrel)).thenReturn(true); manager.onContainerRightClickAccessCheck(event); verify(event,never()).setCancelled(true);
        for(var other:List.of(interact(barrel,Action.LEFT_CLICK_BLOCK),interact(null,Action.RIGHT_CLICK_BLOCK),interact(block(4,Material.STONE),Action.RIGHT_CLICK_BLOCK))) { manager.onContainerRightClickAccessCheck(other); verify(other,never()).setCancelled(true); }
    }
    void menu(Block block) { var at=block.getLocation(); when(player.getLocation()).thenReturn(at); when(player.isSneaking()).thenReturn(true); manager.onShiftLeftClickContainer(interact(block,Action.LEFT_CLICK_BLOCK)); }
    void choose(Block block,LockState state) { menu(block); pick(player,state); }
    void neverOpened() { verify(player,never()).openInventory(any(Inventory.class)); }
    ContainerData bind(ContainerData lock,LockState state,String group) { lock.setLockState(state); lock.setLockGroup(group); return lock; }

    @Test void onlyTheOwnerOpensTheMenuAndAFactionLockShowsTheTutorial() {
        var barrel=block(0,Material.BARREL); var event=interact(barrel,Action.LEFT_CLICK_BLOCK); manager.onShiftLeftClickContainer(event); verify(event,never()).setCancelled(true);
        when(player.isSneaking()).thenReturn(true); var locked=lock(barrel,UUID.randomUUID()); manager.onShiftLeftClickContainer(event); verify(event).setCancelled(true); neverOpened();
        locked.setOwner(co(player.getUniqueId())); stage5Factions.guilds.member(player.getUniqueId(),"inc","realm");
        choose(barrel,LockState.FACTION); assertEquals(new Lock(co(player.getUniqueId()),LockState.FACTION,"realm"),locked.lock()); verify(storage).saveContainerData(locked); tutorial.verify(()->FactionLockTutorial.onLockState(player,LockState.FACTION));
        clearInvocations(player);
        manager.onShiftLeftClickContainer(interact(barrel,Action.RIGHT_CLICK_BLOCK)); manager.onShiftLeftClickContainer(interact(null,Action.LEFT_CLICK_BLOCK)); manager.onShiftLeftClickContainer(interact(block(2,Material.STONE),Action.LEFT_CLICK_BLOCK));
        graves.when(()->GraveManager.get().isGrave(barrel)).thenReturn(true); manager.onShiftLeftClickContainer(event); neverOpened();
    }
    @Test void aContainerRemovedWhileItsMenuIsOpenIsNotWritten() {
        var barrel=block(0,Material.BARREL); lock(barrel,player.getUniqueId()); menu(barrel);
        barrel.setType(Material.AIR); pick(player,LockState.PUBLIC);
        verify(player).sendMessage("§cThis lock has changed. Try again."); verify(storage,never()).saveContainerData(any());
    }
    @Test void breakingDeniedContainerPreservesMetadataAndAllowedBreakDeletesIt() {
        var barrel=block(0,Material.BARREL); var locked=lock(barrel,UUID.randomUUID()); var event=new BlockBreakEvent(barrel,player); manager.onBlockBreak(event); assertTrue(event.isCancelled()); verify(storage,never()).deleteContainerData(any());
        locked.setOwner(co(player.getUniqueId())); event=new BlockBreakEvent(barrel,player); manager.onBlockBreak(event); assertFalse(event.isCancelled()); verify(storage,never()).deleteContainerData(any()); barrel.setType(Material.AIR); MockBukkit.getMock().getScheduler().performTicks(5); verify(storage).deleteContainerData(barrel.getLocation());
        clearInvocations(storage); manager.onBlockBreak(new BlockBreakEvent(block(3,Material.STONE),player)); verifyNoInteractions(storage);
    }
    @Test void placingContainersClaimsThemAndPreventsMergingOtherOwnersChest() {
        var barrel=block(0,Material.BARREL); var event=mock(BlockPlaceEvent.class); when(event.getPlayer()).thenReturn(player); when(event.getBlockPlaced()).thenReturn(barrel); manager.onBlockPlace(event); assertEquals(co(player.getUniqueId()),data.get(barrel.getLocation()).getOwner());
        var chest=block(3,Material.CHEST); var neighbor=block(4,Material.CHEST); var owned=lock(neighbor,UUID.randomUUID()); when(event.getBlockPlaced()).thenReturn(chest); manager.onBlockPlace(event); verify(event).setCancelled(true); assertFalse(data.containsKey(chest.getLocation()));
        owned.setOwner(co(player.getUniqueId())); clearInvocations(event); manager.onBlockPlace(event); verify(event,never()).setCancelled(true); assertEquals(co(player.getUniqueId()),data.get(chest.getLocation()).getOwner());
        when(event.getBlockPlaced()).thenReturn(block(7,Material.STONE)); clearInvocations(storage); manager.onBlockPlace(event); verifyNoInteractions(storage);
    }
    @Test void hoppersOnlyTransferBetweenTheirOwnersContainers() {
        var hopper=mock(Hopper.class); when(hopper.getLocation()).thenReturn(new Location(world,1,64,0)); var initiator=mock(Inventory.class); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(hopper);
        var event=mock(InventoryMoveItemEvent.class); when(event.getInitiator()).thenReturn(initiator); when(event.getSource()).thenReturn(initiator); manager.onInventoryMoveItem(event); verify(event).setCancelled(true);
        var own=new ContainerData(hopper.getLocation(),co(player.getUniqueId())); data.put(hopper.getLocation(),own); clearInvocations(event); manager.onInventoryMoveItem(event); verify(event,never()).setCancelled(true);
        var destination=mock(Inventory.class); when(event.getDestination()).thenReturn(destination); manager.onInventoryMoveItem(event); verify(event,never()).setCancelled(true);
        var target=mock(Container.class); when(target.getLocation()).thenReturn(new Location(world,2,64,0)); when(destination.getHolder(false)).thenReturn(target); manager.onInventoryMoveItem(event); verify(event).setCancelled(true);
        data.put(target.getLocation(),new ContainerData(target.getLocation(),co(player.getUniqueId()))); clearInvocations(event); manager.onInventoryMoveItem(event); verify(event,never()).setCancelled(true);
        when(event.getSource()).thenReturn(destination); when(event.getDestination()).thenReturn(initiator); manager.onInventoryMoveItem(event); verify(event,never()).setCancelled(true);
        when(initiator.getType()).thenReturn(InventoryType.CHEST); manager.onInventoryMoveItem(event); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(null); manager.onInventoryMoveItem(event); verify(event,never()).setCancelled(true);
    }

    record DoubleFixture(Block block, Chest left, Chest right, DoubleChest holder, DoubleChestInventory inventory) {}
    @Test void hopperCannotExtractFromAnotherOwnersContainer() {
        var hopper=mock(Hopper.class);
        Location hopperLocation=new Location(world,1,64,0);
        when(hopper.getLocation()).thenReturn(hopperLocation);
        var hopperInventory=mock(Inventory.class);
        when(hopperInventory.getType()).thenReturn(InventoryType.HOPPER);
        when(hopperInventory.getHolder(false)).thenReturn(hopper);
        data.put(hopperLocation,new ContainerData(hopperLocation,co(player.getUniqueId())));
        var barrel=block(2,Material.BARREL);
        var source=mock(Inventory.class);
        Container sourceContainer=(Container)barrel.getState();
        when(source.getHolder(false)).thenReturn(sourceContainer);
        var foreign=lock(barrel,UUID.randomUUID());
        var denied=new InventoryMoveItemEvent(source,new ItemStack(Material.DIAMOND),hopperInventory,false);

        manager.onInventoryMoveItem(denied);

        assertTrue(denied.isCancelled());
        foreign.setOwner(co(player.getUniqueId()));
        var allowed=new InventoryMoveItemEvent(source,new ItemStack(Material.DIAMOND),hopperInventory,false);
        manager.onInventoryMoveItem(allowed);
        assertFalse(allowed.isCancelled());
        verify(storage,never()).saveContainerData(any());
    }

    @Test void clickingPluginMenuDoesNotInspectLocksOrAlertStaff() {
        var inventory=TestInventories.withHolderLookup(Bukkit.createInventory(null,9,"Menu"));
        var event=mock(InventoryClickEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getInventory()).thenReturn(inventory);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getCurrentItem()).thenReturn(new ItemStack(Material.DIAMOND));

        manager.onInventoryClick(event);

        verifyNoInteractions(storage);
        verify(player,never()).sendMessage(anyString());
        verify(event,never()).setCancelled(true);
    }

    @Test void takingFromUnownedContainerSkipsTheDataFileAndBlockSnapshot() {
        var barrel=block(0,Material.BARREL); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory());
        var event=mock(InventoryClickEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getInventory()).thenReturn(inventory);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getCurrentItem()).thenReturn(new ItemStack(Material.DIAMOND));

        manager.onInventoryClick(event);

        verify(storage).getOwner(barrel.getLocation());
        verify(storage,never()).loadContainerData(any());
        verify(inventory,never()).getHolder();
    }

    @Test void clickingDoubleChestWhoseLeftHalfIsNoLongerAChestIsIgnored() {
        var inventory=mock(DoubleChestInventory.class); var leftless=mock(Inventory.class);
        when(leftless.getHolder(false)).thenReturn(mock(org.bukkit.inventory.InventoryHolder.class));
        when(inventory.getLeftSide()).thenReturn(leftless); when(inventory.getHolder(false)).thenReturn(new DoubleChest(inventory));
        var event=mock(InventoryClickEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getInventory()).thenReturn(inventory);
        when(event.getClick()).thenReturn(ClickType.LEFT);
        when(event.getCurrentItem()).thenReturn(new ItemStack(Material.DIAMOND));

        assertDoesNotThrow(()->manager.onInventoryClick(event));

        verifyNoInteractions(storage);
    }

    @Test void accessToLeftHalfDoesNotAllowOpeningForeignRightHalfButStaffCanBypassSilently() {
        var chest=doubleChest();
        var left=lock(chest.block(),player.getUniqueId());
        var right=lock(chest.right().getBlock(),UUID.randomUUID());
        LockOwner rightOwner=right.getOwner();
        var denied=interact(chest.block(),Action.RIGHT_CLICK_BLOCK);

        manager.onContainerRightClickAccessCheck(denied);

        verify(denied).setCancelled(true);
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        var allowed=interact(chest.block(),Action.RIGHT_CLICK_BLOCK);
        manager.onContainerRightClickAccessCheck(allowed);
        verify(allowed,never()).setCancelled(true);
        verify(player,never()).sendMessage("§cBypassing lock due to staff");
        assertEquals(co(player.getUniqueId()),left.getOwner());
        assertEquals(rightOwner,right.getOwner());
        verify(storage,never()).saveContainerData(any());
    }

    DoubleFixture doubleChest() {
        var block=mock(Block.class); var rightBlock=mock(Block.class); var left=mock(Chest.class); var right=mock(Chest.class);
        var inventory=mock(DoubleChestInventory.class); var holder=new DoubleChest(inventory);
        var leftInventory=mock(Inventory.class); var rightInventory=mock(Inventory.class);
        when(inventory.getLeftSide()).thenReturn(leftInventory); when(inventory.getRightSide()).thenReturn(rightInventory);
        when(leftInventory.getHolder()).thenReturn(left); when(rightInventory.getHolder()).thenReturn(right);
        when(leftInventory.getHolder(false)).thenReturn(left); when(rightInventory.getHolder(false)).thenReturn(right);
        World mapped=mock(World.class); when(mapped.getName()).thenReturn("containers-double");
        Location leftLoc=new Location(mapped,10,64,0), rightLoc=new Location(mapped,11,64,0);
        when(mapped.getBlockAt(anyInt(),anyInt(),anyInt())).thenAnswer(call->{
            int x=call.getArgument(0),y=call.getArgument(1),z=call.getArgument(2);
            if(y==64&&z==0&&x==10)return block;if(y==64&&z==0&&x==11)return rightBlock;
            return world.getBlockAt(x,y,z);
        });
        when(mapped.getBlockAt(any(Location.class))).thenAnswer(call->{Location at=call.getArgument(0);return mapped.getBlockAt(at.getBlockX(),at.getBlockY(),at.getBlockZ());});
        when(block.getLocation()).thenReturn(leftLoc); when(block.getState()).thenReturn(left); when(block.getType()).thenReturn(Material.CHEST);
        when(rightBlock.getLocation()).thenReturn(rightLoc); when(rightBlock.getState()).thenReturn(right); when(rightBlock.getType()).thenReturn(Material.CHEST); when(left.getBlock()).thenReturn(block); when(right.getBlock()).thenReturn(rightBlock);
        when(left.getLocation()).thenReturn(leftLoc); when(right.getLocation()).thenReturn(rightLoc); when(left.getInventory()).thenReturn(inventory); when(right.getInventory()).thenReturn(inventory); when(inventory.getSize()).thenReturn(54);
        when(inventory.getHolder()).thenReturn(holder); when(inventory.getHolder(false)).thenReturn(holder);
        return new DoubleFixture(block,left,right,holder,inventory);
    }
    @Test void openingDoubleChestClaimsBothHalvesAndPreservesExistingOwnerAndLock() {
        var chest=doubleChest(); var event=open(chest.inventory()); manager.onInventoryOpen(event);
        assertEquals(co(player.getUniqueId()),data.get(chest.left().getLocation()).getOwner()); assertEquals(co(player.getUniqueId()),data.get(chest.right().getLocation()).getOwner());
        data.clear(); var right=new ContainerData(chest.right().getLocation(),co(player.getUniqueId())); right.setLockState(LockState.PRIVATE); data.put(right.getLocation(),right);
        manager.onInventoryOpen(event); assertEquals(co(player.getUniqueId()),data.get(chest.left().getLocation()).getOwner()); assertEquals(LockState.PRIVATE,data.get(chest.left().getLocation()).getLockState());
        var foreign=new ContainerData(chest.left().getLocation(),co(UUID.randomUUID())); foreign.setLockState(LockState.PRIVATE); data.put(foreign.getLocation(),foreign); clearInvocations(storage); manager.onInventoryOpen(event); verify(event).setCancelled(true); verify(storage,never()).saveContainerData(any());
        when(player.hasPermission("thievery.admin")).thenReturn(true); clearInvocations(event); manager.onInventoryOpen(event); verify(event,never()).setCancelled(true); verify(player).sendMessage("§cBypassing lock due to staff");
        // Halves with different owners are never synced; the chest is listed for staff instead.
        assertNotEquals(foreign.getOwner(),right.getOwner()); verify(storage,never()).saveContainerData(any());
        assertEquals(List.of("containers-double 10 64 0 / containers-double 11 64 0"),net.tfminecraft.thievery.owner.LockQuarantine.snapshot().diverged());
    }
    @Test void openingAHalfOwnedChestFillsOnlyTheUnownedHalfAndSessionlessPlayersClaimNothing() {
        var chest=doubleChest(); var event=open(chest.inventory()); var right=lock(chest.right().getBlock(),player.getUniqueId()); right.setLockState(LockState.GUILD);
        var left=new ContainerData(chest.left().getLocation()); data.put(left.getLocation(),left);
        manager.onInventoryOpen(event); assertEquals(co(player.getUniqueId()),left.getOwner()); assertEquals(LockState.GUILD,left.getLockState());
        var reversed=doubleChest(); data.clear(); var owned=lock(reversed.block(),player.getUniqueId()); owned.setLockState(LockState.FACTION); var empty=new ContainerData(reversed.right().getLocation()); data.put(empty.getLocation(),empty);
        manager.onInventoryOpen(open(reversed.inventory())); assertEquals(owned.getOwner(),empty.getOwner()); assertEquals(LockState.FACTION,empty.getLockState());
        data.clear(); stage5Factions.plays(player,null); clearInvocations(storage);
        manager.onInventoryOpen(event); assertNull(data.get(chest.left().getLocation()).getOwner()); verify(storage,never()).saveContainerData(any());
        var barrel=block(0,Material.BARREL); manager.onInventoryOpen(open(TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory()))); assertNull(data.get(barrel.getLocation()).getOwner()); verify(storage,never()).saveContainerData(any());
    }
    @Test void doubleChestAccessBreakAndLockChangesRespectBothHalves() {
        var chest=doubleChest(); var left=new ContainerData(chest.left().getLocation(),co(UUID.randomUUID())); left.setLockState(LockState.PRIVATE); data.put(left.getLocation(),left);
        var right=new ContainerData(chest.right().getLocation(),co(player.getUniqueId())); right.setLockState(LockState.PRIVATE); data.put(right.getLocation(),right);
        var interact=interact(chest.block(),Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(interact); verify(interact).setCancelled(true);
        var breaking=new BlockBreakEvent(chest.block(),player); manager.onBlockBreak(breaking); assertTrue(breaking.isCancelled()); verify(storage,never()).deleteContainerData(any());
        menu(chest.block()); neverOpened(); verify(storage,never()).saveContainerData(any());
        left.setOwner(co(player.getUniqueId()));
        var shared = mock(Player.class);
        var leftOnly = mock(Player.class);
        var rightOnly = mock(Player.class);
        when(chest.inventory().getLeftSide().getViewers()).thenReturn(java.util.List.of(leftOnly, shared));
        when(chest.inventory().getRightSide().getViewers()).thenReturn(java.util.List.of(rightOnly, shared));
        try(var log=mockStatic(LockStateLog.class)) { choose(chest.block(),LockState.PUBLIC); log.verify(()->LockStateLog.record(player,chest.block().getLocation(),LockState.PUBLIC,false)); } assertEquals(LockState.PUBLIC,left.getLockState()); assertEquals(LockState.PUBLIC,right.getLockState()); assertEquals(co(player.getUniqueId()),right.getOwner());
        verify(leftOnly).closeInventory();
        verify(rightOnly).closeInventory();
        verify(shared).closeInventory();
        left.setOwner(co(UUID.randomUUID())); right.setOwner(left.getOwner()); clearInvocations(player); menu(chest.block()); neverOpened();
    }
    @Test void deniedPlayersHearHowTheLockBarsThemAndOnlyPickableChestsHintAtPicking() {
        var barrel=block(0,Material.BARREL); var locked=lock(barrel,UUID.randomUUID()); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory());
        manager.onContainerRightClickAccessCheck(interact(barrel,Action.RIGHT_CLICK_BLOCK));
        verify(player).sendMessage("§cIt's locked. Only its owner holds the key, though a steady hand and a pick might manage.");
        locked.setLockState(LockState.GUILD); manager.onInventoryOpen(open(inventory));
        verify(player).sendMessage("§cIt's sealed for members of its guild alone.");
        locked.setLockState(LockState.FACTION); manager.onContainerRightClickAccessCheck(interact(barrel,Action.RIGHT_CLICK_BLOCK));
        verify(player).sendMessage("§cIt's barred to all outside its faction.");
        var saved=net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials;
        try {
            net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=EnumSet.of(Material.BARREL); locked.setLockState(LockState.PRIVATE);
            manager.onInventoryOpen(open(inventory));
            verify(player).sendMessage("§cIt's locked. Only its owner holds the key.");
        } finally { net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=saved; }
    }
    @Test void mismatchedDoubleChestHalvesReportTheStricterLockThatBarsThePlayer() {
        var chest=doubleChest(); var left=lock(chest.block(),UUID.randomUUID()); var right=lock(chest.right().getBlock(),UUID.randomUUID());
        right.setLockState(LockState.GUILD); manager.onInventoryOpen(open(chest.inventory()));
        left.setLockState(LockState.FACTION); right.setLockState(LockState.PRIVATE); manager.onContainerRightClickAccessCheck(interact(chest.block(),Action.RIGHT_CLICK_BLOCK));
        verify(player,times(2)).sendMessage("§cIt's locked. Only its owner holds the key, though a steady hand and a pick might manage.");
        data.put(chest.left().getLocation(),new ContainerData(chest.left().getLocation())); right.setLockState(LockState.GUILD);
        manager.onInventoryOpen(open(chest.inventory()));
        verify(player).sendMessage("§cIt's sealed for members of its guild alone.");
    }
    @Test void staffSetForeignLocksWithoutTakingOwnershipOrShowingTheirTutorial() {
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        var barrel=block(0,Material.BARREL); UUID placer=MockBukkit.getMock().addPlayer("builder").getUniqueId(); var single=lock(barrel,placer);
        try(var log=mockStatic(LockStateLog.class)) { choose(barrel,LockState.PUBLIC); log.verify(()->LockStateLog.record(player,barrel.getLocation(),LockState.PUBLIC,true)); }
        assertEquals(new Lock(co(placer),LockState.PUBLIC,null),single.lock()); verify(storage).saveContainerData(single);
        verify(player).sendMessage(argThat((String line) -> line.startsWith("§eStaff override: lock owned by Char-") && line.endsWith("(builder) is now Public.")));
        // Staff bind the recorded character's guild, never their own.
        stage5Factions.guilds.member(placer,"theirs","realm").member(player.getUniqueId(),"mine","other");
        var chest=doubleChest(); var left=new ContainerData(chest.left().getLocation()); data.put(left.getLocation(),left); var right=lock(chest.right().getBlock(),placer);
        choose(chest.block(),LockState.GUILD);
        assertEquals(new Lock(co(placer),LockState.GUILD,"theirs"),right.lock()); assertEquals(right.lock(),left.lock());
        tutorial.verifyNoInteractions();
    }
    @Test void staffCannotSetUnownedLocks() {
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        var barrel=block(0,Material.BARREL); data.put(barrel.getLocation(),new ContainerData(barrel.getLocation())); menu(barrel);
        menu(doubleChest().block()); neverOpened();
        verify(player,times(2)).sendMessage("§cOnly the owner can change this lock.");
    }
    @Test void halvesWithDifferentOwnersCannotBeSetByEitherOwnerOrStaffAndAreListed() {
        var chest = doubleChest();
        ContainerData left = lock(chest.block(), player.getUniqueId());
        UUID otherOwner = UUID.randomUUID();
        ContainerData right = lock(chest.right().getBlock(), otherOwner);
        when(player.isSneaking()).thenReturn(true);

        manager.onShiftLeftClickContainer(interact(chest.block(), Action.LEFT_CLICK_BLOCK));
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        manager.onShiftLeftClickContainer(interact(chest.block(), Action.LEFT_CLICK_BLOCK));

        assertEquals(LockState.PRIVATE, left.getLockState());
        assertEquals(LockState.PRIVATE, right.getLockState());
        assertEquals(co(player.getUniqueId()), left.getOwner());
        assertEquals(co(otherOwner), right.getOwner());
        verify(storage, never()).saveContainerData(any());
        verify(player).sendMessage("§cOnly the owner can change this lock.");
        verify(player).sendMessage(contains("halves of this chest have different owners"));
        assertEquals(1, net.tfminecraft.thievery.owner.LockQuarantine.snapshot().diverged().size());
    }

    @Test void theOwnerSetsBothHalvesAndAnUnownedHalfTakesTheSameLock() {
        var chest = doubleChest();
        ContainerData left = lock(chest.block(), player.getUniqueId());
        ContainerData right = new ContainerData(chest.right().getLocation());
        data.put(right.getLocation(), right);
        choose(chest.block(), LockState.PUBLIC);
        assertEquals(new Lock(co(player.getUniqueId()), LockState.PUBLIC, null), left.lock());
        assertEquals(left.lock(), right.lock());
        stage5Factions.plays(player, UUID.randomUUID());
        clearInvocations(player);
        menu(chest.block());
        neverOpened();
    }

    @Test void singleChestBreakIsGuardedByItsOwnLock() {
        Block chest = block(0, Material.CHEST);
        ContainerData locked = lock(chest, UUID.randomUUID());
        BlockBreakEvent denied = new BlockBreakEvent(chest, player);

        manager.onBlockBreak(denied);

        assertTrue(denied.isCancelled());
        verify(player).sendMessage("§cIt's locked. Only its owner holds the key.");
        locked.setOwner(co(player.getUniqueId()));
        BlockBreakEvent allowed = new BlockBreakEvent(chest, player);
        manager.onBlockBreak(allowed);
        assertFalse(allowed.isCancelled());
        chest.setType(Material.AIR);
        MockBukkit.getMock().getScheduler().performTicks(2);
        verify(storage).deleteContainerData(chest.getLocation());
    }

    @Test void hopperDoubleChestOwnershipFallsBackToRightWhenLeftUnowned() {
        var chest=doubleChest(); var hopper=mock(Hopper.class); when(hopper.getLocation()).thenReturn(new Location(world,12,64,0)); var initiator=mock(Inventory.class); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(hopper);
        data.put(hopper.getLocation(),new ContainerData(hopper.getLocation(),co(player.getUniqueId())));
        var event=mock(InventoryMoveItemEvent.class); when(event.getInitiator()).thenReturn(initiator); when(event.getSource()).thenReturn(initiator); when(event.getDestination()).thenReturn(chest.inventory());
        manager.onInventoryMoveItem(event); verify(event).setCancelled(true); data.put(chest.right().getLocation(),new ContainerData(chest.right().getLocation(),co(player.getUniqueId()))); clearInvocations(event); manager.onInventoryMoveItem(event); verify(event,never()).setCancelled(true);
        data.put(chest.left().getLocation(),new ContainerData(chest.left().getLocation(),co(UUID.randomUUID()))); manager.onInventoryMoveItem(event); verify(event).setCancelled(true);
    }
    @Test void takingFromForeignContainerAlertsOnlyOptedInStaffAndThrottlesRepeats() {
        var barrel=block(0,Material.BARREL); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory()); var lock=lock(barrel,UUID.randomUUID());
        var staff=mock(Player.class); when(staff.getUniqueId()).thenReturn(UUID.randomUUID()); when(staff.hasPermission("thievery.admin")).thenReturn(true);
        var disabled=mock(Player.class); when(disabled.getUniqueId()).thenReturn(UUID.randomUUID()); when(disabled.hasPermission("thievery.admin")).thenReturn(true); var ordinary=mock(Player.class);
        manager.enableFeedback(staff);
        var event=mock(InventoryClickEvent.class); when(event.getWhoClicked()).thenReturn(player); when(event.getInventory()).thenReturn(inventory); when(event.getClick()).thenReturn(ClickType.LEFT); when(event.getCurrentItem()).thenReturn(new ItemStack(Material.DIAMOND));
        try(var bukkit=mockStatic(Bukkit.class,CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(staff,disabled,ordinary)); manager.onInventoryClick(event); manager.onInventoryClick(event);
            var message=ArgumentCaptor.forClass(net.kyori.adventure.text.Component.class); verify(staff).sendMessage(message.capture()); assertTrue(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(message.getValue()).contains("thief is taking from a chest")); verify(disabled,never()).sendMessage(any(net.kyori.adventure.text.Component.class)); verify(ordinary,never()).sendMessage(any(net.kyori.adventure.text.Component.class));
            manager.onBlockBreak(new BlockBreakEvent(barrel,player)); verify(staff,times(2)).sendMessage(any(net.kyori.adventure.text.Component.class));
        }
        when(event.getClick()).thenReturn(ClickType.RIGHT); manager.onInventoryClick(event); when(event.getClick()).thenReturn(ClickType.SHIFT_LEFT); when(event.getCurrentItem()).thenReturn(null); manager.onInventoryClick(event); when(event.getCurrentItem()).thenReturn(new ItemStack(Material.AIR)); manager.onInventoryClick(event);
        when(event.getCurrentItem()).thenReturn(new ItemStack(Material.DIAMOND)); lock.setOwner(co(null)); manager.onInventoryClick(event); lock.setOwner(co(player.getUniqueId())); manager.onInventoryClick(event); lock.setOwner(co(UUID.randomUUID())); when(player.hasPermission("thievery.admin")).thenReturn(true); manager.onInventoryClick(event);
        when(event.getWhoClicked()).thenReturn(mock(HumanEntity.class)); manager.onInventoryClick(event);
    }
    @Test void cancelledContainerBreakPreservesOwnershipMetadata() {
        var barrel=block(0,Material.BARREL); lock(barrel,player.getUniqueId());
        MockBukkit.getMock().getPluginManager().registerEvents(manager,MockBukkit.createMockPlugin());
        var event=new BlockBreakEvent(barrel,player); event.setCancelled(true);
        MockBukkit.getMock().getPluginManager().callEvent(event);
        MockBukkit.getMock().getScheduler().performTicks(5);
        verify(storage,never()).deleteContainerData(barrel.getLocation());
    }

    @Test void owningOnlyBrokenDoubleChestHalfStillRequiresOtherHalfAccessUnlessStaffBypasses() {
        var chest = doubleChest();
        ContainerData left = lock(chest.block(), player.getUniqueId());
        UUID otherOwner = UUID.randomUUID();
        ContainerData right = lock(chest.right().getBlock(), otherOwner);
        BlockBreakEvent denied = new BlockBreakEvent(chest.block(), player);

        manager.onBlockBreak(denied);

        assertTrue(denied.isCancelled());
        verify(storage, never()).deleteContainerData(any());
        verify(player).sendMessage("§cIt's locked. Only its owner holds the key.");
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        BlockBreakEvent allowed = new BlockBreakEvent(chest.block(), player);
        manager.onBlockBreak(allowed);
        assertFalse(allowed.isCancelled());
        verify(player).sendMessage("§cBypassing lock due to staff");
        when(chest.block().getState()).thenReturn(mock(BlockState.class));
        when(chest.block().getType()).thenReturn(Material.AIR);
        MockBukkit.getMock().getScheduler().performTicks(2);

        verify(storage).deleteContainerData(left.getLocation());
        verify(storage, never()).deleteContainerData(right.getLocation());
        assertEquals(co(otherOwner), right.getOwner());
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(booleans = {false, true})
    void hopperRejectsCapturedDoubleChestIfEarlierListenerRemovedEitherHalf(boolean removeLeft) {
        Block left = block(0, Material.CHEST);
        Block right = block(1, Material.CHEST);
        Block hopperBlock = block(3, Material.HOPPER);
        lock(left, player.getUniqueId());
        lock(right, player.getUniqueId());
        lock(hopperBlock, player.getUniqueId());

        // MockBukkit has no joined-chest inventory. These boundary inventories
        // reproduce Paper's holder lookup from the current world block state.
        DoubleChestInventory captured = mock(DoubleChestInventory.class);
        Inventory leftInventory = currentBlockInventory(left);
        Inventory rightInventory = currentBlockInventory(right);
        when(captured.getLeftSide()).thenReturn(leftInventory);
        when(captured.getRightSide()).thenReturn(rightInventory);
        DoubleChest holder = new DoubleChest(captured);
        when(captured.getHolder(false)).thenReturn(holder);
        Inventory hopperInventory = mock(Inventory.class);
        when(hopperInventory.getType()).thenReturn(InventoryType.HOPPER);
        Hopper hopper = (Hopper) hopperBlock.getState();
        when(hopperInventory.getHolder(false)).thenReturn(hopper);
        InventoryMoveItemEvent event = new InventoryMoveItemEvent(captured,
                new ItemStack(Material.DIAMOND), hopperInventory, false);

        (removeLeft ? left : right).setType(Material.AIR);
        manager.onInventoryMoveItem(event);

        assertTrue(event.isCancelled());
        verify(storage, never()).saveContainerData(any());
        verify(storage, never()).deleteContainerData(any());
        assertEquals(Material.CHEST, (removeLeft ? right : left).getType());
    }

    private Inventory currentBlockInventory(Block block) {
        Inventory inventory = mock(Inventory.class);
        when(inventory.getHolder(false)).thenAnswer(call ->
                block.getState() instanceof InventoryHolder holder ? holder : null);
        return inventory;
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({"-1,false", "0,false", "0,true"})
    void lockpickingStartsHiddenSessionRecordsNearbyAccessAndRejectsConcurrentAttempt(int nearbyRadius, boolean debugOwnChest) {
        int radius=net.tfminecraft.thievery.cache.Cache.radius; boolean own=net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest, online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline; var traits=net.tfminecraft.thievery.cache.Cache.traits;
        net.tfminecraft.thievery.cache.Cache.radius=nearbyRadius; net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=debugOwnChest; net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false; net.tfminecraft.thievery.cache.Cache.traits=List.of();
        var barrel=lockpickBlock(); var locked=lock(barrel,UUID.randomUUID()); var pick=mock(net.tfminecraft.thievery.player.LockpickDefinition.class); when(pick.getCapacity()).thenReturn(10); when(pick.getStrength()).thenReturn(.5);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true); tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick);
        var stealManager=mock(net.tfminecraft.thievery.steal.StealManager.class); var gui=mock(Inventory.class);
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class); var cooldown=mockStatic(net.tfminecraft.thievery.player.GuildAccessCooldown.class); var risk=mockStatic(net.tfminecraft.thievery.player.RiskCalculator.class); var targets=mockStatic(net.tfminecraft.thievery.player.TargetKeyResolver.class); var evil=mockStatic(net.tfminecraft.thievery.utils.EvilRpPlays.class); var sessions=mockStatic(net.tfminecraft.thievery.steal.StealManager.class); var menus=mockStatic(net.tfminecraft.thievery.steal.StealGui.class); var references=mockConstruction(net.tfminecraft.thievery.steal.ChestStealReference.class,(ref,context)->when(ref.buildTitle(any())).thenReturn("Search"))) {
            clues.when(()->net.tfminecraft.thievery.clue.ClueChecker.hasEnoughClues(player)).thenReturn(true); cooldown.when(net.tfminecraft.thievery.player.GuildAccessCooldown::today).thenReturn("2026-09-26"); targets.when(()->net.tfminecraft.thievery.player.TargetKeyResolver.forLockOwner(any())).thenReturn("target");
            sessions.when(net.tfminecraft.thievery.steal.StealManager::getInstance).thenReturn(stealManager); menus.when(()->net.tfminecraft.thievery.steal.StealGui.buildHiddenGui(any(),any(),anyString())).thenReturn(gui);
            var event=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onRightClickChest(event); verify(event,atLeastOnce()).setCancelled(true); assertEquals(1,references.constructed().size()); verify(stealManager).openSession(player,references.constructed().getFirst(),gui); assertEquals("2026-09-26",locked.getLastAccess(player.getUniqueId())); evil.verify(()->net.tfminecraft.thievery.utils.EvilRpPlays.record(player));
            verify(storage,times(nearbyRadius < 0 ? 1 : 2)).saveContainerData(locked);
            manager.onRightClickChest(event); verify(player).sendMessage("§4Someone is already picking this lock!"); verify(stealManager,times(1)).openSession(any(),any(),any());
            Player other=mock(Player.class,RETURNS_DEEP_STUBS); when(other.getUniqueId()).thenReturn(UUID.randomUUID()); when(other.getName()).thenReturn("other thief"); when(other.getInventory().getItemInMainHand()).thenReturn(new ItemStack(Material.STICK));
            var second=lockpickBlock(4);var secondData=lock(second,UUID.randomUUID());var secondEvent=interact(second,Action.RIGHT_CLICK_BLOCK);when(secondEvent.getPlayer()).thenReturn(other);
            clues.when(()->net.tfminecraft.thievery.clue.ClueChecker.hasEnoughClues(other)).thenReturn(true);
            manager.onRightClickChest(secondEvent);
            assertEquals(2,references.constructed().size());verify(stealManager).openSession(other,references.constructed().get(1),gui);
            assertEquals("2026-09-26",secondData.getLastAccess(other.getUniqueId()));
            assertEquals("2026-09-26",locked.getLastAccess(player.getUniqueId()));
            manager.onRightClickChest(event);verify(player,times(2)).sendMessage("§4Someone is already picking this lock!");verify(stealManager,times(2)).openSession(any(),any(),any());
        } finally { net.tfminecraft.thievery.cache.Cache.radius=radius; net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=own; net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online; net.tfminecraft.thievery.cache.Cache.traits=traits; }
    }
    @Test void lockpickingOpensTheProbeMenuOnlyAfterTheRingIsSolved() {
        int radius=net.tfminecraft.thievery.cache.Cache.radius; boolean own=net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest, online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline; var traits=net.tfminecraft.thievery.cache.Cache.traits;
        net.tfminecraft.thievery.cache.Cache.radius=-1; net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=false; net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false; net.tfminecraft.thievery.cache.Cache.traits=List.of();
        var barrel=lockpickBlock(); var locked=lock(barrel,UUID.randomUUID()); var pick=mock(net.tfminecraft.thievery.player.LockpickDefinition.class); when(pick.getCapacity()).thenReturn(10); when(pick.getStrength()).thenReturn(.5);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true); tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick);
        List<java.util.function.IntConsumer> solved=new ArrayList<>(); doAnswer(call->{solved.add(call.getArgument(2)); return true;}).when(minigames).start(eq(player),eq(barrel),any());
        var stealManager=mock(net.tfminecraft.thievery.steal.StealManager.class); var gui=mock(Inventory.class); List<ChestLockpickSession> opened=new ArrayList<>();
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class); var cooldown=mockStatic(net.tfminecraft.thievery.player.GuildAccessCooldown.class); var risk=mockStatic(net.tfminecraft.thievery.player.RiskCalculator.class); var targets=mockStatic(net.tfminecraft.thievery.player.TargetKeyResolver.class); var evil=mockStatic(net.tfminecraft.thievery.utils.EvilRpPlays.class); var sessions=mockStatic(net.tfminecraft.thievery.steal.StealManager.class); var menus=mockStatic(net.tfminecraft.thievery.steal.StealGui.class); var references=mockConstruction(net.tfminecraft.thievery.steal.ChestStealReference.class,(ref,context)->{opened.add((ChestLockpickSession)context.arguments().get(0)); when(ref.buildTitle(any())).thenReturn("Search");})) {
            clues.when(()->net.tfminecraft.thievery.clue.ClueChecker.hasEnoughClues(player)).thenReturn(true); cooldown.when(net.tfminecraft.thievery.player.GuildAccessCooldown::today).thenReturn("2026-10-01"); targets.when(()->net.tfminecraft.thievery.player.TargetKeyResolver.forLockOwner(any())).thenReturn("target");
            sessions.when(net.tfminecraft.thievery.steal.StealManager::getInstance).thenReturn(stealManager); menus.when(()->net.tfminecraft.thievery.steal.StealGui.buildHiddenGui(any(),any(),anyString())).thenReturn(gui);
            var event=interact(barrel,Action.RIGHT_CLICK_BLOCK);

            when(minigames.isPicking(barrel)).thenReturn(true);
            manager.onRightClickChest(event);
            verify(player).sendMessage("§4Someone is already picking this lock!"); assertTrue(solved.isEmpty());

            when(minigames.isPicking(barrel)).thenReturn(false);
            manager.onRightClickChest(event);
            assertEquals(1,solved.size()); verifyNoInteractions(stealManager); assertNull(locked.getLastAccess(player.getUniqueId())); evil.verifyNoInteractions();

            var state=barrel.getState(); when(barrel.getState()).thenReturn(mock(BlockState.class));
            solved.getFirst().accept(0); verifyNoInteractions(stealManager);
            when(barrel.getState()).thenReturn(state); tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(null);
            solved.getFirst().accept(0); verifyNoInteractions(stealManager);

            tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick);
            // A guildmate's pick nearby started the access cooldown while this lock was being worked.
            cooldown.when(()->net.tfminecraft.thievery.player.GuildAccessCooldown.isOnCooldown(anyMap(),eq(player),anyInt())).thenReturn(true); cooldown.when(()->net.tfminecraft.thievery.player.GuildAccessCooldown.formatRemaining(anyLong())).thenReturn("a day");
            solved.getFirst().accept(0); verifyNoInteractions(stealManager); verify(player).sendMessage("\u00a7cYou must wait a day before attempting to lockpick this again.");
            cooldown.when(()->net.tfminecraft.thievery.player.GuildAccessCooldown.isOnCooldown(anyMap(),eq(player),anyInt())).thenReturn(false);
            // A 27-slot barrel at a full break chance hides 8 pins, plus one per slip on the ring.
            solved.getFirst().accept(2);
            assertEquals(10,opened.getFirst().getSeizedCount());
            verify(stealManager).openSession(player,references.constructed().getFirst(),gui); assertEquals("2026-10-01",locked.getLastAccess(player.getUniqueId())); evil.verify(()->net.tfminecraft.thievery.utils.EvilRpPlays.record(player));
        } finally { net.tfminecraft.thievery.cache.Cache.radius=radius; net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=own; net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online; net.tfminecraft.thievery.cache.Cache.traits=traits; }
    }
    @Test void bothHalvesOfADoubleChestAreOneLock() {
        var pair=doubleChest();
        assertSame(pair.block(),ContainerManager.lockBlock(pair.block()));
        assertSame(pair.block(),ContainerManager.lockBlock(pair.right().getBlock()));
        var barrel=lockpickBlock(); assertSame(barrel,ContainerManager.lockBlock(barrel));
        var stone=block(6,Material.STONE); assertSame(stone,ContainerManager.lockBlock(stone));
        // A double chest inventory without a holder, or whose left side is not a chest, is its own lock.
        var odd=mock(Block.class); var oddChest=mock(Chest.class); var oddInventory=mock(DoubleChestInventory.class);
        when(odd.getState()).thenReturn(oddChest); when(oddChest.getInventory()).thenReturn(oddInventory);
        assertSame(odd,ContainerManager.lockBlock(odd));
        var leftless=mock(Inventory.class); var notChest=mock(org.bukkit.inventory.InventoryHolder.class);
        when(leftless.getHolder()).thenReturn(notChest); when(leftless.getHolder(false)).thenReturn(notChest);
        when(oddInventory.getLeftSide()).thenReturn(leftless); when(oddInventory.getHolder(false)).thenReturn(new DoubleChest(oddInventory));
        assertSame(odd,ContainerManager.lockBlock(odd));
    }
    @Test void aThiefAlreadyWorkingALockCannotStartAnother() {
        var traits=net.tfminecraft.thievery.cache.Cache.traits; boolean online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline, own=net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest;
        net.tfminecraft.thievery.cache.Cache.traits=List.of(); net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false; net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=false;
        var barrel=lockpickBlock(); lock(barrel,UUID.randomUUID()); var pick=mock(net.tfminecraft.thievery.player.LockpickDefinition.class);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true); tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick);
        when(minigames.isPlaying(player.getUniqueId())).thenReturn(true);
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class)) {
            clues.when(()->net.tfminecraft.thievery.clue.ClueChecker.hasEnoughClues(player)).thenReturn(true);
            manager.onRightClickChest(interact(barrel,Action.RIGHT_CLICK_BLOCK));
            manager.testPick(player,barrel);
            verify(player,times(2)).sendMessage("\u00a7cYou're already working a lock.");
            verify(minigames,never()).start(any(),any(),any());
            verify(minigames,never()).start(any(),any(),anyBoolean(),any());
        } finally { net.tfminecraft.thievery.cache.Cache.traits=traits; net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online; net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=own; }
    }
    @Test void staffTestPickSkipsThiefChecksButStillNeedsAContainerAndALockpick() {
        var traits=net.tfminecraft.thievery.cache.Cache.traits; net.tfminecraft.thievery.cache.Cache.traits=List.of("thief");
        var barrel=lockpickBlock(); var locked=lock(barrel,player.getUniqueId()); var pick=mock(net.tfminecraft.thievery.player.LockpickDefinition.class); when(pick.getCapacity()).thenReturn(10); when(pick.getStrength()).thenReturn(.5);
        var stealManager=mock(net.tfminecraft.thievery.steal.StealManager.class); var gui=mock(Inventory.class); var saved=net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials;
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class); var cooldown=mockStatic(net.tfminecraft.thievery.player.GuildAccessCooldown.class); var risk=mockStatic(net.tfminecraft.thievery.player.RiskCalculator.class); var targets=mockStatic(net.tfminecraft.thievery.player.TargetKeyResolver.class); var evil=mockStatic(net.tfminecraft.thievery.utils.EvilRpPlays.class); var sessions=mockStatic(net.tfminecraft.thievery.steal.StealManager.class); var menus=mockStatic(net.tfminecraft.thievery.steal.StealGui.class); var references=mockConstruction(net.tfminecraft.thievery.steal.ChestStealReference.class,(ref,context)->when(ref.buildTitle(any())).thenReturn("Search"))) {
            cooldown.when(net.tfminecraft.thievery.player.GuildAccessCooldown::today).thenReturn("2026-10-02"); targets.when(()->net.tfminecraft.thievery.player.TargetKeyResolver.forLockOwner(any())).thenReturn("target");
            sessions.when(net.tfminecraft.thievery.steal.StealManager::getInstance).thenReturn(stealManager); menus.when(()->net.tfminecraft.thievery.steal.StealGui.buildHiddenGui(any(),any(),anyString())).thenReturn(gui);
            manager.testPick(player,null);
            manager.testPick(player,block(6,Material.STONE));
            net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=Set.of(Material.BARREL); manager.testPick(player,barrel); net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=saved;
            verify(player,times(3)).sendMessage("§cLook at a container within 5 blocks.");
            manager.testPick(player,barrel); verify(player).sendMessage("§cHold a lockpick to test a pick.");
            tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick);
            when(minigames.isPicking(barrel)).thenReturn(true); manager.testPick(player,barrel); verify(player).sendMessage("§4Someone is already picking this lock!");
            when(minigames.isPicking(barrel)).thenReturn(false); verify(minigames,never()).start(any(),any(),anyBoolean(),any());
            manager.testPick(player,barrel);
            verify(minigames).start(eq(player),eq(barrel),eq(true),any());
            verify(stealManager).openSession(player,references.constructed().getFirst(),gui); clues.verifyNoInteractions();
            assertEquals("2026-10-02",locked.getLastAccess(player.getUniqueId()));
        } finally { net.tfminecraft.thievery.cache.Cache.traits=traits; net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=saved; }
    }
    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> accessibleContainerCases() {
        return java.util.stream.Stream.of("owner", "unowned", "public", "guild", "faction", "staff")
                .flatMap(access -> java.util.stream.Stream.of(false, true)
                        .flatMap(doubleChest -> java.util.stream.Stream.of(false, true)
                                .map(debug -> org.junit.jupiter.params.provider.Arguments.of(access, doubleChest, debug))));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.MethodSource("accessibleContainerCases")
    void normalLockpickingRejectsAccessibleContainers(String access, boolean doubleChest, boolean debug) {
        var traits = net.tfminecraft.thievery.cache.Cache.traits;
        boolean oldDebug = net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest;
        net.tfminecraft.thievery.cache.Cache.traits = List.of();
        net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest = debug;
        var pair = doubleChest ? doubleChest() : null;
        Block target = pair == null ? lockpickBlock() : pair.block();
        UUID owner = switch (access) {
            case "owner" -> player.getUniqueId();
            case "unowned" -> null;
            default -> UUID.randomUUID();
        };
        LockState state = switch (access) {
            case "public" -> LockState.PUBLIC;
            case "guild" -> LockState.GUILD;
            case "faction" -> LockState.FACTION;
            default -> LockState.PRIVATE;
        };
        lock(target, owner).setLockState(state);
        if (pair != null) lock(pair.right().getBlock(), owner).setLockState(state);
        stage5Factions.guild(owner, "owner-guild", "realm");
        stage5Factions.guild(player.getUniqueId(), access.equals("faction") ? "other-guild" : "owner-guild", "realm");
        when(player.hasPermission("thievery.admin")).thenReturn(access.equals("staff"));
        tools.when(() -> ToolResolver.isLockpick(any())).thenReturn(true);
        var event = interact(target, Action.RIGHT_CLICK_BLOCK);
        try (var clues = mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class);
                var guilds = mockStatic(net.tfminecraft.thievery.utils.GuildChecker.class, CALLS_REAL_METHODS);
                var evil = mockStatic(net.tfminecraft.thievery.utils.EvilRpPlays.class)) {
            manager.onRightClickChest(event);

            verify(event).setCancelled(true);
            verify(player).sendMessage("§cNo need for picks, it's already open to you.");
            verify(player, never()).sendMessage("§cBypassing lock due to staff");
            clues.verifyNoInteractions();
            guilds.verifyNoInteractions();
            evil.verifyNoInteractions();
            verifyNoInteractions(minigames);
            verify(storage, never()).saveContainerData(any());
        } finally {
            net.tfminecraft.thievery.cache.Cache.traits = traits;
            net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest = oldDebug;
        }
    }

    @Test void lockpickingRejectsOwnedTargetsMissingCluesAndCooldownBeforeOpeningMenu() {
        boolean online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline; var traits=net.tfminecraft.thievery.cache.Cache.traits; net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false; net.tfminecraft.thievery.cache.Cache.traits=List.of();
        var barrel=lockpickBlock(); var locked=lock(barrel,player.getUniqueId()); var event=interact(barrel,Action.RIGHT_CLICK_BLOCK); tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true);
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class); var cooldown=mockStatic(net.tfminecraft.thievery.player.GuildAccessCooldown.class)) {
            manager.onRightClickChest(event); verify(player).sendMessage("§cNo need for picks, it's already open to you."); clues.verifyNoInteractions();
            locked.setOwner(co(UUID.randomUUID())); manager.onRightClickChest(event); clues.verify(()->net.tfminecraft.thievery.clue.ClueChecker.sendInsufficientCluesMessage(player));
            clues.when(()->net.tfminecraft.thievery.clue.ClueChecker.hasEnoughClues(player)).thenReturn(true); manager.onRightClickChest(event); verify(storage,never()).saveContainerData(any());
            var pick=mock(net.tfminecraft.thievery.player.LockpickDefinition.class); tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick); cooldown.when(()->net.tfminecraft.thievery.player.GuildAccessCooldown.isOnCooldown(anyMap(),eq(player),anyInt())).thenReturn(true); cooldown.when(()->net.tfminecraft.thievery.player.GuildAccessCooldown.formatRemaining(anyLong())).thenReturn("one day");
            manager.onRightClickChest(event); verify(player).sendMessage(contains("one day before attempting")); verify(storage,never()).saveContainerData(any());
        } finally { net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online; net.tfminecraft.thievery.cache.Cache.traits=traits; }
    }
    @Test void lockpickGuardIgnoresOtherActionsGravesNoncontainersAndExcludedMaterials() {
        var barrel=block(0,Material.BARREL); var event=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onRightClickChest(event); verify(event,never()).setCancelled(true);
        manager.onRightClickChest(interact(null,Action.RIGHT_CLICK_BLOCK)); manager.onRightClickChest(interact(barrel,Action.LEFT_CLICK_BLOCK)); manager.onRightClickChest(interact(block(4,Material.STONE),Action.RIGHT_CLICK_BLOCK));
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true); graves.when(()->GraveManager.get().isGrave(barrel)).thenReturn(true); manager.onRightClickChest(event); verify(event,never()).setCancelled(true);
        graves.when(()->GraveManager.get().isGrave(barrel)).thenReturn(false); var saved=net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials;
        try { net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=Set.of(Material.BARREL); manager.onRightClickChest(event); verify(event,never()).setCancelled(true); } finally { net.tfminecraft.thievery.cache.Parameters.excludedContainerMaterials=saved; }
    }
    Block lockpickBlock() { return lockpickBlock(0); }
    Block lockpickBlock(int x) {
        var real=block(x,Material.BARREL); var block=mock(Block.class); var container=mock(Container.class); var inventory=mock(Inventory.class);
        when(block.getLocation()).thenReturn(real.getLocation()); when(block.getType()).thenReturn(Material.BARREL); when(block.getState()).thenReturn(container);
        when(container.getInventory()).thenReturn(inventory); when(container.getLocation()).thenReturn(real.getLocation()); when(container.getBlock()).thenReturn(block);
        when(inventory.getHolder(false)).thenReturn(container); when(inventory.getSize()).thenReturn(27);
        return block;
    }
    @Test void laterProtectionCancellationPreservesContainerMetadata() {
        var barrel=block(0,Material.BARREL); lock(barrel,player.getUniqueId());
        var registration=MockBukkit.createMockPlugin();
        MockBukkit.getMock().getPluginManager().registerEvents(manager,registration);
        MockBukkit.getMock().getPluginManager().registerEvents(new org.bukkit.event.Listener() {
            @org.bukkit.event.EventHandler(priority=org.bukkit.event.EventPriority.HIGH)
            public void protect(BlockBreakEvent event) { event.setCancelled(true); }
        },registration);
        var event=new BlockBreakEvent(barrel,player);
        MockBukkit.getMock().getPluginManager().callEvent(event);
        MockBukkit.getMock().getScheduler().performTicks(5);
        assertTrue(event.isCancelled()); assertEquals(Material.BARREL,barrel.getType());
        verify(storage,never()).deleteContainerData(barrel.getLocation());
    }
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value=Material.class,names={"BARREL","CHEST"})
    void allowedBreakPreservesMetadataIfAContainerRemainsAtTheLocation(Material replacement) {
        var barrel=block(0,Material.BARREL);lock(barrel,player.getUniqueId());
        var event=new BlockBreakEvent(barrel,player);manager.onBlockBreak(event);assertFalse(event.isCancelled());
        if(replacement!=Material.BARREL) {barrel.setType(Material.AIR);barrel.setType(replacement);lock(barrel,UUID.randomUUID());}
        var retained=data.get(barrel.getLocation());MockBukkit.getMock().getScheduler().performTicks(5);
        assertEquals(replacement,barrel.getType());assertSame(retained,data.get(barrel.getLocation()));verify(storage,never()).deleteContainerData(any());
    }
    @Test void placingBesideAnExistingDoubleChestDoesNotTreatItAsAMerge() {
        var chest=doubleChest();lock(chest.block(),UUID.randomUUID());lock(chest.right().getBlock(),UUID.randomUUID());
        Block placed=mock(Block.class);Chest placedState=mock(Chest.class);
        when(placed.getState()).thenReturn(placedState);when(placed.getType()).thenReturn(Material.CHEST);when(placed.getLocation()).thenReturn(new Location(world,10,64,1));
        when(placed.getRelative(any(org.bukkit.block.BlockFace.class))).thenReturn(block(20,Material.AIR));when(placed.getRelative(org.bukkit.block.BlockFace.NORTH)).thenReturn(chest.block());
        var event=mock(BlockPlaceEvent.class);when(event.getPlayer()).thenReturn(player);when(event.getBlockPlaced()).thenReturn(placed);
        manager.onBlockPlace(event);verify(event,never()).setCancelled(true);assertEquals(co(player.getUniqueId()),data.get(placed.getLocation()).getOwner());
        assertNotEquals(co(player.getUniqueId()),data.get(chest.left().getLocation()).getOwner());assertNotEquals(co(player.getUniqueId()),data.get(chest.right().getLocation()).getOwner());
    }
    @Test void successfulDoubleChestBreakDeletesOnlyRemovedHalfAfterBlockRemoval() {
        var chest=doubleChest();
        data.put(chest.left().getLocation(),new ContainerData(chest.left().getLocation(),co(player.getUniqueId())));
        data.put(chest.right().getLocation(),new ContainerData(chest.right().getLocation(),co(player.getUniqueId())));
        var event=new BlockBreakEvent(chest.block(),player); manager.onBlockBreak(event);
        assertFalse(event.isCancelled()); verify(storage,never()).deleteContainerData(any());
        when(chest.block().getState()).thenReturn(mock(BlockState.class)); when(chest.block().getType()).thenReturn(Material.AIR);
        MockBukkit.getMock().getScheduler().performTicks(5);
        verify(storage).deleteContainerData(chest.left().getLocation());
        verify(storage,never()).deleteContainerData(chest.right().getLocation());
    }

    @Test void lockpickingRequiresConfiguredCharacterTraitsBeforeCheckingClues() {
        var savedTraits=net.tfminecraft.thievery.cache.Cache.traits;
        boolean online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline;
        net.tfminecraft.thievery.cache.Cache.traits=List.of("thief"); net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false;
        var barrel=lockpickBlock();lock(barrel,UUID.randomUUID());var event=interact(barrel,Action.RIGHT_CLICK_BLOCK);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true);
        var provider = mock(CharacterIdentity.class);
        var providerPlugin = MockBukkit.createMockPlugin();
        var session = new CharacterSession(new CharacterRef(player.getUniqueId(), UUID.randomUUID()), 1);
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class)) {
            manager.onRightClickChest(event);
            verify(event).setCancelled(true);
            clues.verifyNoInteractions();
            verify(player, never()).sendMessage(anyString());
            MockBukkit.getMock().getServicesManager().register(CharacterIdentity.class, provider, providerPlugin, ServicePriority.Normal);
            manager.onRightClickChest(event);
            clues.verifyNoInteractions();
            verify(player, never()).sendMessage(anyString());
            when(provider.currentSession(player)).thenReturn(Optional.of(session));
            when(provider.isCurrent(session)).thenReturn(true);
            when(provider.info(session.ref().characterId())).thenReturn(Optional.of(
                    new CharacterInfo(session.ref(), "Scholar", CharacterStatus.ALIVE, null, Set.of("scholar"), 0, null)));
            manager.onRightClickChest(event);
            verify(player).sendMessage("§cYou lack the training to pick locks!");
            clues.verifyNoInteractions();
            when(provider.info(session.ref().characterId())).thenReturn(Optional.of(
                    new CharacterInfo(session.ref(), "Thief", CharacterStatus.ALIVE, null, Set.of("scholar", "thief"), 0, null)));
            manager.onRightClickChest(event);
            clues.verify(()->net.tfminecraft.thievery.clue.ClueChecker.sendInsufficientCluesMessage(player));
            verify(storage,never()).saveContainerData(any());
        } finally {net.tfminecraft.thievery.cache.Cache.traits=savedTraits;net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online;}
    }
    @Test void doubleChestAlreadyAccessibleCheckRequiresAccessToBothHalves() {
        var savedTraits=net.tfminecraft.thievery.cache.Cache.traits;boolean online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline,own=net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest;
        net.tfminecraft.thievery.cache.Cache.traits=List.of();net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false;net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=false;
        var chest=doubleChest();var left=lock(chest.block(),player.getUniqueId());var right=lock(chest.right().getBlock(),player.getUniqueId());var event=interact(chest.block(),Action.RIGHT_CLICK_BLOCK);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true);
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class)) {
            manager.onRightClickChest(event);verify(player).sendMessage("§cNo need for picks, it's already open to you.");clues.verifyNoInteractions();
            left.setOwner(co(UUID.randomUUID()));right.setOwner(left.getOwner());right.setLockState(LockState.PUBLIC);manager.onRightClickChest(event);
            right.setLockState(LockState.PRIVATE);manager.onRightClickChest(event);
            clues.verify(()->net.tfminecraft.thievery.clue.ClueChecker.sendInsufficientCluesMessage(player),times(2));
            // Halves with different owners cannot be picked until staff settle the owner.
            right.setOwner(co(player.getUniqueId()));manager.onRightClickChest(event);
            left.setOwner(co(player.getUniqueId()));right.setOwner(co(UUID.randomUUID()));manager.onRightClickChest(event);
            verify(player,times(2)).sendMessage("§cThis lock can't be picked.");
            clues.verify(()->net.tfminecraft.thievery.clue.ClueChecker.sendInsufficientCluesMessage(player),times(2));
            verify(storage,never()).saveContainerData(any());
        } finally {net.tfminecraft.thievery.cache.Cache.traits=savedTraits;net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online;net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=own;}
    }
    @Test void absentGuildMembersDenyPickingUnlessAnActiveWindowAllowsAWarning() {
        var savedTraits=net.tfminecraft.thievery.cache.Cache.traits;boolean online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline;
        net.tfminecraft.thievery.cache.Cache.traits=List.of();net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=true;
        var barrel=lockpickBlock();UUID ownerId=UUID.randomUUID();lock(barrel,ownerId);var event=interact(barrel,Action.RIGHT_CLICK_BLOCK);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true);
        try(var window=mockStatic(net.tfminecraft.thievery.cache.LockpickTargetCache.class);var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class)) {
            stage5Factions.guild(ownerId,"night-watch","realm");
            manager.onRightClickChest(event);verify(player).sendMessage("§cCannot lockpick - this lock's owners are away.");clues.verifyNoInteractions();
            window.when(()->net.tfminecraft.thievery.cache.LockpickTargetCache.isActive("guild:night-watch")).thenReturn(true);
            window.when(()->net.tfminecraft.thievery.cache.LockpickTargetCache.getRemainingMs("guild:night-watch")).thenReturn(65000L);
            manager.onRightClickChest(event);verify(player).sendMessage("§eThis lock's owners are away - 1m 5s remaining on lockpick window.");
            clues.verify(()->net.tfminecraft.thievery.clue.ClueChecker.sendInsufficientCluesMessage(player));verify(storage,never()).saveContainerData(any());
        } finally {net.tfminecraft.thievery.cache.Cache.traits=savedTraits;net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online;}
    }
    @Test void startingDoubleChestSessionRecordsBothHalvesAndPingsEachHalfOnlyOnce() {
        int radius=net.tfminecraft.thievery.cache.Cache.radius;var traits=net.tfminecraft.thievery.cache.Cache.traits;
        boolean online=net.tfminecraft.thievery.cache.Cache.requireOwnerOnline,own=net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest;
        net.tfminecraft.thievery.cache.Cache.radius=1;net.tfminecraft.thievery.cache.Cache.traits=List.of();net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=false;net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=false;
        var chest=doubleChest();UUID owner=UUID.randomUUID();var left=lock(chest.block(),owner);var right=lock(chest.right().getBlock(),owner);
        var pick=mock(net.tfminecraft.thievery.player.LockpickDefinition.class);when(pick.getCapacity()).thenReturn(10);when(pick.getStrength()).thenReturn(.5);
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true);tools.when(()->ToolResolver.resolveLockpick(any())).thenReturn(pick);
        var stealManager=mock(net.tfminecraft.thievery.steal.StealManager.class);var menu=mock(Inventory.class);List<ChestLockpickSession> started=new ArrayList<>();List<Runnable> closers=new ArrayList<>();
        try(var clues=mockStatic(net.tfminecraft.thievery.clue.ClueChecker.class);var cooldown=mockStatic(net.tfminecraft.thievery.player.GuildAccessCooldown.class);var risk=mockStatic(net.tfminecraft.thievery.player.RiskCalculator.class);var targets=mockStatic(net.tfminecraft.thievery.player.TargetKeyResolver.class);var evil=mockStatic(net.tfminecraft.thievery.utils.EvilRpPlays.class);var sessions=mockStatic(net.tfminecraft.thievery.steal.StealManager.class);var menus=mockStatic(net.tfminecraft.thievery.steal.StealGui.class);var references=mockConstruction(net.tfminecraft.thievery.steal.ChestStealReference.class,(reference,context)->{started.add((ChestLockpickSession)context.arguments().get(0));closers.add((Runnable)context.arguments().get(1));when(reference.buildTitle(any())).thenReturn("Double chest");})) {
            clues.when(()->net.tfminecraft.thievery.clue.ClueChecker.hasEnoughClues(player)).thenReturn(true);cooldown.when(net.tfminecraft.thievery.player.GuildAccessCooldown::today).thenReturn("2026-09-26");targets.when(()->net.tfminecraft.thievery.player.TargetKeyResolver.forLockOwner(co(owner))).thenReturn("owner-target");
            sessions.when(net.tfminecraft.thievery.steal.StealManager::getInstance).thenReturn(stealManager);menus.when(()->net.tfminecraft.thievery.steal.StealGui.buildHiddenGui(any(),any(),anyString())).thenReturn(menu);
            manager.onRightClickChest(interact(chest.block(),Action.RIGHT_CLICK_BLOCK));
            assertEquals(1,started.size());assertSame(chest.block(),started.getFirst().getChestBlock());assertEquals(54,started.getFirst().getLayout().getLogicalSlotCount());assertEquals("owner-target",started.getFirst().getTargetKey());
            assertEquals("2026-09-26",left.getLastAccess(player.getUniqueId()));assertEquals("2026-09-26",right.getLastAccess(player.getUniqueId()));assertEquals(co(owner),left.getOwner());assertEquals(co(owner),right.getOwner());
            verify(storage,times(2)).saveContainerData(left);verify(storage,times(2)).saveContainerData(right);
            verify(stealManager).openSession(player,references.constructed().getFirst(),menu);
            closers.getFirst().run();manager.onRightClickChest(interact(chest.block(),Action.RIGHT_CLICK_BLOCK));assertEquals(2,started.size());
        } finally {net.tfminecraft.thievery.cache.Cache.radius=radius;net.tfminecraft.thievery.cache.Cache.traits=traits;net.tfminecraft.thievery.cache.Cache.requireOwnerOnline=online;net.tfminecraft.thievery.cache.Cache.debugAllowOwnChest=own;}
    }

    @Test void doubleChestTheftFeedbackUsesTheCanonicalLeftLocation() {
        var chest = doubleChest();
        lock(chest.block(), UUID.randomUUID());
        var staff = mock(Player.class);
        when(staff.getUniqueId()).thenReturn(UUID.randomUUID());
        when(staff.hasPermission("thievery.admin")).thenReturn(true);
        manager.enableFeedback(staff);
        var event = mock(InventoryClickEvent.class);
        when(event.getWhoClicked()).thenReturn(player);
        when(event.getInventory()).thenReturn(chest.inventory());
        when(event.getClick()).thenReturn(ClickType.SHIFT_LEFT);
        when(event.getCurrentItem()).thenReturn(new ItemStack(Material.DIAMOND));
        try (var bukkit = mockStatic(Bukkit.class, CALLS_REAL_METHODS)) {
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(staff));
            manager.onInventoryClick(event);
            var feedback = ArgumentCaptor.forClass(net.kyori.adventure.text.Component.class);
            verify(staff).sendMessage(feedback.capture());
            String message = net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(feedback.getValue());
            assertTrue(message.contains("thief is taking from a chest"));
            verify(storage).loadContainerData(chest.left().getLocation());
            verify(storage, never()).loadContainerData(chest.right().getLocation());
        }
    }


    // --- Stage 6a: guard mode, hopper minecarts, writers ---

    static final String STARTING="§cLocks are starting up. Try again shortly.";

    @Test void guardModeRefusesBreakingPlacingRotatingPickingAndTestPicks() {
        net.tfminecraft.thievery.owner.LockGuard.enter("test");
        var barrel=block(0,Material.BARREL); var locked=lock(barrel,player.getUniqueId());
        var breaking=new BlockBreakEvent(barrel,player); manager.onBlockBreak(breaking); assertTrue(breaking.isCancelled());
        var stone=new BlockBreakEvent(block(3,Material.STONE),player); manager.onBlockBreak(stone); assertFalse(stone.isCancelled());
        var place=mock(BlockPlaceEvent.class); when(place.getPlayer()).thenReturn(player); when(place.getBlockPlaced()).thenReturn(block(5,Material.BARREL)); manager.onBlockPlace(place); verify(place).setCancelled(true);
        when(player.isSneaking()).thenReturn(true); var rotate=interact(barrel,Action.LEFT_CLICK_BLOCK); manager.onShiftLeftClickContainer(rotate); verify(rotate).setCancelled(true); assertEquals(LockState.PRIVATE,locked.getLockState());
        tools.when(()->ToolResolver.isLockpick(any())).thenReturn(true); var pick=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onRightClickChest(pick); verify(pick).setCancelled(true);
        manager.testPick(player,barrel);
        verify(player,times(5)).sendMessage(STARTING); verify(storage,never()).saveContainerData(any()); verify(minigames,never()).start(any(),any(),any());
    }
    @Test void guardModeKeepsPlayersOutOfLockedContainersOpensPublicOnesWithoutClaimingAndShowsStaffAReadOnlyCopy() {
        net.tfminecraft.thievery.owner.LockGuard.enter("test");
        var barrel=block(0,Material.BARREL); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory()); inventory.setItem(3,new ItemStack(Material.DIAMOND,2));
        var unowned=open(inventory); manager.onInventoryOpen(unowned); verify(unowned,never()).setCancelled(true); assertNull(data.get(barrel.getLocation()).getOwner());
        var check=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(check); verify(check,never()).setCancelled(true);
        var locked=lock(barrel,UUID.randomUUID()); locked.setLockState(LockState.PUBLIC);
        var open=open(inventory); manager.onInventoryOpen(open); verify(open,never()).setCancelled(true);
        locked.setLockState(LockState.GUILD);
        var denied=open(inventory); manager.onInventoryOpen(denied); verify(denied).setCancelled(true);
        var deniedCheck=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(deniedCheck); verify(deniedCheck).setCancelled(true);
        verify(player,times(2)).sendMessage(STARTING);
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        var staffCheck=interact(barrel,Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(staffCheck); verify(staffCheck,never()).setCancelled(true);
        var staff=open(inventory); manager.onInventoryOpen(staff); verify(staff).setCancelled(true);
        MockBukkit.getMock().getScheduler().performTicks(1);
        var shown=ArgumentCaptor.forClass(Inventory.class); verify(player).openInventory(shown.capture());
        assertEquals(27,shown.getValue().getSize()); assertEquals(new ItemStack(Material.DIAMOND,2),shown.getValue().getItem(3)); assertNull(shown.getValue().getItem(0));
        assertNotSame(inventory.getItem(3),shown.getValue().getItem(3));
        assertSame(shown.getValue(),shown.getValue().getHolder().getInventory());
        var view=TestInventories.withHolderLookup(shown.getValue()); var click=mock(InventoryClickEvent.class); when(click.getWhoClicked()).thenReturn(player); when(click.getInventory()).thenReturn(view); manager.onInventoryClick(click); verify(click).setCancelled(true);
        var drag=mock(InventoryDragEvent.class); when(drag.getInventory()).thenReturn(view); manager.onInventoryDrag(drag); verify(drag).setCancelled(true);
        var plain=TestInventories.withHolderLookup(inventory); var otherDrag=mock(InventoryDragEvent.class); when(otherDrag.getInventory()).thenReturn(plain); manager.onInventoryDrag(otherDrag); verify(otherDrag,never()).setCancelled(true);
        verify(storage,never()).saveContainerData(any());
    }
    @Test void guardModeChecksBothHalvesOfADoubleChest() {
        net.tfminecraft.thievery.owner.LockGuard.enter("test");
        var chest=doubleChest(); var event=open(chest.inventory()); manager.onInventoryOpen(event); verify(event,never()).setCancelled(true); assertNull(data.get(chest.left().getLocation()).getOwner());
        var check=interact(chest.block(),Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(check); verify(check,never()).setCancelled(true);
        lock(chest.right().getBlock(),UUID.randomUUID());
        var denied=open(chest.inventory()); manager.onInventoryOpen(denied); verify(denied).setCancelled(true);
        var deniedCheck=interact(chest.block(),Action.RIGHT_CLICK_BLOCK); manager.onContainerRightClickAccessCheck(deniedCheck); verify(deniedCheck).setCancelled(true);
        verify(storage,never()).saveContainerData(any());
    }
    @Test void hopperMinecartsCannotTouchOwnedNonPublicContainersFromEitherSide() {
        // The rule without the public-take allowance; with it, carts pull from no owned container (below).
        net.tfminecraft.thievery.cache.Cache.publicTakesEnabled=false;
        try { hopperMinecartRules(); } finally { net.tfminecraft.thievery.cache.Cache.publicTakesEnabled=true; }
    }
    void hopperMinecartRules() {
        var cart=mock(org.bukkit.entity.minecart.HopperMinecart.class); var initiator=mock(Inventory.class); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(cart);
        var barrel=block(0,Material.BARREL); var barrelInventory=mock(Inventory.class); when(barrelInventory.getHolder(false)).thenReturn((Container)barrel.getState());
        var event=new InventoryMoveItemEvent(barrelInventory,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled(),"unowned containers feed carts");
        var locked=lock(barrel,player.getUniqueId());
        event=new InventoryMoveItemEvent(barrelInventory,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled(),"even the owner's own private chest");
        locked.setLockState(LockState.PUBLIC);
        event=new InventoryMoveItemEvent(barrelInventory,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled());
        event=new InventoryMoveItemEvent(initiator,new ItemStack(Material.DIAMOND),barrelInventory,true); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled());
        locked.setLockState(LockState.FACTION);
        event=new InventoryMoveItemEvent(initiator,new ItemStack(Material.DIAMOND),barrelInventory,true); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled(),"pushing into a locked chest");
        var entityContainer=mock(Inventory.class); when(entityContainer.getHolder(false)).thenReturn(mock(org.bukkit.entity.minecart.StorageMinecart.class));
        event=new InventoryMoveItemEvent(entityContainer,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled());
        var chest=doubleChest(); var right=lock(chest.right().getBlock(),UUID.randomUUID());
        event=new InventoryMoveItemEvent(holderOf(chest.holder()),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled(),"either half of a double chest");
        right.setLockState(LockState.PUBLIC);
        event=new InventoryMoveItemEvent(holderOf(chest.holder()),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled());
        net.tfminecraft.thievery.owner.LockGuard.enter("test");
        event=new InventoryMoveItemEvent(holderOf(chest.holder()),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled(),"guard mode stops carts at any owned container");
        var noDestination=mock(InventoryMoveItemEvent.class); when(noDestination.getInitiator()).thenReturn(initiator); when(noDestination.getSource()).thenReturn(initiator);
        manager.onInventoryMoveItem(noDestination); verify(noDestination,never()).setCancelled(true);
        var spare=mock(Inventory.class); when(spare.getHolder(false)).thenReturn(null);
        event=new InventoryMoveItemEvent(spare,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled());
    }
    @Test void blockHoppersNeedTheExactOwnerOnEveryOwnedHalfAndStopInGuardMode() {
        var hopper=mock(Hopper.class); Location hopperLocation=new Location(world,1,64,0); when(hopper.getLocation()).thenReturn(hopperLocation);
        var initiator=mock(Inventory.class); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(hopper);
        data.put(hopperLocation,new ContainerData(hopperLocation,co(player.getUniqueId())));
        var chest=doubleChest(); lock(chest.block(),player.getUniqueId());
        var event=new InventoryMoveItemEvent(holderOf(chest.holder()),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled(),"an unowned half goes with its owned partner");
        lock(chest.right().getBlock(),UUID.randomUUID());
        event=new InventoryMoveItemEvent(holderOf(chest.holder()),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled());
        data.put(chest.left().getLocation(),new ContainerData(chest.left().getLocation())); data.put(chest.right().getLocation(),new ContainerData(chest.right().getLocation()));
        event=new InventoryMoveItemEvent(holderOf(chest.holder()),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled(),"a wholly unowned chest is not the hopper owner's");
        // An alt's hopper on its main's chest: different characters, so nothing moves.
        var barrel=block(4,Material.BARREL); lock(barrel,UUID.randomUUID()); data.put(hopperLocation,new ContainerData(hopperLocation,co(UUID.randomUUID())));
        event=new InventoryMoveItemEvent(holderOf(barrel),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled());
        data.put(hopperLocation,ContainerData.unreadable(hopperLocation));
        event=new InventoryMoveItemEvent(initiator,new ItemStack(Material.DIAMOND),initiator,true); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled(),"an unreadable hopper moves nothing");
        data.put(hopperLocation,new ContainerData(hopperLocation,LockOwner.server()));
        var serverChest=lock(barrel,UUID.randomUUID()); serverChest.setOwner(LockOwner.server());
        event=new InventoryMoveItemEvent(holderOf(barrel),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertFalse(event.isCancelled(),"server hoppers serve server containers");
        net.tfminecraft.thievery.owner.LockGuard.enter("test");
        event=new InventoryMoveItemEvent(holderOf(barrel),new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled());
    }
    Inventory holderOf(Block block) { return holderOf((InventoryHolder)block.getState()); }
    Inventory holderOf(InventoryHolder holder) { var inventory=mock(Inventory.class); when(inventory.getHolder(false)).thenReturn(holder); return inventory; }
    @Test void aDoubleChestWithoutTwoChestSidesIsTreatedAsUnreadable() {
        var hopper=mock(Hopper.class); Location hopperLocation=new Location(world,1,64,0); when(hopper.getLocation()).thenReturn(hopperLocation);
        var initiator=mock(Inventory.class); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(hopper);
        data.put(hopperLocation,new ContainerData(hopperLocation,co(player.getUniqueId())));
        for (boolean leftIsChest : new boolean[] {false, true}) {
            var holder=mock(DoubleChest.class); var inventory=mock(Inventory.class); when(inventory.getHolder(false)).thenReturn(holder);
            when(holder.getLeftSide(false)).thenReturn(leftIsChest ? mock(Chest.class) : mock(InventoryHolder.class)); when(holder.getRightSide(false)).thenReturn(mock(InventoryHolder.class));
            var event=new InventoryMoveItemEvent(inventory,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(event); assertTrue(event.isCancelled());
        }
    }
    @Test void placementWithoutACharacterLeavesContainersUnownedAndSessionlessStaffStampTheServer() {
        stage5Factions.plays(player,null);
        var barrel=block(0,Material.BARREL); var place=mock(BlockPlaceEvent.class); when(place.getPlayer()).thenReturn(player); when(place.getBlockPlaced()).thenReturn(barrel);
        manager.onBlockPlace(place); verify(place,never()).setCancelled(true); assertFalse(data.containsKey(barrel.getLocation())); verify(storage,never()).saveContainerData(any());
        verify(storage).deleteContainerData(barrel.getLocation());
        var chest=block(3,Material.CHEST); lock(block(4,Material.CHEST),UUID.randomUUID()); when(place.getBlockPlaced()).thenReturn(chest);
        manager.onBlockPlace(place); verify(place).setCancelled(true);
        when(player.hasPermission("thievery.admin")).thenReturn(true); when(place.getBlockPlaced()).thenReturn(barrel);
        manager.onBlockPlace(place); assertEquals(LockOwner.server(),data.get(barrel.getLocation()).getOwner()); assertEquals(LockState.PRIVATE,data.get(barrel.getLocation()).getLockState());
        verify(player).sendTitle("§6Lock State","§ePrivate",5,30,10);
    }
    @Test void serverContainersOpenOnlyForStaffAndOnlyStaffSetThem() {
        var barrel=block(0,Material.BARREL); var server=lock(barrel,player.getUniqueId()); server.setOwner(LockOwner.server()); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory());
        var denied=open(inventory); manager.onInventoryOpen(denied); verify(denied).setCancelled(true);
        menu(barrel); neverOpened();
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        var staff=open(inventory); manager.onInventoryOpen(staff); verify(staff,never()).setCancelled(true);
        choose(barrel,LockState.GUILD); verify(player).sendMessage("§cIts owner has no guild."); assertEquals(LockState.PRIVATE,server.getLockState());
        pick(player,LockState.PUBLIC); assertEquals(new Lock(LockOwner.server(),LockState.PUBLIC,null),server.lock());
        verify(player).sendMessage("§eStaff override: lock owned by the server is now Public.");
    }
    @Test void openingAChestWhoseHalvesShareAnOwnerKeepsBoth() {
        var chest=doubleChest(); var left=lock(chest.block(),player.getUniqueId()); var right=lock(chest.right().getBlock(),player.getUniqueId()); right.setLockState(LockState.GUILD);
        manager.onInventoryOpen(open(chest.inventory()));
        assertEquals(LockState.PRIVATE,left.getLockState()); assertEquals(LockState.GUILD,right.getLockState()); assertEquals(left.getOwner(),right.getOwner());
    }
    @Test void anUnreadableHalfIsNeverCopiedOntoItsUnownedPartner() {
        when(player.hasPermission("thievery.admin")).thenReturn(true);
        var chest=doubleChest(); var left=new ContainerData(chest.left().getLocation()); data.put(left.getLocation(),left); data.put(chest.right().getLocation(),ContainerData.unreadable(chest.right().getLocation()));
        var event=open(chest.inventory()); manager.onInventoryOpen(event);
        verify(event,never()).setCancelled(true); assertNull(left.getOwner()); verify(storage,never()).saveContainerData(any());
        assertEquals(1,net.tfminecraft.thievery.owner.LockQuarantine.snapshot().diverged().size());
    }
    @Test void staffCannotRotateAChestWithAnUnreadableHalf() {
        when(player.hasPermission("thievery.admin")).thenReturn(true); when(player.isSneaking()).thenReturn(true);
        var chest=doubleChest(); var left=new ContainerData(chest.left().getLocation()); data.put(left.getLocation(),left); data.put(chest.right().getLocation(),ContainerData.unreadable(chest.right().getLocation()));
        manager.onShiftLeftClickContainer(interact(chest.block(),Action.LEFT_CLICK_BLOCK));
        verify(player).sendMessage("§cThis lock's record is unreadable. Use /thievery locks setowner to replace it."); assertEquals(LockState.DEFAULT,left.getLockState());
    }
    @Test void unreadableRecordsCannotBeRotatedEvenByStaff() {
        when(player.hasPermission("thievery.admin")).thenReturn(true); when(player.isSneaking()).thenReturn(true);
        var barrel=block(0,Material.BARREL); data.put(barrel.getLocation(),ContainerData.unreadable(barrel.getLocation()));
        manager.onShiftLeftClickContainer(interact(barrel,Action.LEFT_CLICK_BLOCK));
        var chest=doubleChest(); var left=ContainerData.unreadable(chest.left().getLocation()); data.put(left.getLocation(),left); data.put(chest.right().getLocation(),ContainerData.unreadable(chest.right().getLocation()));
        manager.onShiftLeftClickContainer(interact(chest.block(),Action.LEFT_CLICK_BLOCK));
        verify(player,times(2)).sendMessage("§cThis lock's record is unreadable. Use /thievery locks setowner to replace it.");
        verify(storage,never()).saveContainerData(any()); assertEquals(LockState.PRIVATE,left.getLockState());
    }
    @Test void anErrorWhileCheckingALockCancelsTheEvent() {
        var barrel=block(0,Material.BARREL); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory());
        when(storage.loadContainerData(any())).thenThrow(new IllegalStateException("disk gone"));
        var event=open(inventory); manager.onInventoryOpen(event); verify(event).setCancelled(true);
        var breaking=new BlockBreakEvent(barrel,player); manager.onBlockBreak(breaking); assertTrue(breaking.isCancelled());
    }
    @Test void onlyTheFactionsLeaderReleasesItsChestAndThenOwnsIt() {
        var barrel=block(0,Material.BARREL); UUID founder=UUID.randomUUID(); var locked=bind(lock(barrel,founder),LockState.FACTION,"realm");
        UUID me=player.getUniqueId(); stage5Factions.guilds.member(me,"inc","realm");
        menu(barrel); neverOpened(); verify(player).sendMessage("§cThis belongs to a faction. Only the faction's leader can change its lock.");
        // Nor can the member on record.
        locked.setOwner(co(me)); menu(barrel); neverOpened(); locked.setOwner(co(founder));
        stage5Factions.guilds.leads(me,"realm");
        choose(barrel,LockState.PRIVATE);
        assertEquals(new Lock(co(me),LockState.PRIVATE,null),locked.lock());
        choose(barrel,LockState.GUILD);
        assertEquals(new Lock(co(me),LockState.GUILD,"inc"),locked.lock());
    }
    @Test void aLeaderReleasesBothHalvesWhoeverIsOnRecordForEach() {
        var chest=doubleChest(); var left=bind(lock(chest.left().getBlock(),UUID.randomUUID()),LockState.FACTION,"realm"); var right=bind(lock(chest.right().getBlock(),UUID.randomUUID()),LockState.FACTION,"realm");
        UUID me=player.getUniqueId(); stage5Factions.guilds.member(me,"inc","realm").leads(me,"realm");
        choose(chest.block(),LockState.PUBLIC);
        assertEquals(new Lock(co(me),LockState.PUBLIC,null),left.lock()); assertEquals(left.lock(),right.lock());
        // Halves of two factions belong to nobody who can change them together.
        bind(left,LockState.FACTION,"realm"); left.setOwner(co(UUID.randomUUID())); bind(right,LockState.FACTION,"other");
        clearInvocations(player); menu(chest.block()); neverOpened();
    }
    @Test void aChestPlacedOntoAnotherTakesThatHalfsLock() {
        UUID me=player.getUniqueId(), founder=UUID.randomUUID(); stage5Factions.guilds.member(me,"inc","realm").member(founder,"theirs","realm");
        var placed=mock(BlockPlaceEvent.class); when(placed.getPlayer()).thenReturn(player); var chest=block(0,Material.CHEST); when(placed.getBlockPlaced()).thenReturn(chest);
        var beside=block(1,Material.CHEST); var neighbour=bind(lock(beside,founder),LockState.FACTION,"realm");
        try(var rules=mockStatic(ChestMergeRules.class,CALLS_REAL_METHODS)) {
            rules.when(()->ChestMergeRules.joinedHalf(chest)).thenReturn(beside.getLocation());
            manager.onBlockPlace(placed); verify(placed,never()).setCancelled(true);
            assertEquals(neighbour.lock(),data.get(chest.getLocation()).lock());
            verify(player).sendTitle("§6Lock State","§eFaction",5,30,10);
            // A stand-alone chest beside it, and one joined to an unowned half, start as the placer's own.
            rules.when(()->ChestMergeRules.joinedHalf(chest)).thenReturn(null);
            manager.onBlockPlace(placed); assertEquals(new Lock(co(me),LockState.PUBLIC,null),data.get(chest.getLocation()).lock());
            data.put(beside.getLocation(),new ContainerData(beside.getLocation())); rules.when(()->ChestMergeRules.joinedHalf(chest)).thenReturn(beside.getLocation());
            manager.onBlockPlace(placed); assertEquals(co(me),data.get(chest.getLocation()).getOwner());
        }
        // Someone on record who left the faction may not extend its chest.
        neighbour=bind(lock(beside,me),LockState.FACTION,"realm"); stage5Factions.guilds.member(me,"else","other");
        manager.onBlockPlace(placed); verify(placed).setCancelled(true);
    }
    boolean moves(Inventory source,Inventory destination,Inventory initiator) { var event=new InventoryMoveItemEvent(source,new ItemStack(Material.DIAMOND),destination,initiator==source); if(initiator!=source&&initiator!=destination) throw new AssertionError(); manager.onInventoryMoveItem(event); return !event.isCancelled(); }
    @Test void hoppersServeTheirGroupWhoeverPlacedThemAndTheirOwnersOwnSetups() {
        UUID me=player.getUniqueId(), mate=UUID.randomUUID(); stage5Factions.guilds.member(me,"inc","realm").member(mate,"inc","realm");
        var hopperBlock=block(1,Material.HOPPER); var hopper=mock(Inventory.class); when(hopper.getType()).thenReturn(InventoryType.HOPPER); var state=(Hopper)hopperBlock.getState(); when(hopper.getHolder(false)).thenReturn(state);
        var barrel=block(4,Material.BARREL); var chest=holderOf(barrel);
        var above=bind(lock(barrel,mate),LockState.FACTION,"realm"); var under=bind(lock(hopperBlock,me),LockState.FACTION,"realm");
        assertTrue(moves(chest,hopper,hopper)); assertTrue(moves(hopper,chest,hopper));
        bind(under,LockState.GUILD,"inc"); assertFalse(moves(chest,hopper,hopper),"a guild's hopper under the faction's chest"); assertFalse(moves(hopper,chest,hopper));
        bind(under,LockState.PUBLIC,null); assertFalse(moves(chest,hopper,hopper),"a member's own hopper under another's chest");
        var cart=holderOf(mock(org.bukkit.entity.minecart.StorageMinecart.class)); assertTrue(moves(hopper,cart,hopper)); assertTrue(moves(cart,hopper,hopper));
        bind(under,LockState.FACTION,"realm"); assertFalse(moves(hopper,cart,hopper),"a group's goods never leave in a cart"); assertTrue(moves(cart,hopper,hopper)); bind(under,LockState.PUBLIC,null);
        // The same character on record for both: works while they are a member.
        above.setOwner(co(me)); assertTrue(moves(chest,hopper,hopper)); assertTrue(moves(hopper,chest,hopper));
        manager=new ContainerManager(); storage=construction.constructed().getLast();
        stage5Factions.guilds.member(me,"else","other"); assertFalse(moves(chest,hopper,hopper),"left the faction"); assertTrue(moves(hopper,chest,hopper),"may still give");
        // A group's hopper never carries its goods into a former member's own chest.
        bind(above,LockState.PRIVATE,null); bind(under,LockState.FACTION,"realm"); assertFalse(moves(hopper,chest,hopper)); assertTrue(moves(chest,hopper,hopper));
    }
    @Test void anOpenGroupChestClosesForSomeoneWhoLeftTheGroup() {
        UUID me=player.getUniqueId(), mate=UUID.randomUUID(); stage5Factions.guilds.member(mate,"inc","realm").member(me,"inc","realm");
        var barrel=block(0,Material.BARREL); bind(lock(barrel,mate),LockState.FACTION,"realm"); var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory());
        var drag=mock(InventoryDragEvent.class); when(drag.getInventory()).thenReturn(inventory); when(drag.getWhoClicked()).thenReturn(player);
        var click=mock(InventoryClickEvent.class); when(click.getInventory()).thenReturn(inventory); when(click.getWhoClicked()).thenReturn(player); when(click.getClick()).thenReturn(ClickType.RIGHT);
        manager.onInventoryDrag(drag); manager.onInventoryClick(click); verify(drag,never()).setCancelled(true); verify(click,never()).setCancelled(true);
        stage5Factions.guilds.leave(me);
        manager.onInventoryDrag(drag); manager.onInventoryClick(click); verify(drag).setCancelled(true); verify(click).setCancelled(true);
        MockBukkit.getMock().getScheduler().performTicks(1); verify(player,times(2)).closeInventory();
        when(player.hasPermission("thievery.admin")).thenReturn(true); manager.onInventoryDrag(drag); verify(drag).setCancelled(true);
    }
    @Test void openingADoubleChestCopiesTheGroupOntoItsUnownedHalf() {
        var chest=doubleChest(); var left=lock(chest.block(),player.getUniqueId()); left.setLockState(LockState.FACTION); left.setLockGroup("realm");
        var right=new ContainerData(chest.right().getLocation()); data.put(right.getLocation(),right);
        stage5Factions.guilds.member(player.getUniqueId(),"inc","realm");
        manager.onInventoryOpen(open(chest.inventory()));
        assertEquals("realm",right.getLockGroup()); assertEquals(LockState.FACTION,right.getLockState());
        var mirrored=doubleChest(); var owned=lock(mirrored.right().getBlock(),player.getUniqueId()); owned.setLockState(LockState.GUILD); owned.setLockGroup("inc");
        var unowned=new ContainerData(mirrored.left().getLocation()); data.put(unowned.getLocation(),unowned);
        manager.onInventoryOpen(open(mirrored.inventory()));
        assertEquals("inc",unowned.getLockGroup());
    }
    @Test void withTheAllowanceOnHopperMinecartsPullFromNoOwnedContainerButStillFeedPublicOnes() {
        var cart=mock(org.bukkit.entity.minecart.HopperMinecart.class); var initiator=mock(Inventory.class); when(initiator.getType()).thenReturn(InventoryType.HOPPER); when(initiator.getHolder(false)).thenReturn(cart);
        var barrel=block(0,Material.BARREL); var barrelInventory=mock(Inventory.class); when(barrelInventory.getHolder(false)).thenReturn((Container)barrel.getState());
        var shared=lock(barrel,UUID.randomUUID()); shared.setLockState(LockState.PUBLIC);
        var pull=new InventoryMoveItemEvent(barrelInventory,new ItemStack(Material.DIAMOND),initiator,false); manager.onInventoryMoveItem(pull); assertTrue(pull.isCancelled(),"a cart would empty a public chest past the allowance");
        var push=new InventoryMoveItemEvent(initiator,new ItemStack(Material.DIAMOND),barrelInventory,true); manager.onInventoryMoveItem(push); assertFalse(push.isCancelled());
    }
    @Test void openingAnOwnedContainerHandsTheViewToPublicTakesAfterAnyClaim() {
        var takes=mock(net.tfminecraft.thievery.publictake.PublicTakes.class);
        try(var publicTakes=mockStatic(net.tfminecraft.thievery.publictake.PublicTakes.class)) {
            publicTakes.when(net.tfminecraft.thievery.publictake.PublicTakes::get).thenReturn(takes);
            var barrel=block(0,Material.BARREL); var shared=lock(barrel,UUID.randomUUID()); shared.setLockState(LockState.PUBLIC);
            var inventory=TestInventories.withHolderLookup(((Container)barrel.getState()).getInventory());
            var event=open(inventory); manager.onInventoryOpen(event);
            verify(takes).watch(player,inventory,Material.BARREL,shared);
            var chest=doubleChest(); var left=lock(chest.block(),UUID.randomUUID()); left.setLockState(LockState.PUBLIC);
            manager.onInventoryOpen(open(chest.inventory()));
            var right=data.get(chest.right().getLocation()); var pair=chest.inventory();
            verify(takes).watch(eq(player),eq(pair),any(),eq(left),eq(right));
            // In guard mode only containers that open as usual are watched.
            net.tfminecraft.thievery.owner.LockGuard.enter("test");
            clearInvocations(takes);
            manager.onInventoryOpen(open(inventory));
            manager.onInventoryOpen(open(chest.inventory()));
            verify(takes).watch(player,inventory,Material.BARREL,shared);
            verify(takes).watch(eq(player),eq(pair),any(),eq(left),eq(right));
            shared.setLockState(LockState.PRIVATE); left.setLockState(LockState.PRIVATE); clearInvocations(takes);
            manager.onInventoryOpen(open(inventory));
            manager.onInventoryOpen(open(chest.inventory()));
            verifyNoInteractions(takes);
        }
    }
    @Test void publicTakesCanStopABreakOfAPublicStoreOnEitherKindOfContainer() {
        var takes=mock(net.tfminecraft.thievery.publictake.PublicTakes.class);
        try(var publicTakes=mockStatic(net.tfminecraft.thievery.publictake.PublicTakes.class)) {
            publicTakes.when(net.tfminecraft.thievery.publictake.PublicTakes::get).thenReturn(takes);
            when(takes.blocksBreak(any(),any(),any(ContainerData[].class))).thenReturn(true);
            var barrel=block(0,Material.BARREL); lock(barrel,UUID.randomUUID()).setLockState(LockState.PUBLIC);
            var single=new BlockBreakEvent(barrel,player); manager.onBlockBreak(single); assertTrue(single.isCancelled());
            verify(player).sendMessage("§c"+net.tfminecraft.thievery.publictake.PublicTakes.NO_BREAKING);
            var chest=doubleChest(); lock(chest.block(),UUID.randomUUID()).setLockState(LockState.PUBLIC);
            var pair=new BlockBreakEvent(chest.block(),player); manager.onBlockBreak(pair); assertTrue(pair.isCancelled());
            verify(player,times(2)).sendMessage("§c"+net.tfminecraft.thievery.publictake.PublicTakes.NO_BREAKING);
        }
    }
}

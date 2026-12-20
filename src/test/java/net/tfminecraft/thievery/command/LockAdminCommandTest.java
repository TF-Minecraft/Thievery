package net.tfminecraft.thievery.command;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;

import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.block.DoubleChest;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Player;
import org.bukkit.inventory.DoubleChestInventory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockito.MockedStatic;

import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.cache.Parameters;
import net.tfminecraft.thievery.door.ContainerData;
import net.tfminecraft.thievery.door.ContainerDataManager;
import net.tfminecraft.thievery.door.DoorData;
import net.tfminecraft.thievery.door.DoorDataManager;
import net.tfminecraft.thievery.door.EntityLockData;
import net.tfminecraft.thievery.door.EntityLockDataManager;
import net.tfminecraft.thievery.door.LockState;
import net.tfminecraft.thievery.owner.CharacterNames;
import net.tfminecraft.thievery.owner.LockFileWriter;
import net.tfminecraft.thievery.owner.LockGuard;
import net.tfminecraft.thievery.owner.LockGuildBridge;
import net.tfminecraft.thievery.owner.LockOwner;
import net.tfminecraft.thievery.owner.LockQuarantine;
import net.tfminecraft.thievery.owner.LockRecords;
import net.tfminecraft.thievery.owner.LockStores;
import net.tfminecraft.thievery.owner.OwnerCodec;
import net.tfminecraft.thievery.owner.OwnerIdentity;
import net.tfminecraft.thievery.testsupport.FactionFixture;
import net.tfminecraft.thievery.testsupport.FakeGuilds;
import net.tfminecraft.tlibs.character.CharacterStatus;
import net.tfminecraft.thievery.testsupport.Said;

class LockAdminCommandTest {
    @TempDir Path temp;
    World world;
    Player staff;
    CommandSender console;
    Logger log;
    LockAdminCommand command;
    FactionFixture identity;
    MockedStatic<Thievery> plugin;
    ContainerDataManager containers;
    DoorDataManager doors;
    Location at;

    @BeforeEach
    void setUp() {
        MockBukkit.mock();
        world = MockBukkit.getMock().addSimpleWorld("locks");
        identity = new FactionFixture();
        var instance = mock(Thievery.class);
        when(instance.getDataFolder()).thenReturn(temp.toFile());
        plugin = mockStatic(Thievery.class);
        plugin.when(Thievery::getInstance).thenReturn(instance);
        staff = mock(Player.class);
        when(staff.getName()).thenReturn("Mod");
        when(staff.getUniqueId()).thenReturn(UUID.randomUUID());
        when(staff.hasPermission("thievery.admin")).thenReturn(true);
        console = mock(CommandSender.class);
        when(console.getName()).thenReturn("CONSOLE");
        when(console.hasPermission("thievery.admin")).thenReturn(true);
        log = mock(Logger.class);
        command = new LockAdminCommand(temp.resolve("logs/locks-audit.log"), log);
        containers = new ContainerDataManager();
        doors = new DoorDataManager();
        at = new Location(world, 100_000 + Math.abs(UUID.randomUUID().hashCode() % 50_000), 70, 3);
    }

    @AfterEach
    void tearDown() {
        containers.deleteContainerData(at);
        containers.deleteContainerData(at.clone().add(1, 0, 0));
        doors.deleteDoorData(at);
        plugin.close();
        identity.close();
        MockBukkit.unmock();
    }

    String last() {
        return Said.all().getLast();
    }

    List<String> audit() throws Exception {
        return Files.readAllLines(temp.resolve("logs/locks-audit.log"));
    }

    @Test
    void onlyStaffMayUseItAndBadArgumentsGetTheUsage() {
        CommandSender player = mock(CommandSender.class);
        command.handle(player, new String[] { "quarantine" });
        Said.once(player, "You don't have permission to use this command");
        for (String[] args : new String[][] { {}, {"setowner"}, {"rename", "x"} }) {
            command.handle(console, args);
            assertEquals("Usage: /thievery locks quarantine | /thievery locks groups | /thievery locks inactivity [dryrun] | /thievery locks setowner <character|uuid|server> | /thievery locks unlock <owner|faction> <target> [radius <blocks>] [dryrun]", last());
        }
        command.handle(console, new String[] { "setowner", "server" });
        assertEquals("Look at the lock in game to set its owner.", last());
    }

    @Test
    void completionOffersTheSubcommandsAndServer() {
        assertEquals(List.of("groups", "inactivity", "quarantine", "setowner", "unlock"), LockAdminCommand.complete(new String[] { "" }));
        assertEquals(List.of("dryrun"), LockAdminCommand.complete(new String[] { "inactivity", "" }));
        assertEquals(List.of(), LockAdminCommand.complete(new String[] { "inactivity", "dryrun", "" }));
        CommandSender helper = mock(CommandSender.class);
        when(helper.hasPermission(LockAdminCommand.BULK_UNLOCK_PERMISSION)).thenReturn(true);
        assertEquals(List.of(), LockAdminCommand.complete(helper, new String[] { "inactivity", "" }));
        assertEquals(List.of("setowner"), LockAdminCommand.complete(new String[] { "SET" }));
        assertEquals(List.of("server"), LockAdminCommand.complete(new String[] { "setowner", "s" }));
        assertEquals(List.of(), LockAdminCommand.complete(new String[] { "quarantine", "s" }));
        assertEquals(List.of(), LockAdminCommand.complete(new String[] { "setowner", "x", "y" }));
    }

    @Test void ownerCompletionIncludesLivingOnlineIdsAndOnlyUniqueSingleTokenNames() {
        var online = MockBukkit.getMock().addPlayer("Online");
        UUID id = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaaa");
        identity.plays(online, id);
        var alive = new net.tfminecraft.tlibs.character.CharacterInfo(
                new net.tfminecraft.tlibs.character.CharacterRef(online.getUniqueId(), id), "Alice",
                CharacterStatus.ALIVE, null, java.util.Set.of(), 0, java.time.Instant.EPOCH);
        identity.identity().when(() -> OwnerIdentity.info(id)).thenReturn(Optional.of(alive));
        try (var names = mockStatic(CharacterNames.class)) {
            names.when(CharacterNames::available).thenReturn(true);
            names.when(() -> CharacterNames.find("Alice")).thenReturn(List.of(alive));
            assertEquals(List.of("server", id.toString(), "Alice"), LockAdminCommand.complete(new String[]{"setowner", ""}));
            assertEquals(List.of("Alice"), LockAdminCommand.complete(new String[]{"setowner", "aL"}));
            assertEquals(List.of(id.toString()), LockAdminCommand.complete(new String[]{"setowner", id.toString().substring(0, 8).toUpperCase()}));
            names.when(() -> CharacterNames.find("Alice")).thenReturn(List.of(alive, alive));
            assertEquals(List.of(id.toString()), LockAdminCommand.complete(new String[]{"setowner", "A"}));
            names.when(CharacterNames::available).thenReturn(false);
            assertEquals(List.of("server", id.toString()), LockAdminCommand.complete(new String[]{"setowner", ""}));
            for (CharacterStatus status : List.of(CharacterStatus.DEAD, CharacterStatus.MISSING)) {
                identity.identity().when(() -> OwnerIdentity.info(id)).thenReturn(Optional.of(FactionFixture.info(id, online.getUniqueId(), status)));
                assertEquals(List.of("server"), LockAdminCommand.complete(new String[]{"setowner", ""}));
            }
            identity.identity().when(OwnerIdentity::available).thenReturn(false);
            assertEquals(List.of("server"), LockAdminCommand.complete(new String[]{"setowner", ""}));
        }
    }

    @Test void ownerNamesMustRoundTripThroughTheSingleTokenParser() {
        var online = MockBukkit.getMock().addPlayer("Online");
        UUID id = UUID.randomUUID(); identity.plays(online, id);
        try (var names = mockStatic(CharacterNames.class)) {
            names.when(CharacterNames::available).thenReturn(true);
            for (String name : List.of("", " ", "Two Words", "server", UUID.randomUUID().toString(), "Unique")) {
                var info = new net.tfminecraft.tlibs.character.CharacterInfo(
                        new net.tfminecraft.tlibs.character.CharacterRef(online.getUniqueId(), id), name,
                        CharacterStatus.ALIVE, null, java.util.Set.of(), 0, java.time.Instant.EPOCH);
                identity.identity().when(() -> OwnerIdentity.info(id)).thenReturn(Optional.of(info));
                names.when(() -> CharacterNames.find(name)).thenReturn(List.of());
                assertEquals(List.of("server", id.toString()), LockAdminCommand.complete(new String[]{"setowner", ""}));
            }
            var different = FactionFixture.info(UUID.randomUUID(), online.getUniqueId(), CharacterStatus.ALIVE);
            names.when(() -> CharacterNames.find("Unique")).thenReturn(List.of(different));
            assertEquals(List.of("server", id.toString()), LockAdminCommand.complete(new String[]{"setowner", ""}));
            identity.plays(online, null);
            assertEquals(List.of("server"), LockAdminCommand.complete(new String[]{"setowner", ""}));
        }
    }

    @Test
    void quarantineListsEverySectionWithPerOwnerCountsAndIsAudited() throws Exception {
        UUID account = UUID.randomUUID();
        LockQuarantine.Contents contents = new LockQuarantine.Contents();
        for (int i = 0; i < 10; i++) {
            contents.quarantined.add(new LockQuarantine.Entry("data/0_0/" + i + "_64_0.json", account.toString(), "no reviewed heir"));
        }
        contents.quarantined.add(new LockQuarantine.Entry("data/0_0/x.json", "not-a-uuid", "no reviewed heir"));
        contents.unreadable.add(new LockQuarantine.Entry("data/0_0/u.json", null, "unreadable: not JSON"));
        contents.missing.add(new LockQuarantine.Entry("door-data/0_0/m.json", account.toString(), "missing after replay"));
        LockQuarantine.replace(temp.resolve("migrations/quarantine.json"), contents);
        LockQuarantine.noteDiverged("locks 1 64 1 / locks 2 64 1");
        LockGuildBridge.set(new FakeGuilds());

        command.handle(console, new String[] { "QUARANTINE" });

        assertTrue(Said.all().contains("Locks: FULL"));
        assertTrue(Said.all().contains("11 quarantined, 1 unreadable, 1 missing after replay, 1 double chests with two owners."));
        assertTrue(Said.all().stream().anyMatch(line -> line.contains("unresolved account") && line.contains(account.toString()) && line.endsWith(": 10")));
        assertTrue(Said.all().contains("  not-a-uuid: 1"));
        assertTrue(Said.all().contains("Quarantined:"));
        assertTrue(Said.all().contains("  data/0_0/0_64_0.json (no reviewed heir)"));
        assertTrue(Said.all().contains("  ...and 3 more in plugins/Thievery/migrations/quarantine.json"));
        assertTrue(Said.all().contains("  data/0_0/u.json (unreadable: not JSON)"));
        assertTrue(Said.all().contains("  door-data/0_0/m.json (missing after replay)"));
        assertTrue(Said.all().contains("  locks 1 64 1 / locks 2 64 1 (two owners)"));
        assertFalse(Said.all().stream().anyMatch(line -> line.contains("lockGuild is missing")));
        assertTrue(audit().getFirst().endsWith("CONSOLE listed the lock quarantine"));

        Said.clear();
        LockQuarantine.reset();
        LockGuard.enter("restart required");
        LockGuildBridge.set(net.tfminecraft.thievery.owner.LockGuilds.UNAVAILABLE);
        command.handle(console, new String[] { "quarantine" });
        assertTrue(Said.all().contains("Locks: GUARD (restart required)"));
        assertTrue(Said.all().contains("Guild and faction locks deny everyone: SimpleFactions lockGuild is missing."));
        assertFalse(Said.all().stream().anyMatch(line -> line.startsWith("Quarantined")));
    }

    @Test
    void setOwnerIsRefusedWhileLocksAreStartingUpOrWhenTheTargetIsUnknown() {
        LockGuard.enter("test");
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals("Starting up | Locks will be ready shortly", last());
        LockGuard.forceFull();
        UUID stranger = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(stranger)).thenReturn(Optional.empty());
        command.handle(staff, new String[] { "setowner", stranger.toString() });
        assertEquals("No character has the ID " + stranger + ".", last());
        UUID dead = UUID.randomUUID();
        var deadInfo = FactionFixture.info(dead, UUID.randomUUID(), CharacterStatus.DEAD);
        identity.identity().when(() -> OwnerIdentity.info(dead)).thenReturn(Optional.of(deadInfo));
        command.handle(staff, new String[] { "setowner", dead.toString() });
        assertEquals("" + deadInfo.name() + " is dead. Give the lock to a living character.", last());
        UUID missing = UUID.randomUUID();
        var missingInfo = FactionFixture.info(missing, UUID.randomUUID(), CharacterStatus.MISSING);
        identity.identity().when(() -> OwnerIdentity.info(missing)).thenReturn(Optional.of(missingInfo));
        command.handle(staff, new String[] { "setowner", missing.toString() });
        assertEquals("" + missingInfo.name() + " is missing. Give the lock to a living character.", last());
        try (var names = mockStatic(CharacterNames.class)) {
            command.handle(staff, new String[] { "setowner", "Kira" });
            assertEquals("Character names need TLibs 2.5.0. Use the character's UUID instead.", last());
            names.when(CharacterNames::available).thenReturn(true);
            names.when(() -> CharacterNames.find("Kira")).thenReturn(List.of());
            command.handle(staff, new String[] { "setowner", "Kira" });
            assertEquals("No single living character is called Kira. Use the character's UUID instead.", last());
            var one = FactionFixture.info(UUID.randomUUID(), UUID.randomUUID(), CharacterStatus.ALIVE);
            names.when(() -> CharacterNames.find("Twins")).thenReturn(List.of(one, one));
            command.handle(staff, new String[] { "setowner", "Twins" });
            assertTrue(last().startsWith("No single living character is called Twins"));
            // A UUID-shaped name that is not canonical is looked up as a name.
            names.when(() -> CharacterNames.find("1-1-1-1-1")).thenReturn(List.of());
            command.handle(staff, new String[] { "setowner", "1-1-1-1-1" });
            assertTrue(last().startsWith("No single living character is called 1-1-1-1-1"));
        }
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals("Look at a container, locked door or lockable display within 5 blocks.", last());
    }

    @Test
    void setOwnerReplacesAnUnreadableContainerRecordAndClearsItsQuarantineListing() throws Exception {
        Block barrel = at.getBlock();
        barrel.setType(Material.BARREL);
        Path file = containers.getFileForLocation(at).toPath();
        Files.createDirectories(file.getParent());
        UUID thief = UUID.randomUUID();
        Files.writeString(file, "{\"owner\":\"nope\",\"lockState\":\"PUBLIC\",\"accessMap\":{\"" + thief + "\":\"2026-10-01\"}}");
        assertTrue(containers.loadContainerData(at).isUnreadable());
        when(staff.getTargetBlockExact(5)).thenReturn(barrel);
        UUID kira = UUID.randomUUID();

        command.handle(staff, new String[] { "setowner", kira.toString() });

        ContainerData data = containers.loadContainerData(at);
        assertEquals(LockOwner.character(kira), data.getOwner());
        assertEquals(LockState.PRIVATE, data.getLockState());
        assertEquals(java.util.Map.of(thief, "2026-10-01"), data.getAccessMap(), "account cooldowns survive the fix");
        assertTrue(last().contains("now belongs to"));
        assertTrue(last().contains("(was an unreadable record)"));
        assertTrue(LockQuarantine.snapshot().unreadable().isEmpty());
        assertTrue(audit().getFirst().contains("Mod set the owner of the container at locks " + at.getBlockX() + " 70 3 from an unreadable record to"));

        command.handle(staff, new String[] { "setowner", "SERVER" });
        assertEquals(LockOwner.server(), containers.loadContainerData(at).getOwner());
        try (var names = mockStatic(CharacterNames.class)) {
            UUID rook = UUID.randomUUID();
            names.when(CharacterNames::available).thenReturn(true);
            names.when(() -> CharacterNames.find("Rook")).thenReturn(List.of(FactionFixture.info(rook, UUID.randomUUID(), CharacterStatus.ALIVE)));
            command.handle(staff, new String[] { "setowner", "Rook" });
            assertEquals(LockOwner.character(rook), containers.loadContainerData(at).getOwner());
        }
    }

    @Test
    void setOwnerSetsBothHalvesOfADoubleChestAndClearsTheTwoOwnerListing() {
        Location right = at.clone().add(1, 0, 0);
        containers.saveContainerData(new ContainerData(at, LockOwner.character(UUID.randomUUID())));
        containers.saveContainerData(new ContainerData(right, LockOwner.character(UUID.randomUUID())));
        String pair = "locks " + at.getBlockX() + " 70 3 / locks " + right.getBlockX() + " 70 3";
        LockQuarantine.noteDiverged(pair);
        Block block = mock(Block.class);
        Chest left = mock(Chest.class);
        Chest rightChest = mock(Chest.class);
        DoubleChestInventory inventory = mock(DoubleChestInventory.class);
        DoubleChest holder = mock(DoubleChest.class);
        when(block.getState()).thenReturn(left);
        when(block.getType()).thenReturn(Material.CHEST);
        when(block.getLocation()).thenReturn(at);
        when(left.getInventory()).thenReturn(inventory);
        when(left.getLocation()).thenReturn(at);
        when(rightChest.getLocation()).thenReturn(right);
        when(inventory.getHolder(false)).thenReturn(holder);
        when(holder.getLeftSide(false)).thenReturn(left);
        when(holder.getRightSide(false)).thenReturn(rightChest);
        when(staff.getTargetBlockExact(5)).thenReturn(block);
        var viewer = mock(org.bukkit.entity.HumanEntity.class);
        var leftViewer = mock(org.bukkit.entity.HumanEntity.class);
        var rightViewer = mock(org.bukkit.entity.HumanEntity.class);
        when(inventory.getViewers()).thenReturn(List.of(viewer));
        org.bukkit.inventory.Inventory leftHalf = mock(org.bukkit.inventory.Inventory.class);
        org.bukkit.inventory.Inventory rightHalf = mock(org.bukkit.inventory.Inventory.class);
        when(left.getBlockInventory()).thenReturn(leftHalf);
        when(rightChest.getBlockInventory()).thenReturn(rightHalf);
        when(leftHalf.getViewers()).thenReturn(List.of(leftViewer, viewer));
        when(rightHalf.getViewers()).thenReturn(List.of(rightViewer));

        command.handle(staff, new String[] { "setowner", "server" });

        verify(viewer).closeInventory();
        verify(leftViewer).closeInventory();
        verify(rightViewer).closeInventory();
        assertEquals(LockOwner.server(), containers.loadContainerData(at).getOwner());
        assertEquals(LockOwner.server(), containers.loadContainerData(right).getOwner());
        assertTrue(LockQuarantine.snapshot().diverged().isEmpty());
        assertEquals(2, Said.all().stream().filter(line -> line.contains("now belongs to the server")).count());
    }

    @Test
    void setOwnerOnDoorsNeedsALockWithAReadableKeyAndStrength() throws Exception {
        Block door = at.getBlock();
        door.setType(Material.OAK_DOOR);
        when(staff.getTargetBlockExact(5)).thenReturn(door);
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals("That door is not locked.", last());
        Path file = Path.of("plugins/Thievery/door-data").resolve((at.getBlockX() >> 4) + "_" + (at.getBlockZ() >> 4))
                .resolve(at.getBlockX() + "_70_3.json");
        Files.createDirectories(file.getParent());
        for (String lost : new String[] { "{\"ownerUUID\":\"nope\",\"strength\":0.8}", "{\"key\":\"brass\",\"ownerUUID\":\"nope\"}",
                "{\"key\":\"brass\",\"strength\":\"high\",\"ownerUUID\":\"nope\"}" }) {
            Files.writeString(file, lost);
            command.handle(staff, new String[] { "setowner", "server" });
            assertTrue(last().startsWith("This door's record has lost its key or strength."), lost);
            assertEquals(lost, Files.readString(file), "a weaker lock is never written");
        }
        Files.writeString(file, "{\"key\":\"brass\",\"strength\":0.8,\"ownerUUID\":\"nope\"}");
        doors.loadDoorData(at);
        assertFalse(LockQuarantine.snapshot().unreadable().isEmpty());
        command.handle(staff, new String[] { "setowner", "server" });
        DoorData data = doors.loadDoorData(at);
        assertEquals("brass", data.getKey());
        assertEquals(0.8, data.getStrength());
        assertEquals(LockOwner.server(), data.getOwner());
        assertTrue(last().contains("door at locks"));
        assertFalse(last().contains("private"), "doors have no lock state");
        assertTrue(LockQuarantine.snapshot().unreadable().isEmpty());
    }

    @Test
    void setOwnerOnALockableDisplay() throws Exception {
        var saved = Parameters.lockableEntityTypes;
        Parameters.lockableEntityTypes = java.util.EnumSet.of(EntityType.ARMOR_STAND);
        try {
            ArmorStand stand = mock(ArmorStand.class);
            UUID id = UUID.randomUUID();
            when(stand.getType()).thenReturn(EntityType.ARMOR_STAND);
            when(stand.getUniqueId()).thenReturn(id);
            when(staff.getTargetEntity(5)).thenReturn(stand);
            when(stand.getLocation()).thenReturn(at);
            UUID kira = UUID.randomUUID();
            Files.createDirectories(temp.resolve("entities"));
            Files.writeString(temp.resolve("entities/" + id + ".json"), "null");
            new EntityLockDataManager().load(id);
            assertEquals(1, LockQuarantine.snapshot().unreadable().size());
            command.handle(staff, new String[] { "setowner", kira.toString() });
            EntityLockData data = new EntityLockDataManager().load(id);
            assertEquals(LockOwner.character(kira), data.getOwner());
            assertTrue(LockQuarantine.snapshot().unreadable().isEmpty());
            assertTrue(last().contains("display " + id));
        } finally {
            Parameters.lockableEntityTypes = saved;
        }
    }

    @Test
    void setOwnerRepairsUnreadableFurnitureFoundThroughItsInteractionEntity() {
        boolean saved = net.tfminecraft.thievery.cache.Cache.interactibleFurniture;
        var savedIds = Parameters.lockableFurnitureIds;
        var furniture = mock(net.tfminecraft.interactiblefurniture.furniture.Furniture.class);
        var other = mock(net.tfminecraft.interactiblefurniture.furniture.Furniture.class);
        java.util.Map<String, Object> variables = new java.util.HashMap<>(java.util.Map.of(
                "thievery.owner", "garbage", "thievery.lockState", "PUBLIC"));
        UUID display = UUID.randomUUID(), box = UUID.randomUUID();
        when(furniture.getId()).thenReturn("pedestal"); when(other.getId()).thenReturn("chair");
        when(furniture.getVariables()).thenReturn(variables);
        when(furniture.getEntityId()).thenReturn(display); when(furniture.getInteractionEntityId()).thenReturn(box);
        when(furniture.getLoc()).thenReturn(at);
        var entity = mock(org.bukkit.entity.Interaction.class);
        when(entity.getUniqueId()).thenReturn(box);
        when(staff.getTargetEntity(5)).thenReturn(entity);
        var plugin = mock(net.tfminecraft.interactiblefurniture.InteractibleFurniture.class, RETURNS_DEEP_STUBS);
        when(plugin.getFurnitureManager().getPlacedFurniture()).thenReturn(new java.util.LinkedHashMap<>(java.util.Map.of(UUID.randomUUID(), other, display, furniture)));
        try (var api = mockStatic(net.tfminecraft.interactiblefurniture.InteractibleFurniture.class)) {
            api.when(net.tfminecraft.interactiblefurniture.InteractibleFurniture::getInstance).thenReturn(plugin);
            Parameters.lockableFurnitureIds = java.util.Set.of("pedestal");
            net.tfminecraft.thievery.cache.Cache.interactibleFurniture = false;
            command.handle(staff, new String[] { "setowner", "server" });
            assertTrue(last().startsWith("Look at a container"));
            net.tfminecraft.thievery.cache.Cache.interactibleFurniture = true;
            assertTrue(net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture).unreadable());
            command.handle(staff, new String[] { "setowner", "server" });
            assertEquals("SERVER", variables.get("thievery.ownerKind"));
            assertEquals("PRIVATE", variables.get("thievery.lockState"));
            assertTrue(last().endsWith("so it is now private."));
            assertTrue(last().contains("furniture at locks"));
            assertTrue(LockQuarantine.snapshot().unreadable().isEmpty());
            UUID kira = UUID.randomUUID();
            command.handle(staff, new String[] { "setowner", kira.toString() });
            assertEquals(kira.toString(), variables.get("thievery.owner"));
            assertEquals("PRIVATE", variables.get("thievery.lockState"));
            when(entity.getUniqueId()).thenReturn(display);
            command.handle(staff, new String[] { "setowner", "server" });
            assertEquals("SERVER", variables.get("thievery.ownerKind"));
            when(entity.getUniqueId()).thenReturn(UUID.randomUUID());
            command.handle(staff, new String[] { "setowner", "server" });
            assertTrue(last().startsWith("Look at a container"));
        } finally {
            net.tfminecraft.thievery.cache.Cache.interactibleFurniture = saved;
            Parameters.lockableFurnitureIds = savedIds;
        }
    }

    @Test
    void handingALockToTheServerMakesItPrivateWhileCharacterOwnersKeepTheState() {
        Block barrel = at.getBlock();
        barrel.setType(Material.BARREL);
        ContainerData open = new ContainerData(at, LockOwner.character(UUID.randomUUID()));
        open.setLockState(LockState.GUILD);
        containers.saveContainerData(open);
        when(staff.getTargetBlockExact(5)).thenReturn(barrel);
        UUID kira = UUID.randomUUID();
        command.handle(staff, new String[] { "setowner", kira.toString() });
        assertEquals(LockState.GUILD, containers.loadContainerData(at).getLockState(), "a character keeps the state");
        assertFalse(last().contains("private"));
        ContainerData opened = containers.loadContainerData(at);
        opened.setLockState(LockState.PUBLIC);
        containers.saveContainerData(opened);
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals(LockOwner.server(), containers.loadContainerData(at).getOwner());
        assertEquals(LockState.PRIVATE, containers.loadContainerData(at).getLockState(), "a public chest never becomes a public server chest");
        assertTrue(last().endsWith("Server locks are private, so it is now private."));

        var saved = Parameters.lockableEntityTypes;
        Parameters.lockableEntityTypes = java.util.EnumSet.of(EntityType.ARMOR_STAND);
        try {
            ArmorStand stand = mock(ArmorStand.class);
            UUID id = UUID.randomUUID();
            when(stand.getType()).thenReturn(EntityType.ARMOR_STAND);
            when(stand.getUniqueId()).thenReturn(id);
            when(stand.getLocation()).thenReturn(at);
            when(staff.getTargetBlockExact(5)).thenReturn(null);
            when(staff.getTargetEntity(5)).thenReturn(stand);
            EntityLockData display = new EntityLockData(id, LockOwner.character(kira));
            new EntityLockDataManager().save(display);
            command.handle(staff, new String[] { "setowner", "server" });
            assertEquals(LockState.PRIVATE, new EntityLockDataManager().load(id).getLockState());
        } finally {
            Parameters.lockableEntityTypes = saved;
        }
    }
    @Test
    void setOwnerBindsAGroupLockToTheNewOwnersGroup() {
        Block barrel = at.getBlock();
        barrel.setType(Material.BARREL);
        ContainerData chest = new ContainerData(at, LockOwner.character(UUID.randomUUID()));
        chest.setLockState(LockState.FACTION);
        chest.setLockGroup("old-realm");
        containers.saveContainerData(chest);
        assertEquals("old-realm", containers.loadContainerData(at).getLockGroup());
        UUID kira = UUID.randomUUID();
        identity.guilds.member(kira, "inc", "realm");
        when(staff.getTargetBlockExact(5)).thenReturn(barrel);
        command.handle(staff, new String[] { "setowner", kira.toString() });
        assertEquals("realm", containers.loadContainerData(at).getLockGroup());

        var saved = Parameters.lockableEntityTypes;
        Parameters.lockableEntityTypes = java.util.EnumSet.of(EntityType.ARMOR_STAND);
        try {
            ArmorStand stand = mock(ArmorStand.class);
            UUID id = UUID.randomUUID();
            when(stand.getType()).thenReturn(EntityType.ARMOR_STAND);
            when(stand.getUniqueId()).thenReturn(id);
            when(stand.getLocation()).thenReturn(at);
            when(staff.getTargetBlockExact(5)).thenReturn(null);
            when(staff.getTargetEntity(5)).thenReturn(stand);
            EntityLockData display = new EntityLockData(id, LockOwner.character(UUID.randomUUID()));
            display.setLockState(LockState.GUILD);
            display.setLockGroup("old-inc");
            new EntityLockDataManager().save(display);
            assertEquals("old-inc", new EntityLockDataManager().load(id).getLockGroup());
            command.handle(staff, new String[] { "setowner", kira.toString() });
            assertEquals("inc", new EntityLockDataManager().load(id).getLockGroup());
            command.handle(staff, new String[] { "setowner", "server" });
            assertNull(new EntityLockDataManager().load(id).getLockGroup());
            // While SimpleFactions cannot name the new owner's group, a group's lock stays with the group.
            display.setLockGroup("old-inc");
            new EntityLockDataManager().save(display);
            identity.guilds.ready = false;
            command.handle(staff, new String[] { "setowner", kira.toString() });
            assertEquals("old-inc", new EntityLockDataManager().load(id).getLockGroup());
        } finally {
            Parameters.lockableEntityTypes = saved;
        }
    }

    @Test
    void helperWithBulkUnlockPermissionCanDryRunAndUnlockByDeadCharacterOrUuidWithAudit() throws Exception {
        LockStores isolated = new LockStores(
                temp.resolve("bulk/data"), temp.resolve("bulk/door-data"),
                temp.resolve("bulk/entities"), temp.resolve("bulk/migrations"));
        Path audit = temp.resolve("logs/bulk-audit.log");
        LockAdminCommand bulkCmd = new LockAdminCommand(audit, log, () -> isolated);

        Player helper = mock(Player.class);
        when(helper.getName()).thenReturn("Helper");
        when(helper.hasPermission("thievery.admin")).thenReturn(false);
        when(helper.hasPermission(LockAdminCommand.BULK_UNLOCK_PERMISSION)).thenReturn(true);
        when(helper.getLocation()).thenReturn(new Location(world, 10, 64, 10));

        // Helper cannot run admin-only quarantine
        bulkCmd.handle(helper, new String[] { "quarantine" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Usage: /thievery locks unlock")));
        Said.clear();

        // Tab completion for helper shows only unlock
        assertEquals(List.of("unlock"), LockAdminCommand.complete(helper, new String[] { "" }));

        UUID deadChar = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(deadChar))
                .thenReturn(Optional.of(FactionFixture.info(deadChar, UUID.randomUUID(), CharacterStatus.DEAD)));
        world.loadChunk(0, 0);
        world.getBlockAt(12, 64, 10).setType(Material.CHEST);
        world.getBlockAt(13, 64, 10).setType(Material.OAK_DOOR);
        Path chest = writeIsolatedContainer(isolated, 12, 64, 10, LockOwner.character(deadChar), LockState.PRIVATE, null);
        Path door = writeIsolatedDoor(isolated, 13, 64, 10, LockOwner.character(deadChar));

        // Helper cannot bulk-unlock an active living character or an active faction
        UUID livingChar = UUID.randomUUID();
        identity.guilds.member(livingChar, "inc-live", "active_realm");
        bulkCmd.handle(helper, new String[] { "unlock", "owner", livingChar.toString() });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("active living character")));
        Said.clear();
        bulkCmd.handle(helper, new String[] { "unlock", "faction", "active_realm" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("still active")));
        Said.clear();

        // Helper is refused when SimpleFactions is unavailable
        identity.guilds.ready = false;
        bulkCmd.handle(helper, new String[] { "unlock", "faction", "old_realm" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("SimpleFactions is unavailable")));
        Said.clear();
        identity.guilds.ready = true;

        // Helper is refused for reserved server UUID and unverified UUIDs (e.g. quarantined/unavailable identity)
        bulkCmd.handle(helper, new String[] { "unlock", "owner", LockOwner.server().id().toString() });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Server locks cannot be bulk-unlocked by helpers")));
        Said.clear();

        UUID unknownId = UUID.randomUUID();
        identity.identity().when(OwnerIdentity::available).thenReturn(false);
        identity.identity().when(() -> OwnerIdentity.info(unknownId)).thenReturn(Optional.empty());
        bulkCmd.handle(helper, new String[] { "unlock", "owner", unknownId.toString() });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("could not be confirmed dead, missing, banned, or inactive")));
        Said.clear();
        identity.identity().when(OwnerIdentity::available).thenReturn(true);

        // Dry run by raw UUID + radius does not mutate or write audit log
        bulkCmd.handle(helper, new String[] { "unlock", "owner", deadChar.toString(), "radius", "20", "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("[Dry run]") && s.contains("Would unlock") && s.contains("2")));
        assertTrue(Files.exists(chest));
        assertTrue(Files.exists(door));
        assertFalse(Files.exists(audit));
        Said.clear();

        // Live run unlocks and writes audit entry
        bulkCmd.handle(helper, new String[] { "unlock", "owner", deadChar.toString(), "radius", "20" });
        LockFileWriter.flush();
        assertFalse(Files.exists(chest));
        assertFalse(Files.exists(door));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Unlocked") && s.contains("1 container(s), 1 door(s)")));
        String auditText = Files.readString(audit);
        assertTrue(auditText.contains("Helper bulk-unlocked 2 lock(s)"));
        assertTrue(auditText.contains("radius 20"));
    }

    @Test
    void bulkUnlockDisbandedFactionFromConsoleAndRejectsConsoleRadius() throws Exception {
        LockStores isolated = new LockStores(
                temp.resolve("bulk2/data"), temp.resolve("bulk2/door-data"),
                temp.resolve("bulk2/entities"), temp.resolve("bulk2/migrations"));
        Path audit = temp.resolve("logs/bulk2-audit.log");
        LockAdminCommand bulkCmd = new LockAdminCommand(audit, log, () -> isolated);

        bulkCmd.handle(console, new String[] { "unlock", "faction", "old_realm", "radius", "10" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Radius scoping requires running the command in game")));
        Said.clear();

        Path disbanded = writeIsolatedContainer(isolated, 5, 64, 5,
                LockOwner.character(UUID.randomUUID()), LockState.FACTION, "old_realm");
        bulkCmd.handle(console, new String[] { "unlock", "faction", "old_realm" });
        LockFileWriter.flush();
        assertFalse(Files.exists(disbanded));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("No active faction matches")));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Unlocked") && s.contains("1 container(s)")));
        assertTrue(Files.readString(audit).contains("CONSOLE bulk-unlocked 1 lock(s)"));
    }

    @Test
    void bulkUnlockTabCompletionCoversModesFactionsAndOptions() {
        identity.guilds.member(UUID.randomUUID(), "inc-1", "ironclad");
        assertEquals(List.of("owner", "faction"), LockAdminCommand.complete(staff, new String[] { "unlock", "" }));
        assertEquals(List.of("ironclad"), LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "ir" }));
        assertEquals(List.of("radius", "dryrun"),
                LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "ironclad", "" }));
        assertEquals(List.of("16", "32", "64", "100"),
                LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "ironclad", "radius", "" }));
        assertEquals(List.of("dryrun"),
                LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "ironclad", "radius", "32", "" }));
        assertEquals(List.of(), LockAdminCommand.complete(staff, new String[] { "unlock", "bogus", "" }));
        assertEquals(List.of("radius"),
                LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "ironclad", "--dry-run", "" }));
        assertEquals(List.of(),
                LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "ironclad", "radius", "10", "preview", "" }));
        identity.guilds.ready = false;
        assertEquals(List.of(), LockAdminCommand.complete(staff, new String[] { "unlock", "faction", "" }));
        identity.guilds.ready = true;

        Player online = MockBukkit.getMock().addPlayer("Alice");
        UUID charId = UUID.randomUUID();
        identity.plays(online, charId);
        identity.identity().when(() -> OwnerIdentity.info(charId))
                .thenReturn(Optional.of(new net.tfminecraft.tlibs.character.CharacterInfo(
                        new net.tfminecraft.tlibs.character.CharacterRef(online.getUniqueId(), charId),
                        "Lyra", CharacterStatus.ALIVE, null, java.util.Set.of(), 0, java.time.Instant.EPOCH)));
        List<String> ownerComp = LockAdminCommand.complete(staff, new String[] { "unlock", "owner", "" });
        assertTrue(ownerComp.contains("Alice"));
        assertTrue(ownerComp.contains("Lyra"));

        // Non-staff completion & edge character names (blank / whitespace / unavailable identity)
        Player nobody = mock(Player.class);
        when(nobody.hasPermission(anyString())).thenReturn(false);
        assertEquals(List.of(), LockAdminCommand.complete(nobody, new String[] { "" }));
        assertEquals(List.of(), LockAdminCommand.complete(nobody, new String[] { "setowner", "" }));
        assertEquals(List.of(), LockAdminCommand.complete(nobody, new String[] { "unlock", "" }));
        identity.identity().when(() -> OwnerIdentity.info(charId))
                .thenReturn(Optional.of(new net.tfminecraft.tlibs.character.CharacterInfo(
                        new net.tfminecraft.tlibs.character.CharacterRef(online.getUniqueId(), charId),
                        "Two Words", CharacterStatus.ALIVE, null, java.util.Set.of(), 0, java.time.Instant.EPOCH)));
        assertFalse(LockAdminCommand.complete(staff, new String[] { "unlock", "owner", "" }).contains("Two Words"));
        identity.identity().when(() -> OwnerIdentity.info(charId))
                .thenReturn(Optional.of(new net.tfminecraft.tlibs.character.CharacterInfo(
                        new net.tfminecraft.tlibs.character.CharacterRef(online.getUniqueId(), charId),
                        "   ", CharacterStatus.ALIVE, null, java.util.Set.of(), 0, java.time.Instant.EPOCH)));
        assertFalse(LockAdminCommand.complete(staff, new String[] { "unlock", "owner", "" }).contains("   "));
        identity.identity().when(OwnerIdentity::available).thenReturn(false);
        assertTrue(LockAdminCommand.complete(staff, new String[] { "unlock", "owner", "" }).contains("Alice"));
        identity.identity().when(OwnerIdentity::available).thenReturn(true);
    }

    @Test
    void bulkUnlockCoversValidationErrorsNamesAccountsGuardAndSummaryNotes() throws Exception {
        LockStores isolated = new LockStores(
                temp.resolve("bulk3/data"), temp.resolve("bulk3/door-data"),
                temp.resolve("bulk3/entities"), temp.resolve("bulk3/migrations"));
        Path audit = temp.resolve("logs/bulk3-audit.log");
        LockAdminCommand bulkCmd = new LockAdminCommand(audit, log, () -> isolated);

        // No permission
        Player nobody = mock(Player.class);
        when(nobody.hasPermission(anyString())).thenReturn(false);
        bulkCmd.handle(nobody, new String[] { "unlock", "owner", "abc" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("don't have permission")));
        Said.clear();

        // Usage and option parsing errors
        bulkCmd.handle(staff, new String[] { "unlock" });
        bulkCmd.handle(staff, new String[] { "unlock", "bogus", "x" });
        bulkCmd.handle(staff, new String[] { "unlock", "owner", "x", "radius" });
        bulkCmd.handle(staff, new String[] { "unlock", "owner", "x", "radius", "abc" });
        bulkCmd.handle(staff, new String[] { "unlock", "owner", "x", "radius", "-5" });
        bulkCmd.handle(staff, new String[] { "unlock", "owner", "x", "radius", "NaN" });
        bulkCmd.handle(staff, new String[] { "unlock", "owner", "x", "radius", "10", "radius", "20" });
        bulkCmd.handle(staff, new String[] { "unlock", "owner", "x", "wat" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Invalid radius")));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("positive number")));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Unknown option")));
        Said.clear();

        // Guarded mode rejects live run
        LockGuard.enter("booting");
        bulkCmd.handle(staff, new String[] { "unlock", "faction", "old" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Starting up | Locks will be ready shortly")));
        LockGuard.lift(() -> {});
        Said.clear();

        // Empty dry-run & live-run + >8 samples + skipped notes (active group, unloaded display, unreadable)
        UUID dead = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(dead))
                .thenReturn(Optional.of(FactionFixture.info(dead, UUID.randomUUID(), CharacterStatus.DEAD)));
        when(staff.getLocation()).thenReturn(new Location(world, 0, 64, 0));
        bulkCmd.handle(staff, new String[] { "unlock", "owner", dead.toString(), "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("[Dry run] No matching locks")));
        Said.clear();
        bulkCmd.handle(staff, new String[] { "unlock", "owner", dead.toString() });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("No matching locks")));
        Said.clear();

        UUID activeOther = UUID.randomUUID();
        identity.guilds.member(activeOther, "inc-a", "fac-a");
        world.loadChunk(0, 0);
        for (int i = 0; i < 10; i++) {
            world.getBlockAt(i, 64, 0).setType(Material.CHEST);
            writeIsolatedContainer(isolated, i, 64, 0, LockOwner.character(dead), LockState.PRIVATE, null);
        }
        world.getBlockAt(11, 64, 0).setType(Material.CHEST);
        writeIsolatedContainer(isolated, 11, 64, 0, LockOwner.character(dead), LockState.FACTION, "fac-a");
        Path entityDir = isolated.root(LockStores.Store.ENTITIES);
        Files.createDirectories(entityDir);
        Files.write(entityDir.resolve(UUID.randomUUID() + ".json"),
                LockRecords.encodeEntity(new LockRecords.Entity(OwnerCodec.store(LockOwner.character(dead)), LockState.PRIVATE, null)));
        Files.writeString(entityDir.resolve(UUID.randomUUID() + ".json"), "{corrupt");

        bulkCmd.handle(staff, new String[] { "unlock", "owner", dead.toString(), "radius", "50", "preview" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("...and 2 more.")));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Skipped 1 active guild/faction")));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Skipped 1 unloaded display")));
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Skipped 1 unreadable")));
        Said.clear();

        // Character name resolution: 1 dead match, 1 living match refused for helper, >5 ambiguous matches
        Player helper = mock(Player.class);
        when(helper.getName()).thenReturn("Helper");
        when(helper.hasPermission("thievery.admin")).thenReturn(false);
        when(helper.hasPermission(LockAdminCommand.BULK_UNLOCK_PERMISSION)).thenReturn(true);

        UUID living = UUID.randomUUID();
        try (var names = mockStatic(CharacterNames.class)) {
            names.when(CharacterNames::available).thenReturn(true);
            names.when(() -> CharacterNames.find("DeadHero"))
                    .thenReturn(List.of(FactionFixture.info(dead, UUID.randomUUID(), CharacterStatus.DEAD)));
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "DeadHero", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("Would unlock")));
            Said.clear();

            names.when(() -> CharacterNames.find("LiveHero"))
                    .thenReturn(List.of(FactionFixture.info(living, UUID.randomUUID(), CharacterStatus.ALIVE)));
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "LiveHero", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("active living character")));
            Said.clear();
            bulkCmd.handle(staff, new String[] { "unlock", "owner", "LiveHero", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("No matching locks")));
            Said.clear();

            names.when(() -> CharacterNames.find("Pair"))
                    .thenReturn(List.of(
                            FactionFixture.info(UUID.randomUUID(), UUID.randomUUID(), CharacterStatus.DEAD),
                            FactionFixture.info(UUID.randomUUID(), UUID.randomUUID(), CharacterStatus.DEAD)));
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "Pair", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("Multiple living characters")));
            Said.clear();

            List<net.tfminecraft.tlibs.character.CharacterInfo> many = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                many.add(FactionFixture.info(UUID.randomUUID(), UUID.randomUUID(), CharacterStatus.DEAD));
            }
            names.when(() -> CharacterNames.find("Common")).thenReturn(many);
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "Common", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("Multiple living characters")));
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("...and 1 more.")));
            Said.clear();

            names.when(() -> CharacterNames.find(anyString())).thenReturn(List.of());
            // Unknown player name
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "NobodyAtAll", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("No living character or cached player")));
            Said.clear();

            // Online player with only living character -> refused for helper, allowed for admin
            Player livePlayer = MockBukkit.getMock().addPlayer("LiveAcct");
            identity.identity().when(() -> OwnerIdentity.accountCharacters(livePlayer.getUniqueId()))
                    .thenReturn(Optional.of(List.of(FactionFixture.info(living, livePlayer.getUniqueId(), CharacterStatus.ALIVE))));
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "LiveAcct", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("no orphaned")));
            Said.clear();
            bulkCmd.handle(staff, new String[] { "unlock", "owner", "LiveAcct", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("player LiveAcct")));
            Said.clear();

            // Account UUID with dead character -> helper allowed
            UUID acctId = UUID.randomUUID();
            identity.identity().when(() -> OwnerIdentity.info(acctId)).thenReturn(Optional.empty());
            identity.identity().when(() -> OwnerIdentity.accountCharacters(acctId))
                    .thenReturn(Optional.of(List.of(FactionFixture.info(dead, acctId, CharacterStatus.DEAD))));
            bulkCmd.handle(helper, new String[] { "unlock", "owner", acctId.toString(), "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("Would unlock")));
            Said.clear();

            // Active offline player UUID -> helper refused
            UUID activeAcct = livePlayer.getUniqueId();
            identity.identity().when(() -> OwnerIdentity.info(activeAcct)).thenReturn(Optional.empty());
            identity.identity().when(() -> OwnerIdentity.accountCharacters(activeAcct)).thenReturn(Optional.empty());
            bulkCmd.handle(helper, new String[] { "unlock", "owner", activeAcct.toString(), "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("could not be confirmed")));
            Said.clear();

            // Online player without characters -> helper refused, admin allowed
            bulkCmd.handle(helper, new String[] { "unlock", "owner", "LiveAcct", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("not banned or inactive")));
            Said.clear();
            bulkCmd.handle(staff, new String[] { "unlock", "owner", "LiveAcct", "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("player LiveAcct")));
            Said.clear();
        }

        // Admin targeting active faction and unavailable SimpleFactions
        bulkCmd.handle(staff, new String[] { "unlock", "faction", "fac-a", "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("faction fac-a")));
        Said.clear();
        identity.guilds.ready = false;
        bulkCmd.handle(staff, new String[] { "unlock", "faction", "fac-a", "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("SimpleFactions is unavailable")));
        identity.guilds.ready = true;
        Said.clear();

        // Default constructor storesSupplier lambda + non-staff non-unlock rejection
        command.handle(staff, new String[] { "unlock", "faction", "nonexistent_x", "dryrun" });
        bulkCmd.handle(nobody, new String[] { "quarantine" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("don't have permission")));
        Said.clear();

        // Helper with unverified UUID (never played) -> refused; admin -> allowed (including server UUID)
        UUID neverPlayed = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(neverPlayed)).thenReturn(Optional.empty());
        identity.identity().when(() -> OwnerIdentity.accountCharacters(neverPlayed)).thenReturn(Optional.of(List.of()));
        bulkCmd.handle(helper, new String[] { "unlock", "owner", neverPlayed.toString(), "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("could not be confirmed")));
        Said.clear();
        bulkCmd.handle(staff, new String[] { "unlock", "owner", neverPlayed.toString(), "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("owner UUID " + neverPlayed)));
        Said.clear();
        bulkCmd.handle(staff, new String[] { "unlock", "owner", LockOwner.server().id().toString(), "dryrun" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("the server")));
        Said.clear();

        // Helper with banned known offline player UUID
        UUID bannedId = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(bannedId)).thenReturn(Optional.empty());
        identity.identity().when(() -> OwnerIdentity.accountCharacters(bannedId)).thenReturn(Optional.empty());
        try (var bukkit = mockStatic(org.bukkit.Bukkit.class)) {
            org.bukkit.OfflinePlayer bannedOffline = mock(org.bukkit.OfflinePlayer.class);
            when(bannedOffline.isOnline()).thenReturn(false);
            when(bannedOffline.hasPlayedBefore()).thenReturn(true);
            when(bannedOffline.isBanned()).thenReturn(true);
            when(bannedOffline.getUniqueId()).thenReturn(bannedId);
            when(bannedOffline.getName()).thenReturn(null);
            bukkit.when(() -> org.bukkit.Bukkit.getOfflinePlayer(bannedId)).thenReturn(bannedOffline);
            bukkit.when(() -> org.bukkit.Bukkit.getPlayerExact("BannedGuy")).thenReturn(null);
            bukkit.when(() -> org.bukkit.Bukkit.getOfflinePlayerIfCached("BannedGuy")).thenReturn(bannedOffline);
            bulkCmd.handle(helper, new String[] { "unlock", "owner", bannedId.toString(), "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("owner UUID " + bannedId)));
            Said.clear();

            try (var names = mockStatic(CharacterNames.class)) {
                names.when(CharacterNames::available).thenReturn(false);
                bulkCmd.handle(helper, new String[] { "unlock", "owner", "BannedGuy", "dryrun" });
                assertTrue(Said.all().stream().anyMatch(s -> s.contains("player BannedGuy")));
                Said.clear();
            }

            // Account with characters and null accountName
            identity.identity().when(() -> OwnerIdentity.accountCharacters(bannedId))
                    .thenReturn(Optional.of(List.of(FactionFixture.info(dead, bannedId, CharacterStatus.DEAD))));
            bulkCmd.handle(helper, new String[] { "unlock", "owner", bannedId.toString(), "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("player " + bannedId)));
            Said.clear();
        }

        // GuardedException caught cleanly if guard flips between check and run
        LockAdminCommand racingGuardCmd = new LockAdminCommand(audit, log, () -> {
            LockGuard.enter("race");
            return isolated;
        });
        racingGuardCmd.handle(staff, new String[] { "unlock", "faction", "old_x" });
        assertTrue(Said.all().stream().anyMatch(s -> s.contains("Starting up | Locks will be ready shortly")));
        LockGuard.lift(() -> {});
        Said.clear();

        // IOException during scan caught cleanly
        try (var writer = mockStatic(LockFileWriter.class)) {
            writer.when(() -> LockFileWriter.read(any())).thenThrow(new java.io.IOException("disk error"));
            bulkCmd.handle(staff, new String[] { "unlock", "owner", dead.toString(), "dryrun" });
            assertTrue(Said.all().stream().anyMatch(s -> s.contains("Could not scan lock files: disk error")));
        }
    }

    private static Path writeIsolatedContainer(LockStores stores, int x, int y, int z, LockOwner owner,
            LockState state, String group) throws Exception {
        Path file = stores.root(LockStores.Store.CONTAINERS)
                .resolve((x >> 4) + "_" + (z >> 4))
                .resolve(x + "_" + y + "_" + z + ".json");
        Files.createDirectories(file.getParent());
        Files.write(file, LockRecords.encodeContainer(
                new LockRecords.Container(OwnerCodec.store(owner), state, java.util.Map.of(), group)));
        return file;
    }

    private static Path writeIsolatedDoor(LockStores stores, int x, int y, int z, LockOwner owner) throws Exception {
        Path file = stores.root(LockStores.Store.DOORS)
                .resolve((x >> 4) + "_" + (z >> 4))
                .resolve(x + "_" + y + "_" + z + ".json");
        Files.createDirectories(file.getParent());
        Files.write(file, LockRecords.encodeDoor(
                new LockRecords.Door(UUID.randomUUID().toString(), 40.0, OwnerCodec.store(owner), null)));
        return file;
    }

    @Test
    void groupsReportsEveryGroupLockAndChangesNothing() throws Exception {
        identity.guilds.ready = false;
        command.handle(console, new String[] { "groups" });
        assertEquals("SimpleFactions is unavailable, so lock groups cannot be checked now.", last());
        identity.guilds.ready = true;
        UUID kira = UUID.randomUUID();
        identity.guilds.founded("realm", 1_700_000_000L).member(kira, "inc", "realm");
        ContainerData chest = new ContainerData(at, LockOwner.character(kira));
        chest.setLockState(LockState.FACTION);
        chest.setLockGroup("realm");
        containers.saveContainerData(chest);
        Said.clear();
        command.handle(console, new String[] { "groups" });
        assertTrue(Said.all().getFirst().contains("(nothing changed): 1 completed with their faction's founding time"), Said.all().getFirst());
        assertEquals("The full list is in plugins/Thievery/migrations/lock-groups.csv.", last());
        assertEquals("realm", containers.loadContainerData(at).getLockGroup());
        assertTrue(audit().getLast().endsWith("CONSOLE checked the lock groups"));
        try (var pass = mockStatic(net.tfminecraft.thievery.owner.LockGroupPass.class)) {
            pass.when(() -> net.tfminecraft.thievery.owner.LockGroupPass.preview(any(), any()))
                    .thenReturn(java.util.Optional.empty());
            command.handle(console, new String[] { "groups" });
        }
        assertEquals("The check failed. The server log says why.", last());
        assertEquals(1, audit().size());
    }

    @Test
    void inactivityCommandHandlesDryRunApplyGuardsAndErrors() throws Exception {
        command.handle(console, new String[] { "inactivity", "bogus" });
        assertTrue(last().startsWith("Usage:"));

        LockGuard.enter("starting");
        command.handle(console, new String[] { "inactivity" });
        assertTrue(last().contains("Starting up"), last());
        LockGuard.lift(() -> {});

        identity.guilds.ready = false;
        command.handle(console, new String[] { "inactivity", "dryrun" });
        assertEquals("SimpleFactions or character identity is unavailable, so inactive locks cannot be checked now.", last());
        identity.guilds.ready = true;
        identity.identity().when(OwnerIdentity::available).thenReturn(false);
        command.handle(console, new String[] { "inactivity", "dryrun" });
        assertEquals("SimpleFactions or character identity is unavailable, so inactive locks cannot be checked now.", last());
        identity.identity().when(OwnerIdentity::available).thenReturn(true);

        try (var pass = mockStatic(net.tfminecraft.thievery.owner.LockInactivityPass.class)) {
            pass.when(() -> net.tfminecraft.thievery.owner.LockInactivityPass.runCommand(any(), any(), eq(false)))
                    .thenReturn(Optional.of(net.tfminecraft.thievery.owner.LockInactivityPass.Outcome.NONE));
            command.handle(console, new String[] { "inactivity", "dryrun" });
            assertTrue(Said.all().get(Said.all().size() - 2).contains("No locks qualified"));
            assertTrue(audit().getLast().endsWith("previewed inactivity lock unlock (0 lock(s) (0 container(s), 0 door(s), 0 display(s)))"));

            var one = new net.tfminecraft.thievery.owner.LockInactivityPass.Outcome(1, 0, 0, 0, 0, 0);
            pass.when(() -> net.tfminecraft.thievery.owner.LockInactivityPass.runCommand(any(), any(), eq(false)))
                    .thenReturn(Optional.of(one));
            command.handle(console, new String[] { "inactivity", "dryrun" });
            assertTrue(Said.all().get(Said.all().size() - 2).contains("[Dry run] Inactivity unlock would remove"));

            pass.when(() -> net.tfminecraft.thievery.owner.LockInactivityPass.runCommand(any(), any(), eq(true)))
                    .thenReturn(Optional.of(one));
            command.handle(console, new String[] { "inactivity" });
            assertTrue(Said.all().get(Said.all().size() - 2).contains("Inactivity unlock removed"));
            assertTrue(audit().getLast().endsWith("ran inactivity lock unlock (1 lock(s) (1 container(s), 0 door(s), 0 display(s)))"));

            pass.when(() -> net.tfminecraft.thievery.owner.LockInactivityPass.runCommand(any(), any(), eq(true)))
                    .thenReturn(Optional.empty());
            command.handle(console, new String[] { "inactivity" });
            assertEquals("The inactivity pass failed. The server log says why.", last());
        }
    }
}

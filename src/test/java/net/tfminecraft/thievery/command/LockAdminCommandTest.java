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
    final List<String> said = new ArrayList<>();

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
        doAnswer(call -> said.add(call.getArgument(0))).when(staff).sendMessage(anyString());
        console = mock(CommandSender.class);
        when(console.getName()).thenReturn("CONSOLE");
        when(console.hasPermission("thievery.admin")).thenReturn(true);
        doAnswer(call -> said.add(call.getArgument(0))).when(console).sendMessage(anyString());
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
        return said.getLast();
    }

    List<String> audit() throws Exception {
        return Files.readAllLines(temp.resolve("logs/locks-audit.log"));
    }

    @Test
    void onlyStaffMayUseItAndBadArgumentsGetTheUsage() {
        CommandSender player = mock(CommandSender.class);
        command.handle(player, new String[] { "quarantine" });
        verify(player).sendMessage("§cYou don't have permission to use this command.");
        for (String[] args : new String[][] { {}, {"setowner"}, {"rename", "x"} }) {
            command.handle(console, args);
            assertEquals("§c" + LockAdminCommand.USAGE, last());
        }
        command.handle(console, new String[] { "setowner", "server" });
        assertEquals("§cLook at the lock in game to set its owner.", last());
    }

    @Test
    void completionOffersTheSubcommandsAndServer() {
        assertEquals(List.of("quarantine", "setowner", "unlock"), LockAdminCommand.complete(new String[] { "" }));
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

        assertTrue(said.contains("§6[Thievery] Locks: §eFULL"));
        assertTrue(said.contains("§e11 quarantined, 1 unreadable, 1 missing after replay, 1 double chests with two owners."));
        assertTrue(said.stream().anyMatch(line -> line.contains("unresolved account") && line.contains(account.toString()) && line.endsWith(": 10")));
        assertTrue(said.contains("§7  not-a-uuid: 1"));
        assertTrue(said.contains("§6Quarantined:"));
        assertTrue(said.contains("§7  data/0_0/0_64_0.json (no reviewed heir)"));
        assertTrue(said.contains("§7  ...and 3 more in plugins/Thievery/migrations/quarantine.json"));
        assertTrue(said.contains("§7  data/0_0/u.json (unreadable: not JSON)"));
        assertTrue(said.contains("§7  door-data/0_0/m.json (missing after replay)"));
        assertTrue(said.contains("§7  locks 1 64 1 / locks 2 64 1 (two owners)"));
        assertFalse(said.stream().anyMatch(line -> line.contains("lockGuild is missing")));
        assertTrue(audit().getFirst().endsWith("CONSOLE listed the lock quarantine"));

        said.clear();
        LockQuarantine.reset();
        LockGuard.enter("restart required");
        LockGuildBridge.set(net.tfminecraft.thievery.owner.LockGuilds.UNAVAILABLE);
        command.handle(console, new String[] { "quarantine" });
        assertTrue(said.contains("§6[Thievery] Locks: §eGUARD§c (restart required)"));
        assertTrue(said.contains("§cGuild and faction locks deny everyone: SimpleFactions lockGuild is missing."));
        assertFalse(said.stream().anyMatch(line -> line.startsWith("§6Quarantined")));
    }

    @Test
    void setOwnerIsRefusedWhileLocksAreStartingUpOrWhenTheTargetIsUnknown() {
        LockGuard.enter("test");
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals("§c" + LockGuard.STARTING, last());
        LockGuard.forceFull();
        UUID stranger = UUID.randomUUID();
        identity.identity().when(() -> OwnerIdentity.info(stranger)).thenReturn(Optional.empty());
        command.handle(staff, new String[] { "setowner", stranger.toString() });
        assertEquals("§cNo character has the ID " + stranger + ".", last());
        UUID dead = UUID.randomUUID();
        var deadInfo = FactionFixture.info(dead, UUID.randomUUID(), CharacterStatus.DEAD);
        identity.identity().when(() -> OwnerIdentity.info(dead)).thenReturn(Optional.of(deadInfo));
        command.handle(staff, new String[] { "setowner", dead.toString() });
        assertEquals("§c" + deadInfo.name() + " is dead. Give the lock to a living character.", last());
        UUID missing = UUID.randomUUID();
        var missingInfo = FactionFixture.info(missing, UUID.randomUUID(), CharacterStatus.MISSING);
        identity.identity().when(() -> OwnerIdentity.info(missing)).thenReturn(Optional.of(missingInfo));
        command.handle(staff, new String[] { "setowner", missing.toString() });
        assertEquals("§c" + missingInfo.name() + " is missing. Give the lock to a living character.", last());
        try (var names = mockStatic(CharacterNames.class)) {
            command.handle(staff, new String[] { "setowner", "Kira" });
            assertEquals("§cCharacter names need TLibs 2.5.0. Use the character's UUID instead.", last());
            names.when(CharacterNames::available).thenReturn(true);
            names.when(() -> CharacterNames.find("Kira")).thenReturn(List.of());
            command.handle(staff, new String[] { "setowner", "Kira" });
            assertEquals("§cNo single living character is called Kira. Use the character's UUID instead.", last());
            var one = FactionFixture.info(UUID.randomUUID(), UUID.randomUUID(), CharacterStatus.ALIVE);
            names.when(() -> CharacterNames.find("Twins")).thenReturn(List.of(one, one));
            command.handle(staff, new String[] { "setowner", "Twins" });
            assertTrue(last().startsWith("§cNo single living character is called Twins"));
            // A UUID-shaped name that is not canonical is looked up as a name.
            names.when(() -> CharacterNames.find("1-1-1-1-1")).thenReturn(List.of());
            command.handle(staff, new String[] { "setowner", "1-1-1-1-1" });
            assertTrue(last().startsWith("§cNo single living character is called 1-1-1-1-1"));
        }
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals("§cLook at a container, locked door or lockable display within 5 blocks.", last());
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
        assertEquals(2, said.stream().filter(line -> line.contains("now belongs to §ethe server")).count());
    }

    @Test
    void setOwnerOnDoorsNeedsALockWithAReadableKeyAndStrength() throws Exception {
        Block door = at.getBlock();
        door.setType(Material.OAK_DOOR);
        when(staff.getTargetBlockExact(5)).thenReturn(door);
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals("§cThat door is not locked.", last());
        Path file = Path.of("plugins/Thievery/door-data").resolve((at.getBlockX() >> 4) + "_" + (at.getBlockZ() >> 4))
                .resolve(at.getBlockX() + "_70_3.json");
        Files.createDirectories(file.getParent());
        for (String lost : new String[] { "{\"ownerUUID\":\"nope\",\"strength\":0.8}", "{\"key\":\"brass\",\"ownerUUID\":\"nope\"}",
                "{\"key\":\"brass\",\"strength\":\"high\",\"ownerUUID\":\"nope\"}" }) {
            Files.writeString(file, lost);
            command.handle(staff, new String[] { "setowner", "server" });
            assertTrue(last().startsWith("§cThis door's record has lost its key or strength."), lost);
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
        assertFalse(last().contains("PRIVATE"), "doors have no lock state");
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
            assertTrue(last().startsWith("§cLook at a container"));
            net.tfminecraft.thievery.cache.Cache.interactibleFurniture = true;
            assertTrue(net.tfminecraft.thievery.steal.FurnitureLockHelper.read(furniture).unreadable());
            command.handle(staff, new String[] { "setowner", "server" });
            assertEquals("SERVER", variables.get("thievery.ownerKind"));
            assertEquals("PRIVATE", variables.get("thievery.lockState"));
            assertTrue(last().endsWith("so it is now PRIVATE."));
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
            assertTrue(last().startsWith("§cLook at a container"));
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
        assertFalse(last().contains("PRIVATE"));
        ContainerData opened = containers.loadContainerData(at);
        opened.setLockState(LockState.PUBLIC);
        containers.saveContainerData(opened);
        command.handle(staff, new String[] { "setowner", "server" });
        assertEquals(LockOwner.server(), containers.loadContainerData(at).getOwner());
        assertEquals(LockState.PRIVATE, containers.loadContainerData(at).getLockState(), "a public chest never becomes a public server chest");
        assertTrue(last().endsWith("Server locks are PRIVATE, so it is now PRIVATE."));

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
        doAnswer(call -> said.add(call.getArgument(0))).when(helper).sendMessage(anyString());

        // Helper cannot run admin-only quarantine
        bulkCmd.handle(helper, new String[] { "quarantine" });
        assertTrue(said.stream().anyMatch(s -> s.contains("Usage: /thievery locks unlock")));
        said.clear();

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
        assertTrue(said.stream().anyMatch(s -> s.contains("active living character")));
        said.clear();
        bulkCmd.handle(helper, new String[] { "unlock", "faction", "active_realm" });
        assertTrue(said.stream().anyMatch(s -> s.contains("still active")));
        said.clear();

        // Helper is refused when SimpleFactions is unavailable
        identity.guilds.ready = false;
        bulkCmd.handle(helper, new String[] { "unlock", "faction", "old_realm" });
        assertTrue(said.stream().anyMatch(s -> s.contains("SimpleFactions is unavailable")));
        said.clear();
        identity.guilds.ready = true;

        // Helper is refused by UUID when character identity service is unavailable
        UUID unknownId = UUID.randomUUID();
        identity.identity().when(OwnerIdentity::available).thenReturn(false);
        identity.identity().when(() -> OwnerIdentity.info(unknownId)).thenReturn(Optional.empty());
        bulkCmd.handle(helper, new String[] { "unlock", "owner", unknownId.toString() });
        assertTrue(said.stream().anyMatch(s -> s.contains("Character identity service is unavailable")));
        said.clear();
        identity.identity().when(OwnerIdentity::available).thenReturn(true);

        // Dry run by raw UUID + radius does not mutate or write audit log
        bulkCmd.handle(helper, new String[] { "unlock", "owner", deadChar.toString(), "radius", "20", "dryrun" });
        assertTrue(said.stream().anyMatch(s -> s.contains("[Dry Run]") && s.contains("Would unlock") && s.contains("2")));
        assertTrue(Files.exists(chest));
        assertTrue(Files.exists(door));
        assertFalse(Files.exists(audit));
        said.clear();

        // Live run unlocks and writes audit entry
        bulkCmd.handle(helper, new String[] { "unlock", "owner", deadChar.toString(), "radius", "20" });
        LockFileWriter.flush();
        assertFalse(Files.exists(chest));
        assertFalse(Files.exists(door));
        assertTrue(said.stream().anyMatch(s -> s.contains("Unlocked") && s.contains("1 container(s), 1 door(s)")));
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
        assertTrue(said.stream().anyMatch(s -> s.contains("Radius scoping requires running the command in game")));
        said.clear();

        Path disbanded = writeIsolatedContainer(isolated, 5, 64, 5,
                LockOwner.character(UUID.randomUUID()), LockState.FACTION, "old_realm");
        bulkCmd.handle(console, new String[] { "unlock", "faction", "old_realm" });
        LockFileWriter.flush();
        assertFalse(Files.exists(disbanded));
        assertTrue(said.stream().anyMatch(s -> s.contains("No active faction matches")));
        assertTrue(said.stream().anyMatch(s -> s.contains("Unlocked") && s.contains("1 container(s)")));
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
}

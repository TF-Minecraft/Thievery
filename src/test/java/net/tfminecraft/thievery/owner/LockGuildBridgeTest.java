package net.tfminecraft.thievery.owner;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import net.tfminecraft.simplefactions.api.SimpleFactionsApi;
import net.tfminecraft.simplefactions.guild.Guild;
import net.tfminecraft.simplefactions.identity.Members;
import net.tfminecraft.simplefactions.managers.FactionManager;
import net.tfminecraft.simplefactions.managers.RelationManager;
import net.tfminecraft.simplefactions.objects.Faction;

class LockGuildBridgeTest {
    @Test void withoutSimpleFactionsOrItsLockGuildGuildLocksDegrade() {
        PluginManager plugins = mock(PluginManager.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getPluginManager).thenReturn(plugins);
            assertFalse(LockGuildBridge.probe());
            assertTrue(LockGuildBridge.degraded());
            assertSame(LockGuilds.UNAVAILABLE, LockGuildBridge.get());
            when(plugins.getPlugin("SimpleFactions")).thenReturn(mock(Plugin.class));
            assertTrue(LockGuildBridge.probe());
            assertFalse(LockGuildBridge.degraded());
            assertFalse(LockGuildBridge.probe("java.lang.String"), "installed but too old");
            assertTrue(LockGuildBridge.degraded());
        }
        assertTrue(LockGuildBridge.probeLockGuild("net.tfminecraft.simplefactions.api.SimpleFactionsApi"));
        assertFalse(LockGuildBridge.probeLockGuild("java.lang.String"), "an older SimpleFactions has no lockGuild");
        assertFalse(LockGuildBridge.probeLockGuild("net.tfminecraft.simplefactions.api.Missing"));
        assertFalse(LockGuildBridge.install(false, () -> { throw new AssertionError("never loaded"); }));
        LockGuildBridge.set(LockGuilds.UNAVAILABLE);
        assertTrue(LockGuildBridge.degraded());
    }

    @Test void theUnavailableSourceDeniesEverything() {
        assertFalse(LockGuilds.UNAVAILABLE.ready());
        assertTrue(LockGuilds.UNAVAILABLE.lockGuild(UUID.randomUUID()).isEmpty());
        assertFalse(LockGuilds.UNAVAILABLE.anyMemberOnline(UUID.randomUUID()));
    }

    @Test void theBridgeCrossesBackWithPlainIncarnationAndFactionValues() {
        UUID character = UUID.randomUUID();
        Guild guild = mock(Guild.class);
        Faction faction = mock(Faction.class);
        when(guild.getIncarnation()).thenReturn("inc-7");
        when(faction.getId()).thenReturn("realm");
        when(faction.getFoundedAt()).thenReturn(1_700_000_000L);
        when(guild.getMembers()).thenReturn(List.of("away", "here"));
        var bridge = new SimpleFactionsLockGuilds();
        try (var api = mockStatic(SimpleFactionsApi.class); var members = mockStatic(Members.class)) {
            api.when(SimpleFactionsApi::ready).thenReturn(true);
            assertTrue(bridge.ready());
            api.when(() -> SimpleFactionsApi.lockGuild(character)).thenReturn(Optional.empty());
            assertTrue(bridge.lockGuild(character).isEmpty());
            assertFalse(bridge.anyMemberOnline(character));
            api.when(() -> SimpleFactionsApi.lockGuild(character)).thenReturn(Optional.of(guild));
            assertEquals(Optional.of(new LockGuilds.GuildInfo("inc-7", null, null)), bridge.lockGuild(character));
            when(guild.getFaction()).thenReturn(faction);
            assertEquals(Optional.of(new LockGuilds.GuildInfo("inc-7", "realm", "realm@1700000000")), bridge.lockGuild(character));
            members.when(() -> Members.online(anyString())).thenReturn(Optional.empty());
            assertFalse(bridge.anyMemberOnline(character));
            members.when(() -> Members.online("here")).thenReturn(Optional.of(mock(Player.class)));
            assertTrue(bridge.anyMemberOnline(character));
            assertTrue(bridge.lockGuild(null).isEmpty());
            assertFalse(bridge.anyMemberOnline(null));
        }
    }
    @Test void groupsExistWhileAGuildCarriesThemAndLeadersComeFromTheirFaction() {
        UUID character = UUID.randomUUID();
        Guild free = mock(Guild.class);
        Guild sworn = mock(Guild.class);
        Faction faction = mock(Faction.class);
        Faction unnamed = mock(Faction.class);
        when(free.getIncarnation()).thenReturn(null);
        when(sworn.getIncarnation()).thenReturn("inc-7");
        when(sworn.getFaction()).thenReturn(faction);
        when(faction.getId()).thenReturn("realm");
        when(faction.getFoundedAt()).thenReturn(1_700_000_000L);
        when(faction.getName()).thenReturn("The Realm");
        Faction empty = mock(Faction.class);
        when(empty.getId()).thenReturn("emptied");
        var bridge = new SimpleFactionsLockGuilds();
        List<Faction> saved = FactionManager.factions;
        FactionManager.factions = List.of(faction, empty, unnamed);
        try (var api = mockStatic(SimpleFactionsApi.class); var factions = mockStatic(FactionManager.class)) {
            factions.when(FactionManager::getAllGuilds).thenReturn(List.of(free, sworn));
            assertTrue(bridge.factionExists("emptied"), "a faction with no guilds left still exists");
            assertEquals(Optional.of("realm"), bridge.findFactionId("REALM"));
            assertEquals(Optional.of("realm"), bridge.findFactionId("the realm"));
            assertTrue(bridge.findFactionId("missing").isEmpty());
            assertTrue(bridge.findFactionId("  ").isEmpty());
            assertTrue(bridge.findFactionId(null).isEmpty());
            assertEquals(List.of("emptied", "realm"), bridge.factionIds());
            assertTrue(LockGuilds.UNAVAILABLE.findFactionId("realm").isEmpty());
            assertEquals(List.of(), LockGuilds.UNAVAILABLE.factionIds());
            assertTrue(bridge.guildExists("inc-7"));
            assertFalse(bridge.guildExists("inc-8"));
            assertFalse(bridge.guildExists(null));
            assertTrue(bridge.factionExists("realm"));
            assertFalse(bridge.factionExists("gone"));
            assertFalse(bridge.factionExists(null));
            assertTrue(bridge.factionExists("realm@1700000000"));
            assertFalse(bridge.factionExists("realm@1600000000"), "an earlier faction of that name");
            assertEquals(Optional.of("realm@1700000000"), bridge.factionGroup("realm"));
            assertTrue(bridge.factionGroup("gone").isEmpty());
            assertTrue(bridge.factionGroup(null).isEmpty());
            when(faction.getFoundedAt()).thenReturn(LockGroups.BOUND_SINCE);
            assertTrue(bridge.factionGroup("realm").isEmpty(), "a bare ID is never a faction founded since");
            assertTrue(bridge.factionExists("realm"), "but it does not prove the faction meant is gone");
            assertFalse(bridge.factionExists("realm@1700000000"));
            when(faction.getFoundedAt()).thenReturn(1_700_000_000L);
            api.when(() -> SimpleFactionsApi.getGuildByLeader(character)).thenReturn(Optional.empty());
            assertFalse(bridge.leadsGuild(character, "inc-7"));
            api.when(() -> SimpleFactionsApi.getGuildByLeader(character)).thenReturn(Optional.of(sworn));
            assertTrue(bridge.leadsGuild(character, "inc-7"));
            assertFalse(bridge.leadsGuild(character, "inc-8"));
            assertFalse(bridge.leadsGuild(null, "inc-7"));
            assertFalse(bridge.leadsGuild(character, null));
            api.when(() -> SimpleFactionsApi.getByLeader(character)).thenReturn(Optional.empty());
            assertFalse(bridge.leadsFaction(character, "realm"));
            api.when(() -> SimpleFactionsApi.getByLeader(character)).thenReturn(Optional.of(unnamed));
            assertFalse(bridge.leadsFaction(character, "realm"));
            api.when(() -> SimpleFactionsApi.getByLeader(character)).thenReturn(Optional.of(faction));
            assertTrue(bridge.leadsFaction(character, "realm"));
            assertTrue(bridge.leadsFaction(character, "realm@1700000000"));
            assertFalse(bridge.leadsFaction(character, "realm@1600000000"));
            assertFalse(bridge.leadsFaction(null, "realm"));
            assertFalse(bridge.leadsFaction(character, null));
        } finally {
            FactionManager.factions = saved;
        }
    }

    @Test void accountInactivityIsSimpleFactionsOwnRuleAndUnknownWithoutIt() {
        var bridge = new SimpleFactionsLockGuilds();
        int limit = net.tfminecraft.simplefactions.inactivity.InactivityRules.DAYS_UNTIL_INACTIVE;
        assertFalse(bridge.accountInactive(limit - 1));
        assertTrue(bridge.accountInactive(limit));
        assertFalse(LockGuilds.UNAVAILABLE.accountInactive(10_000));
    }

    @Test void aRealmIsEveryFactionUnderTheSameTopLiege() {
        Faction crown = mock(Faction.class), march = mock(Faction.class), rival = mock(Faction.class);
        when(crown.getId()).thenReturn("crown");
        when(march.getId()).thenReturn("march");
        when(rival.getId()).thenReturn("rival");
        when(crown.getFoundedAt()).thenReturn(1_700_000_000L);
        when(march.getFoundedAt()).thenReturn(1_700_000_000L);
        when(rival.getFoundedAt()).thenReturn(1_700_000_000L);
        var bridge = new SimpleFactionsLockGuilds();
        List<Faction> saved = FactionManager.factions;
        FactionManager.factions = List.of(crown, march, rival);
        try (var relations = mockStatic(RelationManager.class)) {
            relations.when(() -> RelationManager.getTopLiege(march)).thenReturn("CROWN");
            assertTrue(bridge.sameRealm("march@1700000000", "crown@1700000000"));
            assertTrue(bridge.sameRealm("crown@1700000000", "march@1700000000"));
            assertTrue(bridge.sameRealm("crown@1700000000", "crown@1700000000"));
            assertFalse(bridge.sameRealm("march@1700000000", "rival@1700000000"));
            assertFalse(bridge.sameRealm("march@1600000000", "crown@1700000000"), "an earlier faction of that name");
            assertFalse(bridge.sameRealm("gone", "gone"));
            relations.when(() -> RelationManager.getTopLiege(rival)).thenReturn("fallen");
            relations.when(() -> RelationManager.getTopLiege(crown)).thenReturn("fallen");
            assertFalse(bridge.sameRealm("crown@1700000000", "rival@1700000000"),
                    "an overlord that no longer exists joins no realm");
            assertFalse(bridge.sameRealm(null, "crown@1700000000"));
            assertFalse(LockGuilds.UNAVAILABLE.sameRealm("crown", "crown"));
        } finally {
            FactionManager.factions = saved;
        }
    }
}

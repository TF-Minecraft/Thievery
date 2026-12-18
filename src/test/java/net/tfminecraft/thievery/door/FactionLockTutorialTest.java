package net.tfminecraft.thievery.door;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.tfminecraft.tlibs.feedback.MessageType;
import java.lang.reflect.Field;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.thievery.database.Database;
import net.tfminecraft.thievery.player.PlayerData;
import net.tfminecraft.thievery.player.PlayerManager;
import net.tfminecraft.thievery.testsupport.Said;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.MockedStatic;

class FactionLockTutorialTest {
    private Map<String, Long> sent;
    private Map<String, Long> originalSent;
    private String factionKey;
    private String realmKey;
    private UUID playerId;
    private Player player;
    private PlayerData data;
    private PlayerManager manager;
    private MockedStatic<Thievery> thievery;
    private MockedStatic<Database> database;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() throws Exception {
        Field field = FactionLockTutorial.class.getDeclaredField("lastSentAt");
        field.setAccessible(true);
        sent = (Map<String, Long>) field.get(null);
        originalSent = new HashMap<>(sent);
        sent.clear();
        playerId = UUID.randomUUID();
        factionKey = playerId + ":FACTION";
        realmKey = playerId + ":REALM";
        player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(playerId);
        data = new PlayerData(playerId);
        manager = mock(PlayerManager.class);
        when(manager.get(playerId)).thenReturn(data);
        thievery = mockStatic(Thievery.class);
        thievery.when(Thievery::getPlayerManager).thenReturn(manager);
        database = mockStatic(Database.class);
    }

    @AfterEach
    void tearDown() {
        database.close();
        thievery.close();
        sent.clear();
        sent.putAll(originalSent);
    }

    @Test
    void ignoresAbsentPlayerAndNonFactionStates() {
        FactionLockTutorial.onLockState(null, LockState.FACTION);
        FactionLockTutorial.onLockState(player, null);
        FactionLockTutorial.onLockState(player, LockState.PUBLIC);
        FactionLockTutorial.onLockState(player, LockState.GUILD);
        FactionLockTutorial.onLockState(player, LockState.PRIVATE);
        verifyNoInteractions(manager);
        Said.nothing(player);
        assertTrue(sent.isEmpty());
    }

    @Test
    void firstFactionLockSendsWarningAndClickableDismissalWithStyledHover() {
        FactionLockTutorial.onLockState(player, LockState.FACTION);
        Said.as(MessageType.WARNING, player, "The faction lock is useful but also riskier: thieves can steal more, with less "
                + "risk of being discovered or of breaking a lockpick. Use it only when necessary and at your own risk. [Got it]");
        List<Component> parts = Said.parts(player);
        Component button = parts.stream().filter(part -> part.clickEvent() != null).findFirst().orElseThrow();
        assertEquals(ClickEvent.runCommand("/thievery dismissfactionlock"), button.clickEvent());
        Component hover = (Component) parts.stream().filter(part -> part.hoverEvent() != null).findFirst().orElseThrow()
                .hoverEvent().value();
        assertEquals("Click to dismiss\nThis warning will not show again.",
                PlainTextComponentSerializer.plainText().serialize(hover));
        assertTrue(sent.containsKey(factionKey));
        database.verifyNoInteractions();
    }

    @Test
    void recentWarningIsSuppressedAndExpiredWarningCanBeSentAgain() {
        sent.put(factionKey, Long.MAX_VALUE);
        FactionLockTutorial.onLockState(player, LockState.FACTION);
        Said.nothing(player);
        assertEquals(Long.MAX_VALUE, sent.get(factionKey));
        sent.put(factionKey, 0L);
        FactionLockTutorial.onLockState(player, LockState.FACTION);
        Said.once(player, "The faction lock is useful");
        assertTrue(sent.get(factionKey) > 0);
    }

    @Test
    void previouslyDismissedWarningIsSuppressedEvenWithoutRecentSend() {
        data.setFactionLockWarningDismissed(true);
        FactionLockTutorial.onLockState(player, LockState.FACTION);
        Said.nothing(player);
        assertTrue(sent.isEmpty());
    }

    @Test
    void dismissPersistsAcknowledgementClearsRateLimitAndSuppressesFutureWarnings() {
        sent.put(factionKey, 1234L);
        FactionLockTutorial.dismiss(player);
        assertTrue(data.isFactionLockWarningDismissed());
        database.verify(() -> Database.savePlayerData(data));
        assertFalse(sent.containsKey(factionKey));
        FactionLockTutorial.onLockState(player, LockState.FACTION);
        Said.nothing(player);
    }

    @Test
    void theRealmLockHasItsOwnWarningAndDismissal() {
        FactionLockTutorial.onLockState(player, LockState.REALM);
        Said.once(player, "The realm lock opens to every faction under the same banner");
        Component button = Said.parts(player).stream().filter(part -> part.clickEvent() != null).findFirst()
                .orElseThrow();
        assertEquals(ClickEvent.runCommand("/thievery dismissrealmlock"), button.clickEvent());
        assertTrue(sent.containsKey(realmKey));
        // The faction warning is gated on its own.
        Said.clear();
        FactionLockTutorial.onLockState(player, LockState.FACTION);
        Said.once(player, "The faction lock is useful");

        FactionLockTutorial.dismiss(player, LockState.REALM);
        assertTrue(data.isRealmLockWarningDismissed());
        assertFalse(data.isFactionLockWarningDismissed());
        database.verify(() -> Database.savePlayerData(data));
        assertFalse(sent.containsKey(realmKey));
        Said.clear();
        FactionLockTutorial.onLockState(player, LockState.REALM);
        Said.nothing(player);
    }
}

package net.tfminecraft.thievery.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Set;
import java.util.logging.Logger;

import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.tlibs.feedback.Channel;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;

class TextsTest {

    @Test
    void theShippedTextsHaveNoMistakes() {
        assertEquals(List.of(), PluginMessages.bundled(Thievery.class).problems());
    }

    /** These show while a chest is open or beside another text, so they must not land in chat. */
    @ParameterizedTest
    @ValueSource(strings = {"lock.set", "door.locked", "door.unlocked", "storage.access", "storage.credit",
            "storage.pick-slot", "storage.took-part-full", "storage.took-part-limit", "key.chain-added"})
    void actionBarTextsStayOutOfChat(String key) {
        assertEquals(Set.of(Channel.ACTION_BAR), Texts.get(key, MessageType.INFO).channels());
    }

    @Test
    void aBrokenFileKeepsTheTextsLoadedBefore(@TempDir Path folder) throws IOException {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("Thievery");
        when(plugin.getDataFolder()).thenReturn(folder.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getLogger("TextsTest"));
        when(plugin.getResource(anyString())).thenAnswer(call -> Thievery.class.getResourceAsStream("/" + call.getArgument(0)));
        String shipped = Texts.plain("robbery.ended");
        Path file = folder.resolve("messages.yml");
        Files.writeString(file, "robbery:\n  ended: Custom\n");
        Texts.load(plugin);
        assertEquals("Custom", Texts.plain("robbery.ended"));
        Files.writeString(file, "robbery: [broken\n");
        Texts.load(plugin);
        assertEquals("Custom", Texts.plain("robbery.ended"));
        Files.writeString(file, "");
        Texts.load(plugin);
        assertEquals(shipped, Texts.plain("robbery.ended"));
    }

    @Test
    void aMarkIsWarnedOnlyInTheActionBar() {
        assertEquals(Set.of(Channel.ACTION_BAR), Texts.get("pickpocket.noticed", MessageType.DANGER).channels());
    }
}

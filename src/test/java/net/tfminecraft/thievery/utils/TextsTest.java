package net.tfminecraft.thievery.utils;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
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
    void aMarkIsWarnedOnlyInTheActionBar() {
        assertEquals(Set.of(Channel.ACTION_BAR), Texts.get("pickpocket.noticed", MessageType.DANGER).channels());
    }
}

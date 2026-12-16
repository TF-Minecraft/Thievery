package net.tfminecraft.thievery.testsupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;

import java.time.Duration;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.SentMessages;

/** What players and the console were told in this test, as plain text. It also fails a test that left a placeholder empty. */
public final class Said implements BeforeEachCallback, AfterEachCallback {

    private static final Pattern PLACEHOLDER = Pattern.compile("\\{[a-z_]+}");
    private static final Map<CommandSender, Integer> read = new IdentityHashMap<>();
    private static SentMessages sent;

    @Override
    public void beforeEach(ExtensionContext context) {
        read.clear();
        sent = SentMessages.record();
    }

    @Override
    public void afterEach(ExtensionContext context) {
        List<SentMessages.Sent> all = sent.all();
        sent.close();
        for (SentMessages.Sent one : all) {
            assertFalse(PLACEHOLDER.matcher(one.message().plain()).find(), one.toString());
        }
    }

    public static List<String> all() {
        return sent.all().stream().map(one -> one.message().plain()).toList();
    }

    public static List<String> all(CommandSender to) {
        return sent.all().stream().filter(one -> one.to() == to).map(one -> one.message().plain()).toList();
    }

    public static void once(CommandSender to, String fragment) {
        times(1, to, fragment);
    }

    public static void times(int times, CommandSender to, String fragment) {
        assertEquals(times, count(to, fragment), () -> '"' + fragment + "\" in " + all(to));
    }

    public static void atLeast(int times, CommandSender to, String fragment) {
        assertTrue(count(to, fragment) >= times, () -> '"' + fragment + "\" in " + all(to));
    }

    /** Exactly this text, with this type. */
    public static void as(MessageType type, CommandSender to, String text) {
        sent.assertSent(to, type, text);
    }

    public static void nothing(CommandSender to) {
        assertEquals(List.of(), all(to));
    }

    /** The oldest text this player was told and no earlier call returned, or null. */
    public static String next(CommandSender to) {
        List<String> all = all(to);
        int index = read.getOrDefault(to, 0);
        if (index >= all.size()) {
            return null;
        }
        read.put(to, index + 1);
        return all.get(index);
    }

    /** What clicking the parts of the messages to this player does. */
    public static List<ClickEvent> clicks(CommandSender to) {
        return parts(to).stream().map(Component::clickEvent).filter(Objects::nonNull).toList();
    }

    /** Every part of the messages to this player. */
    public static List<Component> parts(CommandSender to) {
        return sent.all().stream().filter(one -> one.to() == to).flatMap(one -> parts(one.message().component())).toList();
    }

    public static Stream<Component> parts(Component part) {
        return Stream.concat(Stream.of(part), part.children().stream().flatMap(Said::parts));
    }

    /** The characters of a text with section codes, as on items and in menu titles. */
    public static String plain(String legacy) {
        return legacy.replaceAll("§.", "");
    }

    public static void clear() {
        sent.clear();
        read.clear();
    }

    /** A title with the timing in ticks, on a mocked player. */
    public static void title(Player to, String text, int in, int stay, int out) {
        Title.Times times = Title.Times.times(Duration.ofMillis(in * 50L), Duration.ofMillis(stay * 50L),
                Duration.ofMillis(out * 50L));
        verify(to).showTitle(argThat((Title title) -> times.equals(title.times())
                && PlainTextComponentSerializer.plainText().serialize(title.title()).equals(text)));
    }

    private static long count(CommandSender to, String fragment) {
        return all(to).stream().filter(text -> text.contains(fragment)).count();
    }
}

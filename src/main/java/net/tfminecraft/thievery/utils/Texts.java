package net.tfminecraft.thievery.utils;

import java.time.Duration;

import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import net.kyori.adventure.title.Title;
import net.tfminecraft.thievery.Thievery;
import net.tfminecraft.tlibs.feedback.Arg;
import net.tfminecraft.tlibs.feedback.Message;
import net.tfminecraft.tlibs.feedback.MessageType;
import net.tfminecraft.tlibs.feedback.PluginMessages;

/** Thievery's wording, from {@code messages.yml}. Until {@link #load} it is the copy in the jar. */
public final class Texts {

	private static volatile PluginMessages messages = PluginMessages.bundled(Thievery.class);
	private static Plugin loadedFor;

	private Texts() {}

	/** Reads the server's {@code messages.yml}. A later call reads it again and keeps the old texts if it is broken. */
	public static void load(Plugin plugin) {
		if (plugin == loadedFor) {
			messages.reload();
			return;
		}
		messages = PluginMessages.load(plugin);
		loadedFor = plugin;
	}

	public static Message get(String key, MessageType type, Arg... args) {
		return messages.get(key, type, args);
	}

	public static void success(CommandSender to, String key, Arg... args) {
		get(key, MessageType.SUCCESS, args).send(to);
	}

	/** Refused or failed, with something to read: chat. */
	public static void error(CommandSender to, String key, Arg... args) {
		get(key, MessageType.ERROR, args).send(to);
	}

	/** Refused with nothing lost and an obvious reason: action bar, so not while a menu is open. */
	public static void denied(Player to, String key, Arg... args) {
		get(key, MessageType.DENIED, args).send(to);
	}

	public static void warning(Player to, String key, Arg... args) {
		get(key, MessageType.WARNING, args).send(to);
	}

	public static void info(CommandSender to, String key, Arg... args) {
		get(key, MessageType.INFO, args).send(to);
	}

	public static void tip(Player to, String key, Arg... args) {
		get(key, MessageType.TIP, args).send(to);
	}

	public static void usage(CommandSender to, String key, Arg... args) {
		get(key, MessageType.USAGE, args).send(to);
	}

	public static void list(CommandSender to, String key, Arg... args) {
		get(key, MessageType.LIST, args).send(to);
	}

	/** Staff only; the message names the plugin. */
	public static void staff(CommandSender to, String key, Arg... args) {
		get(key, MessageType.STAFF, args).send(to);
	}

	/** For the parts of menus, boss bars and titles that take section codes. */
	public static String legacy(String key, Arg... args) {
		return get(key, MessageType.INFO, args).legacy();
	}

	/** {@link #legacy} in the colours for a menu title. */
	public static String menuTitle(String key, Arg... args) {
		return get(key, MessageType.INFO, args).onLightBackground().legacy();
	}

	/** For floating text. */
	public static Component component(String key, Arg... args) {
		return get(key, MessageType.INFO, args).component();
	}

	/** Only the characters, for a word that goes into another text. */
	public static String plain(String key, Arg... args) {
		return get(key, MessageType.INFO, args).plain();
	}

	/** A menu button word every plugin shares. */
	public static Message button(String id, Arg... args) {
		return messages.button(id, args);
	}

	/** An item or similar name that keeps the colours it has. */
	public static Arg name(String placeholder, String name) {
		return Arg.component(placeholder, LegacyComponentSerializer.legacySection().deserialize(name));
	}

	/** A title with its own timing in ticks, which a message type cannot give it. */
	public static void title(Player to, String key, int in, int stay, int out) {
		to.showTitle(Title.title(component(key), Component.empty(),
				Title.Times.times(ticks(in), ticks(stay), ticks(out))));
	}

	private static Duration ticks(int ticks) {
		return Duration.ofMillis(ticks * 50L);
	}
}

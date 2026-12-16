package net.tfminecraft.thievery.utils;

import net.tfminecraft.tlibs.objects.api.subapi.StringFormatter;

/** Colours on real items (keychains and clues). Items already in the world carry them, so they never change. */
public final class ThieveryTexts {

	public static final String WHITE = "§f";
	public static final String GUI_WARN = "#d6cf69";

	private ThieveryTexts() {}

	/** Item text with hex colours as section codes. */
	public static String gui(String raw) {
		if (raw == null || raw.isEmpty()) {
			return raw;
		}
		return StringFormatter.formatHex(raw);
	}
}

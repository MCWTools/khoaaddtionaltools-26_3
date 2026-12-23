package khoa.additional.fontchanger;

import net.minecraft.network.chat.FontDescription;
import net.minecraft.util.FormattedCharSequence;

/**
 * Which part of the game is being drawn right now (client thread only). While one is set, text that asks for the default font
 * gets the font chosen for that part. Fonts set explicitly by a server or resource pack are left alone.
 */
public final class FontContext {
	private static FontCategory current;

	private FontContext() {
	}

	/** Sets the category and returns the one to give back to {@link #pop}. */
	public static FontCategory push(FontCategory category) {
		FontCategory before = current;
		current = category;
		return before;
	}

	public static void pop(FontCategory before) {
		current = before;
	}

	/** The font to use instead of {@code asked}. */
	public static FontDescription replace(FontDescription asked) {
		if (current == null || !FontDescription.DEFAULT.equals(asked)) {
			return asked;
		}
		FontDescription chosen = CustomFonts.of(current);
		return chosen == null ? asked : chosen;
	}

	/**
	 * Text is recorded now and turned into glyphs later, when the context is gone: writes the chosen font into the style of
	 * every character so it is still there then.
	 */
	public static FormattedCharSequence apply(FormattedCharSequence text) {
		if (current == null || text == null) {
			return text;
		}
		FontDescription chosen = CustomFonts.of(current);
		if (chosen == null) {
			return text;
		}
		return sink -> text.accept((position, style, codepoint) -> sink.accept(position,
			FontDescription.DEFAULT.equals(style.getFont()) ? style.withFont(chosen) : style, codepoint));
	}
}

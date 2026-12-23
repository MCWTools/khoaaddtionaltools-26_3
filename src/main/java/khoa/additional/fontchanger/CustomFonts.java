package khoa.additional.fontchanger;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.util.freetype.FT_Face;
import org.lwjgl.util.freetype.FreeType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.blaze3d.font.GlyphProvider;
import com.mojang.blaze3d.font.TrueTypeGlyphProvider;

import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.FontOption;
import net.minecraft.client.gui.font.FontSet;
import net.minecraft.client.gui.font.providers.FreeTypeUtil;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

import khoa.additional.mixin.FontManagerAccessor;
import khoa.additional.mixin.FontSetAccessor;
import khoa.additional.mixin.MinecraftFontAccessor;
import khoa.tools.client.config.KhoaConfig;

/**
 * The font files in .minecraft/khoatools/fonts, the choice per {@link FontCategory} and the loaded game fonts. A font is
 * loaded the first time it is drawn; characters it does not have come from the normal Minecraft font.
 */
public final class CustomFonts {
	public static final String SECTION = "fontchanger";
	public static final int MIN_SIZE = 6;
	public static final int MAX_SIZE = 18;
	private static final int DEFAULT_SIZE = 10;
	private static final List<String> EXTENSIONS = List.of(".ttf", ".otf", ".ttc", ".otc", ".woff");
	private static final Logger LOGGER = LoggerFactory.getLogger("khoaadditionaltools/fonts");

	private record Loaded(Identifier id, FontDescription description, FontSet set, GlyphProvider own) {
	}

	/** File name -> loaded font; a null value is a file that could not be loaded (not retried until Reload). */
	private static final Map<String, Loaded> LOADED = new HashMap<>();
	/** Category -> chosen file name ("" = default), so that drawing does not go through the config every time. */
	private static final Map<FontCategory, String> CHOICES = new EnumMap<>(FontCategory.class);
	private static int nextId;
	private static int size = -1;

	private CustomFonts() {
	}

	public static Path folder() {
		return FabricLoader.getInstance().getGameDir().resolve("khoatools").resolve("fonts");
	}

	public static void createFolder() {
		try {
			Files.createDirectories(folder());
			Path readme = folder().resolve("README.txt");
			if (!Files.exists(readme)) {
				Files.writeString(readme, "Put font files here (.ttf .otf .ttc .otc .woff), then pick them in KhoaTools > Font Changer.\n"
					+ "Windows has many in C:\\Windows\\Fonts. Characters a font does not have use the normal Minecraft font.\n",
					StandardCharsets.UTF_8);
			}
		} catch (IOException e) {
			LOGGER.error("Could not create {}", folder(), e);
		}
	}

	/** The font files of the folder, by name. */
	public static List<String> files() {
		try (Stream<Path> list = Files.list(folder())) {
			return list.filter(Files::isRegularFile).map(p -> p.getFileName().toString()).filter(CustomFonts::isFont)
				.sorted(String.CASE_INSENSITIVE_ORDER).toList();
		} catch (IOException e) {
			return List.of();
		}
	}

	private static boolean isFont(String name) {
		String lower = name.toLowerCase(Locale.ROOT);
		return EXTENSIONS.stream().anyMatch(lower::endsWith);
	}

	/** Copies dropped font files into the folder; returns how many were copied. */
	public static int importFiles(List<Path> dropped) {
		createFolder();
		int copied = 0;
		for (Path file : dropped) {
			if (file.getFileName() == null || !isFont(file.getFileName().toString())) {
				continue;
			}
			try {
				Files.copy(file, folder().resolve(file.getFileName().toString()), StandardCopyOption.REPLACE_EXISTING);
				copied++;
			} catch (IOException e) {
				LOGGER.error("Could not import {}", file, e);
			}
		}
		if (copied > 0) {
			reload();
		}
		return copied;
	}

	/** "" = the normal font. */
	public static String choice(FontCategory category) {
		return CHOICES.computeIfAbsent(category, c -> KhoaConfig.getString(SECTION, c.key, ""));
	}

	public static void setChoice(FontCategory category, String file) {
		CHOICES.put(category, file);
		KhoaConfig.put(SECTION, category.key, file);
		refreshText();
	}

	public static boolean anyChosen() {
		for (FontCategory category : FontCategory.values()) {
			if (!choice(category).isEmpty()) {
				return true;
			}
		}
		return false;
	}

	public static int size() {
		if (size < 0) {
			size = Math.max(MIN_SIZE, Math.min(MAX_SIZE, KhoaConfig.getInt(SECTION, "size", DEFAULT_SIZE)));
		}
		return size;
	}

	public static void setSize(int value) {
		int clamped = Math.max(MIN_SIZE, Math.min(MAX_SIZE, value));
		if (clamped != size()) {
			size = clamped;
			KhoaConfig.put(SECTION, "size", clamped);
			reload();
		}
	}

	/** Forgets every loaded font, so files and size are read again. */
	public static void reload() {
		FontManagerAccessor manager = manager();
		for (Loaded font : LOADED.values()) {
			if (font != null) {
				if (manager.khoa$fontSets().remove(font.id(), font.set())) {
					font.set().close();
				}
				font.own().close();
			}
		}
		LOADED.clear();
		refreshText();
	}

	/** Chat lines are wrapped when they arrive: wrap them again with the new widths. */
	private static void refreshText() {
		Minecraft mc = Minecraft.getInstance();
		if (mc.gui != null && mc.gui.hud != null) {
			mc.gui.hud.getChat().rescaleChat();
		}
	}

	private static FontManagerAccessor manager() {
		return (FontManagerAccessor) ((MinecraftFontAccessor) Minecraft.getInstance()).khoa$fontManager();
	}

	/** The game font chosen for this category, or null for the normal one. */
	public static FontDescription of(FontCategory category) {
		return forFile(choice(category));
	}

	/** The game font of a file, loading it if needed; null for "" or when it cannot be loaded. */
	private static FontDescription forFile(String file) {
		Minecraft mc = Minecraft.getInstance();
		if (file.isEmpty() || mc == null || !mc.isSameThread()) {
			return null;
		}
		Loaded font = LOADED.get(file);
		if (font != null && manager().khoa$fontSets().get(font.id()) != font.set()) {
			font.own().close(); // a resource reload closed and removed the game font
			LOADED.remove(file);
			font = null;
		}
		if (font == null && !LOADED.containsKey(file)) {
			FontSet normal = manager().khoa$fontSets().get(Minecraft.DEFAULT_FONT);
			if (normal == null) {
				return null; // the game's fonts are still loading
			}
			font = load(file, normal);
			LOADED.put(file, font);
		}
		return font == null ? null : font.description();
	}

	/** True when the file was tried and could not be loaded. */
	static boolean broken(String file) {
		return LOADED.containsKey(file) && LOADED.get(file) == null;
	}

	private static Loaded load(String file, FontSet normal) {
		GlyphProvider own = null;
		try {
			own = openFont(folder().resolve(file), size());
			List<GlyphProvider.Conditional> providers = new ArrayList<>();
			providers.add(new GlyphProvider.Conditional(own, FontOption.Filter.ALWAYS_PASS));
			providers.addAll(((FontSetAccessor) normal).khoa$allProviders()); // fallback for missing characters
			Identifier id = Identifier.fromNamespaceAndPath("khoaadditionaltools", "custom/" + nextId++);
			FontManagerAccessor manager = manager();
			FontSet set = manager.khoa$createFontSet(id, providers,
				FontManagerAccessor.khoa$getFontOptions(Minecraft.getInstance().options));
			manager.khoa$fontSets().put(id, set);
			return new Loaded(id, new FontDescription.Resource(id), set, own);
		} catch (IOException | RuntimeException e) {
			LOGGER.error("Could not load font {}", file, e);
			if (own != null) {
				own.close();
			}
			return null;
		}
	}

	/** Like vanilla's "ttf" provider, but from a file and also for OpenType/CFF fonts. The provider owns and frees the memory. */
	private static GlyphProvider openFont(Path path, float points) throws IOException {
		byte[] bytes = Files.readAllBytes(path);
		ByteBuffer memory = MemoryUtil.memAlloc(bytes.length);
		memory.put(bytes).flip();
		FT_Face face = null;
		try {
			synchronized (FreeTypeUtil.LIBRARY_LOCK) {
				try (MemoryStack stack = MemoryStack.stackPush()) {
					PointerBuffer pointer = stack.mallocPointer(1);
					FreeTypeUtil.assertError(FreeType.FT_New_Memory_Face(FreeTypeUtil.getLibrary(), memory, 0, pointer), "Initializing font face");
					face = FT_Face.create(pointer.get());
				}
				FreeTypeUtil.assertError(FreeType.FT_Select_Charmap(face, FreeType.FT_ENCODING_UNICODE), "Find unicode charmap");
			}
			return new TrueTypeGlyphProvider(memory, face, points, 4.0F, 0.0F, 0.0F, "");
		} catch (RuntimeException e) {
			if (face != null) {
				synchronized (FreeTypeUtil.LIBRARY_LOCK) {
					FreeType.FT_Done_Face(face);
				}
			}
			MemoryUtil.memFree(memory);
			throw e;
		}
	}
}

package khoa.additional.fontchanger;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.network.chat.Style;
import com.mojang.blaze3d.Blaze3D;

/** One row per category with a scrollable font dropdown and a sample in that font, plus size, folder and reload. */
public final class FontChangerScreen extends Screen {
	private static final String SAMPLE = "Abc 123 Việt Nam Ωμ Привет 日本 한글";
	private static final int ROW_H = 22;
	private static final int ITEM_H = 14;
	private static final int PANEL_W = 320;
	private static final int BOX_X = 106;
	private static final int BOX_W = 100;

	private List<String> files = List.of();
	private FontCategory open;
	private int dropdownScroll;
	private String status = "Drag font files onto this window to import them.";

	FontChangerScreen() {
		super(Component.literal("Font Changer"));
	}

	private int panelX() {
		return (this.width - PANEL_W) / 2;
	}

	private int rowY(int i) {
		return 22 + i * ROW_H;
	}

	private int bottomY() {
		return Math.min(rowY(FontCategory.values().length) + 14, this.height - 22);
	}

	@Override
	protected void init() {
		files = CustomFonts.files();
		int x = panelX();
		int y = bottomY();
		addRenderableWidget(Button.builder(Component.literal("Size -"), b -> CustomFonts.setSize(CustomFonts.size() - 1))
			.bounds(x, y, 44, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Size +"), b -> CustomFonts.setSize(CustomFonts.size() + 1))
			.bounds(x + 66, y, 44, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Open folder"), b -> {
			CustomFonts.createFolder();
			Blaze3D.openPath(CustomFonts.folder());
		}).bounds(x + 136, y, 90, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Reload fonts"), b -> {
			CustomFonts.reload();
			files = CustomFonts.files();
			status = files.size() + " font file(s) found.";
		}).bounds(x + 230, y, 90, 20).build());
	}

	@Override
	public void onFilesDrop(List<Path> dropped) {
		int copied = CustomFonts.importFiles(dropped);
		files = CustomFonts.files();
		status = copied > 0 ? "Imported " + copied + " font file(s)." : "No font file there (.ttf .otf .ttc .otc .woff).";
	}

	/** "Default" first, then the files. */
	private List<String> options() {
		List<String> options = new ArrayList<>();
		options.add("Default");
		options.addAll(files);
		return options;
	}

	private int visibleItems() {
		return Math.max(1, Math.min(options().size(), (this.height - 8) / ITEM_H));
	}

	/** Under the clicked box, moved up as far as needed to stay on screen. */
	private int dropdownY() {
		int h = visibleItems() * ITEM_H + 2;
		return Math.max(2, Math.min(rowY(open.ordinal()) + 18, this.height - 2 - h));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int x = panelX();
		g.centeredText(this.font, this.title, this.width / 2, 8, 0xFFFFFFFF);
		for (FontCategory category : FontCategory.values()) {
			int y = rowY(category.ordinal());
			String file = CustomFonts.choice(category);
			g.text(this.font, category.label, x, y + 5, 0xFFFFFFFF);
			boolean hover = open == null && inBox(category, mouseX, mouseY);
			g.fill(x + BOX_X, y, x + BOX_X + BOX_W, y + 18, 0xFF000000);
			g.fill(x + BOX_X + 1, y + 1, x + BOX_X + BOX_W - 1, y + 17, hover ? 0xFF666666 : 0xFF404040);
			// The sample, in this row's font (loading it here also finds out whether the file works).
			FontDescription own = CustomFonts.of(category);
			boolean bad = !file.isEmpty() && (!files.contains(file) || CustomFonts.broken(file));
			g.text(this.font, this.font.plainSubstrByWidth(file.isEmpty() ? "Default" : file, BOX_W - 18), x + BOX_X + 5, y + 5,
				bad ? 0xFFFF5555 : 0xFFFFFFFF);
			g.text(this.font, "▼", x + BOX_X + BOX_W - 11, y + 5, 0xFFAAAAAA);
			Component sample = Component.literal(SAMPLE).withStyle(Style.EMPTY.withFont(own == null ? FontDescription.DEFAULT : own));
			g.enableScissor(x + BOX_X + BOX_W + 6, y, Math.max(x + PANEL_W, this.width - 4), y + 18);
			g.text(this.font, sample, x + BOX_X + BOX_W + 6, y + 5, 0xFFDDDDDD);
			g.disableScissor();
		}
		g.centeredText(this.font, String.valueOf(CustomFonts.size()), x + 55, bottomY() + 6, 0xFFFFFFFF);
		g.centeredText(this.font, status, this.width / 2, bottomY() - 11, 0xFFAAAAAA);
		if (open != null) {
			drawDropdown(g, mouseX, mouseY);
		}
	}

	private void drawDropdown(GuiGraphicsExtractor g, int mouseX, int mouseY) {
		List<String> options = options();
		int rows = visibleItems();
		dropdownScroll = Math.max(0, Math.min(dropdownScroll, options.size() - rows));
		int x = panelX() + BOX_X;
		int y = dropdownY();
		int w = PANEL_W - BOX_X;
		g.nextStratum();
		g.fill(x - 1, y - 1, x + w + 1, y + rows * ITEM_H + 3, 0xFFFFFFFF);
		g.fill(x, y, x + w, y + rows * ITEM_H + 2, 0xFF101010);
		for (int i = 0; i < rows; i++) {
			int index = dropdownScroll + i;
			int iy = y + 1 + i * ITEM_H;
			if (mouseX >= x && mouseX < x + w && mouseY >= iy && mouseY < iy + ITEM_H) {
				g.fill(x, iy, x + w, iy + ITEM_H, 0xFF404040);
			}
			String value = index == 0 ? "" : options.get(index);
			g.text(this.font, this.font.plainSubstrByWidth(options.get(index), w - 12), x + 5, iy + 3,
				value.equals(CustomFonts.choice(open)) ? 0xFF55FF77 : 0xFFFFFFFF);
		}
	}

	private boolean inBox(FontCategory category, double mouseX, double mouseY) {
		int x = panelX() + BOX_X;
		int y = rowY(category.ordinal());
		return mouseX >= x && mouseX < x + BOX_W && mouseY >= y && mouseY < y + 18;
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
		if (open != null) {
			int x = panelX() + BOX_X;
			double offset = event.y() - (dropdownY() + 1);
			if (left && event.x() >= x && event.x() < panelX() + PANEL_W && offset >= 0 && offset < visibleItems() * ITEM_H) {
				List<String> options = options();
				int index = dropdownScroll + (int) (offset / ITEM_H);
				if (index < options.size()) {
					CustomFonts.setChoice(open, index == 0 ? "" : options.get(index));
				}
			}
			open = null;
			return true;
		}
		if (left) {
			for (FontCategory category : FontCategory.values()) {
				if (inBox(category, event.x(), event.y())) {
					files = CustomFonts.files(); // files added while the screen is open show up
					open = category;
					dropdownScroll = 0;
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		if (open != null) {
			dropdownScroll = Math.max(0, dropdownScroll - (int) Math.signum(scrollY) * 3);
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}

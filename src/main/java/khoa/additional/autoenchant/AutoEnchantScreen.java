package khoa.additional.autoenchant;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.item.enchantment.Enchantment;

/**
 * Enchantment picker of Auto Enchant. One row per enchantment the enchanting table can give (treasure ones like Mending are not listed because the table never gives them).
 * Click the mode box to cycle Ignore / Want / Exclude; click a level box to raise it, right click to lower it. Everything is saved at once.
 */
public final class AutoEnchantScreen extends Screen {
	private static final int ROW_H = 16;
	private static final int PANEL_W = 330;

	private static final class Row {
		final Holder<Enchantment> holder;
		final String id;
		final int maxLevel;
		int mode; // 0 ignore, 1 want, 2 exclude
		int min = 1;
		int max;

		Row(Holder<Enchantment> holder, int maxLevel) {
			this.holder = holder;
			this.id = EnchantRule.idOf(holder);
			this.maxLevel = maxLevel;
			this.max = maxLevel;
		}
	}

	private final Screen parent;
	private final List<Row> rows = new ArrayList<>();
	private int scroll;
	private String status = "";

	public AutoEnchantScreen(Screen parent) {
		super(Component.literal("Auto Enchant - enchantments"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		rows.clear();
		var mc = Minecraft.getInstance();
		if (mc.level != null) {
			var lookup = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
			lookup.get(EnchantmentTags.IN_ENCHANTING_TABLE).ifPresent(set -> {
				for (Holder<Enchantment> h : (HolderSet<Enchantment>) set) {
					rows.add(new Row(h, h.value().getMaxLevel()));
				}
			});
			rows.sort(Comparator.comparing(r -> r.id));
			for (EnchantRule rule : AutoEnchantConfig.rules()) {
				for (Row row : rows) {
					if (row.id.equals(rule.id())) {
						row.mode = rule.exclude() ? 2 : 1;
						row.min = Math.max(1, Math.min(row.maxLevel, rule.min()));
						row.max = Math.max(row.min, Math.min(row.maxLevel, rule.max()));
					}
				}
			}
		} else {
			status = "Join a world to see the enchantments.";
		}
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose()).bounds(this.width / 2 - 40, this.height - 26, 80, 20).build());
		checkConflicts();
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().gui.setScreen(parent);
	}

	private int panelX() {
		return (this.width - PANEL_W) / 2;
	}

	private int top() {
		return 30;
	}

	private int visible() {
		return Math.max(1, (this.height - 30 - 36) / ROW_H);
	}

	private void save() {
		List<EnchantRule> rules = new ArrayList<>();
		for (Row r : rows) {
			if (r.mode == 1) {
				rules.add(new EnchantRule(r.id, r.min, r.max, false));
			} else if (r.mode == 2) {
				rules.add(new EnchantRule(r.id, 0, 0, true));
			}
		}
		AutoEnchantConfig.saveRules(rules);
		checkConflicts();
	}

	private void checkConflicts() {
		List<Row> wanted = rows.stream().filter(r -> r.mode == 1).toList();
		for (int i = 0; i < wanted.size(); i++) {
			for (int j = i + 1; j < wanted.size(); j++) {
				if (!Enchantment.areCompatible(wanted.get(i).holder, wanted.get(j).holder)) {
					status = wanted.get(i).id + " and " + wanted.get(j).id + " cannot be on the same item.";
					return;
				}
			}
		}
		status = rows.isEmpty() ? status : "Left click a box to raise / change, right click to lower.";
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		super.extractRenderState(g, mouseX, mouseY, partialTick);
		int x = panelX();
		g.centeredText(this.font, this.title, this.width / 2, 8, 0xFFFFFFFF);
		g.text(this.font, "Enchantment", x, top() - 11, 0xFFAAAAAA);
		g.text(this.font, "Mode", x + 150, top() - 11, 0xFFAAAAAA);
		g.text(this.font, "Min", x + 232, top() - 11, 0xFFAAAAAA);
		g.text(this.font, "Max", x + 282, top() - 11, 0xFFAAAAAA);
		int shown = visible();
		scroll = Math.max(0, Math.min(scroll, Math.max(0, rows.size() - shown)));
		for (int i = 0; i < shown && scroll + i < rows.size(); i++) {
			Row r = rows.get(scroll + i);
			int y = top() + i * ROW_H;
			int color = r.mode == 1 ? 0xFF55FF77 : r.mode == 2 ? 0xFFFF5555 : 0xFFFFFFFF;
			g.text(this.font, r.holder.value().description(), x, y + 4, color);
			box(g, x + 150, y, 70, r.mode == 0 ? "Ignore" : r.mode == 1 ? "Want" : "Exclude", mouseX, mouseY, true);
			box(g, x + 228, y, 40, r.mode == 1 ? String.valueOf(r.min) : "-", mouseX, mouseY, r.mode == 1);
			box(g, x + 278, y, 40, r.mode == 1 ? String.valueOf(r.max) : "-", mouseX, mouseY, r.mode == 1);
		}
		g.centeredText(this.font, status, this.width / 2, this.height - 38, 0xFFAAAAAA);
	}

	private void box(GuiGraphicsExtractor g, int x, int y, int w, String text, int mx, int my, boolean enabled) {
		boolean hover = enabled && mx >= x && mx < x + w && my >= y && my < y + ROW_H - 2;
		g.fill(x, y, x + w, y + ROW_H - 2, 0xFF000000);
		g.fill(x + 1, y + 1, x + w - 1, y + ROW_H - 3, hover ? 0xFF666666 : 0xFF404040);
		g.centeredText(this.font, text, x + w / 2, y + 3, enabled ? 0xFFFFFFFF : 0xFF777777);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		boolean left = event.button() == InputConstants.MOUSE_BUTTON_LEFT;
		boolean right = event.button() == InputConstants.MOUSE_BUTTON_RIGHT;
		if (left || right) {
			int x = panelX();
			int shown = visible();
			for (int i = 0; i < shown && scroll + i < rows.size(); i++) {
				int y = top() + i * ROW_H;
				if (event.y() < y || event.y() >= y + ROW_H - 2) {
					continue;
				}
				Row r = rows.get(scroll + i);
				if (event.x() >= x + 150 && event.x() < x + 220) {
					r.mode = Math.floorMod(r.mode + (left ? 1 : -1), 3);
					save();
					return true;
				}
				if (r.mode == 1 && event.x() >= x + 228 && event.x() < x + 268) {
					r.min = Math.max(1, Math.min(r.maxLevel, r.min + (left ? 1 : -1)));
					r.max = Math.max(r.max, r.min);
					save();
					return true;
				}
				if (r.mode == 1 && event.x() >= x + 278 && event.x() < x + 318) {
					r.max = Math.max(r.min, Math.min(r.maxLevel, r.max + (left ? 1 : -1)));
					save();
					return true;
				}
			}
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
		scroll = Math.max(0, scroll - (int) Math.signum(scrollY) * 2);
		return true;
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}

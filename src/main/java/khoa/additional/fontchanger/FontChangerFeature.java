package khoa.additional.fontchanger;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

import net.minecraft.client.Minecraft;

import khoa.tools.client.feature.KhoaFeature;

/** Card "Font Changer": its screen has one font dropdown per {@link FontCategory}. */
public final class FontChangerFeature implements KhoaFeature {
	/** Opened on the next tick, so the closing chat screen / KhoaTools GUI cannot close it again. */
	private static boolean pending;

	@Override
	public String id() {
		return "fontchanger";
	}

	@Override
	public String displayName() {
		return "Font Changer";
	}

	@Override
	public String description() {
		return "Own fonts for chat, inventory, menus, tooltips, scoreboard, tab list, titles and boss bar. Put font files in "
			+ ".minecraft/khoatools/fonts (or drag them onto the Font Changer screen). Click the card to choose.";
	}

	@Override
	public boolean isActive() {
		return CustomFonts.anyChosen();
	}

	@Override
	public void activate(Minecraft mc) {
		pending = true;
	}

	@Override
	public void onInit() {
		CustomFonts.createFolder();
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (pending) {
				pending = false;
				mc.gui.setScreen(new FontChangerScreen());
			}
		});
	}
}

package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;

import khoa.additional.fontchanger.FontCategory;
import khoa.additional.fontchanger.FontContext;

/** Font Changer: the parts of the in-game HUD. */
@Mixin(Hud.class)
public abstract class FontHudMixin {
	@WrapMethod(method = "extractChat")
	private void khoa$extractChat(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.CHAT);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "extractScoreboardSidebar")
	private void khoa$extractScoreboardSidebar(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.SCOREBOARD);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "extractTabList")
	private void khoa$extractTabList(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.TABLIST);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "extractTitle")
	private void khoa$extractTitle(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.TITLE);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "extractOverlayMessage")
	private void khoa$extractOverlayMessage(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.TITLE);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "extractBossOverlay")
	private void khoa$extractBossOverlay(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.BOSSBAR);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "extractItemHotbar")
	private void khoa$extractItemHotbar(GuiGraphicsExtractor graphics, DeltaTracker delta, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.INVENTORY);
		try {
			original.call(graphics, delta);
		} finally {
			FontContext.pop(before);
		}
	}

	/** The item name above the hotbar. */
	@WrapMethod(method = "extractSelectedItemName")
	private void khoa$extractSelectedItemName(GuiGraphicsExtractor graphics, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.TITLE);
		try {
			original.call(graphics);
		} finally {
			FontContext.pop(before);
		}
	}
}

package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;

import khoa.additional.fontchanger.FontCategory;
import khoa.additional.fontchanger.FontContext;

/** Font Changer: the chat screen counts as chat, container screens as inventory, every other screen as menu. */
@Mixin(Screen.class)
public abstract class FontScreenMixin {
	@WrapMethod(method = "extractRenderStateWithTooltipAndSubtitles")
	private void khoa$screenFont(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, Operation<Void> original) {
		Object screen = this;
		FontCategory category = screen instanceof ChatScreen ? FontCategory.CHAT
			: screen instanceof AbstractContainerScreen<?> ? FontCategory.INVENTORY : FontCategory.MENU;
		FontCategory before = FontContext.push(category);
		try {
			original.call(graphics, mouseX, mouseY, partialTick);
		} finally {
			FontContext.pop(before);
		}
	}
}

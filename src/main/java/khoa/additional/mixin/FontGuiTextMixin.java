package khoa.additional.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipComponent;
import net.minecraft.client.gui.screens.inventory.tooltip.ClientTooltipPositioner;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

import khoa.additional.fontchanger.FontCategory;
import khoa.additional.fontchanger.FontContext;

/** Font Changer: recorded GUI text keeps the chosen font; tooltips are their own category. */
@Mixin(GuiGraphicsExtractor.class)
public abstract class FontGuiTextMixin {
	@ModifyVariable(method = "text(Lnet/minecraft/client/gui/Font;Lnet/minecraft/util/FormattedCharSequence;IIIZ)V",
		at = @At("HEAD"), argsOnly = true)
	private FormattedCharSequence khoa$chosenFont(FormattedCharSequence text) {
		return FontContext.apply(text);
	}

	@WrapMethod(method = "tooltip")
	private void khoa$tooltip(Font font, List<ClientTooltipComponent> lines, int x, int y, ClientTooltipPositioner positioner,
		Identifier style, boolean flag, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.TOOLTIP);
		try {
			original.call(font, lines, x, y, positioner, style, flag);
		} finally {
			FontContext.pop(before);
		}
	}
}

package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.util.FormattedCharSequence;

import khoa.additional.fontchanger.FontContext;

/** Font Changer: the other way GUI text is recorded (chat lines, button labels). */
@Mixin(targets = "net.minecraft.client.gui.GuiGraphicsExtractor$RenderingTextCollector")
public abstract class FontCollectorTextMixin {
	@ModifyVariable(method = "accept(Lnet/minecraft/client/gui/TextAlignment;IILnet/minecraft/client/gui/ActiveTextCollector$Parameters;Lnet/minecraft/util/FormattedCharSequence;)V",
		at = @At("HEAD"), argsOnly = true)
	private FormattedCharSequence khoa$chosenFont(FormattedCharSequence text) {
		return FontContext.apply(text);
	}
}

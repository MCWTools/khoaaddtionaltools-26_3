package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.FontDescription;

import khoa.additional.fontchanger.FontContext;

/** Font Changer: measuring and glyph lookup use the chosen font, so widths match what is drawn. */
@Mixin(Font.class)
public abstract class FontGlyphSourceMixin {
	@ModifyVariable(method = "getGlyphSource", at = @At("HEAD"), argsOnly = true)
	private FontDescription khoa$chosenFont(FontDescription asked) {
		return FontContext.replace(asked);
	}
}

package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.FontManager;

@Mixin(Minecraft.class)
public interface MinecraftFontAccessor {
	@Accessor("fontManager")
	FontManager khoa$fontManager();
}

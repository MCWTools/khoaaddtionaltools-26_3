package khoa.additional.mixin;

import java.util.List;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import com.mojang.blaze3d.font.GlyphProvider;

import net.minecraft.client.gui.font.FontSet;

@Mixin(FontSet.class)
public interface FontSetAccessor {
	@Accessor("allProviders")
	List<GlyphProvider.Conditional> khoa$allProviders();
}

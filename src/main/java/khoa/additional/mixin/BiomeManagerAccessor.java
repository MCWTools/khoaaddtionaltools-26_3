package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import net.minecraft.world.level.biome.BiomeManager;

@Mixin(BiomeManager.class)
public interface BiomeManagerAccessor {
	/** The hashed seed the server sent (SHA-256 of the world seed, first 8 bytes). */
	@Accessor("biomeZoomSeed")
	long khoa$getBiomeZoomSeed();
}

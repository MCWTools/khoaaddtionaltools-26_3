package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.ClientPacketListener;

import khoa.additional.moved.lightplanner.LightPlannerFeature;

/** Light Planner: light packets from the server and new chunks also trigger a rebuild. */
@Mixin(ClientPacketListener.class)
public abstract class ClientPacketListenerPlanLightMixin {
	@Inject(method = "handleLightUpdatePacket", at = @At("TAIL"))
	private void khoaadditional$lightPacket(CallbackInfo ci) {
		LightPlannerFeature.markDirty();
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"))
	private void khoaadditional$chunkPacket(CallbackInfo ci) {
		LightPlannerFeature.markDirty();
	}
}

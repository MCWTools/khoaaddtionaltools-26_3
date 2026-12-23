package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundSetTimePacket;

import khoa.additional.tpsmeter.TpsMeterFeature;

/**
 * TPS Meter: handleSetTime runs twice per packet, first on the network thread (the real arrival), then again on the main thread.
 * Only the first run is used, so the timestamp does not wait for the next frame.
 */
@Mixin(ClientPacketListener.class)
public abstract class TpsTimePacketMixin {
	@Inject(method = "handleSetTime", at = @At("HEAD"))
	private void khoaadditional$timePacket(ClientboundSetTimePacket packet, CallbackInfo ci) {
		if (!Minecraft.getInstance().isSameThread()) {
			TpsMeterFeature.onTimePacket(packet.gameTime());
		}
	}
}

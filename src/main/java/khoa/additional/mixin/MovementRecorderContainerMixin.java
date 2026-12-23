package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;

import khoa.additional.moved.movementrecorder.MovementRecorderFeature;

/** Inventory clicks go through here (the player's own; clicks replayed by the recorder are made after recording has ended, so they are not recorded again). */
@Mixin(MultiPlayerGameMode.class)
public abstract class MovementRecorderContainerMixin {
	@Inject(method = "handleContainerInput", at = @At("HEAD"))
	private void khoatools$recordClick(int containerId, int slot, int button, ContainerInput input, Player player, CallbackInfo ci) {
		MovementRecorderFeature.onContainerClick(containerId, slot, button, input);
	}
}

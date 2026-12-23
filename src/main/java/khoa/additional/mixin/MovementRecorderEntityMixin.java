package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

import khoa.additional.moved.movementrecorder.MovementRecorderFeature;

/** A push (mob / entity collision) or a velocity packet (knockback, launch) on the local player stops a running Movement Recorder replay. */
@Mixin(Entity.class)
public abstract class MovementRecorderEntityMixin {
	@Inject(method = "push(DDD)V", at = @At("HEAD"))
	private void khoatools$pushed(double x, double y, double z, CallbackInfo ci) {
		if ((Object) this instanceof LocalPlayer) {
			MovementRecorderFeature.disturb("you were pushed");
		}
	}

	@Inject(method = "lerpMotion", at = @At("HEAD"))
	private void khoatools$motion(Vec3 motion, CallbackInfo ci) {
		if ((Object) this instanceof LocalPlayer) {
			MovementRecorderFeature.disturb("the server moved you");
		}
	}
}

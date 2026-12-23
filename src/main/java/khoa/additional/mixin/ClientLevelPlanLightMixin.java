package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.multiplayer.ClientLevel;

import khoa.additional.moved.lightplanner.LightPlannerFeature;

/** Light Planner: every block update on the client level triggers a rebuild of the plan. */
@Mixin(ClientLevel.class)
public abstract class ClientLevelPlanLightMixin {
	@Inject(method = "sendBlockUpdated", at = @At("HEAD"))
	private void khoaadditional$lightBlockUpdated(CallbackInfo ci) {
		LightPlannerFeature.markDirty();
	}
}

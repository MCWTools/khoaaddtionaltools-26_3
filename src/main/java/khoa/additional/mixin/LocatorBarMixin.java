package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;

import com.mojang.renderpearl.api.pipeline.RenderPipeline;

import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.contextualbar.LocatorBar;
import net.minecraft.resources.Identifier;
import net.minecraft.world.waypoints.TrackedWaypoint;

import khoa.additional.betterlocator.BetterLocatorFeature;

/**
 * Better Locator Bar. Checked on 26.3 with javap: LocatorBar.extractRenderState loops the waypoints in the private lambda
 * lambda$extractRenderState$1(Entity, Level, PartialTickSupplier, GuiGraphicsExtractor, int, TrackedWaypoint) and draws the dot with the only
 * blitSprite(RenderPipeline, Identifier, int, int, int, int, int) call (the arrows use the 4-int overload).
 */
@Mixin(LocatorBar.class)
public abstract class LocatorBarMixin {
	@Shadow
	@Final
	private Minecraft minecraft;

	@Inject(method = "extractRenderState", at = @At("HEAD"))
	private void khoaadditional$begin(GuiGraphicsExtractor g, DeltaTracker delta, CallbackInfo ci) {
		BetterLocatorFeature.beginFrame(this.minecraft);
	}

	@WrapOperation(method = "lambda$extractRenderState$1",
		at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite(Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIIII)V"))
	private void khoaadditional$head(GuiGraphicsExtractor g, RenderPipeline pipeline, Identifier sprite, int x, int y, int w, int h, int color,
		Operation<Void> original, @Local(argsOnly = true) TrackedWaypoint waypoint) {
		if (!BetterLocatorFeature.drawHead(this.minecraft, g, waypoint, x, y)) {
			original.call(g, pipeline, sprite, x, y, w, h, color);
		}
	}

	@Inject(method = "extractRenderState", at = @At("TAIL"))
	private void khoaadditional$end(GuiGraphicsExtractor g, DeltaTracker delta, CallbackInfo ci) {
		BetterLocatorFeature.drawLabel(this.minecraft, g);
	}
}

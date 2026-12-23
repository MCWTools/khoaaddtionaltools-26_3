package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;

import khoa.additional.autoenchant.AutoEnchantFeature;

/** Auto Enchant: while it waits for you to pick the item, the slot click is swallowed, so nothing is sent to the server. */
@Mixin(CreativeModeInventoryScreen.class)
public abstract class AutoEnchantCreativeClickMixin {
	@Inject(method = "slotClicked(Lnet/minecraft/world/inventory/Slot;IILnet/minecraft/world/inventory/ContainerInput;)V", at = @At("HEAD"), cancellable = true)
	private void khoa$pickItem(Slot slot, int slotId, int button, ContainerInput input, CallbackInfo ci) {
		if (AutoEnchantFeature.onSlotClick(slot)) {
			ci.cancel();
		}
	}
}

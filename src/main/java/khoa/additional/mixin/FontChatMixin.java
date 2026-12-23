package khoa.additional.mixin;

import org.spongepowered.asm.mixin.Mixin;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;

import net.minecraft.client.gui.ActiveTextCollector;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;

import khoa.additional.fontchanger.FontCategory;
import khoa.additional.fontchanger.FontContext;

/** Font Changer: chat lines are wrapped, and clicks located, with the chat font's widths. */
@Mixin(ChatComponent.class)
public abstract class FontChatMixin {
	@WrapMethod(method = "addMessageToDisplayQueue")
	private void khoa$wrapWithChatFont(GuiMessage message, Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.CHAT);
		try {
			original.call(message);
		} finally {
			FontContext.pop(before);
		}
	}

	@WrapMethod(method = "captureClickableText")
	private void khoa$clickWithChatFont(ActiveTextCollector collector, int a, int b, ChatComponent.DisplayMode mode,
		Operation<Void> original) {
		FontCategory before = FontContext.push(FontCategory.CHAT);
		try {
			original.call(collector, a, b, mode);
		} finally {
			FontContext.pop(before);
		}
	}
}

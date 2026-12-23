package khoa.additional.moved.movementrecorder;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

import khoa.tools.KhoaTools;

/** Shown when a recording stops: name it, then Save or Cancel (Enter = Save, Esc = Cancel). */
final class MovementNameScreen extends Screen {
	private final MovementRecording recording;
	private EditBox box;
	private String error = "";

	MovementNameScreen(MovementRecording recording) {
		super(Component.literal("Save movement"));
		this.recording = recording;
	}

	@Override
	protected void init() {
		int w = 240;
		int x = (this.width - w) / 2;
		int y = this.height / 2 - 6;
		String keep = box == null ? "Recording " + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm")) : box.getValue();
		box = new EditBox(this.font, x, y, w, 20, Component.literal("Name"));
		box.setMaxLength(60);
		box.setValue(keep);
		this.addRenderableWidget(box);
		this.setInitialFocus(box);
		this.addRenderableWidget(Button.builder(Component.literal("Save"), b -> save()).bounds(x, y + 28, w / 2 - 2, 20).build());
		this.addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> cancel()).bounds(x + w / 2 + 2, y + 28, w / 2 - 2, 20).build());
	}

	private void save() {
		try {
			String file = MovementStore.save(recording, box.getValue());
			this.minecraft.gui.setScreen(null);
			if (this.minecraft.player != null) {
				this.minecraft.player.sendSystemMessage(Component.literal("Movement Recorder: saved as " + file + " ("
					+ MovementRecording.formatTime(recording.durationMs) + "). Play: /khoatoolsclient movementrecorder play " + file));
			}
		} catch (IOException e) {
			KhoaTools.LOGGER.error("Could not save the movement recording", e);
			error = "Could not save: " + e.getMessage();
		}
	}

	private void cancel() {
		this.minecraft.gui.setScreen(null);
		if (this.minecraft.player != null) {
			this.minecraft.player.sendSystemMessage(Component.literal("Movement Recorder: recording discarded."));
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
			save();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		cancel();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		int top = this.height / 2 - 52;
		g.fill(cx - 130, top - 6, cx + 130, this.height / 2 + 54, 0xD0101010);
		g.centeredText(this.font, "Save this movement?", cx, top, 0xFFFFCC33);
		g.centeredText(this.font, "Length " + MovementRecording.formatTime(recording.durationMs) + "   " + recording.stateCount() + " samples", cx, top + 14, 0xFFFFFFFF);
		String file = MovementStore.sanitize(box == null ? "" : box.getValue());
		g.centeredText(this.font, "File: " + file + (MovementStore.exists(file) ? "  (taken: saved as _2...)" : ""), cx, top + 26, 0xFFAAAAAA);
		if (!error.isEmpty()) {
			g.centeredText(this.font, error, cx, this.height / 2 + 40, 0xFFFF5555);
		}
		super.extractRenderState(g, mouseX, mouseY, partialTick);
	}

	@Override
	public void extractBackground(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
	}

	@Override
	public void extractTransparentBackground(GuiGraphicsExtractor graphics) {
	}

	@Override
	protected void extractBlurredBackground(GuiGraphicsExtractor graphics) {
	}

	@Override
	protected void extractMenuBackground(GuiGraphicsExtractor graphics) {
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}
}

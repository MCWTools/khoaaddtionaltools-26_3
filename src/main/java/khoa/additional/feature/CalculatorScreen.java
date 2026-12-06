package khoa.additional.feature;

import java.util.ArrayList;
import java.util.List;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import khoa.additional.calc.CalcOptions;
import khoa.additional.calc.CalcResult;

/**
 * The Calculator screen: one input line (';' separates statements), buttons that insert common names, Decimals / Degrees / Start guess,
 * and the answer lines. Click an answer to copy it; Up/Down = earlier inputs; Enter = calculate; Esc = close.
 */
public final class CalculatorScreen extends Screen {
	private static final int ROW_H = 13;
	private static final String[] TOKENS = { "pi", "e", "sqrt(", "sigma(", "^", "//", "!", "(", ")", "x" };
	private static final int HISTORY_MAX = 40;

	// kept while the game runs, so reopening shows the last input and answer
	private static final List<String> HISTORY = new ArrayList<>();
	private static String lastInput = "";
	private static List<Row> lastRows = new ArrayList<>();

	private record Row(CalcResult.Kind kind, String label, String display, String copy) {
	}

	private EditBox input;
	private EditBox decimalsBox;
	private EditBox guessBox;
	private Button degreesButton;
	private List<Row> rows = new ArrayList<>(lastRows);
	private int scroll;
	private int historyIndex = -1;
	private boolean busy;
	private String toast = "";
	private long toastUntil;
	private int listTop;
	private int listBottom;
	private int listLeft;
	private int listRight;

	public CalculatorScreen() {
		super(Component.literal("Calculator"));
	}

	@Override
	protected void init() {
		int w = Math.min(this.width - 20, 440);
		int x = (this.width - w) / 2;
		String keep = input == null ? lastInput : input.getValue();
		input = new EditBox(this.font, x, 34, w, 20, Component.literal("Expression"));
		input.setMaxLength(2000);
		input.setValue(keep);
		this.addRenderableWidget(input);
		this.setInitialFocus(input);

		int bw = w / TOKENS.length;
		for (int i = 0; i < TOKENS.length; i++) {
			String token = TOKENS[i];
			this.addRenderableWidget(Button.builder(Component.literal(token.endsWith("(") && token.length() > 1 ? token.substring(0, token.length() - 1) : token),
				b -> insert(token)).bounds(x + i * bw, 58, bw - 2, 16).build());
		}

		int y2 = 80;
		decimalsBox = new EditBox(this.font, x + 58, y2, 40, 18, Component.literal("Decimals"));
		decimalsBox.setMaxLength(4);
		decimalsBox.setValue(Integer.toString(CalcConfig.decimals()));
		this.addRenderableWidget(decimalsBox);
		degreesButton = Button.builder(degreesLabel(), b -> {
			CalcConfig.setDegrees(!CalcConfig.degrees());
			b.setMessage(degreesLabel());
		}).bounds(x + 104, y2, 70, 18).build();
		this.addRenderableWidget(degreesButton);
		guessBox = new EditBox(this.font, x + 224, y2, 70, 18, Component.literal("Start guess"));
		guessBox.setMaxLength(60);
		guessBox.setValue(CalcConfig.startGuess());
		guessBox.setHint(Component.literal("auto"));
		this.addRenderableWidget(guessBox);
		this.addRenderableWidget(Button.builder(Component.literal("Calculate"), b -> calculate()).bounds(x + w - 90, y2, 90, 18).build());

		listLeft = x;
		listRight = x + w;
		listTop = 106;
		listBottom = this.height - 26;
	}

	private static Component degreesLabel() {
		return Component.literal(CalcConfig.degrees() ? "Degrees" : "Radians");
	}

	private void insert(String token) {
		input.insertText(token);
		this.setFocused(input);
	}

	private void calculate() {
		String text = input.getValue().trim();
		if (text.isEmpty() || busy) {
			return;
		}
		String digits = decimalsBox.getValue().replaceAll("[^0-9]", "");
		if (!digits.isEmpty() && digits.length() <= 4) {
			CalcConfig.setDecimals(Integer.parseInt(digits));
		}
		CalcConfig.setStartGuess(guessBox.getValue());
		lastInput = text;
		if (HISTORY.isEmpty() || !HISTORY.get(HISTORY.size() - 1).equals(text)) {
			HISTORY.add(text);
			if (HISTORY.size() > HISTORY_MAX) {
				HISTORY.remove(0);
			}
		}
		historyIndex = -1;
		busy = true;
		CalcOptions options = CalcConfig.options();
		CalcRunner.compute(text, options, result -> {
			busy = false;
			rows = new ArrayList<>();
			for (CalcResult.Line l : result.lines) {
				rows.add(new Row(l.kind, l.label, l.display, l.copy.isEmpty() ? l.display : l.copy));
			}
			lastRows = rows;
			scroll = 0;
		});
	}

	private void showToast(String text) {
		toast = text;
		toastUntil = System.currentTimeMillis() + 1800;
	}

	private int rowColor(Row r) {
		return switch (r.kind) {
			case ERROR -> 0xFFFF5555;
			case INFO -> 0xFFAAAAAA;
			case SOLUTION -> 0xFF7CFC7C;
			case VALUE -> 0xFFFFFFFF;
		};
	}

	private int visibleRows() {
		return Math.max(1, (listBottom - listTop) / ROW_H);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (event.key() == InputConstants.KEY_RETURN || event.key() == InputConstants.KEY_NUMPADENTER) {
			calculate();
			return true;
		}
		if (input.isFocused() && !HISTORY.isEmpty() && (event.key() == InputConstants.KEY_UP || event.key() == InputConstants.KEY_DOWN)) {
			if (event.key() == InputConstants.KEY_UP) {
				historyIndex = historyIndex < 0 ? HISTORY.size() - 1 : Math.max(0, historyIndex - 1);
			} else {
				historyIndex = historyIndex < 0 ? -1 : historyIndex + 1;
				if (historyIndex >= HISTORY.size()) {
					historyIndex = -1;
				}
			}
			input.setValue(historyIndex < 0 ? "" : HISTORY.get(historyIndex));
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (super.mouseClicked(event, doubleClick)) {
			return true;
		}
		if (event.button() != InputConstants.MOUSE_BUTTON_LEFT) {
			return false;
		}
		double mx = event.x();
		double my = event.y();
		if (mx >= listLeft && mx < listRight && my >= listTop && my < listBottom) {
			int index = scroll + (int) ((my - listTop) / ROW_H);
			if (index >= 0 && index < rows.size()) {
				Row r = rows.get(index);
				if (r.kind != CalcResult.Kind.ERROR) {
					this.minecraft.keyboardHandler.setClipboard(r.copy);
					showToast("Copied " + CalcRunner.abbreviate(r.copy, 60));
					return true;
				}
			}
		}
		return false;
	}

	@Override
	public boolean mouseScrolled(double x, double y, double scrollX, double scrollY) {
		int max = Math.max(0, rows.size() - visibleRows());
		scroll = Math.max(0, Math.min(max, scroll - (int) Math.signum(scrollY) * 2));
		return true;
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g, int mouseX, int mouseY, float partialTick) {
		int cx = this.width / 2;
		g.fill(listLeft - 8, 8, listRight + 8, this.height - 6, 0xD0101010);
		g.centeredText(this.font, "Calculator", cx, 14, 0xFFFFCC33);
		g.text(this.font, "Decimals", listLeft, 85, 0xFFAAAAAA);
		g.text(this.font, "Start guess", listLeft + 178, 85, 0xFFAAAAAA);
		super.extractRenderState(g, mouseX, mouseY, partialTick);

		g.fill(listLeft, listTop - 2, listRight, listBottom, 0x60000000);
		g.enableScissor(listLeft, listTop, listRight, listBottom);
		if (busy) {
			g.text(this.font, "Calculating...", listLeft + 4, listTop + 2, 0xFFFFCC33);
		} else if (rows.isEmpty()) {
			g.text(this.font, "Type an expression or an equation, e.g.  10*2^5   125-x=50   x+y=15 ; x-y=5   sigma(i^2,i,1,100)", listLeft + 4, listTop + 2, 0xFF777777);
		}
		int shown = visibleRows();
		int maxWidth = listRight - listLeft - 12;
		for (int i = 0; i < shown && scroll + i < rows.size(); i++) {
			Row r = rows.get(scroll + i);
			int y = listTop + i * ROW_H;
			boolean hover = mouseX >= listLeft && mouseX < listRight && mouseY >= y && mouseY < y + ROW_H;
			if (hover && r.kind != CalcResult.Kind.ERROR) {
				g.fill(listLeft, y, listRight, y + ROW_H, 0x40FFFFFF);
			}
			String prefix = r.label.isEmpty() ? "" : r.label + " = ";
			String text = prefix + r.display;
			while (this.font.width(text) > maxWidth && text.length() > 8) {
				text = text.substring(0, text.length() - 4) + "...";
			}
			g.text(this.font, text, listLeft + 4, y + 2, rowColor(r));
		}
		g.disableScissor();
		if (rows.size() > shown) {
			int barH = Math.max(12, (listBottom - listTop) * shown / rows.size());
			int barY = listTop + (listBottom - listTop - barH) * scroll / Math.max(1, rows.size() - shown);
			g.fill(listRight - 3, barY, listRight, barY + barH, 0xC0AAAAAA);
		}
		boolean toastOn = System.currentTimeMillis() < toastUntil;
		g.centeredText(this.font, toastOn ? toast : "Enter = calculate   Click an answer = copy   Up/Down = history   ';' = new line", cx, this.height - 20,
			toastOn ? 0xFF7CFC7C : 0xFF777777);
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

package khoa.additional.feature;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

import khoa.additional.calc.CalcOptions;
import khoa.additional.calc.CalcResult;
import khoa.additional.calc.Calculator;

/** Runs the engine off the game thread and prints the answer in chat (every result is a click-to-copy line). */
public final class CalcRunner {
	public static final Logger LOGGER = LoggerFactory.getLogger("khoaadditionaltools");
	private static final ExecutorService POOL = Executors.newFixedThreadPool(2, r -> {
		Thread t = new Thread(r, "khoa-calculator");
		t.setDaemon(true);
		return t;
	});

	/** Dev self test only: receives the lines instead of the chat. */
	public static volatile Consumer<List<Component>> testSink;

	private CalcRunner() {
	}

	/** Computes {@code input} in the background; {@code done} runs on the client thread. */
	public static void compute(String input, CalcOptions options, Consumer<CalcResult> done) {
		POOL.execute(() -> {
			CalcResult result;
			try {
				result = Calculator.evaluate(input, options);
			} catch (Throwable t) { // the engine promises not to throw; this keeps the game safe if it ever does
				LOGGER.error("Calculator crashed on input {}", input, t);
				result = new CalcResult();
				result.lines.add(new CalcResult.Line(CalcResult.Kind.ERROR, "", "Internal error: " + t, ""));
			}
			CalcResult finalResult = result;
			Minecraft.getInstance().execute(() -> done.accept(finalResult));
		});
	}

	/** Command / GUI-less path: compute and print the lines in chat. */
	public static void runToChat(String input) {
		compute(input, CalcConfig.options(), result -> print(input, result));
	}

	public static void print(String input, CalcResult result) {
		Minecraft mc = Minecraft.getInstance();
		Consumer<List<Component>> sink = testSink;
		if (sink != null) {
			sink.accept(chatLines(input, result));
			return;
		}
		if (mc.player == null) {
			return;
		}
		for (Component line : chatLines(input, result)) {
			mc.player.sendSystemMessage(line);
		}
	}

	/** The chat lines for one answer: the input, then one line per result (click = copy), then "[copy all]" when there are several values. */
	public static List<Component> chatLines(String input, CalcResult result) {
		List<Component> out = new ArrayList<>();
		out.add(Component.literal("§8» §7" + abbreviate(input, 160)));
		List<String> all = new ArrayList<>();
		for (CalcResult.Line line : result.lines) {
			MutableComponent c = switch (line.kind) {
				case ERROR -> Component.literal("§c" + line.display);
				case INFO -> Component.literal("§7" + line.display);
				case SOLUTION -> Component.literal((line.label.isEmpty() ? "" : "§e" + line.label + " §7= ") + "§a" + line.display);
				case VALUE -> Component.literal((line.label.isEmpty() ? "§7= " : "§e" + line.label + " §7= ") + "§f" + line.display);
			};
			if (line.kind == CalcResult.Kind.SOLUTION || line.kind == CalcResult.Kind.VALUE) {
				String copy = line.copy.isEmpty() ? line.display : line.copy;
				c = c.withStyle(copyStyle(copy));
				all.add(line.label.isEmpty() ? copy : line.label + " = " + copy);
			}
			out.add(c);
		}
		if (all.size() >= 2) {
			out.add(Component.literal("§8[§bcopy all§8]").withStyle(copyStyle(String.join(", ", all))));
		}
		return out;
	}

	private static Style copyStyle(String text) {
		return Style.EMPTY
			.withClickEvent(new ClickEvent.CopyToClipboard(text))
			.withHoverEvent(new HoverEvent.ShowText(Component.literal("§7Click to copy\n§f" + abbreviate(text, 200))));
	}

	public static String abbreviate(String text, int max) {
		return text.length() <= max ? text : text.substring(0, max - 1) + "…";
	}
}

package khoa.additional;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;

import com.mojang.brigadier.CommandDispatcher;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

import khoa.additional.feature.CalcRunner;
import khoa.additional.feature.CalculatorFeature;
import khoa.additional.feature.CalculatorScreen;
import khoa.tools.client.config.KhoaCategories;
import khoa.tools.client.config.KhoaCheat;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.client.feature.KhoaFeatures;

/**
 * Dev only ({@code gradlew runClient -Paddontest}): checks that the addon registered its card in KhoaTools (card, category "Math", settings),
 * that /khoaadditionaltool and /khoatoolsclient calculator work and print click-to-copy answers, and that the screen opens and renders.
 * Log: run/config/khoaadditionaltools-test.log.
 */
public final class AddonSelfTest {
	private static final boolean AUTO = System.getProperty("khoaadditionaltools.test") != null;
	private static int ticks;
	private static int passes;
	private static int failures;
	private static Path log;
	private static final List<String> OUTPUT = new ArrayList<>();

	private AddonSelfTest() {
	}

	public static void init() {
		if (AUTO) {
			ClientTickEvents.END_CLIENT_TICK.register(AddonSelfTest::tick);
		}
	}

	private static void write(String line) {
		try {
			Files.writeString(log, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
	}

	private static void check(String name, boolean ok) {
		if (ok) {
			passes++;
		} else {
			failures++;
		}
		write((ok ? "PASS " : "FAIL ") + name);
	}

	private static String text(List<Component> lines) {
		StringBuilder sb = new StringBuilder();
		for (Component c : lines) {
			sb.append(c.getString()).append('\n');
		}
		return sb.toString();
	}

	private static void tick(Minecraft mc) {
		if (log == null) {
			log = FabricLoader.getInstance().getConfigDir().resolve("khoaadditionaltools-test.log");
			try {
				Files.deleteIfExists(log);
			} catch (IOException ignored) {
			}
		}
		if (mc.player == null || mc.level == null) {
			return;
		}
		ticks++;
		try {
			step(mc);
		} catch (RuntimeException e) {
			check("no exception at tick " + ticks + ": " + e, false);
			e.printStackTrace();
		}
	}

	private static void run(Minecraft mc, String command) {
		CommandDispatcher<FabricClientCommandSource> dispatcher = ClientCommands.getActiveDispatcher();
		if (dispatcher == null) {
			check("client command dispatcher is available", false);
			return;
		}
		FabricClientCommandSource source = (FabricClientCommandSource) mc.getConnection().getSuggestionsProvider();
		try {
			int result = dispatcher.execute(command, source);
			check("command runs: /" + command, result == 1);
		} catch (Exception e) {
			check("command runs: /" + command + " (" + e + ")", false);
		}
	}

	private static void step(Minecraft mc) {
		if (ticks == 60) {
			KhoaFeature f = KhoaFeatures.all().stream().filter(x -> x.id().equals("calculator")).findFirst().orElse(null);
			check("the Calculator feature is registered in KhoaTools", f instanceof CalculatorFeature);
			check("category Math exists", KhoaCategories.names().contains("Math"));
			check("calculator is in category Math", "Math".equals(KhoaCategories.categoryOf("calculator")));
			check("calculator is not a cheat feature", f != null && !KhoaCheat.isHidden(f));
			check("calculator has config rows", f != null && f.settings().size() >= 6);
			for (String id : new String[] { "heightlaser", "invprofile", "downloadchunk", "loaddownloadedchunk", "findleak", "fakeplayer", "seedcracker", "inventorytweak", "customitemtab" }) {
				KhoaFeature moved = KhoaFeatures.all().stream().filter(x -> x.id().equals(id)).findFirst().orElse(null);
				check("moved feature " + id + " is registered and has a category", moved != null && KhoaCategories.categoryOf(id) != null);
			}
			if (f != null) {
				for (var s : f.settings()) {
					check("config row has a label: " + s.key, !s.label.isEmpty());
				}
			}
			CalcRunner.testSink = lines -> OUTPUT.add(text(lines));
		}
		if (ticks == 70) {
			run(mc, "khoaadditionaltool calculator 10*2^5");
			run(mc, "khoaadditionaltool calculator 10*2**5");
			run(mc, "khoatoolsclient calculator 125-x=50");
			run(mc, "khoaadditionaltool calculator x+y = 15 ; {x-y = 5}");
			run(mc, "khoaadditionaltool calculator sigma(i^2, i, 1, 100)");
			run(mc, "khoaadditionaltool calculator 100! // 7");
			run(mc, "khoaadditionaltool calculator 2^100000000");
		}
		if (ticks == 160) {
			String all = String.join("|", OUTPUT).replaceAll("§.", "");
			write("INFO output: " + all.replace('\n', '/'));
			check("10*2^5 = 320", all.contains("320"));
			check("125-x=50 gives x = 75", all.contains("x = 75"));
			check("system gives x = 10 and y = 5", all.contains("x = 10") && all.contains("y = 5"));
			check("sigma(i^2) = 338350", all.contains("338350"));
			check("huge power is refused (not computed)", all.toLowerCase().contains("limit") || all.toLowerCase().contains("digits"));
			check("answers came out in chat lines (6+ blocks)", OUTPUT.size() >= 6);
			CalcRunner.testSink = null;
			mc.gui.setScreen(new CalculatorScreen());
		}
		if (ticks == 170) {
			check("the Calculator screen is open", mc.gui.screen() instanceof CalculatorScreen);
		}
		if (ticks == 175) {
			boolean mixinOk;
			try {
				// loading the class runs the transformer, so a broken LocatorBarMixin (bad lambda name / descriptor) fails here
				Class.forName("net.minecraft.client.gui.contextualbar.LocatorBar", true, AddonSelfTest.class.getClassLoader());
				mixinOk = true;
			} catch (Throwable t) {
				write("INFO LocatorBar load failed: " + t);
				mixinOk = false;
			}
			check("LocatorBar loads with the Better Locator Bar mixin applied", mixinOk);
			check("Better Locator Bar card is registered", KhoaFeatures.all().stream().anyMatch(x -> x.id().equals("betterlocator")));
		}
		if (ticks == 180) {
			mc.gui.setScreen(null);
			write("RESULT passes=" + passes + " failures=" + failures);
			mc.stop();
		}
	}
}

package khoa.additional.tpsmeter;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.commands.CommandBuildContext;

import khoa.tools.KhoaTools;
import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.setting.Setting;

/**
 * TPS Meter. The server sends the world game time to every client once per 20 server ticks (ClientboundSetTimePacket). The game time
 * difference between two of those packets divided by the real seconds between their arrival is the server TPS. The packets are
 * timestamped by {@link khoa.additional.mixin.TpsTimePacketMixin} the moment they arrive on the network thread, so ping cancels out.
 */
public final class TpsMeterFeature implements KhoaFeature {
	private static final String ID = "tpsmeter";
	/** A packet older than this means the server stopped sending them (or the connection is stuck). */
	private static final long STALE_NANOS = 3_500_000_000L;

	private record Sample(long nanos, long gameTime) {
	}

	private static final ArrayDeque<Sample> SAMPLES = new ArrayDeque<>();
	private static boolean on;

	/** Called from the packet mixin (network thread) for every time packet. */
	public static void onTimePacket(long gameTime) {
		long now = System.nanoTime();
		synchronized (SAMPLES) {
			Sample last = SAMPLES.peekLast();
			if (last != null && gameTime < last.gameTime()) {
				SAMPLES.clear(); // other world / the time was set back: start over
			}
			SAMPLES.addLast(new Sample(now, gameTime));
			while (SAMPLES.size() > 62) {
				SAMPLES.removeFirst();
			}
		}
	}

	/** TPS over the last {@code seconds}, or NaN when there are not two packets yet. 0 when the game time stands still. */
	private static double tps(int seconds) {
		synchronized (SAMPLES) {
			Sample newest = SAMPLES.peekLast();
			if (newest == null || SAMPLES.size() < 2) {
				return Double.NaN;
			}
			if (System.nanoTime() - newest.nanos() > STALE_NANOS) {
				return Double.NaN;
			}
			Sample oldest = newest;
			for (Sample s : SAMPLES) {
				if (newest.nanos() - s.nanos() <= seconds * 1_000_000_000L) {
					oldest = s;
					break;
				}
			}
			if (oldest == newest) {
				return Double.NaN;
			}
			double secs = (newest.nanos() - oldest.nanos()) / 1.0e9;
			return (newest.gameTime() - oldest.gameTime()) / secs;
		}
	}

	private static double instant() {
		synchronized (SAMPLES) {
			if (SAMPLES.size() < 2) {
				return Double.NaN;
			}
			Sample[] a = SAMPLES.toArray(new Sample[0]);
			Sample p = a[a.length - 2];
			Sample q = a[a.length - 1];
			return (q.gameTime() - p.gameTime()) / ((q.nanos() - p.nanos()) / 1.0e9);
		}
	}

	private static int window() {
		return Math.max(2, Math.min(60, KhoaConfig.getInt(ID, "window", 10)));
	}

	private static String fmt(double v) {
		return Double.isNaN(v) ? "-" : String.format(Locale.ROOT, "%.1f", Math.min(v, 20.0));
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "TPS Meter";
	}

	@Override
	public String description() {
		return "Shows the server TPS on screen (top left). It reads the game time the server sends every second and compares it with real time, "
			+ "so you need no contraption. Needs a few seconds after joining. Turn the HUD on or off with this card or /khoatoolsclient tpsmeter; "
			+ "/khoatoolsclient tpsmeter now prints the numbers in chat.";
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.slider("window", "Average over (seconds)", "The big number is the average over this many seconds (more = steadier, slower to react).", 2, 60,
				TpsMeterFeature::window, v -> KhoaConfig.put(ID, "window", v)),
			Setting.action("print", "Print in chat", "Print the current TPS numbers in chat.", "Print", () -> print(Minecraft.getInstance())));
	}

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		root.then(ClientCommands.literal(ID)
			.executes(ctx -> {
				activate(ctx.getSource().getClient());
				return 1;
			})
			.then(ClientCommands.literal("now").executes(ctx -> {
				print(ctx.getSource().getClient());
				return 1;
			})));
	}

	@Override
	public boolean isActive() {
		return on;
	}

	@Override
	public void activate(Minecraft mc) {
		on = !on;
		KhoaFeature.say(mc, "TPS Meter: " + (on ? "on" : "off"));
	}

	private static void print(Minecraft mc) {
		double avg = tps(window());
		KhoaFeature.say(mc, "TPS " + fmt(avg) + " (last " + window() + " s), now " + fmt(instant()) + ", last 5 s " + fmt(tps(5))
			+ (Double.isNaN(avg) ? " - no data yet (wait a few seconds; singleplayer pause and servers that hide the time packet give none)" : "")
			+ (avg == 0 ? " - game time is standing still (tick frozen?)" : ""));
	}

	@Override
	public void onInit() {
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			synchronized (SAMPLES) {
				SAMPLES.clear();
			}
		});
		HudElementRegistry.addLast(KhoaTools.id("tpsmeter"), TpsMeterFeature::renderHud);
	}

	private static void renderHud(GuiGraphicsExtractor g, net.minecraft.client.DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		if (!on || mc.player == null) {
			return;
		}
		double avg = tps(window());
		int color = Double.isNaN(avg) ? 0xFFAAAAAA : avg >= 19 ? 0xFF55FF77 : avg >= 15 ? 0xFFFFCC33 : 0xFFFF5555;
		String text = "TPS " + fmt(avg) + "  (now " + fmt(instant()) + ", " + window() + "s avg)";
		g.text(mc.font, text, 4, 4, color, true);
	}
}

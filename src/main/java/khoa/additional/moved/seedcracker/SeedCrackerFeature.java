package khoa.additional.moved.seedcracker;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;

import khoa.api.util.ServerKey;
import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.additional.mixin.BiomeManagerAccessor;
import khoa.additional.moved.seedcracker.scx.StructureDetector;
import khoa.tools.setting.Setting;

/**
 * Seed Cracker: keeps the structure starts of each server, cracks the world seed on background threads (pause / resume), and tells you
 * the seed in chat. Data and the search position are saved per server and loaded again when you join it.
 */
public final class SeedCrackerFeature implements KhoaFeature {
	private static final String ID = "seedcracker";
	private static final List<String> VERSION_OPTIONS = new ArrayList<>();

	static {
		VERSION_OPTIONS.add("Auto (try all that fit)");
		for (VersionProfile v : VersionProfile.values()) {
			VERSION_OPTIONS.add(v.label + (v.verified ? "" : " (unverified)"));
		}
	}

	static final SeedCrackerEngine ENGINE = new SeedCrackerEngine();
	private static String serverId;
	private static String serverName = "";
	private static volatile boolean dirty;
	private static boolean enoughNotified;
	private static boolean hashedChecked;
	private static boolean wasRunningOnLeave;
	private static boolean clearArmed;
	private static int saveTimer;
	private static SeedCrackerEngine.State lastState = SeedCrackerEngine.State.IDLE;

	public static SeedCrackerEngine engine() {
		return ENGINE;
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Seed Cracker";
	}

	@Override
	public String description() {
		return "Collects structure positions of the server you are on, then finds the world seed on background threads. "
			+ "Everything is saved per server and loaded again when you rejoin. Pause keeps the exact position of the search.";
	}

	@Override
	public boolean isActive() {
		return ENGINE.state() == SeedCrackerEngine.State.RUNNING;
	}

	@Override
	public void activate(Minecraft mc) {
		toggleCrack(mc);
	}

	// ---- settings -----------------------------------------------------------------------------------------------------

	private static int maxThreads() {
		return Math.max(1, Runtime.getRuntime().availableProcessors());
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.action("crack", "Crack seed", "Starts the search with the data of this server, pauses it, or continues from where it stopped. It never blocks the game.",
				() -> switch (ENGINE.state()) {
					case RUNNING -> "Pause";
					case PAUSED -> "Resume";
					default -> "Crack seed";
				}, () -> toggleCrack(Minecraft.getInstance())),
			Setting.action("clear", "Clear data", "Forgets every structure, the search position and the result of THIS server. Click twice.",
				() -> clearArmed ? "Click again to clear" : "Clear data", () -> {
					if (clearArmed) {
						clearArmed = false;
						ENGINE.clear();
						enoughNotified = false;
						dirty = true;
						KhoaFeature.say(Minecraft.getInstance(), "Seed Cracker: data of this server cleared.");
					} else {
						clearArmed = true;
					}
				}),
			Setting.action("status", "Status", "What the cracker is doing.", () -> line("status"), () -> {
			}),
			Setting.bool("autoDetect", "Detect structures automatically", "Looks at the blocks of every chunk the server sent and saves the start of each desert temple, jungle temple, igloo, swamp hut, "
				+ "pillager outpost, ocean monument, shipwreck, end city and trial chambers it recognises (anywhere inside your render distance). Servers never send structure data, so this is the only way. "
				+ "A structure is recognised only when all its chunks are loaded; trial chambers only by their entrance room, and the end city rule is the one of 1.19 and newer.",
				() -> KhoaConfig.getBool(ID, "autoDetect", true), v -> {
					KhoaConfig.put(ID, "autoDetect", v);
					StructureDetector.setEnabled(v);
					if (v) {
						StructureDetector.rescanLoaded(Minecraft.getInstance());
					}
				}),
			Setting.action("rescan", "Look at loaded chunks again", "Checks every chunk you have loaded for structures again.", "Rescan",
				() -> StructureDetector.rescanLoaded(Minecraft.getInstance())),
			Setting.action("detector", "Detector", "Chunks checked so far and chunks still waiting.", () -> StructureDetector.enabled()
				? StructureDetector.checked() + " checked, " + StructureDetector.queued() + " waiting" : "off", () -> {
				}),
			Setting.action("data", "Data", "Structures saved for this server and how many bits of the 48-bit structure seed they give.", () -> line("data"), () -> {
			}),
			Setting.action("progress", "Progress", "How much of the search is done.", () -> line("progress"), () -> {
			}),
			Setting.action("eta", "Time left (estimate)", "Worst case, when the whole search space has to be searched. It stops earlier at the first match.", () -> line("eta"), () -> {
			}),
			Setting.action("remaining", "Seeds left (estimate)", "How many structure seeds still fit the saved data. Data of one kind only (e.g. villages) leaves millions; every different kind cuts it down.", () -> line("remaining"), () -> {
			}),
			Setting.action("matches", "Matches", "Structure seeds found that fit every saved structure.", () -> line("matches"), () -> {
			}),
			Setting.action("needed", "Structures still needed", "How many more structures make the answer certain. Different KINDS count most (village + temple + portal + shipwreck + monument...).", () -> line("needed"), () -> {
			}),
			Setting.action("result", "World seed", "Click to copy the world seed to the clipboard.", () -> line("result"), () -> copyResult(Minecraft.getInstance())),
			Setting.dropdown("version", "Server version", "Game version the server's world was generated with. Auto tries every version that fits the data, newest first. "
				+ "Versions marked unverified were written from memory, not read from the game files.",
				VERSION_OPTIONS, () -> ENGINE.forcedVersion() == null ? 0 : ENGINE.forcedVersion().ordinal() + 1, v -> {
					ENGINE.setForcedVersion(v == 0 ? null : VersionProfile.values()[v - 1]);
					dirty = true;
				}),
			Setting.bool("notifyEnough", "Tell me when there is enough data", "Chat message once the saved structures are enough for a certain answer.",
				() -> KhoaConfig.getBool(ID, "notifyEnough", true), v -> KhoaConfig.put(ID, "notifyEnough", v)),
			Setting.bool("autoCrack", "Crack automatically when there is enough data", "Starts the search by itself as soon as the data is enough.",
				() -> KhoaConfig.getBool(ID, "autoCrack", false), v -> KhoaConfig.put(ID, "autoCrack", v)),
			Setting.bool("autoResume", "Continue the search when I rejoin", "If the search was running when you left a server, it continues when you come back.",
				() -> KhoaConfig.getBool(ID, "autoResume", true), v -> KhoaConfig.put(ID, "autoResume", v)),
			Setting.bool("stopAtFirst", "Stop at the first match", "On: stops as soon as a structure seed fits and the data is enough. Off: searches everything and lists every match.",
				() -> KhoaConfig.getBool(ID, "stopAtFirst", true), v -> {
					KhoaConfig.put(ID, "stopAtFirst", v);
					ENGINE.setStopAtFirst(v);
				}),
			Setting.slider("threads", "Search threads", "How many CPU threads the search may use (1 - " + maxThreads() + "). Takes effect the next time the search starts.", 1, maxThreads(),
				() -> KhoaConfig.getInt(ID, "threads", Math.max(1, maxThreads() / 2)), v -> {
					KhoaConfig.put(ID, "threads", v);
					ENGINE.setThreads(v);
				}));
	}

	// ---- status text ----------------------------------------------------------------------------------------------------

	private static String line(String which) {
		SeedCrackerEngine e = ENGINE;
		double bits = e.bits();
		switch (which) {
			case "status":
				String v = e.currentVersion() != null ? " (version " + e.currentVersion().label + ", " + (e.profileIndex() + 1) + "/" + e.profileCount() + ")" : "";
				return switch (e.state()) {
					case RUNNING -> "Searching" + v;
					case PAUSED -> "Paused";
					case DONE -> e.structureSeeds().isEmpty() ? "Finished, no match" : "Finished";
					default -> e.observations().isEmpty() ? "No data yet" : "Ready";
				};
			case "data":
				return e.observations().size() + " structures, " + String.format(Locale.ROOT, "%.1f", bits) + " / 48 bits"
					+ (e.hashedKnown() ? ", hashed seed " + "ok" : ", no hashed seed");
			case "progress": {
				double p = e.progress();
				return p < 0 ? "-" : String.format(Locale.ROOT, "%.2f%%", p * 100) + (e.rate() > 0 ? " (" + rate(e.rate()) + ")" : "");
			}
			case "eta": {
				double s = e.etaSeconds();
				if (e.state() == SeedCrackerEngine.State.RUNNING) {
					return s < 0 ? "calculating..." : duration(s);
				}
				double est = e.estimateSeconds();
				return e.observations().isEmpty() || est <= 0 ? "-" : "about " + duration(est) + " (before starting)";
			}
			case "remaining":
				return e.observations().isEmpty() ? "2^48 = 281 474 976 710 656"
					: "about " + big(e.ambiguity()) + (e.hashedKnown() ? " (the hashed seed picks the real one)" : "");
			case "matches":
				return e.structureSeeds().size() + " structure seed(s)" + (e.worldSeeds().isEmpty() ? "" : ", " + e.worldSeeds().size() + " world seed(s)");
			case "needed": {
				if (e.liftableCount() == 0 && !e.observations().isEmpty()) {
					return "need at least one desert temple / igloo / swamp hut / jungle temple / outpost / village / shipwreck";
				}
				SeedCrackerEngine.Need need = e.moreNeeded();
				if (e.observations().isEmpty()) {
					return need.count() + "+ (mix different kinds)";
				}
				return need.count() == 0 ? "enough" : need.count() + " more of DIFFERENT kinds, next: " + need.suggestion().label;
			}
			default:
				return e.worldSeeds().isEmpty() ? (e.structureSeeds().isEmpty() ? "-" : "structure seed " + e.structureSeeds().iterator().next())
					: Long.toString(e.worldSeeds().iterator().next());
		}
	}

	private static String duration(double s) {
		long t = (long) Math.ceil(s);
		long d = t / 86400;
		long h = t % 86400 / 3600;
		long m = t % 3600 / 60;
		long sec = t % 60;
		if (d > 0) {
			return d + "d " + h + "h " + m + "m";
		}
		if (h > 0) {
			return h + "h " + String.format("%02d", m) + "m " + String.format("%02d", sec) + "s";
		}
		if (m > 0) {
			return m + "m " + String.format("%02d", sec) + "s";
		}
		return sec + "s";
	}

	private static String rate(double perSecond) {
		return String.format(Locale.ROOT, "%.0f M seeds/s", perSecond / 1e6);
	}

	private static String big(double v) {
		if (v < 1e6) {
			return String.format(Locale.ROOT, "%,.0f", v).replace(',', ' ');
		}
		return String.format(Locale.ROOT, "%.3g", v);
	}

	// ---- actions ---------------------------------------------------------------------------------------------------------

	private static void toggleCrack(Minecraft mc) {
		switch (ENGINE.state()) {
			case RUNNING -> {
				ENGINE.pause();
				KhoaFeature.say(mc, "Seed Cracker: pausing, the position is saved.");
			}
			default -> {
				String error = ENGINE.start();
				if (error != null) {
					KhoaFeature.say(mc, "Seed Cracker: " + error);
				} else {
					KhoaFeature.say(mc, "Seed Cracker: searching in the background (" + (ENGINE.candidates().size()) + " version(s) to try). "
						+ "Estimated worst case " + duration(ENGINE.estimateSeconds()) + ".");
				}
			}
		}
		dirty = true;
	}

	private static void copyResult(Minecraft mc) {
		String text = line("result");
		if (!ENGINE.worldSeeds().isEmpty()) {
			text = Long.toString(ENGINE.worldSeeds().iterator().next());
		} else if (!ENGINE.structureSeeds().isEmpty()) {
			text = Long.toString(ENGINE.structureSeeds().iterator().next());
		} else {
			return;
		}
		mc.keyboardHandler.setClipboard(text);
	}

	/** Adds structure data (from a detector or a command). Tells the player the new total. Returns false when it was known or impossible. */
	public static boolean addObservation(StructureKind kind, int chunkX, int chunkZ) {
		Minecraft mc = Minecraft.getInstance();
		boolean added = ENGINE.add(new Observation(kind, chunkX, chunkZ));
		if (added) {
			dirty = true;
			KhoaFeature.say(mc, String.format(Locale.ROOT, "Seed Cracker: %s at chunk %d %d saved (%d structures, %.1f / 48 bits).", kind.label, chunkX, chunkZ,
				ENGINE.observations().size(), ENGINE.bits()));
		}
		return added;
	}

	private static void announceResult(Minecraft mc) {
		if (mc.player == null) {
			return;
		}
		if (!ENGINE.worldSeeds().isEmpty()) {
			for (long seed : ENGINE.worldSeeds()) {
				mc.player.sendSystemMessage(Component.literal("Seed Cracker: world seed ").withStyle(ChatFormatting.GREEN)
					.append(Component.literal("[" + seed + "]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA).withUnderlined(true)
						.withClickEvent(new ClickEvent.CopyToClipboard(Long.toString(seed)))))
					.append(Component.literal(" (click to copy" + (ENGINE.foundVersion() != null ? ", version " + ENGINE.foundVersion().label : "") + ")").withStyle(ChatFormatting.GRAY)));
			}
		} else if (!ENGINE.structureSeeds().isEmpty()) {
			for (long seed : ENGINE.structureSeeds()) {
				mc.player.sendSystemMessage(Component.literal("Seed Cracker: structure seed ").withStyle(ChatFormatting.YELLOW)
					.append(Component.literal("[" + seed + "]").withStyle(Style.EMPTY.withColor(ChatFormatting.AQUA).withUnderlined(true)
						.withClickEvent(new ClickEvent.CopyToClipboard(Long.toString(seed)))))
					.append(Component.literal(" - the server sent no hashed seed, so the upper 16 bits are unknown.").withStyle(ChatFormatting.GRAY)));
			}
		} else if (!ENGINE.note().isEmpty()) {
			mc.player.sendSystemMessage(Component.literal("Seed Cracker: " + ENGINE.note()).withStyle(ChatFormatting.RED));
		}
	}

	// ---- lifecycle ---------------------------------------------------------------------------------------------------------

	@Override
	public void onInit() {
		ENGINE.setOnChange(() -> dirty = true);
		ENGINE.setThreads(KhoaConfig.getInt(ID, "threads", Math.max(1, maxThreads() / 2)));
		ENGINE.setStopAtFirst(KhoaConfig.getBool(ID, "stopAtFirst", true));
		StructureDetector.setEnabled(KhoaConfig.getBool(ID, "autoDetect", true));
		StructureDetector.init();
		ClientPlayConnectionEvents.JOIN.register((handler, sender, mc) -> onJoin(mc));
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> onLeave(mc));
		ClientTickEvents.END_CLIENT_TICK.register(SeedCrackerFeature::tick);
	}

	private static void onJoin(Minecraft mc) {
		serverId = ServerKey.id(mc);
		serverName = ServerKey.display(mc);
		hashedChecked = false;
		SeedCrackerStore.Data d = SeedCrackerStore.load(serverId);
		if (d == null) {
			ENGINE.load(List.of(), false, 0, null, java.util.Set.of(), java.util.Set.of(), null, null);
			enoughNotified = false;
			return;
		}
		ENGINE.load(d.observations(), d.hashedKnown(), d.hashedSeed(), d.checkpoint(), d.structureSeeds(), d.worldSeeds(), d.forced(), d.found());
		enoughNotified = d.enoughNotified();
		if (!d.observations().isEmpty()) {
			mc.execute(() -> KhoaFeature.say(mc, String.format(Locale.ROOT, "Seed Cracker: loaded %d structures of this server (%.1f / 48 bits).", d.observations().size(), ENGINE.bits())));
		}
		if (d.wasRunning() && KhoaConfig.getBool(ID, "autoResume", true)) {
			ENGINE.start();
		}
	}

	private static void onLeave(Minecraft mc) {
		if (serverId == null) {
			return;
		}
		boolean running = ENGINE.state() == SeedCrackerEngine.State.RUNNING;
		ENGINE.stop();
		SeedCrackerStore.save(serverId, serverName, ENGINE, running, enoughNotified);
		serverId = null;
		ENGINE.load(List.of(), false, 0, null, java.util.Set.of(), java.util.Set.of(), null, null);
	}

	private static void tick(Minecraft mc) {
		if (serverId == null || mc.level == null || mc.player == null) {
			return;
		}
		if (!hashedChecked) {
			hashedChecked = true;
			ENGINE.setHashedSeed(((BiomeManagerAccessor) mc.level.getBiomeManager()).khoa$getBiomeZoomSeed());
		}
		if (!clearArmed || mc.gui.screen() == null) {
			clearArmed = clearArmed && mc.gui.screen() != null;
		}
		SeedCrackerEngine.State now = ENGINE.state();
		if (now != lastState) {
			if (now == SeedCrackerEngine.State.DONE) {
				announceResult(mc);
			} else if (now == SeedCrackerEngine.State.PAUSED && lastState == SeedCrackerEngine.State.RUNNING) {
				KhoaFeature.say(mc, "Seed Cracker: paused, position saved (" + line("progress") + ").");
			}
			lastState = now;
			dirty = true;
		}
		if (!enoughNotified && ENGINE.enough()) {
			enoughNotified = true;
			dirty = true;
			if (KhoaConfig.getBool(ID, "notifyEnough", true)) {
				mc.player.sendSystemMessage(Component.literal("Seed Cracker: enough data (" + String.format(Locale.ROOT, "%.1f", ENGINE.bits()) + " bits). Open its Config and press Crack seed.")
					.withStyle(ChatFormatting.GREEN));
			}
			if (KhoaConfig.getBool(ID, "autoCrack", false) && now != SeedCrackerEngine.State.RUNNING) {
				ENGINE.start();
			}
		}
		if (++saveTimer >= (now == SeedCrackerEngine.State.RUNNING ? 600 : 100) && dirty) {
			saveTimer = 0;
			dirty = false;
			SeedCrackerStore.save(serverId, serverName, ENGINE, now == SeedCrackerEngine.State.RUNNING, enoughNotified);
		}
	}

	// ---- commands ----------------------------------------------------------------------------------------------------------

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		var kindArg = ClientCommands.argument("kind", StringArgumentType.word()).suggests((c, b) -> {
			for (StructureKind k : StructureKind.values()) {
				b.suggest(k.id);
			}
			return b.buildFuture();
		});
		root.then(ClientCommands.literal(ID)
			.executes(ctx -> {
				report(ctx.getSource().getClient());
				return 1;
			})
			.then(ClientCommands.literal("crack").executes(ctx -> {
				if (ENGINE.state() != SeedCrackerEngine.State.RUNNING) {
					toggleCrack(ctx.getSource().getClient());
				}
				return 1;
			}))
			.then(ClientCommands.literal("pause").executes(ctx -> {
				if (ENGINE.state() == SeedCrackerEngine.State.RUNNING) {
					toggleCrack(ctx.getSource().getClient());
				}
				return 1;
			}))
			.then(ClientCommands.literal("clear").executes(ctx -> {
				ENGINE.clear();
				enoughNotified = false;
				dirty = true;
				KhoaFeature.say(ctx.getSource().getClient(), "Seed Cracker: data of this server cleared.");
				return 1;
			}))
			.then(ClientCommands.literal("list").executes(ctx -> {
				Minecraft mc = ctx.getSource().getClient();
				List<Observation> obs = ENGINE.observations();
				for (int i = 0; i < obs.size(); i++) {
					KhoaFeature.say(mc, "#" + i + " " + obs.get(i).kind().label + " chunk " + obs.get(i).chunkX() + " " + obs.get(i).chunkZ()
						+ " (" + StructureKind.dimensionName(obs.get(i).kind().dimension) + ")");
				}
				KhoaFeature.say(mc, obs.size() + " structures.");
				return 1;
			}))
			.then(ClientCommands.literal("remove").then(ClientCommands.argument("index", IntegerArgumentType.integer(0)).executes(ctx -> {
				boolean ok = ENGINE.remove(IntegerArgumentType.getInteger(ctx, "index"));
				dirty = true;
				KhoaFeature.say(ctx.getSource().getClient(), ok ? "Seed Cracker: removed. The search position was reset." : "Seed Cracker: no such number.");
				return 1;
			})))
			.then(ClientCommands.literal("add").then(kindArg
				.then(ClientCommands.argument("chunkX", IntegerArgumentType.integer()).then(ClientCommands.argument("chunkZ", IntegerArgumentType.integer()).executes(ctx -> {
					String id = StringArgumentType.getString(ctx, "kind");
					var kind = StructureKind.byId(id);
					Minecraft mc = ctx.getSource().getClient();
					if (kind.isEmpty()) {
						KhoaFeature.say(mc, "Seed Cracker: unknown structure '" + id + "'.");
					} else if (!addObservation(kind.get(), IntegerArgumentType.getInteger(ctx, "chunkX"), IntegerArgumentType.getInteger(ctx, "chunkZ"))) {
						KhoaFeature.say(mc, "Seed Cracker: not added (known already, or that chunk can never hold a start of this structure).");
					}
					return 1;
				}))))));
	}

	private static void report(Minecraft mc) {
		for (String key : new String[] {"status", "data", "progress", "eta", "remaining", "matches", "needed", "result"}) {
			KhoaFeature.say(mc, "Seed Cracker " + key + ": " + line(key));
		}
		announceResult(mc);
	}
}

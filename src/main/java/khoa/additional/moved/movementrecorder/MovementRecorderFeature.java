package khoa.additional.moved.movementrecorder;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.util.Mth;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.phys.Vec3;

import khoa.tools.KhoaTools;
import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.config.KhoaKeybinds;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.client.mixin.KeyMappingAccessor;
import khoa.tools.setting.Setting;

/**
 * Movement Recorder: records what YOU do (W A S D, jump, sneak, sprint, attack / use clicks, drop, swap hands, hotbar slot, inventory clicks and
 * the camera as OFFSETS from where you started), once per rendered frame, and replays it from wherever you stand. Pushes, knockback and the like are
 * not recorded; during a replay the first of them (or damage, a teleport, a menu) stops it.
 * Files: .minecraft/khoatools/movementrecorder/<name>.mrec (see {@link MovementRecording}).
 */
public final class MovementRecorderFeature implements KhoaFeature {
	static final String ID = "movementrecorder";

	enum Mode {
		IDLE, RECORDING, PLAYING
	}

	static volatile Mode mode = Mode.IDLE;
	private static boolean paused;
	private static long t0;
	private static long pausedAt;
	private static long pausedTotal;
	private static LocalPlayer owner;
	private static long dingAt;
	private static float dingPitch;

	// recording
	private static MovementRecording rec;
	private static double yawAcc;
	private static double pitchAcc;
	private static float lastYaw;
	private static float lastPitch;
	private static MovementRecording.Ev lastEmitted;
	private static MovementRecording.Ev lastFrame;
	private static boolean wasInventory;
	private static MovementRecording pendingSave;

	// playing
	private static String playName = "";
	private static MovementRecording play;
	private static List<MovementRecording.Ev> states;
	private static List<MovementRecording.Ev> others;
	private static int stateIdx;
	private static int otherIdx;
	private static float startYaw;
	private static float startPitch;
	private static int prevFlags;
	private static volatile String disturbance;
	private static Vec3 lastPos;
	private static float lastHealth;

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Movement Recorder";
	}

	@Override
	public String description() {
		return "Records what you do (W A S D, jump, sneak, sprint, clicks, hotbar slot, inventory clicks and the camera as offsets from where you start) at the frame rate, "
			+ "and plays it back from wherever you stand. Click the card or press the Record key to start / stop; stopping asks for a name (Save / Cancel). "
			+ "Play: /khoatoolsclient movementrecorder play <name> (use _ for spaces), or select <name> and press the Play key. A replay stops by itself if you are pushed, "
			+ "hurt, teleported or a menu opens. Files: .minecraft/khoatools/movementrecorder/. Not recorded: creative inventory clicks, anything the server does to you.";
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			KhoaKeybinds.setting(ID, "record_key", "Record key (start / stop)", "Starts a recording; press again to stop and name it. Not set by default.", () -> toggleRecord(Minecraft.getInstance())),
			KhoaKeybinds.setting(ID, "play_key", "Play key", "Plays the selected recording (/khoatoolsclient movementrecorder select <name>); pressing it during a replay stops it.", () -> playKey(Minecraft.getInstance())),
			KhoaKeybinds.setting(ID, "pause_key", "Pause key", "Pauses / resumes the running recording or replay. Not set by default.", () -> togglePause(Minecraft.getInstance())),
			Setting.action("selected", "Selected recording", "The recording the Play key plays. Click to list the recordings in chat; choose with /khoatoolsclient movementrecorder select <name>.",
				() -> selected().isEmpty() ? "none" : selected(), () -> list(Minecraft.getInstance())));
	}

	@Override
	public boolean isActive() {
		return mode != Mode.IDLE;
	}

	@Override
	public void activate(Minecraft mc) {
		toggleRecord(mc);
	}

	@Override
	public void onInit() {
		HudElementRegistry.addLast(KhoaTools.id("movementrecorder"), MovementRecorderFeature::renderHud);
	}

	static String selected() {
		return KhoaConfig.getString(ID, "selected", "");
	}

	// ------------------------------------------------------------------ commands

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		var name = ClientCommands.argument("name", StringArgumentType.word()).suggests((c, b) -> SharedSuggestionProvider.suggest(MovementStore.list(), b));
		var nameForSelect = ClientCommands.argument("name", StringArgumentType.word()).suggests((c, b) -> SharedSuggestionProvider.suggest(MovementStore.list(), b));
		root.then(ClientCommands.literal(ID)
			.executes(c -> run(() -> toggleRecord(c.getSource().getClient())))
			.then(ClientCommands.literal("record").executes(c -> run(() -> toggleRecord(c.getSource().getClient()))))
			.then(ClientCommands.literal("stop").executes(c -> run(() -> stop(c.getSource().getClient()))))
			.then(ClientCommands.literal("pause").executes(c -> run(() -> togglePause(c.getSource().getClient()))))
			.then(ClientCommands.literal("list").executes(c -> run(() -> list(c.getSource().getClient()))))
			.then(ClientCommands.literal("select").then(nameForSelect.executes(c -> run(() -> select(c.getSource().getClient(), StringArgumentType.getString(c, "name"))))))
			.then(ClientCommands.literal("play").executes(c -> run(() -> playKey(c.getSource().getClient())))
				.then(name.executes(c -> run(() -> startPlay(c.getSource().getClient(), StringArgumentType.getString(c, "name")))))));
	}

	private static int run(Runnable r) {
		r.run();
		return 1;
	}

	private static void say(Minecraft mc, String text) {
		if (mc.player != null) {
			mc.player.sendSystemMessage(Component.literal("Movement Recorder: " + text));
		}
	}

	private static void list(Minecraft mc) {
		List<String> names = MovementStore.list();
		say(mc, names.isEmpty() ? "no recordings yet." : "recordings: " + String.join(", ", names) + (selected().isEmpty() ? "" : "  (selected: " + selected() + ")"));
	}

	private static void select(Minecraft mc, String name) {
		java.nio.file.Path file = MovementStore.findFile(name);
		if (file == null) {
			say(mc, "no recording called \"" + name + "\".");
			return;
		}
		String real = file.getFileName().toString().replaceFirst("\\.mrec$", "");
		KhoaConfig.put(ID, "selected", real);
		say(mc, "selected " + real + ". Press the Play key (Config) or /khoatoolsclient movementrecorder play.");
	}

	private static void playKey(Minecraft mc) {
		if (mode == Mode.PLAYING) {
			stop(mc);
		} else if (selected().isEmpty()) {
			say(mc, "nothing selected: /khoatoolsclient movementrecorder select <name>.");
		} else {
			startPlay(mc, selected());
		}
	}

	// ------------------------------------------------------------------ state changes

	private static long now() {
		return (System.nanoTime() - t0 - pausedTotal) / 1_000_000L;
	}

	private static void ding(Minecraft mc, float pitch) {
		mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, pitch));
	}

	static void toggleRecord(Minecraft mc) {
		if (mc.player == null || mc.level == null) {
			return;
		}
		if (mode == Mode.PLAYING) {
			say(mc, "a replay is running: stop it first (the Play key or /khoatoolsclient movementrecorder stop).");
			return;
		}
		if (mode == Mode.RECORDING) {
			stop(mc);
			return;
		}
		owner = mc.player;
		rec = new MovementRecording();
		lastYaw = mc.player.getYRot();
		lastPitch = mc.player.getXRot();
		yawAcc = 0;
		pitchAcc = 0;
		lastEmitted = null;
		lastFrame = null;
		wasInventory = mc.gui.screen() instanceof InventoryScreen;
		paused = false;
		pausedTotal = 0;
		t0 = System.nanoTime();
		mode = Mode.RECORDING;
		ding(mc, 2.0F); // high ding = start
		say(mc, "recording started. Press the key again (or /khoatoolsclient movementrecorder stop) to finish.");
	}

	static void stop(Minecraft mc) {
		if (mode == Mode.RECORDING) {
			if (paused) {
				togglePause(mc);
			}
			if (mc.player != null) {
				sampleRecord(mc);
			}
			flushHold();
			long end = now();
			rec.durationMs = end;
			if (lastEmitted == null || lastEmitted.t() < end) {
				MovementRecording.Ev last = lastFrame != null ? lastFrame : lastEmitted;
				if (last != null) {
					rec.events.add(new MovementRecording.Ev(end, MovementRecording.STATE, last.a(), last.b(), last.c(), last.d()));
				}
			}
			mode = Mode.IDLE;
			ding(mc, 1.0F); // low double ding = stop
			dingAt = System.nanoTime() + 160_000_000L;
			dingPitch = 1.0F;
			pendingSave = rec;
			rec = null;
			say(mc, "recording stopped (" + MovementRecording.formatTime(end) + ").");
		} else if (mode == Mode.PLAYING) {
			endPlay(mc, "stopped.", false);
		}
	}

	static void togglePause(Minecraft mc) {
		if (mode == Mode.IDLE) {
			return;
		}
		if (!paused) {
			if (mode == Mode.PLAYING) {
				releaseKeys(mc);
			} else if (mc.player != null) {
				sampleRecord(mc);
				flushHold();
				rec.events.add(new MovementRecording.Ev(now(), MovementRecording.STATE, 0, mc.player.getInventory().getSelectedSlot(),
					(int) Math.round(yawAcc * 100), (int) Math.round(pitchAcc * 100)));
				lastEmitted = rec.events.get(rec.events.size() - 1);
				lastFrame = lastEmitted;
			}
			paused = true;
			pausedAt = System.nanoTime();
			say(mc, "paused.");
		} else {
			paused = false;
			pausedTotal += System.nanoTime() - pausedAt;
			if (mc.player != null) {
				if (mode == Mode.RECORDING) {
					lastYaw = mc.player.getYRot(); // turning while paused is not part of the recording
					lastPitch = mc.player.getXRot();
				} else {
					startYaw = mc.player.getYRot() - (float) interp(true); // carry on from where the camera is now
					startPitch = mc.player.getXRot() - (float) interp(false);
				}
			}
			say(mc, "resumed.");
		}
	}

	// ------------------------------------------------------------------ recording

	private static int flags(Minecraft mc) {
		var o = mc.options;
		int f = 0;
		if (mc.gui.screen() == null) {
			f |= o.keyUp.isDown() ? MovementRecording.W : 0;
			f |= o.keyLeft.isDown() ? MovementRecording.A : 0;
			f |= o.keyDown.isDown() ? MovementRecording.S : 0;
			f |= o.keyRight.isDown() ? MovementRecording.D : 0;
			f |= o.keyJump.isDown() ? MovementRecording.JUMP : 0;
			f |= o.keyShift.isDown() ? MovementRecording.SNEAK : 0;
			f |= o.keySprint.isDown() ? MovementRecording.SPRINT : 0;
			f |= o.keyAttack.isDown() ? MovementRecording.ATTACK : 0;
			f |= o.keyUse.isDown() ? MovementRecording.USE : 0;
			f |= o.keyDrop.isDown() ? MovementRecording.DROP : 0;
			f |= o.keySwapOffhand.isDown() ? MovementRecording.SWAP : 0;
		}
		return f;
	}

	private static boolean sameState(MovementRecording.Ev x, MovementRecording.Ev y) {
		return x.a() == y.a() && x.b() == y.b() && x.c() == y.c() && x.d() == y.d();
	}

	/** Writes the last frame's state if it was skipped as "unchanged", so a later change is not stretched over the idle time before it. */
	private static void flushHold() {
		if (lastFrame != null && lastFrame != lastEmitted && lastEmitted != null && lastFrame.t() > lastEmitted.t()) {
			rec.events.add(lastFrame);
			lastEmitted = lastFrame;
		}
	}

	private static void sampleRecord(Minecraft mc) {
		LocalPlayer p = mc.player;
		long t = now();
		float y = p.getYRot();
		float pi = p.getXRot();
		yawAcc += Mth.wrapDegrees(y - lastYaw);
		pitchAcc += pi - lastPitch;
		lastYaw = y;
		lastPitch = pi;
		boolean inv = mc.gui.screen() instanceof InventoryScreen;
		if (inv != wasInventory) {
			wasInventory = inv;
			flushHold();
			rec.events.add(new MovementRecording.Ev(t, inv ? MovementRecording.OPEN_INVENTORY : MovementRecording.CLOSE_SCREEN, 0, 0, 0, 0));
		}
		MovementRecording.Ev cur = new MovementRecording.Ev(t, MovementRecording.STATE, flags(mc), p.getInventory().getSelectedSlot(),
			(int) Math.round(yawAcc * 100), (int) Math.round(pitchAcc * 100));
		if (lastEmitted == null || !sameState(cur, lastEmitted)) {
			flushHold();
			rec.events.add(cur);
			lastEmitted = cur;
		}
		lastFrame = cur;
	}

	/** Called by the container mixin on every container click. */
	public static void onContainerClick(int containerId, int slot, int button, ContainerInput input) {
		Minecraft mc = Minecraft.getInstance();
		if (mode != Mode.RECORDING || paused || mc.player == null || containerId != mc.player.inventoryMenu.containerId) {
			return;
		}
		flushHold();
		rec.events.add(new MovementRecording.Ev(now(), MovementRecording.CLICK, slot, button & 0xFF, input.ordinal(), 0));
	}

	// ------------------------------------------------------------------ playing

	static void startPlay(Minecraft mc, String name) {
		if (mc.player == null || mc.level == null) {
			return;
		}
		if (mode == Mode.RECORDING) {
			say(mc, "a recording is running: stop it first.");
			return;
		}
		if (mode == Mode.PLAYING) {
			say(mc, "already playing " + playName + ".");
			return;
		}
		MovementRecording r;
		try {
			r = MovementStore.load(name);
		} catch (IOException e) {
			say(mc, "cannot play \"" + name + "\": " + e.getMessage());
			return;
		}
		states = new ArrayList<>();
		others = new ArrayList<>();
		for (MovementRecording.Ev e : r.events) {
			(e.type() == MovementRecording.STATE ? states : others).add(e);
		}
		if (states.isEmpty()) {
			say(mc, "\"" + name + "\" is empty.");
			return;
		}
		play = r;
		playName = name;
		stateIdx = 0;
		otherIdx = 0;
		prevFlags = 0;
		startYaw = mc.player.getYRot();
		startPitch = mc.player.getXRot();
		owner = mc.player;
		lastPos = mc.player.position();
		lastHealth = mc.player.getHealth();
		disturbance = null;
		paused = false;
		pausedTotal = 0;
		t0 = System.nanoTime();
		mode = Mode.PLAYING;
		ding(mc, 1.5F);
		say(mc, "playing " + name + " (" + MovementRecording.formatTime(r.durationMs) + ").");
	}

	private static double interp(boolean yaw) {
		MovementRecording.Ev a = states.get(stateIdx);
		MovementRecording.Ev b = stateIdx + 1 < states.size() ? states.get(stateIdx + 1) : a;
		long t = paused ? (pausedAt - t0 - pausedTotal) / 1_000_000L : now();
		double f = b.t() > a.t() ? Mth.clamp((t - a.t()) / (double) (b.t() - a.t()), 0.0, 1.0) : 0.0;
		return (yaw ? a.c() + (b.c() - a.c()) * f : a.d() + (b.d() - a.d()) * f) / 100.0;
	}

	private static void click(KeyMapping key) {
		KeyMappingAccessor acc = (KeyMappingAccessor) key;
		acc.khoa$setClickCount(acc.khoa$getClickCount() + 1);
	}

	private static void applyKeys(Minecraft mc, int flags) {
		var o = mc.options;
		o.keyUp.setDown((flags & MovementRecording.W) != 0);
		o.keyLeft.setDown((flags & MovementRecording.A) != 0);
		o.keyDown.setDown((flags & MovementRecording.S) != 0);
		o.keyRight.setDown((flags & MovementRecording.D) != 0);
		o.keyJump.setDown((flags & MovementRecording.JUMP) != 0);
		o.keyShift.setDown((flags & MovementRecording.SNEAK) != 0);
		o.keySprint.setDown((flags & MovementRecording.SPRINT) != 0);
		int rising = flags & ~prevFlags;
		if ((rising & MovementRecording.ATTACK) != 0) {
			click(o.keyAttack);
		}
		if ((rising & MovementRecording.USE) != 0) {
			click(o.keyUse);
		}
		if ((rising & MovementRecording.DROP) != 0) {
			click(o.keyDrop);
		}
		if ((rising & MovementRecording.SWAP) != 0) {
			click(o.keySwapOffhand);
		}
		o.keyAttack.setDown((flags & MovementRecording.ATTACK) != 0);
		o.keyUse.setDown((flags & MovementRecording.USE) != 0);
		o.keyDrop.setDown((flags & MovementRecording.DROP) != 0);
		o.keySwapOffhand.setDown((flags & MovementRecording.SWAP) != 0);
		prevFlags = flags;
	}

	private static void releaseKeys(Minecraft mc) {
		applyKeys(mc, 0);
	}

	private static void endPlay(Minecraft mc, String why, boolean finished) {
		releaseKeys(mc);
		mode = Mode.IDLE;
		paused = false;
		ding(mc, finished ? 1.2F : 0.7F);
		say(mc, (finished ? "finished " : "stopped ") + playName + (finished ? "." : ": " + why));
		play = null;
	}

	/** Server push / knockback / velocity packet on the local player (from the Entity mixin). */
	public static void disturb(String why) {
		if (mode == Mode.PLAYING && !paused && disturbance == null) {
			disturbance = why;
		}
	}

	private static void samplePlay(Minecraft mc) {
		LocalPlayer p = mc.player;
		String why = disturbance;
		if (why == null && p.isDeadOrDying()) {
			why = "you died";
		}
		if (why == null && (p.hurtTime > 0 || p.getHealth() < lastHealth)) {
			why = "you were hurt";
		}
		if (why == null && p.position().distanceToSqr(lastPos) > 16.0) {
			why = "you were teleported";
		}
		if (why == null && mc.gui.screen() != null && !(mc.gui.screen() instanceof InventoryScreen)) {
			why = "a menu opened";
		}
		lastPos = p.position();
		lastHealth = p.getHealth();
		if (why != null) {
			endPlay(mc, why + " (at " + MovementRecording.formatTime(now()) + ").", false);
			return;
		}
		long t = now();
		while (stateIdx + 1 < states.size() && states.get(stateIdx + 1).t() <= t) {
			stateIdx++;
		}
		while (otherIdx < others.size() && others.get(otherIdx).t() <= t) {
			runEvent(mc, others.get(otherIdx++));
		}
		MovementRecording.Ev a = states.get(stateIdx);
		if (mc.gui.screen() == null) {
			applyKeys(mc, a.a());
		}
		if (p.getInventory().getSelectedSlot() != a.b() && a.b() >= 0 && a.b() < 9) {
			p.getInventory().setSelectedSlot(a.b());
		}
		float yaw = startYaw + (float) interp(true);
		float pitch = Mth.clamp(startPitch + (float) interp(false), -90F, 90F);
		p.setYRot(yaw);
		p.yRotO = yaw;
		p.setXRot(pitch);
		p.xRotO = pitch;
		p.setYHeadRot(yaw);
		if (t >= play.durationMs) {
			endPlay(mc, "", true);
		}
	}

	private static void runEvent(Minecraft mc, MovementRecording.Ev e) {
		LocalPlayer p = mc.player;
		switch (e.type()) {
			case MovementRecording.OPEN_INVENTORY -> {
				if (mc.gui.screen() == null) {
					releaseKeys(mc);
					mc.gui.setScreen(new InventoryScreen(p));
				}
			}
			case MovementRecording.CLOSE_SCREEN -> {
				if (mc.gui.screen() instanceof InventoryScreen) {
					p.closeContainer();
				}
			}
			case MovementRecording.CLICK -> {
				ContainerInput[] all = ContainerInput.values();
				if (mc.gui.screen() instanceof InventoryScreen && e.c() >= 0 && e.c() < all.length && mc.gameMode != null) {
					mc.gameMode.handleContainerInput(p.inventoryMenu.containerId, e.a(), e.b(), all[e.c()], p);
				}
			}
			default -> {
			}
		}
	}

	// ------------------------------------------------------------------ per frame (mixin on Minecraft.runTick)

	public static void frame(Minecraft mc) {
		if (dingAt != 0 && System.nanoTime() >= dingAt) {
			dingAt = 0;
			ding(mc, dingPitch);
		}
		if (pendingSave != null && mc.gui.screen() == null && mc.player != null) {
			MovementRecording r = pendingSave;
			pendingSave = null;
			mc.gui.setScreen(new MovementNameScreen(r));
		}
		if (mode == Mode.IDLE || paused) {
			return;
		}
		if (mc.player == null || mc.level == null || mc.player != owner) {
			if (mode == Mode.PLAYING) {
				endPlay(mc, "you left the world.", false);
			} else {
				mode = Mode.IDLE;
				rec = null;
			}
			return;
		}
		if (mode == Mode.RECORDING) {
			sampleRecord(mc);
		} else {
			samplePlay(mc);
		}
	}

	// ------------------------------------------------------------------ HUD

	private static void renderHud(GuiGraphicsExtractor g, net.minecraft.client.DeltaTracker delta) {
		Minecraft mc = Minecraft.getInstance();
		if (mode == Mode.IDLE || mc.player == null) {
			return;
		}
		long t = paused ? (pausedAt - t0 - pausedTotal) / 1_000_000L : now();
		String text;
		int color;
		if (mode == Mode.RECORDING) {
			text = (paused ? "|| PAUSED  " : "● REC  ") + MovementRecording.formatTime(t);
			color = paused ? 0xFFFFCC33 : 0xFFFF5555;
		} else {
			long left = Math.max(0, play.durationMs - t);
			text = (paused ? "|| PAUSED  " : "▶ ") + playName + "  " + MovementRecording.formatTime(left) + " left / " + MovementRecording.formatTime(play.durationMs);
			color = paused ? 0xFFFFCC33 : 0xFF55FF77;
		}
		int w = mc.getWindow().getGuiScaledWidth();
		g.centeredText(mc.font, text, w / 2, 6, color);
	}
}

package khoa.additional.moved.movementrecorder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Random;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

/**
 * Dev only ({@code gradlew runClient -Pmovetest}): scripted inputs are recorded, saved under a messy name, loaded and replayed in the dev world, then the
 * result is compared. Log: run/config/khoatools-movetest.log.
 */
public final class MovementSelfTest {
	private static final boolean AUTO = System.getProperty("khoatools.movetest") != null;
	private static int ticks;
	private static int passes;
	private static int failures;
	private static Path log;
	private static Vec3 startPos;
	private static float startYaw;
	private static float yawAfterRecording;
	private static Vec3 recordedMove = Vec3.ZERO;
	private static String savedName = "";
	private static long recordedMs;

	private MovementSelfTest() {
	}

	public static void init() {
		if (AUTO) {
			ClientTickEvents.END_CLIENT_TICK.register(MovementSelfTest::tick);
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

	private static void tick(Minecraft mc) {
		if (log == null) {
			log = FabricLoader.getInstance().getConfigDir().resolve("khoatools-movetest.log");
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

	private static void step(Minecraft mc) {
		var o = mc.options;
		var p = mc.player;
		if (ticks == 40) {
			codec();
			names();
		}
		// ---- recording (scripted "player" inputs: keys + camera turning, 3 s)
		if (ticks == 100) {
			startPos = p.position();
			startYaw = p.getYRot();
			MovementRecorderFeature.toggleRecord(mc);
			check("recording started", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.RECORDING);
			MovementRecorderFeature.startPlay(mc, "whatever");
			check("play is refused while recording", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.RECORDING);
		}
		if (ticks >= 105 && ticks < 125) {
			o.keyUp.setDown(true);
			p.setYRot(p.getYRot() + 3F); // a smooth 60 degree turn
		} else if (ticks == 125) {
			o.keyUp.setDown(false);
		}
		if (ticks == 130) {
			p.getInventory().setSelectedSlot(3);
		}
		if (ticks == 135) {
			p.setXRot(p.getXRot() + 20F);
		}
		if (ticks == 145) {
			o.keyJump.setDown(true);
		}
		if (ticks == 150) {
			o.keyJump.setDown(false);
		}
		if (ticks == 160) {
			yawAfterRecording = p.getYRot();
			recordedMove = p.position().subtract(startPos);
			MovementRecorderFeature.stop(mc);
			check("stopped recording", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.IDLE);
		}
		if (ticks == 166) {
			check("name prompt opened", mc.gui.screen() instanceof MovementNameScreen);
			if (mc.gui.screen() instanceof MovementNameScreen s) {
				try {
					var f = MovementNameScreen.class.getDeclaredField("box");
					f.setAccessible(true);
					((net.minecraft.client.gui.components.EditBox) f.get(s)).setValue("Test Walk: 1/\\*?");
				} catch (ReflectiveOperationException e) {
					check("could reach the name box", false);
				}
				s.keyPressed(new net.minecraft.client.input.KeyEvent(com.mojang.blaze3d.platform.InputConstants.KEY_RETURN, 0, 0));
			}
			check("prompt closed after Save", mc.gui.screen() == null);
			savedName = MovementStore.list().stream().filter(n -> n.startsWith("Test_Walk_1")).findFirst().orElse("");
			check("saved with a safe file name (" + savedName + ")", !savedName.isEmpty());
			if (!savedName.isEmpty()) {
				try {
					MovementRecording r = MovementStore.load(savedName);
					recordedMs = r.durationMs;
					write("INFO " + r.events.size() + " events, " + r.stateCount() + " states, " + MovementStore.sizeOf(savedName) + " bytes, " + r.durationMs + " ms");
					check("file is small (" + MovementStore.sizeOf(savedName) + " bytes)", MovementStore.sizeOf(savedName) < 4000);
					check("duration is about 3 s", r.durationMs > 2500 && r.durationMs < 4500);
				} catch (IOException e) {
					check("load saved file: " + e, false);
				}
			}
		}
		// ---- replay from the same spot, with a different starting angle: offsets must carry over
		if (ticks == 200) {
			p.setYRot(startYaw + 90F);
			p.setXRot(0F);
			startPos = p.position();
			MovementRecorderFeature.startPlay(mc, savedName);
			check("playing started", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.PLAYING);
			MovementRecorderFeature.toggleRecord(mc);
			check("record is refused while playing", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.PLAYING);
		}
		if (ticks == 330) {
			check("playback finished by itself", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.IDLE);
			float turned = p.getYRot() - (startYaw + 90F);
			float wanted = yawAfterRecording - startYaw;
			check("turned the same amount, relative to the new angle (" + turned + " vs " + wanted + ")", Math.abs(turned - wanted) < 0.5F);
			check("hotbar slot restored", p.getInventory().getSelectedSlot() == 3);
			Vec3 moved = p.position().subtract(startPos);
			write("INFO moved " + moved + " recorded " + recordedMove);
			check("it walked (moved more than 1 block)", moved.horizontalDistance() > 1.0);
			check("keys released", !o.keyUp.isDown() && !o.keyJump.isDown());
			// ---- disturbance + pause
			MovementRecorderFeature.startPlay(mc, savedName);
		}
		if (ticks == 345) {
			MovementRecorderFeature.togglePause(mc);
		}
		if (ticks == 350) {
			check("still playing while paused", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.PLAYING);
			check("keys released while paused", !o.keyUp.isDown());
			MovementRecorderFeature.togglePause(mc);
		}
		if (ticks == 360) {
			MovementRecorderFeature.disturb("test push");
		}
		if (ticks == 362) {
			check("a push stops the replay", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.IDLE);
			check("keys released after the stop", !o.keyUp.isDown());
			MovementRecorderFeature.startPlay(mc, savedName);
		}
		if (ticks == 370) {
			p.hurtTime = 5; // damage
		}
		if (ticks == 372) {
			check("damage stops the replay", MovementRecorderFeature.mode == MovementRecorderFeature.Mode.IDLE);
			p.hurtTime = 0;
		}
		if (ticks == 390) {
			write("RESULT passes=" + passes + " failures=" + failures);
			mc.stop();
		}
	}

	private static void codec() {
		Random rnd = new Random(7);
		MovementRecording r = new MovementRecording();
		r.name = "x";
		long t = 0;
		int yaw = 0;
		int pitch = 0;
		for (int i = 0; i < 2000; i++) {
			t += rnd.nextInt(40);
			yaw += rnd.nextInt(3000) - 1500;
			pitch += rnd.nextInt(200) - 100;
			r.events.add(new MovementRecording.Ev(t, MovementRecording.STATE, rnd.nextInt(2048), rnd.nextInt(9), yaw, pitch));
			if (i % 50 == 0) {
				r.events.add(new MovementRecording.Ev(t, MovementRecording.CLICK, rnd.nextInt(46) - 1, rnd.nextInt(3), rnd.nextInt(7), 0));
				r.events.add(new MovementRecording.Ev(t, MovementRecording.OPEN_INVENTORY, 0, 0, 0, 0));
			}
		}
		r.durationMs = t;
		try {
			MovementRecording back = MovementRecording.decode(r.encode());
			check("encode/decode keeps every event", back.events.equals(r.events) && back.durationMs == r.durationMs);
			write("INFO 2000 random states -> " + r.encode().length + " bytes");
		} catch (IOException e) {
			check("encode/decode: " + e, false);
		}
	}

	private static void names() {
		check("spaces become underscores", MovementStore.sanitize("my big walk").equals("my_big_walk"));
		check("illegal characters dropped", MovementStore.sanitize("a<b>:c\"/d\\e|f?g*h").equals("abcdefgh"));
		check("device names avoided", MovementStore.sanitize("CON").equals("rec_CON") && MovementStore.sanitize("nul").equals("rec_nul"));
		check("empty name gets a default", MovementStore.sanitize("  ///  ").equals("recording"));
		check("long names are cut", MovementStore.sanitize("x".repeat(200)).length() == 40);
		check("leading dots and dashes dropped", MovementStore.sanitize("..hidden").equals("hidden"));
	}
}

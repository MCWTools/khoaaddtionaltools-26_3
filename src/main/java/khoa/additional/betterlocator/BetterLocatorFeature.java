package khoa.additional.betterlocator;

import java.util.List;
import java.util.UUID;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;

import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.PlayerFaceExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.waypoints.TrackedWaypoint;

import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.setting.Setting;

/**
 * Better Locator Bar: the vanilla locator bar draws a coloured dot per player. With this on, the dot of every player that is in the
 * tab list becomes that player's face (skin head). While Shift is held, the player closest to where you aim (inside the tolerance)
 * gets a small name above the head. Drawing is done by {@link khoa.additional.mixin.LocatorBarMixin}.
 */
public final class BetterLocatorFeature implements KhoaFeature {
	private static final String ID = "betterlocator";

	/** Player picked by the pre-pass of the current frame (null = nobody aimed at / Shift not held). */
	private static UUID labelTarget;
	/** Where the name of {@link #labelTarget} goes; set when its head is drawn, used at the end of the bar render. */
	private static String labelName;
	private static int labelX;
	private static int labelY;
	private static boolean labelReady;
	/** Name of the aimed player for the HUD text, and when it was set (the text disappears when the bar stops rendering it). */
	private static String aimedName = "";
	private static long aimedAt;
	private static final List<String> NAME_POS = List.of("HUD text (movable)", "Above the head");

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Better Locator Bar";
	}

	@Override
	public String description() {
		return "The locator bar shows each player's head instead of the coloured dot. Aim towards someone and hold Shift: "
			+ "a small name appears above the head of the player closest to where you look. Players that are not in the tab list keep the normal dot.";
	}

	public static boolean enabled() {
		return KhoaConfig.getBool(ID, "enabled", false);
	}

	private static boolean needShift() {
		return KhoaConfig.getBool(ID, "need_shift", true);
	}

	private static boolean nameOnHud() {
		return KhoaConfig.getInt(ID, "name_pos", 0) == 0;
	}

	private static int tolerance() {
		return Math.max(1, Math.min(30, KhoaConfig.getInt(ID, "tolerance", 8)));
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.dropdown("name_pos", "Name position", "HUD text: the name is a text you can drag anywhere (Edit HUD). Above the head: drawn over the locator bar (the XP number and health can cover it).",
				NAME_POS, () -> KhoaConfig.getInt(ID, "name_pos", 0), v -> KhoaConfig.put(ID, "name_pos", v)),
			Setting.action("edit_hud", "Name HUD layout", "Hides this menu and opens the editor: drag the name, change its scale, untick Visible. Esc returns here.",
				"Edit HUD", () -> HudSupport.panel().openEditor()),
			Setting.bool("need_shift", "Name only while holding Shift", "Off: the name of the aimed player is always shown.",
				BetterLocatorFeature::needShift, v -> KhoaConfig.put(ID, "need_shift", (boolean) v)),
			Setting.slider("tolerance", "Aim tolerance (degrees)", "A player counts as 'aimed at' when his bar position is at most this many degrees away from where you look.",
				1, 30, BetterLocatorFeature::tolerance, v -> KhoaConfig.put(ID, "tolerance", v)));
	}

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		root.then(ClientCommands.literal(ID).executes(ctx -> {
			activate(ctx.getSource().getClient());
			return 1;
		}));
	}

	@Override
	public void onInit() {
		try {
			HudSupport.panel();
		} catch (LinkageError e) {
			// KhoaAPILibs without the HUD API: the name stays above the head
			KhoaConfig.put(ID, "name_pos", 1);
		}
	}

	/** Text for the HUD object: the aimed player (fresh within 250 ms), a sample while the editor is open. */
	static String hudText() {
		if (Minecraft.getInstance().gui.screen() instanceof khoa.api.hud.HudEditScreen) {
			return "PlayerName";
		}
		if (!enabled() || !nameOnHud() || System.nanoTime() - aimedAt > 250_000_000L) {
			return "";
		}
		return aimedName;
	}

	@Override
	public boolean isActive() {
		return enabled();
	}

	@Override
	public void activate(Minecraft mc) {
		boolean now = !enabled();
		KhoaConfig.put(ID, "enabled", now);
		KhoaFeature.say(mc, "Better Locator Bar: " + (now ? "on" : "off"));
	}

	/** Start of a bar render: pick the player to label (only when the name can be shown this frame). */
	public static void beginFrame(Minecraft mc) {
		labelTarget = null;
		labelName = null;
		labelReady = false;
		aimedName = "";
		if (!enabled() || mc.player == null || mc.level == null || mc.getConnection() == null) {
			return;
		}
		if (needShift() && !mc.options.keyShift.isDown()) {
			return;
		}
		Entity cam = mc.getCameraEntity();
		if (cam == null) {
			return;
		}
		Level level = cam.level();
		Camera camera = mc.gameRenderer.mainCamera();
		UUID self = mc.player.getUUID();
		UUID[] best = new UUID[1];
		double[] bestAbs = {tolerance()};
		mc.getConnection().getWaypointManager().forEachWaypoint(cam, wp -> {
			UUID id = wp.id().left().orElse(null);
			if (id == null || id.equals(self) || mc.getConnection().getPlayerInfo(id) == null) {
				return;
			}
			double angle = wp.yawAngleToCamera(level, camera, e -> 1.0F);
			if (Double.isNaN(angle)) {
				return;
			}
			// angle is relative to the camera; the bar centre is the camera direction, so this is "where you look" on screen
			double abs = Math.abs(Mth.wrapDegrees(angle));
			if (abs <= bestAbs[0]) {
				bestAbs[0] = abs;
				best[0] = id;
			}
		});
		labelTarget = best[0];
		if (best[0] != null) {
			PlayerInfo info = mc.getConnection().getPlayerInfo(best[0]);
			if (info != null) {
				aimedName = info.getProfile().name();
				aimedAt = System.nanoTime();
			}
		}
	}

	/** Holds the KhoaAPILibs HUD panel; a separate class so a missing library only fails when this is touched. */
	private static final class HudSupport {
		private static khoa.api.hud.HudPanel panel;

		static synchronized khoa.api.hud.HudPanel panel() {
			if (panel == null) {
				panel = khoa.api.hud.KhoaHud.panel("khoaadditionaltools.betterlocator").activeWhen(() -> enabled() && nameOnHud());
				panel.add("name", "Aimed player name", BetterLocatorFeature::hudText, 0.45, 0.80);
			}
			return panel;
		}
	}

	/**
	 * Draws the head for a waypoint dot. Returns false when the vanilla dot must be drawn (feature off, no player, no tab entry).
	 */
	public static boolean drawHead(Minecraft mc, GuiGraphicsExtractor g, TrackedWaypoint wp, int x, int y) {
		if (!enabled() || mc.getConnection() == null) {
			return false;
		}
		UUID id = wp.id().left().orElse(null);
		if (id == null) {
			return false;
		}
		PlayerInfo info = mc.getConnection().getPlayerInfo(id);
		if (info == null) {
			return false;
		}
		PlayerFaceExtractor.extractRenderState(g, info.getSkin(), x, y, 9);
		if (id.equals(labelTarget) && !nameOnHud()) {
			labelName = info.getProfile().name();
			labelX = x + 4;
			labelY = y;
			labelReady = true;
		}
		return true;
	}

	/** End of a bar render: the name goes last so no later head covers it. */
	public static void drawLabel(Minecraft mc, GuiGraphicsExtractor g) {
		if (!labelReady || labelName == null) {
			return;
		}
		float scale = 0.65f;
		int w = mc.font.width(labelName);
		g.pose().pushMatrix();
		g.pose().translate(labelX, labelY - 1);
		g.pose().scale(scale, scale);
		int left = -w / 2;
		g.fill(left - 2, -10, left + w + 2, 0, 0x90000000);
		g.text(mc.font, labelName, left, -9, 0xFFFFFFFF, false);
		g.pose().popMatrix();
		labelReady = false;
	}
}

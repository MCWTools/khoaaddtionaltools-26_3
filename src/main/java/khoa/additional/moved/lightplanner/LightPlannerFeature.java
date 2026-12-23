package khoa.additional.moved.lightplanner;

import java.util.List;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.Vec3;

import khoa.tools.KhoaTools;
import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.setting.Setting;

/**
 * Light Planner (was "Optimal placement" of KhoaTools' Light Level Overlay): marks where to put as few light sources as
 * possible so that no surface stays at or below the chosen block light level. The red overlay itself stays in KhoaTools.
 */
public final class LightPlannerFeature implements KhoaFeature {
	private static final String ID = "lightplanner";
	private static final int MAX_DISTANCE = 8;
	private static final int DEFAULT_DISTANCE = 2;
	private static final int DEFAULT_MIN_Y = 60;
	private static final int DEFAULT_MAX_Y = 320;
	/** After a block / light update, scan once more this many ticks later so the light engine can catch up. */
	private static final int SETTLE_TICKS = 4;
	/** Never start scans closer together than this. */
	private static final int MIN_INTERVAL = 4;
	/** The area follows you to another chunk only once you are this many blocks into it (no flicker on the border). */
	private static final int CHUNK_MARGIN = 3;

	/** Light sources "Optimal placement" can plan for. */
	private static final List<String> SOURCES = List.of("Torch (14)", "Lantern (15)", "Soul torch / lantern (10)", "Redstone torch (7)",
		"Full block: glowstone etc. (15)");
	private static final int[] EMISSION = { 14, 15, 10, 7, 15 };
	private static final int FULL_BLOCK = 4;

	private static volatile boolean dirty;

	private record Scan(LightScan.Snapshot snapshot) {
	}

	private final LightPlanController planner = new LightPlanController();
	private final ExecutorService scanner = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "KhoaTools light planner scan");
		thread.setDaemon(true);
		thread.setPriority(Thread.NORM_PRIORITY - 1);
		return thread;
	});
	private boolean on;
	private Future<Scan> job;
	private boolean needsScan;
	private int settle;
	private int sinceScan;
	private ClientLevel level;
	private LightScan.Area area;
	private LightScan.Settings scanned;
	private int chunkX;
	private int chunkZ;

	/** Called from the mixins: something changed that can change light or surfaces. */
	public static void markDirty() {
		dirty = true;
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Light Planner";
	}

	@Override
	public String description() {
		return "Marks (cyan, nearest one yellow) where to put as few light sources as possible so that no surface keeps a block light level at or below the slider (sky light is ignored). The number is how many dark surfaces that source fixes.";
	}

	@Override
	public boolean isActive() {
		return on;
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.slider("level", "Dark light level", "Surfaces with block light level at or below this need more light (0 - 15).", 0, 15,
				LightPlannerFeature::threshold, v -> KhoaConfig.put(ID, "level", v)),
			Setting.pair("y_range", "Min Y / Max Y", "Only surfaces whose free block is between these two heights are planned.",
				"Min Y", LightPlannerFeature::minY, v -> KhoaConfig.put(ID, "min_y", (int) v),
				"Max Y", LightPlannerFeature::maxY, v -> KhoaConfig.put(ID, "max_y", (int) v)),
			Setting.slider("distance", "Distance (chunks)", "Chunks around your chunk that are planned (2 = 5 x 5 chunks). Bigger = slower.", 1, MAX_DISTANCE,
				LightPlannerFeature::distance, v -> KhoaConfig.put(ID, "distance", v)),
			Setting.dropdown("plan_source", "Light source", "The light source the plan is made for.", SOURCES,
				LightPlannerFeature::source, v -> KhoaConfig.put(ID, "plan_source", v)),
			Setting.action("plan_again", "Recalculate", "Throw the current plan away and make a new one for the whole area.", "Recalculate", planner::restart));
	}

	private static int source() {
		return Math.max(0, Math.min(SOURCES.size() - 1, KhoaConfig.getInt(ID, "plan_source", 0)));
	}

	private static int minY() {
		return KhoaConfig.getInt(ID, "min_y", DEFAULT_MIN_Y);
	}

	private static int maxY() {
		return KhoaConfig.getInt(ID, "max_y", DEFAULT_MAX_Y);
	}

	private static int distance() {
		return Math.max(1, Math.min(MAX_DISTANCE, KhoaConfig.getInt(ID, "distance", DEFAULT_DISTANCE)));
	}

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		root.then(ClientCommands.literal(ID)
			.executes(ctx -> {
				activate(ctx.getSource().getClient());
				return 1;
			}));
	}

	private static int threshold() {
		return Math.max(0, Math.min(15, KhoaConfig.getInt(ID, "level", 0)));
	}

	@Override
	public void activate(Minecraft mc) {
		on = !on;
		reset();
		KhoaFeature.say(mc, "Light Planner: " + (on ? "on (block light <= " + threshold() + ")" : "off"));
	}

	private void reset() {
		if (job != null) {
			job.cancel(true);
			job = null;
		}
		area = null;
		scanned = null;
		needsScan = false;
		settle = 0;
		sinceScan = MIN_INTERVAL;
		planner.clear();
	}

	@Override
	public void onInit() {
		ClientTickEvents.END_CLIENT_TICK.register(this::tick);
		LevelRenderEvents.END_EXTRACTION.register(context -> draw());
	}

	private void tick(Minecraft mc) {
		if (!on) {
			dirty = false;
			return;
		}
		if (level != mc.level) {
			level = mc.level;
			reset();
		}
		if (mc.level == null || mc.player == null) {
			return;
		}

		BlockPos here = mc.player.blockPosition();
		if (area == null || left(here.getX(), chunkX)) {
			chunkX = here.getX() >> 4;
		}
		if (area == null || left(here.getZ(), chunkZ)) {
			chunkZ = here.getZ() >> 4;
		}
		int distance = distance();
		int bottom = mc.level.getMinY();
		int top = bottom + mc.level.getHeight() - 1;
		int low = Math.max(bottom, Math.min(top, Math.min(minY(), maxY())));
		int high = Math.max(bottom, Math.min(top, Math.max(minY(), maxY())));
		LightScan.Area wantedArea = new LightScan.Area((chunkX - distance) << 4, ((chunkX + distance) << 4) + 15, (chunkZ - distance) << 4,
			((chunkZ + distance) << 4) + 15, low, high);
		int source = source();
		LightScan.Settings wanted = new LightScan.Settings(EMISSION[source], source == FULL_BLOCK, threshold());
		if (!wantedArea.equals(area) || !wanted.equals(scanned)) {
			area = wantedArea;
			scanned = wanted;
			needsScan = true;
		}
		if (dirty) {
			dirty = false;
			needsScan = true;
			settle = SETTLE_TICKS;
		} else if (settle > 0 && --settle == 0) {
			needsScan = true;
		}

		if (job != null && job.isDone()) {
			try {
				Scan scan = job.get();
				if (scan.snapshot().area().equals(area) && scan.snapshot().settings().equals(scanned)) {
					planner.offer(scan.snapshot());
				}
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			} catch (ExecutionException e) {
				KhoaTools.LOGGER.error("Light overlay scan failed ({})", area, e.getCause());
			}
			job = null;
		}

		if (sinceScan < MIN_INTERVAL) {
			sinceScan++;
		}
		if (needsScan && job == null && sinceScan >= MIN_INTERVAL) {
			LightScan.Copy copy = LightScan.copy(mc.level, area);
			LightScan.Settings settings = scanned;
			job = scanner.submit(() -> new Scan(LightScan.scan(copy, settings)));
			needsScan = false;
			sinceScan = 0;
		}

		planner.tick(mc);
	}

	private static boolean left(int position, int chunk) {
		return position < (chunk << 4) - CHUNK_MARGIN || position > (chunk << 4) + 15 + CHUNK_MARGIN;
	}

	private void draw() {
		Minecraft mc = Minecraft.getInstance();
		if (on && mc.player != null) {
			planner.draw(mc);
		}
	}
}

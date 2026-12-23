package khoa.additional.blockguide;

import java.util.ArrayList;
import java.util.List;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;

import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.util.ARGB;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;

import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.setting.Setting;

/**
 * Block Texture Guide: pick one block property in the dropdown and every block face around you that has it is painted green
 * (optionally the faces that do not have it red). Meant for redstone and mob farm design.
 * The area is scanned in small slices on the client thread (never more than a few ms per tick) and redrawn from a cached list.
 */
public final class BlockGuideFeature implements KhoaFeature {
	private static final String ID = "blockguide";
	private static final BlockGuideMode[] MODES = BlockGuideMode.values();
	private static final List<String> MODE_NAMES = java.util.Arrays.stream(MODES).map(BlockGuideMode::label).toList();
	private static final int DEFAULT_YES = 0xFF30E050;
	private static final int DEFAULT_NO = 0xFFE03030;
	private static final int MAX_RANGE = 24;
	private static final int MAX_FACES = 12000;
	private static final long TICK_BUDGET_NANOS = 3_000_000L;
	/** Rescan when the player moved this far from the centre of the last scan, or after this many ticks (block changes). */
	private static final int MOVE_LIMIT_SQ = 4;
	private static final int REFRESH_TICKS = 20;

	/** One painted face. {@code yes} picks the colour. */
	private record Face(int x, int y, int z, Direction dir, boolean yes) {
	}

	private static boolean on;
	private static ClientLevel level;
	private static volatile List<Face> faces = List.of();
	private static GizmoStyle yesStyle;
	private static GizmoStyle noStyle;

	// scan in progress
	private static boolean scanning;
	private static List<Face> building;
	private static int cx;
	private static int cy;
	private static int cz;
	private static int range;
	private static int cursor;
	private static int total;
	private static int side;
	private static BlockGuideMode scanMode;
	private static boolean scanRed;
	private static boolean truncated;
	private static int idle;
	private static final BlockGuideMode.Probe PROBE = new BlockGuideMode.Probe();
	private static final BlockPos.MutableBlockPos CURSOR_POS = new BlockPos.MutableBlockPos();

	private static BlockGuideMode mode() {
		return MODES[Math.max(0, Math.min(MODES.length - 1, KhoaConfig.getInt(ID, "mode", 0)))];
	}

	private static int range() {
		return Math.max(2, Math.min(MAX_RANGE, KhoaConfig.getInt(ID, "range", 8)));
	}

	private static boolean showNo() {
		return KhoaConfig.getBool(ID, "show_no", false);
	}

	private static boolean seeThrough() {
		return KhoaConfig.getBool(ID, "see_through", true);
	}

	private static int yesColor() {
		return KhoaConfig.getInt(ID, "yes_color", DEFAULT_YES);
	}

	private static int noColor() {
		return KhoaConfig.getInt(ID, "no_color", DEFAULT_NO);
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Block Texture Guide";
	}

	@Override
	public String description() {
		return "Pick one block property (climbable face for spiders, glowing, transparent, conductive, suffocating, piston pushable, mob spawn spot ...) "
			+ "and every block face within Range that has it is painted green. Turn on 'Mark the others red' to also see the faces that do not. "
			+ "Made for redstone and mob farm design. Spider climbing is approximate: it checks the free cell next to the wall and the collision shape.";
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.dropdown("mode", "Property", "What the guide shows.", MODE_NAMES,
				() -> mode().ordinal(), v -> {
					KhoaConfig.put(ID, "mode", v);
					restart();
				}),
			Setting.slider("range", "Range (blocks)", "How far around you blocks are checked. Bigger = more faces, slower.", 2, MAX_RANGE,
				BlockGuideFeature::range, v -> {
					KhoaConfig.put(ID, "range", v);
					restart();
				}),
			Setting.bool("show_no", "Mark the others red", "Also paint the faces that do NOT have the property.",
				BlockGuideFeature::showNo, v -> {
					KhoaConfig.put(ID, "show_no", (boolean) v);
					restart();
				}),
			Setting.bool("see_through", "See through walls", "Draw the faces on top of everything. Off: they hide behind blocks (still only faces turned towards you).",
				BlockGuideFeature::seeThrough, v -> KhoaConfig.put(ID, "see_through", (boolean) v)));
	}

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		root.then(ClientCommands.literal(ID).executes(ctx -> {
			activate(ctx.getSource().getClient());
			return 1;
		}));
	}

	@Override
	public boolean isActive() {
		return on;
	}

	@Override
	public void activate(Minecraft mc) {
		on = !on;
		restart();
		if (on) {
			styles();
		} else {
			faces = List.of();
		}
		KhoaFeature.say(mc, "Block Texture Guide: " + (on ? "on (" + mode().label() + ")" : "off"));
	}

	private static void styles() {
		yesStyle = GizmoStyle.fill(ARGB.color(Math.min(255, Math.max(40, ARGB.alpha(yesColor()) * 2 / 3)), yesColor()));
		noStyle = GizmoStyle.fill(ARGB.color(Math.min(255, Math.max(40, ARGB.alpha(noColor()) * 2 / 3)), noColor()));
	}

	/** Forget the running scan and start over on the next tick. The old picture stays on screen until the new one is ready. */
	private static void restart() {
		scanning = false;
		building = null;
		idle = REFRESH_TICKS;
	}

	@Override
	public void onInit() {
		styles();
		ClientTickEvents.END_CLIENT_TICK.register(BlockGuideFeature::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
			on = false;
			level = null;
			faces = List.of();
			restart();
		});
		LevelRenderEvents.END_EXTRACTION.register(context -> draw());
	}

	private static void tick(Minecraft mc) {
		if (!on) {
			return;
		}
		if (mc.level == null || mc.player == null) {
			return;
		}
		if (level != mc.level) {
			level = mc.level;
			faces = List.of();
			restart();
		}
		if (!scanning) {
			BlockPos p = mc.player.blockPosition();
			boolean moved = p.distSqr(new BlockPos(cx, cy, cz)) > MOVE_LIMIT_SQ;
			if (++idle >= REFRESH_TICKS || moved) {
				begin(mc, p);
			}
			return;
		}
		slice(mc.level);
	}

	private static void begin(Minecraft mc, BlockPos p) {
		cx = p.getX();
		cy = Math.max(mc.level.getMinY(), Math.min(mc.level.getMinY() + mc.level.getHeight() - 1, p.getY()));
		cz = p.getZ();
		range = range();
		side = range * 2 + 1;
		total = side * side * side;
		cursor = 0;
		scanMode = mode();
		scanRed = showNo();
		truncated = false;
		building = new ArrayList<>();
		scanning = true;
		idle = 0;
	}

	private static void slice(ClientLevel lvl) {
		long deadline = System.nanoTime() + TICK_BUDGET_NANOS;
		int minY = lvl.getMinY();
		int maxY = minY + lvl.getHeight() - 1;
		while (cursor < total) {
			if ((cursor & 255) == 0 && System.nanoTime() > deadline) {
				return;
			}
			int i = cursor++;
			int x = cx - range + i % side;
			int z = cz - range + (i / side) % side;
			int y = cy - range + i / (side * side);
			if (y < minY || y > maxY) {
				continue;
			}
			CURSOR_POS.set(x, y, z);
			BlockState state = lvl.getBlockState(CURSOR_POS);
			if (state.isAir()) {
				continue;
			}
			PROBE.reset(lvl, CURSOR_POS, state);
			scanMode.test(PROBE);
			int yes = PROBE.yes();
			int no = scanRed ? PROBE.no() : 0;
			if ((yes | no) == 0) {
				continue;
			}
			for (Direction d : Direction.values()) {
				int bit = 1 << d.ordinal();
				if ((yes & bit) != 0 || (no & bit) != 0) {
					if (building.size() >= MAX_FACES) {
						truncated = true;
						cursor = total;
						break;
					}
					building.add(new Face(x, y, z, d, (yes & bit) != 0));
				}
			}
		}
		faces = building;
		building = null;
		scanning = false;
		if (truncated) {
			KhoaFeature.say(Minecraft.getInstance(), "Block Texture Guide: too many faces (" + MAX_FACES + " shown), lower the Range to see everything.");
		}
	}

	private static void draw() {
		if (!on) {
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) {
			return;
		}
		List<Face> list = faces;
		if (list.isEmpty() || yesStyle == null) {
			return;
		}
		Vec3 eye = mc.player.getEyePosition();
		boolean top = seeThrough();
		for (Face f : list) {
			if (FaceDraw.facesEye(f.x(), f.y(), f.z(), f.dir(), eye)) {
				FaceDraw.draw(f.x(), f.y(), f.z(), f.dir(), f.yes() ? yesStyle : noStyle, top);
			}
		}
	}
}

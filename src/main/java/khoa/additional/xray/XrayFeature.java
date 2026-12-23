package khoa.additional.xray;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import khoa.additional.moved.oregen.OreGenFeature;
import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.client.feature.illegal.FinderMode;
import khoa.tools.client.gui.picker.PickData;
import khoa.tools.client.gui.picker.PickFilter;
import khoa.tools.setting.Setting;

/**
 * Xray: pick blocks, and every picked block of the chunks the server sent is outlined through walls. Picked blocks that touch each other
 * (also diagonally) form a vein; veins can be limited by size. With "Only exposed" a vein is shown only when it can be reached through at most
 * "Max depth behind a wall" layers of solid blocks (0 = a face of the vein touches air, water or lava; 1 = one block of rock may cover it...).
 * It only reads what the client already has, so it cannot see more than the server sent (anti-xray servers send fake blocks).
 */
public final class XrayFeature implements KhoaFeature {
	private static final String ID = "xray";
	private static final PickFilter PICKED = new PickFilter(ID, "blocks");
	private static final long SCAN_BUDGET_NANOS = 3_000_000L;
	private static final long BUILD_BUDGET_NANOS = 10_000_000L;
	private static final int REFRESH_TICKS = 60;
	private static final int BUILD_PERIOD = 10;
	private static final int MAX_FRONTIER = 20000;
	private static final int FALLBACK_RGB = 0xFF2020;

	private static boolean on;
	private static ClientLevel level;
	private static int tickCounter;
	private static int buildTimer;
	private static volatile List<Draw> draws = List.of();
	private static Object wantedStamp;
	private static Map<Block, String> wanted = Map.of();
	private static final Map<Long, ChunkHits> CACHE = new HashMap<>();
	private static final Map<Block, Integer> COLORS = new HashMap<>();
	private static List<int[]> order = List.of();
	private static int orderCx = Integer.MIN_VALUE;
	private static int orderCz = Integer.MIN_VALUE;
	private static int orderRadius = -1;

	private record Draw(BlockPos pos, int rgb) {
	}

	/** Picked blocks found in one chunk (unfiltered by Y), valid for the chunk object it was read from. */
	private record ChunkHits(LevelChunk chunk, int tick, long[] pos, Block[] block) {
	}

	private record Hit(long pos, Block block, String key) {
	}

	// ---- settings ---------------------------------------------------------------------------------------------------------

	static boolean onlyExposed() {
		return KhoaConfig.getBool(ID, "only_exposed", true);
	}

	static int maxDepth() {
		return Math.max(0, Math.min(6, KhoaConfig.getInt(ID, "max_depth", 0)));
	}

	static int minVein() {
		return Math.max(1, KhoaConfig.getInt(ID, "min_vein", 1));
	}

	static int maxVein() {
		return Math.max(1, KhoaConfig.getInt(ID, "max_vein", 256));
	}

	static int radius() {
		return Math.max(16, Math.min(160, KhoaConfig.getInt(ID, "radius", 64)));
	}

	static int limit() {
		return KhoaConfig.getInt(ID, "limit", 800);
	}

	static int outlineTransparency() {
		return Math.max(0, Math.min(100, KhoaConfig.getInt(ID, "outline_transparency", 0)));
	}

	static int fillTransparency() {
		return Math.max(0, Math.min(100, KhoaConfig.getInt(ID, "fill_transparency", 70)));
	}

	private static int alpha(int transparency) {
		return Math.round(255 * (100 - transparency) / 100.0F);
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Xray";
	}

	@Override
	public String description() {
		return "Pick blocks (ores...) and they are outlined through walls. Only exposed: a vein shows only when it touches air / water / lava, or is covered by at most "
			+ "'Max depth behind a wall' layers of rock (0 = exposed only, 1 = one layer of rock may cover it). Min / Max vein size filter the number of touching blocks in a vein. "
			+ "It only reads what the server sent: anti-xray servers send fake blocks.";
	}

	@Override
	public boolean isIllegal() {
		return true;
	}

	@Override
	public boolean persistEnabled() {
		return true;
	}

	@Override
	public boolean isActive() {
		return on;
	}

	@Override
	public void activate(Minecraft mc) {
		on = !on;
		reset();
		KhoaFeature.say(mc, "Xray: " + (on ? "on" : "off"));
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			PICKED.setting("Blocks to show", "Blocks that get an outline (diamond ore, deepslate diamond ore, ancient debris...). Shift + double click: Advanced Setting (Y level, colour). "
				+ "Empty = nothing is shown.", List.of(PickData.BLOCK)).advanced(PICKED, true),
			Setting.bool("only_exposed", "Only exposed", "On: a vein is shown only when it can be reached through at most 'Max depth behind a wall' layers of solid blocks. "
				+ "Off: every picked block is shown, Max depth is ignored.", XrayFeature::onlyExposed, v -> KhoaConfig.put(ID, "only_exposed", v)),
			Setting.slider("max_depth", "Max depth behind a wall", "Only works together with Only exposed. 0 = the vein must touch air, water or lava. "
				+ "1 = one layer of solid blocks may cover it, 2 = two layers...", 0, 6, XrayFeature::maxDepth, v -> KhoaConfig.put(ID, "max_depth", v)),
			Setting.slider("min_vein", "Min vein size", "Smallest number of touching picked blocks (also diagonal) a vein needs to be shown. 1 = single blocks too.", 1, 64,
				XrayFeature::minVein, v -> KhoaConfig.put(ID, "min_vein", v)),
			Setting.slider("max_vein", "Max vein size", "Biggest vein that is still shown. 256 = no limit. A vein cut by an unloaded chunk counts only its loaded part.", 1, 256,
				XrayFeature::maxVein, v -> KhoaConfig.put(ID, "max_vein", v)),
			FinderMode.setting(ID),
			Setting.slider("outline_transparency", "Outline transparency", "Transparency of the outlines in percent: 0 = solid, 100 = invisible.", 0, 100,
				XrayFeature::outlineTransparency, v -> KhoaConfig.put(ID, "outline_transparency", v)),
			Setting.slider("fill_transparency", "Fill transparency", "Transparency of the fill in percent: 0 = solid, 100 = invisible.", 0, 100,
				XrayFeature::fillTransparency, v -> KhoaConfig.put(ID, "fill_transparency", v)),
			Setting.slider("limit", "Outline limit", "Most outlines drawn at once. When there are more, the farthest ones are hidden.", 10, 5000,
				XrayFeature::limit, v -> KhoaConfig.put(ID, "limit", v)),
			Setting.slider("radius", "Radius (blocks)", "How far around you blocks are searched.", 16, 160, XrayFeature::radius, v -> KhoaConfig.put(ID, "radius", v)));
	}

	@Override
	public void registerCommands(LiteralArgumentBuilder<FabricClientCommandSource> root, CommandBuildContext context) {
		root.then(ClientCommands.literal(ID).executes(ctx -> {
			activate(ctx.getSource().getClient());
			return 1;
		}));
	}

	// ---- lifecycle ---------------------------------------------------------------------------------------------------------

	private static void reset() {
		CACHE.clear();
		draws = List.of();
		buildTimer = 0;
		order = List.of();
		orderRadius = -1;
		wantedStamp = null;
		level = null;
	}

	@Override
	public void onInit() {
		ClientTickEvents.END_CLIENT_TICK.register(XrayFeature::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			on = false;
			reset();
		});
		LevelRenderEvents.END_EXTRACTION.register(context -> draw());
	}

	private static void draw() {
		Minecraft mc = Minecraft.getInstance();
		if (!on || mc.player == null || mc.level == null) {
			return;
		}
		int mode = FinderMode.get(ID);
		int fill = alpha(fillTransparency());
		int line = alpha(outlineTransparency());
		Vec3 from = FinderMode.lines(mode) ? FinderMode.lineStart(mc) : null;
		for (Draw d : draws) {
			int rgb = d.rgb() & 0xFFFFFF;
			if (FinderMode.box(mode)) {
				Gizmos.cuboid(new AABB(d.pos()).inflate(0.004), GizmoStyle.strokeAndFill((line << 24) | rgb, 2.0F, (fill << 24) | rgb)).setAlwaysOnTop();
			}
			if (from != null && line != 0) {
				FinderMode.line(from, Vec3.atCenterOf(d.pos()), (line << 24) | rgb);
			}
		}
	}

	// ---- scanning ------------------------------------------------------------------------------------------------------------

	private static void tick(Minecraft mc) {
		if (!on || mc.level == null || mc.player == null || mc.isPaused()) {
			return;
		}
		ClientLevel lvl = mc.level;
		if (lvl != level) {
			CACHE.clear();
			draws = List.of();
			level = lvl;
			buildTimer = 0;
		}
		tickCounter++;
		refreshWanted();
		if (wanted.isEmpty()) {
			draws = List.of();
			return;
		}
		BlockPos center = mc.player.blockPosition();
		int ccx = center.getX() >> 4;
		int ccz = center.getZ() >> 4;
		int cr = (radius() >> 4) + 1;
		if (ccx != orderCx || ccz != orderCz || cr != orderRadius) {
			orderCx = ccx;
			orderCz = ccz;
			orderRadius = cr;
			List<int[]> list = new ArrayList<>();
			for (int dx = -cr; dx <= cr; dx++) {
				for (int dz = -cr; dz <= cr; dz++) {
					list.add(new int[] { ccx + dx, ccz + dz });
				}
			}
			list.sort((a, b) -> Integer.compare(sq(a[0] - ccx) + sq(a[1] - ccz), sq(b[0] - ccx) + sq(b[1] - ccz)));
			order = list;
			final int keep = cr + 2;
			CACHE.keySet().removeIf(k -> Math.abs(ChunkPos.getX(k) - ccx) > keep || Math.abs(ChunkPos.getZ(k) - ccz) > keep);
		}
		long start = System.nanoTime();
		for (int[] c : order) {
			long key = ChunkPos.pack(c[0], c[1]);
			LevelChunk chunk = lvl.getChunkSource().getChunkNow(c[0], c[1]);
			ChunkHits old = CACHE.get(key);
			if (chunk == null) {
				if (old != null) {
					CACHE.remove(key);
				}
				continue;
			}
			if (old != null && old.chunk() == chunk && tickCounter - old.tick() < REFRESH_TICKS) {
				continue;
			}
			CACHE.put(key, scanChunk(lvl, chunk));
			if (System.nanoTime() - start > SCAN_BUDGET_NANOS) {
				break;
			}
		}
		if (--buildTimer <= 0) {
			buildTimer = BUILD_PERIOD;
			draws = build(lvl, center);
		}
	}

	private static int sq(int v) {
		return v * v;
	}

	/** Re-reads the pick list when it changed (the list object is replaced on every edit). */
	private static void refreshWanted() {
		List<String> keys = PICKED.get();
		if (keys == wantedStamp) {
			return;
		}
		wantedStamp = keys;
		Map<Block, String> map = new HashMap<>();
		for (String key : keys) {
			int colon = key.indexOf(':');
			String kind = colon < 0 ? PickData.BLOCK : key.substring(0, colon);
			String value = key.substring(colon + 1);
			if (!kind.equals(PickData.BLOCK)) {
				continue;
			}
			Identifier id = value.contains(":") ? Identifier.tryParse(value) : Identifier.withDefaultNamespace(value);
			if (id != null) {
				BuiltInRegistries.BLOCK.getOptional(id).ifPresent(b -> map.put(b, key));
			}
		}
		wanted = Map.copyOf(map);
		CACHE.clear();
		COLORS.clear();
		draws = List.of();
		buildTimer = 0;
	}

	private static ChunkHits scanChunk(ClientLevel lvl, LevelChunk chunk) {
		long[] pos = new long[64];
		Block[] blocks = new Block[64];
		int n = 0;
		Map<Block, String> want = wanted;
		LevelChunkSection[] sections = chunk.getSections();
		int minY = lvl.getMinY();
		int baseX = chunk.getPos().getMinBlockX();
		int baseZ = chunk.getPos().getMinBlockZ();
		for (int i = 0; i < sections.length; i++) {
			LevelChunkSection section = sections[i];
			if (section == null || section.hasOnlyAir() || !section.maybeHas(s -> want.containsKey(s.getBlock()))) {
				continue;
			}
			int baseY = minY + (i << 4);
			for (int y = 0; y < 16; y++) {
				for (int z = 0; z < 16; z++) {
					for (int x = 0; x < 16; x++) {
						Block b = section.getBlockState(x, y, z).getBlock();
						if (!want.containsKey(b)) {
							continue;
						}
						if (n == pos.length) {
							pos = java.util.Arrays.copyOf(pos, n * 2);
							blocks = java.util.Arrays.copyOf(blocks, n * 2);
						}
						pos[n] = BlockPos.asLong(baseX + x, baseY + y, baseZ + z);
						blocks[n] = b;
						n++;
					}
				}
			}
		}
		return new ChunkHits(chunk, tickCounter, java.util.Arrays.copyOf(pos, n), java.util.Arrays.copyOf(blocks, n));
	}

	// ---- veins ---------------------------------------------------------------------------------------------------------------------

	private static List<Draw> build(ClientLevel lvl, BlockPos center) {
		long start = System.nanoTime();
		double rSq = (double) radius() * radius();
		List<Hit> hits = new ArrayList<>();
		Map<Long, Integer> index = new HashMap<>();
		for (ChunkHits ch : CACHE.values()) {
			for (int i = 0; i < ch.pos().length; i++) {
				long p = ch.pos()[i];
				Block b = ch.block()[i];
				int x = BlockPos.getX(p);
				int y = BlockPos.getY(p);
				int z = BlockPos.getZ(p);
				String key = wanted.get(b);
				if (key == null || !PICKED.advanced(key).allowsY(y)) {
					continue;
				}
				double dx = x + 0.5 - center.getX();
				double dy = y + 0.5 - center.getY();
				double dz = z + 0.5 - center.getZ();
				if (dx * dx + dy * dy + dz * dz > rSq) {
					continue;
				}
				index.put(p, hits.size());
				hits.add(new Hit(p, b, key));
			}
		}
		// veins: 26-neighbour flood fill
		boolean[] seen = new boolean[hits.size()];
		List<List<Hit>> veins = new ArrayList<>();
		for (int i = 0; i < hits.size(); i++) {
			if (seen[i]) {
				continue;
			}
			List<Hit> vein = new ArrayList<>();
			ArrayDeque<Integer> queue = new ArrayDeque<>();
			queue.add(i);
			seen[i] = true;
			while (!queue.isEmpty()) {
				Hit h = hits.get(queue.poll());
				vein.add(h);
				int x = BlockPos.getX(h.pos());
				int y = BlockPos.getY(h.pos());
				int z = BlockPos.getZ(h.pos());
				for (int dx = -1; dx <= 1; dx++) {
					for (int dy = -1; dy <= 1; dy++) {
						for (int dz = -1; dz <= 1; dz++) {
							Integer j = index.get(BlockPos.asLong(x + dx, y + dy, z + dz));
							if (j != null && !seen[j]) {
								seen[j] = true;
								queue.add(j);
							}
						}
					}
				}
			}
			veins.add(vein);
		}
		// nearest veins first
		double cx = center.getX() + 0.5;
		double cy = center.getY() + 0.5;
		double cz = center.getZ() + 0.5;
		Map<List<Hit>, Double> nearest = new HashMap<>();
		for (List<Hit> v : veins) {
			double best = Double.MAX_VALUE;
			for (Hit h : v) {
				double dx = BlockPos.getX(h.pos()) + 0.5 - cx;
				double dy = BlockPos.getY(h.pos()) + 0.5 - cy;
				double dz = BlockPos.getZ(h.pos()) + 0.5 - cz;
				best = Math.min(best, dx * dx + dy * dy + dz * dz);
			}
			nearest.put(v, best);
		}
		veins.sort((a, b) -> Double.compare(nearest.get(a), nearest.get(b)));
		int min = minVein();
		int max = maxVein();
		boolean exposedOnly = onlyExposed();
		int depth = maxDepth();
		int limit = limit();
		List<Draw> out = new ArrayList<>();
		for (List<Hit> vein : veins) {
			if (out.size() >= limit || System.nanoTime() - start > BUILD_BUDGET_NANOS) {
				break;
			}
			if (vein.size() < min || vein.size() > max) {
				continue;
			}
			if (exposedOnly && !reachable(lvl, vein, depth)) {
				continue;
			}
			for (Hit h : vein) {
				if (out.size() >= limit) {
					break;
				}
				Integer custom = PICKED.advanced(h.key()).rgb();
				out.add(new Draw(BlockPos.of(h.pos()), custom != null ? custom : color(h.block())));
			}
		}
		return List.copyOf(out);
	}

	private static int color(Block block) {
		return COLORS.computeIfAbsent(block, b -> {
			Identifier id = BuiltInRegistries.BLOCK.getKey(b);
			return id == null ? FALLBACK_RGB : OreGenFeature.defaultColor(id.getPath());
		});
	}

	/**
	 * True when the vein touches a see-through block after crossing at most {@code maxDepth} layers of solid blocks (0 = it touches one directly).
	 * Unloaded chunks and blocks outside the world count as solid.
	 */
	private static boolean reachable(ClientLevel lvl, List<Hit> vein, int maxDepth) {
		Set<Long> visited = new HashSet<>();
		List<Long> frontier = new ArrayList<>(vein.size());
		for (Hit h : vein) {
			visited.add(h.pos());
			frontier.add(h.pos());
		}
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
		for (int d = 0; d <= maxDepth; d++) {
			for (long p : frontier) {
				for (Direction dir : Direction.values()) {
					if (see(lvl, m.set(BlockPos.getX(p) + dir.getStepX(), BlockPos.getY(p) + dir.getStepY(), BlockPos.getZ(p) + dir.getStepZ())) == 1) {
						return true;
					}
				}
			}
			if (d == maxDepth) {
				break;
			}
			List<Long> next = new ArrayList<>();
			for (long p : frontier) {
				for (Direction dir : Direction.values()) {
					int x = BlockPos.getX(p) + dir.getStepX();
					int y = BlockPos.getY(p) + dir.getStepY();
					int z = BlockPos.getZ(p) + dir.getStepZ();
					if (see(lvl, m.set(x, y, z)) == 0 && visited.add(BlockPos.asLong(x, y, z))) {
						next.add(BlockPos.asLong(x, y, z));
					}
				}
			}
			if (next.isEmpty() || next.size() > MAX_FRONTIER) {
				return false;
			}
			frontier = next;
		}
		return false;
	}

	/** 1 = see-through (air, water, lava, glass...), 0 = solid, -1 = unknown (unloaded or outside the world: treated as a wall that cannot be crossed). */
	private static int see(ClientLevel lvl, BlockPos pos) {
		if (pos.getY() < lvl.getMinY() || pos.getY() >= lvl.getMinY() + lvl.getHeight()) {
			return -1;
		}
		if (lvl.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) {
			return -1;
		}
		BlockState state = lvl.getBlockState(pos);
		return state.isSolidRender() ? 0 : 1;
	}
}

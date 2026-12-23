package khoa.additional.moved.oregen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.gizmos.GizmoStyle;
import net.minecraft.gizmos.Gizmos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

import khoa.api.color.KhoaBlockColor;
import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.client.feature.illegal.FinderMode;
import khoa.tools.client.gui.picker.PickData;
import khoa.tools.client.gui.picker.PickFilter;
import khoa.tools.setting.Setting;

/**
 * Ore Gen: type the world seed, choose the Minecraft version, pick ores in the block picker and an overlay appears exactly where the
 * generator put them (through walls, also in chunks that are not loaded). {@link OreSim} replays vanilla's ore generation for that seed.
 * Picked ores use their usual colour (diamond blue, iron white, coal black, lapis dark blue, redstone red, ancient debris purple, ...) unless the
 * pick's Advanced Setting sets another one. Needs the cheat switch (hidden while /khoagui cheat false).
 */
public final class OreGenFeature implements KhoaFeature {
	private static final String ID = "oregen";
	private static final PickFilter PICKED = new PickFilter(ID, "ores");
	private static final int SCAN_PERIOD = 10;
	private static final long BUDGET_NANOS = 4_000_000L;
	private static final int FALLBACK_RGB = 0xFF2020;

	private static boolean on;
	private static int timer;
	private static volatile Result result = Result.EMPTY;

	record Draw(BlockPos pos, int rgb) {
	}

	private record Result(List<Draw> draws) {
		static final Result EMPTY = new Result(List.of());
	}

	/** Simulated ores of one chunk, valid for the loaded-neighbour pattern in {@code signature}. */
	private record Entry(int signature, List<OreSim.Placed> placed) {
	}

	private static final Map<Long, Entry> CACHE = new HashMap<>();
	private static String cacheKey = "";
	/** Positions the simulation placed an ore at but the client saw something else there: never drawn again (saved per seed / version / dimension). */
	private static final OreMemory MEMORY = new OreMemory();
	/** Positions where the client saw the expected ore at least once (this session only). */
	private static final Set<Long> CONFIRMED = new HashSet<>();

	static List<Draw> draws() {
		return result.draws();
	}

	/** Self test: set seed, version and picks as if typed in the config screen, and turn the feature on. */
	static void testSetup(Minecraft mc, String seed, String version, List<String> picks) {
		KhoaConfig.put(ID, "seed", seed);
		KhoaConfig.put(ID, "version", version);
		KhoaConfig.put(ID, "radius", 160);
		PICKED.set(picks);
		on = false;
		new OreGenFeature().activate(mc);
	}

	static boolean isOn() {
		return on;
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Ore Gen";
	}

	@Override
	public String description() {
		return "Enter the world seed and the Minecraft version, pick ores in Ores to show, turn the card on: the ores vanilla generation put there get an overlay "
			+ "through walls, also in chunks you have not loaded. Ore veins made by noise (big copper / iron veins) are not included; caves of unloaded chunks are "
			+ "unknown, so unloaded chunks assume solid rock below the Y limit.";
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
		timer = 0;
		result = Result.EMPTY;
		CACHE.clear();
		CONFIRMED.clear();
		if (on && seed() == null) {
			KhoaFeature.say(mc, "Ore Gen: on, but no seed is set (Config > Seed).");
		} else {
			KhoaFeature.say(mc, "Ore Gen: " + (on ? "on" : "off"));
		}
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.string("seed", "Seed", "World seed: a number, or any text (turned into a number like Minecraft does). Press Enter to apply.",
				OreGenFeature::seedText, v -> KhoaConfig.put(ID, "seed", v.trim())),
			Setting.action("use_world_seed", "World seed", "Singleplayer only: copy the seed of the world you are playing into Seed.", "Use this world's seed", () -> {
				Minecraft mc = Minecraft.getInstance();
				if (mc.getSingleplayerServer() == null) {
					KhoaFeature.say(mc, "Ore Gen: not in a singleplayer world, type the seed by hand.");
					return;
				}
				long s = mc.getSingleplayerServer().overworld().getSeed();
				KhoaConfig.put(ID, "seed", Long.toString(s));
				KhoaFeature.say(mc, "Ore Gen: seed set to " + s);
			}),
			Setting.dropdown("version", "Minecraft version", "Which version's ore generation is used. Must match the version of the world / server.", OreTable.VERSIONS,
				OreGenFeature::versionIndex, v -> KhoaConfig.put(ID, "version", OreTable.VERSIONS.get(Math.floorMod(v, OreTable.VERSIONS.size())))),
			PICKED.setting("Ores to show", "Blocks that get an overlay (diamond ore, deepslate diamond ore, ancient debris...). Shift + double click: Advanced Setting (Y level, colour). "
				+ "Empty = nothing is shown.", List.of(PickData.BLOCK)).advanced(PICKED, true),
			Setting.action("forget_cleared", "Forget mined ores", "Ores you mined, replaced or that were never there are remembered and not drawn again. "
				+ "This forgets them for the current seed, version and dimension.", "Forget", () -> {
					MEMORY.reset();
					CONFIRMED.clear();
					result = Result.EMPTY;
					timer = 0;
					KhoaFeature.say(Minecraft.getInstance(), "Ore Gen: forgot the cleared ores.");
				}),
			FinderMode.setting(ID),
			Setting.slider("outline_transparency", "Outline transparency", "Transparency of the outlines in percent: 0 = solid, 100 = invisible.", 0, 100,
				OreGenFeature::outlineTransparency, v -> KhoaConfig.put(ID, "outline_transparency", v)),
			Setting.slider("fill_transparency", "Fill transparency", "Transparency of the fill in percent: 0 = solid, 100 = invisible.", 0, 100,
				OreGenFeature::fillTransparency, v -> KhoaConfig.put(ID, "fill_transparency", v)),
			Setting.slider("limit", "Overlay limit", "Most overlays drawn at once. When there are more ores, the farthest ones are hidden.", 10, 5000,
				OreGenFeature::limit, v -> KhoaConfig.put(ID, "limit", v)),
			Setting.slider("radius", "Radius (blocks)", "How far around you ores are shown. Bigger = more chunks to calculate.", 16, 160,
				OreGenFeature::radius, v -> KhoaConfig.put(ID, "radius", v)),
			Setting.slider("solid_top", "Unloaded chunks solid up to Y", "Chunks you have not loaded have unknown caves and surface: they are assumed solid rock up to this Y. "
				+ "Higher shows more (and more wrong) ores near the surface.", 0, 200, OreGenFeature::solidTop, v -> KhoaConfig.put(ID, "solid_top", v)));
	}

	static String seedText() {
		return KhoaConfig.getString(ID, "seed", "");
	}

	/** The typed seed as a long (text is hashed like vanilla does), or null when empty. */
	static Long seed() {
		String text = seedText().trim();
		if (text.isEmpty()) {
			return null;
		}
		try {
			return Long.parseLong(text);
		} catch (NumberFormatException e) {
			return (long) text.hashCode();
		}
	}

	static int versionIndex() {
		int i = OreTable.VERSIONS.indexOf(KhoaConfig.getString(ID, "version", OreTable.VERSIONS.get(0)));
		return Math.max(i, 0);
	}

	static String version() {
		return OreTable.VERSIONS.get(versionIndex());
	}

	static int outlineTransparency() {
		return Math.max(0, Math.min(100, KhoaConfig.getInt(ID, "outline_transparency", 0)));
	}

	static int fillTransparency() {
		return Math.max(0, Math.min(100, KhoaConfig.getInt(ID, "fill_transparency", 70)));
	}

	static int limit() {
		return KhoaConfig.getInt(ID, "limit", 800);
	}

	static int radius() {
		return KhoaConfig.getInt(ID, "radius", 64);
	}

	static int solidTop() {
		return KhoaConfig.getInt(ID, "solid_top", 56);
	}

	private static int alpha(int transparency) {
		return Math.round(255 * (100 - transparency) / 100.0F);
	}

	@Override
	public void onInit() {
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			OreGenSelfTest.tick(mc);
			if (!on || mc.level == null || mc.player == null) {
				return;
			}
			if (!mc.isPaused() && timer-- <= 0) {
				timer = SCAN_PERIOD;
				result = scan(mc, mc.level, mc.player.blockPosition());
			}
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> MEMORY.save());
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
		for (Draw d : result.draws()) {
			int rgb = d.rgb() & 0xFFFFFF;
			if (FinderMode.box(mode)) {
				Gizmos.cuboid(new AABB(d.pos()).inflate(0.004), GizmoStyle.strokeAndFill((line << 24) | rgb, 2.0F, (fill << 24) | rgb)).setAlwaysOnTop();
			}
			if (from != null && line != 0) {
				FinderMode.line(from, Vec3.atCenterOf(d.pos()), (line << 24) | rgb);
			}
		}
	}

	// ---- scanning ----

	/** What the sim reads from the client world. */
	private static final class LevelTerrain implements OreSim.Terrain {
		private final ClientLevel level;
		private final Map<Block, String> names = new HashMap<>();
		private final BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();

		LevelTerrain(ClientLevel level) {
			this.level = level;
		}

		@Override
		public boolean loaded(int x, int z) {
			return level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null;
		}

		@Override
		public String block(int x, int y, int z) {
			if (y < level.getMinY() || y >= level.getMinY() + level.getHeight()) {
				return "air";
			}
			BlockState state = level.getBlockState(m.set(x, y, z));
			return names.computeIfAbsent(state.getBlock(), b -> BuiltInRegistries.BLOCK.getKey(b).getPath());
		}

		@Override
		public int surface(int x, int z) {
			LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
			return chunk == null ? level.getMinY() : chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
		}

		@Override
		public String biome(int x, int y, int z) {
			return level.getBiome(m.set(x, y, z)).unwrapKey().map(k -> k.identifier().getPath()).orElse(null);
		}
	}

	static String dimensionName(ClientLevel level) {
		if (level.dimension() == Level.OVERWORLD) {
			return "overworld";
		}
		return level.dimension() == Level.NETHER ? "nether" : null;
	}

	/** Which of the 3x3 chunks around (cx, cz) are loaded, as bits. */
	private static int signature(ClientLevel level, int cx, int cz) {
		int bits = 0;
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				bits = (bits << 1) | (level.getChunkSource().getChunkNow(cx + dx, cz + dz) != null ? 1 : 0);
			}
		}
		return bits;
	}

	private static Result scan(Minecraft mc, ClientLevel level, BlockPos center) {
		Long seed = seed();
		String dimName = dimensionName(level);
		if (seed == null || dimName == null || PICKED.isEmpty()) {
			return Result.EMPTY;
		}
		String version = version();
		OreTable.Dimension dim = OreTable.load(version).dimension(dimName);
		if (dim == null) {
			return Result.EMPTY;
		}
		String key = seed + "|" + version + "|" + dimName + "|" + solidTop() + "|" + level.getMinY() + "|" + level.getHeight();
		if (!key.equals(cacheKey)) {
			cacheKey = key;
			CACHE.clear();
			CONFIRMED.clear();
		}
		MEMORY.select(seed + "_" + version + "_" + dimName);
		int r = radius();
		int cr = (r >> 4) + 1;
		int ccx = center.getX() >> 4;
		int ccz = center.getZ() >> 4;
		OreSim sim = new OreSim(dim, dimName.equals("nether"), version.equals("26.3"), seed, level.getMinY(), level.getHeight(), solidTop(), new LevelTerrain(level));
		long start = System.nanoTime();
		List<OreSim.Placed> all = new ArrayList<>();
		boolean complete = true;
		List<int[]> order = new ArrayList<>();
		for (int dx = -cr; dx <= cr; dx++) {
			for (int dz = -cr; dz <= cr; dz++) {
				order.add(new int[] { dx, dz });
			}
		}
		order.sort((a, b) -> Integer.compare(a[0] * a[0] + a[1] * a[1], b[0] * b[0] + b[1] * b[1])); // nearest chunks first
		for (int[] d : order) {
			int cx = ccx + d[0];
			int cz = ccz + d[1];
			long ck = ChunkPos.pack(cx, cz);
			int sig = signature(level, cx, cz);
			Entry e = CACHE.get(ck);
			if (e == null || e.signature() != sig) {
				if (System.nanoTime() - start > BUDGET_NANOS) {
					complete = false;
					if (e != null) {
						all.addAll(e.placed());
					}
					continue;
				}
				e = new Entry(sig, sim.simulate(cx, cz));
				CACHE.put(ck, e);
			}
			all.addAll(e.placed());
		}
		if (!complete) {
			timer = 0; // continue next tick
		}
		CACHE.keySet().removeIf(k -> Math.abs(ChunkPos.getX(k) - ccx) > cr + 2 || Math.abs(ChunkPos.getZ(k) - ccz) > cr + 2);
		Result picked = pick(level, all, center, r);
		MEMORY.saveIfDue();
		return picked;
	}

	private record Hit(OreSim.Placed p, double distSq, String key) {
	}

	/** The nearest {@link #limit()} simulated ores that are picked, inside the radius and inside the pick's Y range. */
	private static Result pick(ClientLevel level, List<OreSim.Placed> all, BlockPos center, int radius) {
		Map<String, String> wanted = new HashMap<>();
		for (String key : PICKED.get()) {
			int colon = key.indexOf(':');
			String kind = colon < 0 ? PickData.BLOCK : key.substring(0, colon);
			String value = key.substring(colon + 1);
			if (kind.equals(PickData.BLOCK)) {
				wanted.put(value.startsWith("minecraft:") ? value.substring("minecraft:".length()) : value, key);
			}
		}
		if (wanted.isEmpty()) {
			return Result.EMPTY;
		}
		double rSq = (double) radius * radius;
		Set<Long> seen = new HashSet<>();
		List<Hit> hits = new ArrayList<>();
		for (OreSim.Placed p : all) {
			String key = wanted.get(p.block());
			if (key == null || !PICKED.advanced(key).allowsY(p.y())) {
				continue;
			}
			double dx = p.x() + 0.5 - center.getX();
			double dy = p.y() + 0.5 - center.getY();
			double dz = p.z() + 0.5 - center.getZ();
			double d = dx * dx + dy * dy + dz * dz;
			if (!seen.add(BlockPos.asLong(p.x(), p.y(), p.z())) || gone(level, p) || d > rSq) {
				continue;
			}
			hits.add(new Hit(p, d, key));
		}
		hits.sort((a, b) -> Double.compare(a.distSq(), b.distSq()));
		int limit = limit();
		List<Draw> draws = new ArrayList<>(Math.min(limit, hits.size()));
		for (int i = 0; i < hits.size() && i < limit; i++) {
			Hit h = hits.get(i);
			Integer custom = PICKED.advanced(h.key()).rgb();
			draws.add(new Draw(new BlockPos(h.p().x(), h.p().y(), h.p().z()), custom != null ? custom : defaultColor(h.p().block())));
		}
		return new Result(List.copyOf(draws));
	}

	private static String baseName(String block) {
		return block.startsWith("deepslate_") ? block.substring("deepslate_".length()) : block;
	}

	private static boolean loadedAt(ClientLevel level, int x, int z) {
		return level.getChunkSource().getChunkNow(x >> 4, z >> 4) != null;
	}

	/**
	 * True when the client can see that the simulated ore is not there: the block is not that ore (either the block itself is see-through, or it is solid and at
	 * least one face touches a see-through block, so it is not a server-side fake). Fully enclosed blocks are not judged, because anti-xray servers hide
	 * ores there. An ore the client once saw that is now something else is gone too. Gone positions are remembered for good.
	 */
	private static boolean gone(ClientLevel level, OreSim.Placed p) {
		long pos = BlockPos.asLong(p.x(), p.y(), p.z());
		if (MEMORY.contains(pos)) {
			return true;
		}
		if (p.y() < level.getMinY() || p.y() >= level.getMinY() + level.getHeight() || !loadedAt(level, p.x(), p.z())) {
			return false;
		}
		BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos(p.x(), p.y(), p.z());
		BlockState state = level.getBlockState(m);
		String name = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
		if (baseName(name).equals(baseName(p.block()))) {
			CONFIRMED.add(pos);
			return false;
		}
		boolean cleared = CONFIRMED.contains(pos) || !state.isSolidRender();
		if (!cleared) {
			for (net.minecraft.core.Direction dir : net.minecraft.core.Direction.values()) {
				m.set(p.x() + dir.getStepX(), p.y() + dir.getStepY(), p.z() + dir.getStepZ());
				if (m.getY() < level.getMinY() || m.getY() >= level.getMinY() + level.getHeight() || !loadedAt(level, m.getX(), m.getZ())) {
					continue;
				}
				if (!level.getBlockState(m).isSolidRender()) {
					cleared = true;
					break;
				}
			}
		}
		if (cleared) {
			MEMORY.add(pos);
			CONFIRMED.remove(pos);
		}
		return cleared;
	}

	/** The usual colour of an ore family; other blocks use the average colour of their texture. */
	public static int defaultColor(String block) {
		if (block.contains("diamond")) {
			return 0x2E9BFF;
		}
		if (block.contains("iron")) {
			return 0xFFFFFF;
		}
		if (block.contains("coal")) {
			return 0x000000;
		}
		if (block.contains("lapis")) {
			return 0x1B2FB5;
		}
		if (block.contains("redstone")) {
			return 0xFF1010;
		}
		if (block.contains("ancient_debris")) {
			return 0xA020F0;
		}
		if (block.contains("gold")) {
			return 0xFFD22E;
		}
		if (block.contains("copper")) {
			return 0xE8803A;
		}
		if (block.contains("emerald")) {
			return 0x17DD62;
		}
		if (block.contains("quartz")) {
			return 0xEEE6D8;
		}
		return BuiltInRegistries.BLOCK.getOptional(net.minecraft.resources.Identifier.withDefaultNamespace(block))
			.map(b -> KhoaBlockColor.averageRgb(b.defaultBlockState())).orElse(FALLBACK_RGB);
	}
}

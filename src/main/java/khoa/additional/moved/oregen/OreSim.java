package khoa.additional.moved.oregen;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.util.Mth;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.XoroshiroRandomSource;

/**
 * Re-runs vanilla's ore generation (ChunkGenerator.applyBiomeDecoration -> PlacedFeature -> OreFeature / ScatteredOreFeature, checked with javap on 26.3)
 * for one chunk and a known world seed, without a world: same random sequence (decoration seed, feature seed per index + step, placement modifiers
 * depth first, blob maths), so the positions are the ones the real generator picked.
 * <p>
 * What it cannot know: caves/aquifers/surface of chunks that are not loaded (it assumes solid stone below {@code solidTop}), the biome of unloaded
 * chunks (biome limited ores are skipped there), and noise ore veins (big copper / iron veins) which are not part of these features.
 * In loaded chunks the real blocks are read through {@link Terrain}, so the random sequence stays exact there.
 */
public final class OreSim {
	/** What the sim needs to know about the real world. All coordinates are block coordinates. */
	public interface Terrain {
		boolean loaded(int x, int z);

		/** Registry path of the block ("stone", "air", "diamond_ore"). Only called when {@link #loaded}. */
		String block(int x, int y, int z);

		/** First free y above the ocean floor (like Heightmap OCEAN_FLOOR). Only called when {@link #loaded}. */
		int surface(int x, int z);

		/** Biome id path ("plains"), or null when unknown. Only called when {@link #loaded}. */
		String biome(int x, int y, int z);
	}

	/** One ore block the generator placed. */
	public record Placed(int x, int y, int z, String block) {
	}

	private static final int NONE = 0;
	private static final int STONE = 1;
	private static final int DEEP = 2;
	private static final int NETHER = 3;

	private final OreTable.Dimension dim;
	private final boolean nether;
	private final boolean heightVariants;
	private final long seed;
	private final int minY;
	private final int height;
	private final int solidTop;
	private final Terrain terrain;

	private WorldgenRandom random;
	private Map<Long, String> placed;
	private List<Placed> out;

	/**
	 * @param heightVariants 26.3+: stone / deepslate ore variant is chosen by height (y &gt;= 0 stone) instead of by the replaced block
	 * @param solidTop       unloaded chunks are assumed to be solid up to this y
	 */
	public OreSim(OreTable.Dimension dim, boolean nether, boolean heightVariants, long seed, int minY, int height, int solidTop, Terrain terrain) {
		this.dim = dim;
		this.nether = nether;
		this.heightVariants = heightVariants;
		this.seed = seed;
		this.minY = minY;
		this.height = height;
		this.solidTop = solidTop;
		this.terrain = terrain;
	}

	/** Every ore (and filler blob block that is not just stone-like) the chunk's decoration places, including blocks that reach into neighbours. */
	public List<Placed> simulate(int chunkX, int chunkZ) {
		random = new WorldgenRandom(new XoroshiroRandomSource(0L));
		placed = new HashMap<>();
		out = new ArrayList<>();
		int originX = chunkX << 4;
		int originZ = chunkZ << 4;
		long decoration = random.setDecorationSeed(seed, originX, originZ);
		for (OreTable.Feature f : dim.features()) {
			random.setFeatureSeed(decoration, f.index(), f.step());
			run(f, 0, originX, minY, originZ);
		}
		return out;
	}

	// ---- placement modifiers (depth first, like FeaturePlacer) ----

	private void run(OreTable.Feature f, int i, int x, int y, int z) {
		List<OreTable.Modifier> mods = f.modifiers();
		if (i == mods.size()) {
			if (f.scattered()) {
				placeScattered(f, x, y, z);
			} else {
				placeBlob(f, x, y, z);
			}
			return;
		}
		OreTable.Modifier m = mods.get(i);
		switch (m.kind()) {
			case COUNT -> {
				int n = m.count().sample(random);
				for (int k = 0; k < n; k++) {
					run(f, i + 1, x, y, z);
				}
			}
			case IN_SQUARE -> {
				int nx = random.nextInt(16) + x;
				int nz = random.nextInt(16) + z;
				run(f, i + 1, nx, y, nz);
			}
			case RARITY -> {
				if (random.nextFloat() < 1.0F / m.chance()) {
					run(f, i + 1, x, y, z);
				}
			}
			case HEIGHT -> run(f, i + 1, x, sampleHeight(m), z);
			case BIOME -> {
				if (biomeAllows(f, x, y, z)) {
					run(f, i + 1, x, y, z);
				}
			}
		}
	}

	private int sampleHeight(OreTable.Modifier m) {
		int lo = m.min().resolve(minY, height);
		int hi = m.max().resolve(minY, height);
		if (lo > hi) {
			return lo;
		}
		if (!m.trapezoid()) {
			return random.nextInt(hi - lo + 1) + lo;
		}
		int span = hi - lo; // plateau is 0 in every ore feature
		int l = span / 2;
		int mm = span - l;
		return lo + (random.nextInt(mm + 1)) + (random.nextInt(l + 1));
	}

	private boolean biomeAllows(OreTable.Feature f, int x, int y, int z) {
		if (f.biomes() == null) {
			return true;
		}
		if (!terrain.loaded(x, z)) {
			return false; // biome unknown
		}
		String biome = terrain.biome(x, y, z);
		return biome != null && f.biomes().contains(biome);
	}

	// ---- world model ----

	private int kindAt(int x, int y, int z) {
		String occupied = placed.get(BlockPos.asLong(x, y, z));
		if (occupied != null) {
			return switch (occupied) {
				case "granite", "diorite", "andesite" -> STONE;
				case "tuff" -> DEEP;
				default -> NONE;
			};
		}
		if (terrain.loaded(x, z)) {
			return realKind(terrain.block(x, y, z));
		}
		if (nether) {
			return y > 4 && y <= solidTop ? NETHER : NONE;
		}
		return y > solidTop ? NONE : y < 0 ? DEEP : STONE;
	}

	private static int realKind(String name) {
		switch (name) {
			case "stone", "granite", "diorite", "andesite":
				return STONE;
			case "deepslate", "tuff":
				return DEEP;
			case "netherrack", "basalt", "blackstone":
				return NETHER;
			default:
				break;
		}
		if (name.startsWith("deepslate_") || name.equals("infested_deepslate")) {
			return DEEP;
		}
		if (name.startsWith("nether_") || name.equals("ancient_debris")) {
			return NETHER;
		}
		if (name.endsWith("_ore") || name.equals("infested_stone")) {
			return STONE;
		}
		return NONE;
	}

	private boolean isAir(int x, int y, int z) {
		if (placed.containsKey(BlockPos.asLong(x, y, z))) {
			return false;
		}
		if (terrain.loaded(x, z)) {
			String n = terrain.block(x, y, z);
			return n.equals("air") || n.equals("cave_air") || n.equals("void_air");
		}
		return kindAt(x, y, z) == NONE;
	}

	private boolean accepts(int kind) {
		return nether ? kind == NETHER : kind == STONE || kind == DEEP;
	}

	private String variant(OreTable.Feature f, int kind, int y) {
		List<String> b = f.blocks();
		if (b.size() < 2) {
			return b.get(0);
		}
		boolean deep = heightVariants ? y < 0 : kind == DEEP;
		return deep ? b.get(1) : b.get(0);
	}

	/** AbstractOreFeature.canPlaceOre: target test, then the air-exposure roll (one nextFloat when 0 &lt; chance &lt; 1), then the air check. */
	private boolean canPlace(OreTable.Feature f, int x, int y, int z, int kind) {
		if (!accepts(kind)) {
			return false;
		}
		float chance = f.discard();
		boolean skipAirCheck;
		if (chance <= 0.0F) {
			skipAirCheck = true;
		} else if (chance >= 1.0F) {
			skipAirCheck = false;
		} else {
			skipAirCheck = random.nextFloat() >= chance;
		}
		if (skipAirCheck) {
			return true;
		}
		return !(isAir(x + 1, y, z) || isAir(x - 1, y, z) || isAir(x, y + 1, z) || isAir(x, y - 1, z) || isAir(x, y, z + 1) || isAir(x, y, z - 1));
	}

	private void put(OreTable.Feature f, int x, int y, int z, int kind) {
		String block = variant(f, kind, y);
		placed.put(BlockPos.asLong(x, y, z), block);
		switch (block) {
			case "dirt", "gravel", "granite", "diorite", "andesite", "tuff", "clay", "magma_block", "soul_sand", "blackstone":
				break; // fillers: they block / feed later features but are not worth drawing
			default:
				out.add(new Placed(x, y, z, block));
		}
	}

	// ---- ScatteredOreFeature (ancient debris) ----

	private void placeScattered(OreTable.Feature f, int ox, int oy, int oz) {
		int count = random.nextInt(f.size() + 1);
		for (int i = 0; i < count; i++) {
			int dist = Math.min(i, 7);
			int x = ox + offset(dist);
			int y = oy + offset(dist);
			int z = oz + offset(dist);
			if (y < minY || y >= minY + height) {
				continue; // setBlock / getBlockState outside the world: the real call fails without using the random
			}
			int kind = kindAt(x, y, z);
			if (canPlace(f, x, y, z, kind)) {
				put(f, x, y, z, kind);
			}
		}
	}

	private int offset(int max) {
		return Math.round((random.nextFloat() - random.nextFloat()) * max);
	}

	// ---- OreFeature ----

	private void placeBlob(OreTable.Feature f, int ox, int oy, int oz) {
		RandomSource r = random;
		int size = f.size();
		float angle = r.nextFloat() * (float) Math.PI;
		float g = size / 8.0F;
		int i = Mth.ceil((size / 16.0F * 2.0F + 1.0F) / 2.0F);
		double x1 = ox + Math.sin(angle) * g;
		double x2 = ox - Math.sin(angle) * g;
		double z1 = oz + Math.cos(angle) * g;
		double z2 = oz - Math.cos(angle) * g;
		double y1 = oy + r.nextInt(3) - 2;
		double y2 = oy + r.nextInt(3) - 2;
		int xStart = ox - Mth.ceil(g) - i;
		int yStart = oy - 2 - i;
		int zStart = oz - Mth.ceil(g) - i;
		int width = 2 * (Mth.ceil(g) + i);
		int tall = 2 * (2 + i);
		for (int s = xStart; s <= xStart + width; s++) {
			for (int t = zStart; t <= zStart + width; t++) {
				if (yStart <= surface(s, t)) {
					doPlace(f, x1, x2, z1, z2, y1, y2, xStart, yStart, zStart, width, tall);
					return;
				}
			}
		}
	}

	/** OCEAN_FLOOR_WG height of the column. Unloaded: the assumed solid top. */
	private int surface(int x, int z) {
		return terrain.loaded(x, z) ? terrain.surface(x, z) : solidTop + 1;
	}

	private void doPlace(OreTable.Feature f, double x1, double x2, double z1, double z2, double y1, double y2, int xStart, int yStart, int zStart, int width,
		int tall) {
		RandomSource r = random;
		int size = f.size();
		BitSet bits = new BitSet(width * tall * width);
		double[] data = new double[size * 4];
		for (int n = 0; n < size; n++) {
			float t = (float) n / (float) size;
			double d = Mth.lerp((double) t, x1, x2);
			double e = Mth.lerp((double) t, y1, y2);
			double g = Mth.lerp((double) t, z1, z2);
			double h = r.nextDouble() * size / 16.0;
			double radius = ((Mth.sin((double) ((float) Math.PI * t)) + 1.0F) * h + 1.0) / 2.0;
			data[n * 4] = d;
			data[n * 4 + 1] = e;
			data[n * 4 + 2] = g;
			data[n * 4 + 3] = radius;
		}
		for (int n = 0; n < size - 1; n++) {
			if (data[n * 4 + 3] <= 0.0) {
				continue;
			}
			for (int o = n + 1; o < size; o++) {
				if (data[o * 4 + 3] <= 0.0) {
					continue;
				}
				double dx = data[n * 4] - data[o * 4];
				double dy = data[n * 4 + 1] - data[o * 4 + 1];
				double dz = data[n * 4 + 2] - data[o * 4 + 2];
				double dr = data[n * 4 + 3] - data[o * 4 + 3];
				if (dr * dr > dx * dx + dy * dy + dz * dz) {
					if (dr > 0.0) {
						data[o * 4 + 3] = -1.0;
					} else {
						data[n * 4 + 3] = -1.0;
					}
				}
			}
		}
		for (int n = 0; n < size; n++) {
			double rad = data[n * 4 + 3];
			if (rad < 0.0) {
				continue;
			}
			double e = data[n * 4];
			double fy = data[n * 4 + 1];
			double g = data[n * 4 + 2];
			int p = Math.max(Mth.floor(e - rad), xStart);
			int q = Math.max(Mth.floor(fy - rad), yStart);
			int rr = Math.max(Mth.floor(g - rad), zStart);
			int s = Math.max(Mth.floor(e + rad), p);
			int tt = Math.max(Mth.floor(fy + rad), q);
			int u = Math.max(Mth.floor(g + rad), rr);
			for (int v = p; v <= s; v++) {
				double w = (v + 0.5 - e) / rad;
				if (w * w >= 1.0) {
					continue;
				}
				for (int x = q; x <= tt; x++) {
					double y = (x + 0.5 - fy) / rad;
					if (w * w + y * y >= 1.0) {
						continue;
					}
					for (int z = rr; z <= u; z++) {
						double aa = (z + 0.5 - g) / rad;
						if (w * w + y * y + aa * aa >= 1.0 || x < minY || x >= minY + height) {
							continue;
						}
						int index = v - xStart + (x - yStart) * width + (z - zStart) * width * tall;
						if (bits.get(index)) {
							continue;
						}
						bits.set(index);
						int kind = kindAt(v, x, z);
						if (canPlace(f, v, x, z, kind)) {
							put(f, v, x, z, kind);
						}
					}
				}
			}
		}
	}
}

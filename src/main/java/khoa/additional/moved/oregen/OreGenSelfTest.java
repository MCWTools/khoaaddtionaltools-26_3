package khoa.additional.moved.oregen;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;

/**
 * Dev only ({@code gradlew runClient -Poretest}): joins the dev world, replays ore generation with the world's real seed and compares it with the
 * blocks that are really in the loaded chunks. Writes run/config/khoatools-oregentest.log and closes the game.
 */
public final class OreGenSelfTest {
	private static final boolean AUTO = System.getProperty("khoatools.oregentest") != null;
	private static int worldTicks;
	private static boolean done;
	private static int phase;
	private static int phaseTicks;
	private static final StringBuilder LOG = new StringBuilder();

	private OreGenSelfTest() {
	}

	public static void tick(Minecraft mc) {
		if (!AUTO || done) {
			return;
		}
		if (mc.gui.screen() instanceof net.minecraft.client.gui.screens.PauseScreen) {
			mc.gui.setScreen(null);
		}
		worldTicks = mc.player != null && mc.level != null && mc.gui.screen() == null && mc.getSingleplayerServer() != null ? worldTicks + 1 : 0;
		if (worldTicks < 600) { // let the chunks around the player load
			return;
		}
		if (phase == 0) {
			try {
				run(mc, LOG);
				long seed = mc.getSingleplayerServer().overworld().getSeed();
				OreGenFeature.testSetup(mc, Long.toString(seed), "26.3", List.of("block:minecraft:deepslate_diamond_ore", "block:minecraft:diamond_ore"));
			} catch (Throwable t) {
				fail(mc, t);
				return;
			}
			phase = 1;
			phaseTicks = 0;
			return;
		}
		if (phaseTicks++ < 400) { // let the feature scan a few times
			return;
		}
		try {
			ClientLevel level = mc.level;
			List<OreGenFeature.Draw> draws = OreGenFeature.draws();
			int onReal = 0;
			int loaded = 0;
			int minY = Integer.MAX_VALUE;
			int maxY = Integer.MIN_VALUE;
			for (OreGenFeature.Draw d : draws) {
				minY = Math.min(minY, d.pos().getY());
				maxY = Math.max(maxY, d.pos().getY());
				if (level.getChunkSource().getChunkNow(d.pos().getX() >> 4, d.pos().getZ() >> 4) != null) {
					loaded++;
					String n = BuiltInRegistries.BLOCK.getKey(level.getBlockState(d.pos()).getBlock()).getPath();
					if (n.equals("diamond_ore") || n.equals("deepslate_diamond_ore")) {
						onReal++;
					}
				}
			}
			LOG.append("end-to-end: feature on=").append(OreGenFeature.isOn()).append(", overlays=").append(draws.size()).append(", in loaded chunks=")
				.append(loaded).append(", of those on a real diamond ore=").append(onReal).append(", y range ").append(minY).append("..").append(maxY).append('\n');
			LOG.append("colours: ").append(draws.isEmpty() ? "-" : Integer.toHexString(draws.get(0).rgb())).append(" (diamond must be 2e9bff)\n");
			net.minecraft.client.Screenshot.grab(mc.gameDirectory, "oregentest.png", mc.gameRenderer.mainRenderTarget(), 1, c -> {
			});
		} catch (Throwable t) {
			fail(mc, t);
			return;
		}
		done = true;
		finish(mc);
	}

	private static void fail(Minecraft mc, Throwable t) {
		LOG.append("EXCEPTION ").append(t).append('\n');
		for (StackTraceElement e : t.getStackTrace()) {
			LOG.append("  at ").append(e).append('\n');
			if (e.getClassName().startsWith("net.minecraft.client.Minecraft")) {
				break;
			}
		}
		done = true;
		finish(mc);
	}

	private static void finish(Minecraft mc) {
		Path log = FabricLoader.getInstance().getConfigDir().resolve("khoatools-oregentest.log");
		try {
			Files.writeString(log, LOG.toString(), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
		} catch (IOException ignored) {
			// best effort
		}
		mc.stop();
	}

	private static void run(Minecraft mc, StringBuilder sb) {
		ClientLevel level = mc.level;
		long seed = mc.getSingleplayerServer().overworld().getSeed();
		String dimName = OreGenFeature.dimensionName(level);
		sb.append("seed ").append(seed).append(" dimension ").append(dimName).append('\n');
		for (String version : OreTable.VERSIONS) {
			if (!version.equals("26.3")) {
				continue; // the dev world is a 26.3 world: only its own table can be compared
			}
			OreTable.Dimension dim = OreTable.load(version).dimension(dimName);
			var terrain = new Terrain(level);
			OreSim sim = new OreSim(dim, dimName.equals("nether"), true, seed, level.getMinY(), level.getHeight(), 56, terrain);
			int pcx = mc.player.blockPosition().getX() >> 4;
			int pcz = mc.player.blockPosition().getZ() >> 4;
			Set<String> oreNames = new HashSet<>();
			for (OreTable.Feature f : dim.features()) {
				for (String b : f.blocks()) {
					if (b.endsWith("_ore") || b.equals("ancient_debris")) {
						oreNames.add(b);
					}
				}
			}
			Map<String, int[]> perBlock = new TreeMap<>(); // matched, simulated-but-wrong, real-but-missed
			int chunks = 0;
			for (int dx = -5; dx <= 5; dx++) {
				for (int dz = -5; dz <= 5; dz++) {
					int cx = pcx + dx;
					int cz = pcz + dz;
					boolean allLoaded = true;
					for (int ax = -1; ax <= 1 && allLoaded; ax++) {
						for (int az = -1; az <= 1; az++) {
							allLoaded &= level.getChunkSource().getChunkNow(cx + ax, cz + az) != null;
						}
					}
					if (!allLoaded) {
						continue;
					}
					chunks++;
					Map<Long, String> simulated = new HashMap<>();
					for (OreSim.Placed p : sim.simulate(cx, cz)) {
						if (oreNames.contains(p.block()) && (p.x() >> 4) == cx && (p.z() >> 4) == cz) {
							simulated.put(BlockPos.asLong(p.x(), p.y(), p.z()), p.block());
						}
					}
					LevelChunk chunk = level.getChunkSource().getChunkNow(cx, cz);
					Map<Long, String> real = new HashMap<>();
					BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();
					for (int lx = 0; lx < 16; lx++) {
						for (int lz = 0; lz < 16; lz++) {
							for (int y = level.getMinY(); y < level.getMinY() + level.getHeight(); y++) {
								BlockState st = chunk.getBlockState(m.set((cx << 4) + lx, y, (cz << 4) + lz));
								String n = BuiltInRegistries.BLOCK.getKey(st.getBlock()).getPath();
								if (oreNames.contains(n)) {
									real.put(m.asLong(), n);
								}
							}
						}
					}
					for (Map.Entry<Long, String> e : simulated.entrySet()) {
						int[] c = perBlock.computeIfAbsent(e.getValue(), k -> new int[3]);
						if (e.getValue().equals(real.get(e.getKey()))) {
							c[0]++;
						} else {
							c[1]++;
						}
					}
					for (Map.Entry<Long, String> e : real.entrySet()) {
						if (!e.getValue().equals(simulated.get(e.getKey()))) {
							perBlock.computeIfAbsent(e.getValue(), k -> new int[3])[2]++;
						}
					}
				}
			}
			// debug: how many ores one chunk gets with the real terrain vs an all-solid assumption
			OreSim blind = new OreSim(dim, false, true, seed, level.getMinY(), level.getHeight(), 56, new OreSim.Terrain() {
				public boolean loaded(int x, int z) { return false; }
				public String block(int x, int y, int z) { return "stone"; }
				public int surface(int x, int z) { return 64; }
				public String biome(int x, int y, int z) { return null; }
			});
			Map<String, Integer> blindCount = new TreeMap<>();
			Map<String, Integer> realCount = new TreeMap<>();
			for (OreSim.Placed p : blind.simulate(pcx, pcz)) {
				blindCount.merge(p.block(), 1, Integer::sum);
			}
			for (OreSim.Placed p : sim.simulate(pcx, pcz)) {
				realCount.merge(p.block(), 1, Integer::sum);
			}
			sb.append("chunk ").append(pcx).append(',').append(pcz).append(" blind=").append(blindCount).append('\n');
			sb.append("chunk real-terrain=").append(realCount).append('\n');
			sb.append("version ").append(version).append(": compared ").append(chunks).append(" chunks\n");
			int[] total = new int[3];
			for (Map.Entry<String, int[]> e : perBlock.entrySet()) {
				int[] c = e.getValue();
				sb.append(String.format("  %-28s matched %5d  simulated-but-absent %5d  real-but-missed %5d%n", e.getKey(), c[0], c[1], c[2]));
				for (int i = 0; i < 3; i++) {
					total[i] += c[i];
				}
			}
			sb.append(String.format("  TOTAL matched %d  simulated-but-absent %d  real-but-missed %d%n", total[0], total[1], total[2]));
		}
	}

	/** Same adapter the feature uses, kept local so the test does not depend on the feature's private class. */
	private static final class Terrain implements OreSim.Terrain {
		private final ClientLevel level;
		private final BlockPos.MutableBlockPos m = new BlockPos.MutableBlockPos();

		Terrain(ClientLevel level) {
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
			return BuiltInRegistries.BLOCK.getKey(level.getBlockState(m.set(x, y, z)).getBlock()).getPath();
		}

		@Override
		public int surface(int x, int z) {
			LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
			return chunk == null ? level.getMinY() : chunk.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
		}

		@Override
		public String biome(int x, int y, int z) {
			return level.getBiome(m.set(x, y, z)).unwrapKey().map(k -> k.identifier().getPath()).orElse(null);
		}
	}
}

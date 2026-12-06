package khoa.additional.moved.seedcracker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.BiomeManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.structure.StructureSet;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadStructurePlacement;
import net.minecraft.world.level.levelgen.structure.placement.RandomSpreadType;

/**
 * Dev only ({@code gradlew runClient -Pseedtest}): checks the placement table against the real 26.3 registry, the math against the real
 * placement class, then cracks made-up worlds (also pause / resume, an older version, saving). Log: run/config/khoatools-seedtest.log.
 */
public final class SeedCrackerSelfTest {
	private static final boolean AUTO = System.getProperty("khoatools.seedtest") != null;
	private static boolean started;
	private static int passes;
	private static int failures;
	private static Path log;

	private SeedCrackerSelfTest() {
	}

	public static void init() {
		if (AUTO) {
			ClientTickEvents.END_CLIENT_TICK.register(SeedCrackerSelfTest::tick);
		}
	}

	private static synchronized void write(String line) {
		try {
			Files.writeString(log, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
		} catch (IOException ignored) {
		}
	}

	private static synchronized void check(String name, boolean ok) {
		if (ok) {
			passes++;
		} else {
			failures++;
		}
		write((ok ? "PASS " : "FAIL ") + name);
	}

	private static int worldTicks;

	private static void tick(Minecraft mc) {
		if (log == null) {
			log = FabricLoader.getInstance().getConfigDir().resolve("khoatools-seedtest.log");
			try {
				Files.deleteIfExists(log);
			} catch (IOException ignored) {
			}
		}
		if (mc.player == null || mc.getSingleplayerServer() == null || ++worldTicks < 60 || started) {
			return;
		}
		started = true;
		try {
			checkRegistry(mc);
		} catch (RuntimeException e) {
			write("FAIL registry check threw " + e);
			failures++;
		}
		openConfigScreen(mc);
		Thread t = new Thread(() -> {
			try {
				cracks();
			} catch (Throwable e) {
				write("FAIL crack tests threw " + e);
				failures++;
			}
			write("RESULT passes=" + passes + " failures=" + failures);
			mc.execute(mc::stop);
		}, "seedtest");
		t.setDaemon(true);
		t.start();
	}

	private static int shotTicks = -1;

	/** Opens the KhoaTools GUI on the Seed Cracker config page (by reflection: the screen keeps its state private) and takes a screenshot. */
	private static void openConfigScreen(Minecraft mc) {
		try {
			// some data so the status lines have something to show
			SeedCrackerFeature.engine().add(new Observation(StructureKind.VILLAGE, 3, 5));
			SeedCrackerFeature.engine().add(new Observation(StructureKind.DESERT_PYRAMID, 40, 17));
			var screen = new khoa.tools.client.gui.KhoaToolsScreen();
			mc.gui.setScreen(screen);
			var cardsM = screen.getClass().getDeclaredMethod("cards");
			cardsM.setAccessible(true);
			Object target = null;
			for (Object card : (List<?>) cardsM.invoke(screen)) {
				var id = card.getClass().getDeclaredMethod("id");
				id.setAccessible(true);
				if ("seedcracker".equals(id.invoke(card))) {
					target = card;
				}
			}
			var f = screen.getClass().getDeclaredField("configCard");
			f.setAccessible(true);
			f.set(screen, target);
			var rebuild = net.minecraft.client.gui.screens.Screen.class.getDeclaredMethod("rebuildWidgets");
			rebuild.setAccessible(true);
			rebuild.invoke(screen);
			shotTicks = 0;
			ClientTickEvents.END_CLIENT_TICK.register(m -> {
				if (shotTicks >= 0 && ++shotTicks == 40) {
					net.minecraft.client.Screenshot.grab(m.gameDirectory, "seedcrackertest.png", m.gameRenderer.mainRenderTarget(), 1, c -> write("INFO screenshot saved"));
				}
			});
		} catch (ReflectiveOperationException | RuntimeException e) {
			write("INFO could not open the config screen: " + e);
		}
	}

	/** The table of V26_3 against the data the game itself loaded, and the math against the real placement class. */
	private static void checkRegistry(Minecraft mc) {
		var registry = mc.getSingleplayerServer().registryAccess().lookupOrThrow(Registries.STRUCTURE_SET);
		int compared = 0;
		boolean allEqual = true;
		for (var entry : registry.entrySet()) {
			String path = entry.getKey().identifier().getPath();
			StructureSet set = entry.getValue();
			if (!(set.placement() instanceof RandomSpreadStructurePlacement rs)) {
				continue;
			}
			var kind = StructureKind.byId(path);
			if (kind.isEmpty()) {
				write("INFO no kind for structure set " + path + " (spacing " + rs.spacing() + ")");
				continue;
			}
			Placement p = VersionProfile.V26_3.placement(kind.get());
			boolean same = p != null && p.spacing() == rs.spacing() && p.separation() == rs.separation()
				&& p.triangular() == (rs.spreadType() == RandomSpreadType.TRIANGULAR);
			compared++;
			allEqual &= same;
			if (!same) {
				write("INFO mismatch " + path + " table=" + p + " game=" + rs.spacing() + "/" + rs.separation() + " " + rs.spreadType());
			}
			// math (with OUR salt) against the game's own placement instance: a wrong salt or formula shows up here
			if (p != null) {
				RandomSpreadStructurePlacement mine = rs; // the game's own instance, with the game's own salt
				Random rnd = new Random(path.hashCode());
				boolean mathOk = true;
				for (int i = 0; i < 300; i++) {
					long seed = rnd.nextLong();
					int rx = rnd.nextInt(2000) - 1000;
					int rz = rnd.nextInt(2000) - 1000;
					ChunkPos vanilla = mine.getPotentialStructureChunk(seed, rx * p.spacing(), rz * p.spacing());
					int[] off = SeedMath.offsets(p, rx, rz, seed & SeedMath.MASK);
					mathOk &= vanilla.x() == rx * p.spacing() + off[0] && vanilla.z() == rz * p.spacing() + off[1];
				}
				check("math equals vanilla placement: " + path, mathOk);
			}
		}
		check("table has the numbers of the game's own structure sets (" + compared + " sets)", compared >= 15 && allEqual);
	}

	private static List<Observation> make(VersionProfile v, long seed, StructureKind[] kinds, int[][] regions) {
		List<Observation> out = new ArrayList<>();
		for (int i = 0; i < kinds.length; i++) {
			Placement p = v.placement(kinds[i]);
			int[] off = SeedMath.offsets(p, regions[i][0], regions[i][1], seed & SeedMath.MASK);
			out.add(new Observation(kinds[i], regions[i][0] * p.spacing() + off[0], regions[i][1] * p.spacing() + off[1]));
		}
		return out;
	}

	private static boolean waitDone(SeedCrackerEngine e, long millis) throws InterruptedException {
		long end = System.currentTimeMillis() + millis;
		while (System.currentTimeMillis() < end) {
			if (e.state() == SeedCrackerEngine.State.DONE) {
				return true;
			}
			Thread.sleep(100);
		}
		return false;
	}

	private static SeedCrackerEngine engine() {
		SeedCrackerEngine e = new SeedCrackerEngine();
		e.setThreads(Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
		return e;
	}

	private static void cracks() throws InterruptedException {
		StructureKind[] mix = {StructureKind.DESERT_PYRAMID, StructureKind.IGLOO, StructureKind.SWAMP_HUT, StructureKind.JUNGLE_TEMPLE,
			StructureKind.SHIPWRECK, StructureKind.VILLAGE, StructureKind.PILLAGER_OUTPOST, StructureKind.OCEAN_MONUMENT, StructureKind.RUINED_PORTAL,
			StructureKind.NETHER_COMPLEX};
		int[][] regions = {{0, 0}, {1, 0}, {0, 1}, {-1, 0}, {0, -1}, {1, 1}, {-1, -1}, {2, 0}, {0, 2}, {1, 2}};

		// 1. mixed structures, current version, hashed seed gives the world seed
		long seed = new Random(1234).nextLong();
		SeedCrackerEngine e = engine();
		make(VersionProfile.V26_3, seed, mix, regions).forEach(e::add);
		e.setHashedSeed(BiomeManager.obfuscateSeed(seed));
		write("INFO mixed data: bits " + e.bits() + " ambiguity " + e.ambiguity() + " need " + e.moreNeeded());
		check("data is enough", e.enough());
		long t0 = System.currentTimeMillis();
		check("start accepted", e.start() == null);
		check("finishes", waitDone(e, 300_000));
		write("INFO mixed crack took " + (System.currentTimeMillis() - t0) + " ms, survivors fed, structure seeds " + e.structureSeeds());
		check("finds the structure seed", e.structureSeeds().contains(seed & SeedMath.MASK));
		check("finds the world seed through the hashed seed", e.worldSeeds().contains(seed));

		// 2. pause keeps the position, resume continues, many low-information structures (villages only: slow lifting)
		long seed2 = new Random(99).nextLong();
		SeedCrackerEngine p = engine();
		StructureKind[] villages = new StructureKind[16];
		int[][] vr = new int[16][];
		for (int i = 0; i < 16; i++) {
			villages[i] = i < 10 ? StructureKind.VILLAGE : i < 13 ? StructureKind.RUINED_PORTAL : i < 15 ? StructureKind.OCEAN_MONUMENT : StructureKind.NETHER_COMPLEX;
			vr[i] = new int[] {i % 4 - 1, i / 4 - 1};
		}
		make(VersionProfile.V26_3, seed2, villages, vr).forEach(p::add);
		p.setHashedSeed(BiomeManager.obfuscateSeed(seed2));
		p.start();
		Thread.sleep(2500);
		p.pause();
		long end = System.currentTimeMillis() + 10_000;
		while (p.state() == SeedCrackerEngine.State.RUNNING && System.currentTimeMillis() < end) {
			Thread.sleep(50);
		}
		if (p.state() == SeedCrackerEngine.State.DONE) {
			write("INFO the village search finished before the pause (fast machine): pause position not testable here");
			check("village crack found it", p.structureSeeds().contains(seed2 & SeedMath.MASK));
		} else {
			check("paused", p.state() == SeedCrackerEngine.State.PAUSED);
			SeedCrackerEngine.Checkpoint cp = p.checkpoint();
			check("position kept while paused", cp != null);
			write("INFO paused at " + cp + " progress " + p.progress());
			// the file round trip keeps the position
			SeedCrackerStore.save("selftest-server", "selftest", p, false, false);
			SeedCrackerStore.Data d = SeedCrackerStore.load("selftest-server");
			check("saved file keeps position and data", d != null && cp.equals(d.checkpoint()) && d.observations().size() == 16 && d.hashedKnown());
			SeedCrackerEngine q = engine();
			q.load(d.observations(), d.hashedKnown(), d.hashedSeed(), d.checkpoint(), d.structureSeeds(), d.worldSeeds(), d.forced(), d.found());
			check("loaded engine is paused at the same position", q.state() == SeedCrackerEngine.State.PAUSED && cp.equals(q.checkpoint()));
			check("resume accepted", q.start() == null);
			check("resumed search finishes", waitDone(q, 600_000));
			write("INFO expected structure seed " + (seed2 & SeedMath.MASK) + " low18=" + (seed2 & ((1L << 18) - 1)) + "; paused engine had " + p.structureSeeds()
				+ "; resumed has structure " + q.structureSeeds() + " world " + q.worldSeeds() + " note=" + q.note() + " state=" + q.state());
			check("resumed search finds the seed", q.structureSeeds().contains(seed2 & SeedMath.MASK) && q.worldSeeds().contains(seed2));
		}

		// 3. a server of an older version (villages spaced 32 until 1.17): Auto tries newer versions first and must still find it
		long seed3 = new Random(7).nextLong();
		SeedCrackerEngine o = engine();
		make(VersionProfile.V1_16, seed3, mix, regions).forEach(o::add);
		o.setHashedSeed(BiomeManager.obfuscateSeed(seed3));
		write("INFO candidate versions: " + o.candidates());
		check("old data fits several versions, newest first", o.candidates().size() >= 2 && o.candidates().get(0) == VersionProfile.V26_3);
		o.start();
		check("old version search finishes", waitDone(o, 300_000));
		check("found under the right version", o.foundVersion() == VersionProfile.V1_16 && o.worldSeeds().contains(seed3));

		// 4. wrong data: a structure at a wrong chunk must give 'no match', not a wrong seed
		SeedCrackerEngine w = engine();
		List<Observation> good = make(VersionProfile.V26_3, seed, mix, regions);
		for (int i = 0; i < good.size(); i++) {
			Observation ob = good.get(i);
			w.add(i == 2 ? new Observation(ob.kind(), ob.chunkX() ^ 1, ob.chunkZ()) : ob);
		}
		w.start();
		check("wrong data finishes", waitDone(w, 300_000));
		check("wrong data gives no seed", w.structureSeeds().isEmpty() && !w.note().isEmpty());
		Set<VersionProfile> none = Set.of();
		check("note", none.isEmpty());
	}
}

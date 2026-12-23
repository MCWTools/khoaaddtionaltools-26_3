package khoa.additional.moved.seedcracker.scx;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;

import khoa.tools.client.config.KhoaCheat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds structure starts by their blocks in the chunks the server sent (the server never tells the client where structures are). The block patterns are the
 * finders of SeedcrackerX 2.16 (MIT, KaptainWutax), see {@link Finder}. A chunk is checked once, as soon as it and its 8 neighbours are loaded,
 * because a structure is only complete once all chunks it touches are loaded (so the outermost ring of your render distance is not checked). Work is cut into slices of a few milliseconds per tick.
 */
public final class StructureDetector {
	private static final Logger LOG = LoggerFactory.getLogger("khoaadditionaltools/structure-detector");
	private static final long BUDGET_NANOS = 5_000_000L;

	private static final List<BiFunction<Level, ChunkPos, List<Finder>>> BUILDERS = List.of(
		DesertPyramidFinder::create, JunglePyramidFinder::create, IglooFinder::create, SwampHutFinder::create, OutpostFinder::create,
		MonumentFinder::create, ShipwreckFinder::create, EndCityFinder::create, TrialChambersFinder::create);

	/** A finder built once at chunk 0 0 and the chunk offset it was built for; it is moved to the chunk being checked. */
	private record Proto(Finder finder, int dx, int dz) {
	}

	private static final List<Proto> PROTOS = new ArrayList<>();
	/** Chunks already checked with their whole 3x3 neighbourhood loaded. */
	private static final Set<Long> DONE = new HashSet<>();
	private static final ArrayDeque<Long> QUEUE = new ArrayDeque<>();
	private static final Set<Long> PENDING = new HashSet<>();
	private static boolean enabled = true;
	private static ClientLevel level;
	private static long checked;

	private StructureDetector() {
	}

	public static void setEnabled(boolean value) {
		enabled = value;
		if (!value) {
			clear();
		}
	}

	public static boolean enabled() {
		return enabled;
	}

	/** Chunks waiting to be checked. */
	public static int queued() {
		return QUEUE.size();
	}

	/** How many chunk checks ran since the game started (self test and status text). */
	public static long checked() {
		return checked;
	}

	public static void init() {
		ClientChunkEvents.CHUNK_LOAD.register((lvl, chunk) -> {
			if (active() && lvl == Minecraft.getInstance().level) {
				enqueueAround(chunk.getPos().x(), chunk.getPos().z());
			}
		});
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> clear());
		ClientTickEvents.END_CLIENT_TICK.register(StructureDetector::tick);
	}

	/** Check every chunk the client has loaded again (after the setting was turned on, or by the Rescan button). */
	public static void rescanLoaded(Minecraft mc) {
		if (mc.level == null || mc.player == null) {
			return;
		}
		DONE.clear();
		int r = mc.options.getEffectiveRenderDistance() + 2;
		int px = mc.player.blockPosition().getX() >> 4;
		int pz = mc.player.blockPosition().getZ() >> 4;
		for (int x = px - r; x <= px + r; x++) {
			for (int z = pz - r; z <= pz + r; z++) {
				enqueue(x, z);
			}
		}
	}

	/** Seed Cracker is a cheat card: nothing runs while the cheat switch is off. */
	private static boolean active() {
		return enabled && KhoaCheat.enabled();
	}

	private static void clear() {
		QUEUE.clear();
		PENDING.clear();
		DONE.clear();
		PROTOS.clear();
		level = null;
	}

	private static void enqueueAround(int cx, int cz) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				enqueue(cx + dx, cz + dz);
			}
		}
	}

	/** Queues the chunk when it was not checked yet and it and its 8 neighbours are loaded. */
	private static void enqueue(int cx, int cz) {
		long key = ChunkPos.pack(cx, cz);
		ClientLevel lvl = Minecraft.getInstance().level;
		if (lvl == null || DONE.contains(key) || PENDING.contains(key) || !surrounded(lvl, cx, cz)) {
			return;
		}
		PENDING.add(key);
		QUEUE.add(key);
	}

	private static boolean surrounded(ClientLevel lvl, int cx, int cz) {
		for (int dx = -1; dx <= 1; dx++) {
			for (int dz = -1; dz <= 1; dz++) {
				if (lvl.getChunkSource().getChunkNow(cx + dx, cz + dz) == null) {
					return false;
				}
			}
		}
		return true;
	}

	private static void tick(Minecraft mc) {
		ClientLevel lvl = mc.level;
		if (!active() || lvl == null || mc.player == null) {
			return;
		}
		if (lvl != level) {
			level = lvl;
			QUEUE.clear();
			PENDING.clear();
			reloadHeight(lvl.getMinY(), lvl.getMinY() + lvl.getHeight());
			buildProtos(lvl);
			rescanLoaded(mc);
		}
		long start = System.nanoTime();
		while (!QUEUE.isEmpty() && System.nanoTime() - start < BUDGET_NANOS) {
			long key = QUEUE.poll();
			PENDING.remove(key);
			int cx = ChunkPos.getX(key);
			int cz = ChunkPos.getZ(key);
			if (!surrounded(lvl, cx, cz)) {
				continue; // a neighbour was unloaded again; the next chunk load queues it again
			}
			DONE.add(key);
			check(lvl, cx, cz);
		}
	}

	private static void buildProtos(ClientLevel lvl) {
		PROTOS.clear();
		ChunkPos origin = new ChunkPos(0, 0);
		for (BiFunction<Level, ChunkPos, List<Finder>> builder : BUILDERS) {
			for (Finder finder : builder.apply(lvl, origin)) {
				PROTOS.add(new Proto(finder, finder.getChunkPos().x(), finder.getChunkPos().z()));
			}
		}
	}

	private static void check(ClientLevel lvl, int cx, int cz) {
		checked++;
		for (Proto proto : PROTOS) {
			try {
				if (proto.finder().isValidDimension(lvl.dimensionType())) {
					proto.finder().retarget(lvl, new ChunkPos(cx + proto.dx(), cz + proto.dz()));
					proto.finder().findInChunk();
				}
			} catch (RuntimeException e) {
				LOG.warn("Structure finder failed in chunk {} {}", cx, cz, e);
			}
		}
	}

	private static void reloadHeight(int minY, int maxY) {
		Finder.CHUNK_POSITIONS.clear();
		List<BlockPos> all = new ArrayList<>(16 * 16 * (maxY - minY));
		for (int x = 0; x < 16; x++) {
			for (int z = 0; z < 16; z++) {
				for (int y = minY; y < maxY; y++) {
					all.add(new BlockPos(x, y, z));
				}
			}
		}
		Finder.CHUNK_POSITIONS.addAll(all);
		Finder.heightContext = new HeightContext(minY, maxY);
		AbstractTempleFinder.reloadSearchPositions();
		EndCityFinder.reloadSearchPositions();
		MonumentFinder.reloadSearchPositions();
		OutpostFinder.reloadSearchPositions();
		IglooFinder.reloadSearchPositions();
		TrialChambersFinder.reloadSearchPositions();
	}
}

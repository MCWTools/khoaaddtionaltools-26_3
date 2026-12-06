package khoa.additional.moved.seedcracker;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;
import java.util.concurrent.atomic.AtomicLong;

import net.minecraft.world.level.biome.BiomeManager;

import khoa.tools.KhoaTools;

/**
 * The seed search of ONE server's data. Runs on its own low-priority daemon threads and never touches the game thread (the game only reads
 * the volatile counters). Pause keeps the exact position ({@link Checkpoint}), so it continues where it stopped, also after a restart.
 * <p>
 * Method (own implementation of the usual "lifting" idea): every random-spread structure start tells (offsetX, offsetZ) = two
 * {@code nextInt(range)} draws of a Java LCG seeded from the 48-bit structure seed. For a range that is {@code 2^a * odd}, the low
 * {@code a} bits of a draw depend only on the low {@code 17 + a} bits of the seed. So all {@code 2^L} low-bit patterns ({@code L = 17 + a})
 * are filtered first (cheap), and only the survivors get their remaining {@code 48 - L} bits enumerated and fully checked against every
 * observation. The hashed seed the server sends then turns the structure seed into the 64-bit world seed (65536 candidates).
 * <p>
 * Versions: the placement numbers differ per game version of the server. With version "Auto" every {@link VersionProfile} in which all the
 * data is possible is searched in turn (newest first) until one matches.
 */
public final class SeedCrackerEngine {
	private static final int UNIT_BITS = 20;
	private static final long UNIT = 1L << UNIT_BITS;

	public enum State { IDLE, RUNNING, PAUSED, DONE }

	/** Where the search stopped: version, survivor with this low-bit pattern, and how many units of its upper range are finished. */
	public record Checkpoint(int profile, int liftBits, long low, long unit) {
	}

	private final List<Observation> observations = new ArrayList<>();
	private final Set<Long> structureSeeds = new TreeSet<>();
	private final Set<Long> worldSeeds = new TreeSet<>();
	private long hashedSeed;
	private boolean hashedKnown;
	private Checkpoint checkpoint;
	private VersionProfile forced; // null = Auto
	private VersionProfile foundProfile;
	private String note = "";

	private volatile double lastProgress = -1;
	private volatile boolean hashedKnownV;
	private volatile long hashedSeedV;
	private volatile State state = State.IDLE;
	private volatile Run run;
	private volatile Thread coordinator;
	private volatile boolean stopAtFirst = true;
	private volatile int threads = Math.max(1, Runtime.getRuntime().availableProcessors() / 2);
	private volatile Runnable onChange = () -> {
	};
	private volatile int profileIndex;
	private volatile int profileCount = 1;
	private volatile VersionProfile current;
	private volatile double[] profileSeconds = new double[0];

	// ---- state accessors ---------------------------------------------------------------------------------------------

	public synchronized List<Observation> observations() {
		return List.copyOf(observations);
	}

	public synchronized boolean hashedKnown() {
		return hashedKnown;
	}

	public synchronized long hashedSeed() {
		return hashedSeed;
	}

	public synchronized Set<Long> structureSeeds() {
		return Set.copyOf(structureSeeds);
	}

	public synchronized Set<Long> worldSeeds() {
		return Set.copyOf(worldSeeds);
	}

	public synchronized Checkpoint checkpoint() {
		return checkpoint;
	}

	/** Position right now (while running: the finished prefix), for the periodic save. */
	public Checkpoint livePosition() {
		Run r = run;
		if (r != null && state == State.RUNNING) {
			return r.position();
		}
		return checkpoint();
	}

	public synchronized String note() {
		return note;
	}

	public synchronized VersionProfile forcedVersion() {
		return forced;
	}

	public synchronized VersionProfile foundVersion() {
		return foundProfile;
	}

	public VersionProfile currentVersion() {
		return current;
	}

	public State state() {
		return state;
	}

	public void setThreads(int n) {
		threads = Math.max(1, n);
	}

	public void setStopAtFirst(boolean v) {
		stopAtFirst = v;
	}

	public void setOnChange(Runnable r) {
		onChange = r;
	}

	/** null = Auto (try every version that fits the data). Changing it drops the search position. */
	public synchronized void setForcedVersion(VersionProfile v) {
		if (forced != v) {
			forced = v;
			invalidateSearch();
		}
	}

	/** Restore saved data (called on join, before any search). */
	public synchronized void load(List<Observation> obs, boolean hashedKnown, long hashed, Checkpoint cp, Set<Long> structure, Set<Long> world,
		VersionProfile forced, VersionProfile found) {
		observations.clear();
		observations.addAll(obs);
		this.hashedKnown = hashedKnown;
		this.hashedSeed = hashed;
		this.hashedKnownV = hashedKnown;
		this.hashedSeedV = hashed;
		this.checkpoint = cp;
		structureSeeds.clear();
		structureSeeds.addAll(structure);
		worldSeeds.clear();
		worldSeeds.addAll(world);
		this.forced = forced;
		this.foundProfile = found;
		state = cp != null ? State.PAUSED : (structure.isEmpty() ? State.IDLE : State.DONE);
	}

	/** Adds a structure start. False when it is already known or cannot be a real start in any version. */
	public synchronized boolean add(Observation o) {
		if (observations.contains(o)) {
			return false;
		}
		boolean possible = false;
		for (VersionProfile v : VersionProfile.values()) {
			Placement p = v.placement(o.kind());
			possible |= p != null && o.possible(p);
		}
		if (!possible) {
			return false;
		}
		observations.add(o);
		note = "";
		if (state == State.DONE) {
			state = State.IDLE; // new data after a finished search: search again (it is cheap to see if the answer still fits)
			if (structureSeeds.isEmpty()) {
				checkpoint = null;
			}
		}
		Run r = run;
		if (state == State.RUNNING && r != null) {
			r.stopReason = StopReason.RESTART; // continue with the new data from the same position
		}
		onChange.run();
		return true;
	}

	public synchronized boolean remove(int index) {
		if (index < 0 || index >= observations.size()) {
			return false;
		}
		observations.remove(index);
		invalidateSearch();
		return true;
	}

	public synchronized void setHashedSeed(long hashed) {
		if (!hashedKnown || hashedSeed != hashed) {
			hashedKnown = true;
			hashedSeed = hashed;
			hashedKnownV = true;
			hashedSeedV = hashed;
			resolveWorldSeeds();
			onChange.run();
		}
	}

	/** Forget everything of this server (observations, search position, results). The hashed seed stays: it belongs to the world. */
	public void clear() {
		stop(); // outside the lock: the search thread needs it to finish
		synchronized (this) {
			observations.clear();
			invalidateSearch();
		}
	}

	private void invalidateSearch() {
		Run r = run;
		if (r != null) {
			r.stopReason = StopReason.CANCEL;
		}
		checkpoint = null;
		structureSeeds.clear();
		worldSeeds.clear();
		foundProfile = null;
		note = "";
		if (state != State.RUNNING) {
			state = State.IDLE;
		}
		onChange.run();
	}

	// ---- numbers for the UI ------------------------------------------------------------------------------------------

	/** Versions the search will try with the current data. */
	public synchronized List<VersionProfile> candidates() {
		List<VersionProfile> all = VersionProfile.candidates(observations);
		if (forced != null) {
			return all.contains(forced) ? List.of(forced) : List.of();
		}
		return all;
	}

	/** The version used for the numbers below: the one being searched, else the newest candidate. */
	private synchronized VersionProfile reference() {
		if (current != null && state == State.RUNNING) {
			return current;
		}
		List<VersionProfile> c = candidates();
		return c.isEmpty() ? VersionProfile.V26_3 : c.get(0);
	}

	public synchronized double bits() {
		VersionProfile v = reference();
		double b = 0;
		for (Observation o : observations) {
			Placement p = v.placement(o.kind());
			if (p != null) {
				b += p.bits();
			}
		}
		return b;
	}

	/** Observations that cut down the low bits quickly (see class comment); the search is only fast with enough of these. */
	public synchronized int liftableCount() {
		VersionProfile v = reference();
		int n = 0;
		for (Observation o : observations) {
			Placement p = v.placement(o.kind());
			if (p != null && p.liftBits() > 0) {
				n++;
			}
		}
		return n;
	}

	/**
	 * Estimated number of structure seeds that fit ALL the data. Two seeds whose states differ by a multiple of lcm(ranges) * 2^17 (through the
	 * LCG multiplier) give the same offsets for every structure, unless a draw wraps around: so data of one single range (e.g. only villages)
	 * leaves millions of seeds, and every different range (24, 26, 25, 20, 27, 23...) multiplies the lcm and cuts that down.
	 */
	public synchronized double ambiguity() {
		VersionProfile v = reference();
		return ambiguityOf(v, observations, null);
	}

	private static double ambiguityOf(VersionProfile v, List<Observation> obs, StructureKind extra) {
		long lcm = 1;
		int draws = 0;
		boolean any = false;
		List<Observation> all = new ArrayList<>(obs);
		if (extra != null) {
			all.add(new Observation(extra, 0, 0));
		}
		for (Observation o : all) {
			Placement p = v.placement(o.kind());
			if (p == null) {
				continue;
			}
			any = true;
			int r = Math.max(1, p.range());
			lcm = Math.min(1L << 50, lcm / gcd(lcm, r) * r);
			draws += p.triangular() ? 4 : 2;
		}
		if (!any) {
			return Math.pow(2, 48);
		}
		return Math.max(1, 2.0 * 2147483648.0 / ((double) lcm * (draws + 1)) + 1);
	}

	private static long gcd(long a, long b) {
		return b == 0 ? a : gcd(b, a % b);
	}

	/** log2 of the estimated seeds left (never below 0). */
	public double remainingLog2() {
		return Math.log(ambiguity()) / Math.log(2);
	}

	/** How many seeds that fit the data are still fine: with a hashed seed each one costs 65536 hashes, without it only one is acceptable. */
	public synchronized double acceptableAmbiguity() {
		return hashedKnown ? 3000 : 1.5;
	}

	/** Result of {@link #moreNeeded}: how many more structures, and which kind helps most next. */
	public record Need(int count, StructureKind suggestion) {
	}

	/** Greedy: add structures of kinds that bring a new range until the data is enough. */
	public synchronized Need moreNeeded() {
		VersionProfile v = reference();
		List<Observation> sim = new ArrayList<>(observations);
		double target = hashedKnown ? 3000 : 1.5;
		int count = 0;
		StructureKind first = null;
		while (ambiguityOf(v, sim, null) > target && count < 20) {
			StructureKind best = null;
			double bestAmb = Double.MAX_VALUE;
			for (StructureKind k : StructureKind.values()) {
				if (v.placement(k) == null || k.dimension != 0 && k.dimension != 1) {
					continue;
				}
				double amb = ambiguityOf(v, sim, k);
				if (amb < bestAmb) {
					bestAmb = amb;
					best = k;
				}
			}
			if (best == null) {
				break;
			}
			sim.add(new Observation(best, 0, 0));
			if (first == null) {
				first = best;
			}
			count++;
		}
		return new Need(count, first);
	}

	public synchronized boolean enough() {
		return !observations.isEmpty() && ambiguityOf(reference(), observations, null) <= acceptableAmbiguity() && liftableCount() >= 1;
	}

	/** 0..1 of the whole search (all versions) done, or -1 when nothing has been searched. */
	public double progress() {
		Run r = run;
		if (r != null && state == State.RUNNING) {
			return Math.min(1, (profileIndex + r.progress()) / Math.max(1, profileCount));
		}
		return state == State.DONE ? 1 : (state == State.PAUSED ? lastProgress : -1);
	}

	/** Seconds left (worst case: the whole rest is searched), or -1 when unknown. */
	public double etaSeconds() {
		Run r = run;
		if (r == null || state != State.RUNNING) {
			return -1;
		}
		double eta = r.etaSeconds();
		double speed = r.rate();
		double[] secs = profileSeconds;
		for (int i = profileIndex + 1; i < secs.length; i++) {
			eta += secs[i] * (3e7 * Math.max(1, threads) * 0.9) / Math.max(1, speed);
		}
		return eta;
	}

	/** Candidates checked per second right now. */
	public double rate() {
		Run r = run;
		return r != null && state == State.RUNNING ? r.rate() : 0;
	}

	public int profileIndex() {
		return profileIndex;
	}

	public int profileCount() {
		return profileCount;
	}

	/** Worst-case seconds for a full search from scratch with the current data (typical speed), for the "estimated time" before starting. */
	public double estimateSeconds() {
		double total = 0;
		for (VersionProfile v : candidates()) {
			Prepared p = prepare(v);
			if (p.liftable > 0) {
				total += p.totalUnits() * (double) UNIT / (3e7 * Math.max(1, threads) * 0.9);
			}
		}
		return total;
	}

	// ---- control -----------------------------------------------------------------------------------------------------

	private enum StopReason { NONE, PAUSE, CANCEL, RESTART, FOUND }

	/** Starts, or continues from the saved position. Returns an error text, or null when started. */
	public synchronized String start() {
		if (state == State.RUNNING) {
			return "Already running.";
		}
		if (observations.isEmpty()) {
			return "No structure data yet.";
		}
		List<VersionProfile> c = candidates();
		if (c.isEmpty()) {
			return forced != null
				? "The data cannot exist in version " + forced.label + " (a structure that did not exist yet, or an offset outside its range)."
				: "The data fits no supported version: at least one saved structure is wrong.";
		}
		boolean any = false;
		for (VersionProfile v : c) {
			any |= prepareLiftable(v) > 0;
		}
		if (!any) {
			return "None of the structures collected can be searched quickly (need e.g. desert temple, igloo, swamp hut, jungle temple, outpost, village, shipwreck).";
		}
		state = State.RUNNING;
		note = "";
		Thread t = new Thread(this::loop, "KhoaTools SeedCracker");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		coordinator = t;
		t.start();
		onChange.run();
		return null;
	}

	/** Stops now and keeps the position. */
	public void pause() {
		Run r = run;
		if (r != null && state == State.RUNNING) {
			r.stopReason = StopReason.PAUSE;
		}
	}

	/** Stops and waits briefly for the threads (used when leaving a server). */
	public void stop() {
		pause();
		Thread t = coordinator;
		if (t != null && t != Thread.currentThread()) {
			try {
				t.join(3000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}
	}

	private void loop() {
		try {
			boolean again = true;
			while (again) {
				again = false;
				List<VersionProfile> cands = candidates();
				Prepared[] prepared = new Prepared[cands.size()];
				double[] secs = new double[cands.size()];
				for (int i = 0; i < prepared.length; i++) {
					prepared[i] = prepare(cands.get(i));
					secs[i] = prepared[i].liftable > 0 ? prepared[i].totalUnits() * (double) UNIT / (3e7 * Math.max(1, threads) * 0.9) : 0;
				}
				profileCount = Math.max(1, prepared.length);
				profileSeconds = secs;
				Checkpoint saved;
				synchronized (this) {
					saved = checkpoint;
				}
				int first = 0;
				if (saved != null) {
					for (int i = 0; i < cands.size(); i++) {
						if (cands.get(i).ordinal() == saved.profile()) {
							first = i;
						}
					}
					if (cands.isEmpty() || cands.get(first).ordinal() != saved.profile()) {
						saved = null;
						first = 0;
					}
				}
				for (int i = first; i < prepared.length; i++) {
					Prepared p = prepared[i];
					if (p.liftable == 0) {
						continue;
					}
					Checkpoint cp = saved != null && saved.profile() == cands.get(i).ordinal() && saved.liftBits() == p.liftBits ? saved : null;
					saved = null;
					profileIndex = i;
					current = cands.get(i);
					Run r = new Run(p, cp, threads, stopAtFirst);
					run = r;
					r.execute();
					lastProgress = Math.min(1, (profileIndex + r.progress()) / Math.max(1, profileCount));
					synchronized (this) {
						structureSeeds.addAll(r.found);
						switch (r.stopReason) {
							case RESTART -> {
								checkpoint = r.position();
								again = true;
							}
							case CANCEL -> {
								state = State.IDLE;
							}
							case PAUSE -> {
								checkpoint = r.position();
								state = State.PAUSED;
							}
							case FOUND -> {
								checkpoint = null;
								worldSeeds.addAll(r.worldFound);
								foundProfile = current;
								state = State.DONE;
								resolveWorldSeeds();
							}
							default -> {
								checkpoint = null;
								if (!hashedKnown && !r.found.isEmpty()) {
									// no hashed seed to tell them apart: list what fits in the first version that has matches
									foundProfile = current;
									state = State.DONE;
								}
							}
						}
					}
					if (again || state != State.RUNNING) {
						break;
					}
				}
				synchronized (this) {
					if (!again && state == State.RUNNING) {
						state = State.DONE;
						checkpoint = null;
						resolveWorldSeeds();
						if (worldSeeds.isEmpty() && structureSeeds.isEmpty()) {
							note = hashedKnown
								? "Searched every version: no seed fits the data and the hashed seed. At least one saved structure is wrong (wrong chunk), or the server does not use vanilla placement."
								: "Searched everything: no structure seed fits. At least one saved structure is wrong (wrong chunk), or the server does not use vanilla placement.";
						}
					}
				}
			}
		} catch (RuntimeException e) {
			KhoaTools.LOGGER.error("Seed search crashed", e);
			synchronized (this) {
				state = State.PAUSED;
				note = "Search crashed: " + e;
			}
		} finally {
			run = null;
			current = null;
			onChange.run();
		}
	}

	private synchronized void resolveWorldSeeds() {
		worldSeeds.clear();
		if (!hashedKnown) {
			return;
		}
		for (long structure : structureSeeds) {
			for (long upper = 0; upper < (1L << 16); upper++) {
				long world = (upper << 48) | structure;
				if (BiomeManager.obfuscateSeed(world) == hashedSeed) {
					worldSeeds.add(world);
				}
			}
		}
	}

	// ---- the search ----------------------------------------------------------------------------------------------------

	private record Bound(Observation o, Placement p) {
	}

	/** The observations of one version turned into what the search needs. Same data gives the same survivors in the same order. */
	private static final class Prepared {
		final VersionProfile profile;
		final Bound[] check; // most selective first
		final int liftable;
		final int liftBits;
		final long[] survivors; // ascending low-bit patterns
		final long unitsPerSurvivor;

		Prepared(VersionProfile profile, Bound[] check, int liftable, int liftBits, long[] survivors) {
			this.profile = profile;
			this.check = check;
			this.liftable = liftable;
			this.liftBits = liftBits;
			this.survivors = survivors;
			this.unitsPerSurvivor = 1L << Math.max(0, 48 - liftBits - UNIT_BITS);
		}

		long totalUnits() {
			return survivors.length * unitsPerSurvivor;
		}

		long unitOf(Checkpoint cp) {
			if (cp == null) {
				return 0;
			}
			int idx = Arrays.binarySearch(survivors, cp.low());
			if (idx >= 0) {
				return idx * unitsPerSurvivor + Math.min(cp.unit(), unitsPerSurvivor);
			}
			return (-idx - 1) * unitsPerSurvivor; // that survivor was removed by newer data: continue with the next one
		}
	}

	private synchronized int prepareLiftable(VersionProfile v) {
		int n = 0;
		for (Observation o : observations) {
			Placement p = v.placement(o.kind());
			if (p != null && p.liftBits() > 0) {
				n++;
			}
		}
		return n;
	}

	private Prepared prepare(VersionProfile v) {
		List<Bound> all = new ArrayList<>();
		List<Bound> liftable = new ArrayList<>();
		for (Observation o : observations()) {
			Placement p = v.placement(o.kind());
			if (p == null) {
				continue;
			}
			Bound b = new Bound(o, p);
			all.add(b);
			if (p.liftBits() > 0) {
				liftable.add(b);
			}
		}
		if (liftable.isEmpty()) {
			return new Prepared(v, all.toArray(new Bound[0]), 0, 18, new long[0]);
		}
		int maxA = liftable.stream().mapToInt(b -> b.p().liftBits()).max().orElse(1);
		int liftBits = 17 + maxA;
		long[] survivors = lift(liftable, liftBits);
		all.sort(Comparator.comparingDouble((Bound b) -> -b.p().bits()));
		return new Prepared(v, all.toArray(new Bound[0]), liftable.size(), liftBits, survivors);
	}

	/** All low-bit patterns of the structure seed that agree with the low bits of every liftable draw. */
	private static long[] lift(List<Bound> liftable, int liftBits) {
		long mask = (1L << liftBits) - 1;
		int n = liftable.size();
		long[] consts = new long[n];
		long[] wantX = new long[n];
		long[] wantZ = new long[n];
		long[] aMask = new long[n];
		for (int i = 0; i < n; i++) {
			Observation o = liftable.get(i).o();
			Placement p = liftable.get(i).p();
			consts[i] = SeedMath.regionConstant(o.regionX(p), o.regionZ(p), p.salt());
			aMask[i] = (1L << p.liftBits()) - 1;
			wantX[i] = o.offsetX(p) & aMask[i];
			wantZ[i] = o.offsetZ(p) & aMask[i];
		}
		long[] buf = new long[1 << 12];
		int count = 0;
		for (long low = 0; low <= mask; low++) {
			boolean ok = true;
			for (int i = 0; i < n && ok; i++) {
				long s0 = ((low + consts[i]) ^ SeedMath.MULT) & mask;
				long s1 = (s0 * SeedMath.MULT + SeedMath.ADD) & mask;
				if (((s1 >>> 17) & aMask[i]) != wantX[i]) {
					ok = false;
					break;
				}
				long s2 = (s1 * SeedMath.MULT + SeedMath.ADD) & mask;
				ok = ((s2 >>> 17) & aMask[i]) == wantZ[i];
			}
			if (ok) {
				if (count == buf.length) {
					buf = Arrays.copyOf(buf, count * 2);
				}
				buf[count++] = low;
			}
		}
		return Arrays.copyOf(buf, count);
	}

	/** One uninterrupted pass over the work units of one version from a start position, on {@code threads} threads. */
	private final class Run {
		final Prepared p;
		final int threads;
		final boolean stopAtFirst;
		final AtomicLong next = new AtomicLong();
		final AtomicLong checked = new AtomicLong();
		final ConcurrentSkipListSet<Long> finished = new ConcurrentSkipListSet<>();
		final Set<Long> found = ConcurrentHashMap.newKeySet();
		final Set<Long> worldFound = ConcurrentHashMap.newKeySet();
		volatile StopReason stopReason = StopReason.NONE;
		private long prefix; // every unit below this one is finished
		private long startNanos;
		private double benchRate;

		Run(Prepared p, Checkpoint cp, int threads, boolean stopAtFirst) {
			this.p = p;
			this.threads = threads;
			this.stopAtFirst = stopAtFirst;
			this.prefix = p.unitOf(cp);
			this.next.set(prefix);
		}

		void execute() {
			startNanos = System.nanoTime();
			benchRate = benchmark();
			Thread[] workers = new Thread[threads];
			for (int i = 0; i < threads; i++) {
				workers[i] = new Thread(this::work, "KhoaTools SeedCracker worker " + i);
				workers[i].setDaemon(true);
				workers[i].setPriority(Thread.MIN_PRIORITY);
				workers[i].start();
			}
			for (Thread w : workers) {
				try {
					w.join();
				} catch (InterruptedException e) {
					stopReason = StopReason.PAUSE;
					Thread.currentThread().interrupt();
				}
			}
		}

		/** Candidates per second of one thread, measured on a small slice. */
		private double benchmark() {
			if (p.survivors.length == 0) {
				return 1;
			}
			long[] scratch = new long[1];
			long t0 = System.nanoTime();
			long n = 1L << 18;
			for (long u = 0; u < n; u++) {
				checkCandidate((u << p.liftBits) | p.survivors[0], scratch);
			}
			double sec = Math.max(1e-6, (System.nanoTime() - t0) / 1e9);
			return n / sec;
		}

		private boolean checkCandidate(long seed, long[] scratch) {
			for (Bound b : p.check) {
				if (!SeedMath.matches(b.o(), b.p(), seed, scratch)) {
					return false;
				}
			}
			return true;
		}

		void work() {
			long[] scratch = new long[1];
			long total = p.totalUnits();
			while (stopReason == StopReason.NONE) {
				long unit = next.getAndIncrement();
				if (unit >= total) {
					return;
				}
				long low = p.survivors[(int) (unit / p.unitsPerSurvivor)];
				long base = (unit % p.unitsPerSurvivor) << UNIT_BITS;
				for (long j = 0; j < UNIT; j++) {
					long seed = ((base + j) << p.liftBits) | low;
					if (checkCandidate(seed, scratch)) {
						onStructureSeed(seed);
					}
					if ((j & 0x3FFFF) == 0 && (stopReason == StopReason.PAUSE || stopReason == StopReason.CANCEL || stopReason == StopReason.RESTART)) {
						// give this unit back so it is redone on resume
						next.updateAndGet(v -> Math.min(v, unit));
						return;
					}
				}
				checked.addAndGet(UNIT);
				complete(unit);
			}
		}

		/** A structure seed fits all the data. With the hashed seed the real world seed is picked out at once; otherwise it is only listed. */
		private void onStructureSeed(long seed) {
			found.add(seed);
			if (hashedKnownV) {
				long hashed = hashedSeedV;
				for (long upper = 0; upper < (1L << 16); upper++) {
					long world = (upper << 48) | seed;
					if (BiomeManager.obfuscateSeed(world) == hashed) {
						worldFound.add(world);
						stopReason = StopReason.FOUND;
						return;
					}
				}
			} else if (stopAtFirst && ambiguity() <= 1.5) {
				stopReason = StopReason.FOUND;
			}
		}

		private synchronized void complete(long unit) {
			finished.add(unit);
			while (finished.remove(prefix)) {
				prefix++;
			}
		}

		synchronized Checkpoint position() {
			long total = p.totalUnits();
			if (total == 0 || prefix >= total) {
				return null;
			}
			return new Checkpoint(p.profile.ordinal(), p.liftBits, p.survivors[(int) (prefix / p.unitsPerSurvivor)], prefix % p.unitsPerSurvivor);
		}

		private synchronized long prefixNow() {
			return prefix;
		}

		double progress() {
			long total = p.totalUnits();
			return total == 0 ? 1 : Math.min(1, prefixNow() / (double) total);
		}

		double rate() {
			double sec = (System.nanoTime() - startNanos) / 1e9;
			double measured = sec > 3 ? checked.get() / sec : 0;
			return measured > 0 ? measured : benchRate * threads * 0.9;
		}

		double etaSeconds() {
			double left = (p.totalUnits() - prefixNow()) * (double) UNIT;
			double r = rate();
			return r <= 0 ? -1 : left / r;
		}
	}
}

package khoa.additional.moved.seedcracker;

/**
 * Java LCG math for the random-spread placement (same as {@code WorldgenRandom.setLargeFeatureWithSalt} + {@code RandomSpreadType.evaluate}
 * on a {@code LegacyRandomSource}). Everything works on the low 48 bits of the world seed (the "structure seed").
 */
public final class SeedMath {
	public static final long MASK = (1L << 48) - 1;
	public static final long MULT = 0x5DEECE66DL;
	public static final long ADD = 0xBL;

	private SeedMath() {
	}

	/** The constant added to the seed before scrambling for this region: x*341873128712 + z*132897987541 + salt. */
	public static long regionConstant(int regionX, int regionZ, int salt) {
		return regionX * 341873128712L + regionZ * 132897987541L + salt;
	}

	public static long scramble(long structureSeed, long constant) {
		return ((structureSeed + constant) ^ MULT) & MASK;
	}

	public static long step(long state) {
		return (state * MULT + ADD) & MASK;
	}

	/** Result of nextInt(bound) as {@code (value << 48) | newState} would need two returns, so the state is passed in a one-element array. */
	public static int nextInt(long[] state, int bound) {
		long s = state[0];
		int r;
		if ((bound & -bound) == bound) {
			s = step(s);
			r = (int) ((bound * (long) (int) (s >>> 17)) >> 31);
		} else {
			int bits;
			int val;
			do {
				s = step(s);
				bits = (int) (s >>> 17);
				val = bits % bound;
			} while (bits - val + (bound - 1) < 0);
			r = val;
		}
		state[0] = s;
		return r;
	}

	/** True when a structure seed puts the observed start at its observed offset. Exact, including rejection loops and triangular spread. */
	public static boolean matches(Observation o, Placement p, long structureSeed, long[] scratch) {
		scratch[0] = scramble(structureSeed, regionConstant(o.regionX(p), o.regionZ(p), p.salt()));
		int range = p.range();
		int x;
		if (p.triangular()) {
			x = (nextInt(scratch, range) + nextInt(scratch, range)) / 2;
			if (x != o.offsetX(p)) {
				return false;
			}
			return (nextInt(scratch, range) + nextInt(scratch, range)) / 2 == o.offsetZ(p);
		}
		x = nextInt(scratch, range);
		if (x != o.offsetX(p)) {
			return false;
		}
		return nextInt(scratch, range) == o.offsetZ(p);
	}

	/** Offsets vanilla would use for this seed, for tests. */
	public static int[] offsets(Placement p, int regionX, int regionZ, long structureSeed) {
		long[] st = {scramble(structureSeed, regionConstant(regionX, regionZ, p.salt()))};
		int range = p.range();
		if (p.triangular()) {
			int x = (nextInt(st, range) + nextInt(st, range)) / 2;
			int z = (nextInt(st, range) + nextInt(st, range)) / 2;
			return new int[] {x, z};
		}
		return new int[] {nextInt(st, range), nextInt(st, range)};
	}
}

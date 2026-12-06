package khoa.additional.moved.seedcracker;

/** Random-spread placement numbers of one structure set in one game version. */
public record Placement(int spacing, int separation, int salt, boolean triangular) {
	public int range() {
		return spacing - separation;
	}

	/** Information one observation gives, in bits. */
	public double bits() {
		double r = range();
		double b = 2 * (Math.log(r) / Math.log(2));
		return triangular ? b - 1.0 : b;
	}

	/** Usable low bits per draw for lifting: factor 2^a of the range. 0 for powers of two (the draw uses high bits) and triangular spread. */
	public int liftBits() {
		int r = range();
		if (triangular || r <= 1 || (r & (r - 1)) == 0) {
			return 0;
		}
		return Integer.numberOfTrailingZeros(r);
	}
}

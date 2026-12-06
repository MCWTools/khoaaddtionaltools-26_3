package khoa.additional.moved.seedcracker;

/** One structure start seen in the world: which structure set and the chunk its start is in. What it means depends on the version's {@link Placement}. */
public record Observation(StructureKind kind, int chunkX, int chunkZ) {
	public int regionX(Placement p) {
		return Math.floorDiv(chunkX, p.spacing());
	}

	public int regionZ(Placement p) {
		return Math.floorDiv(chunkZ, p.spacing());
	}

	public int offsetX(Placement p) {
		return Math.floorMod(chunkX, p.spacing());
	}

	public int offsetZ(Placement p) {
		return Math.floorMod(chunkZ, p.spacing());
	}

	/** False when the chunk cannot be a start of this set at all (offset outside the allowed range). */
	public boolean possible(Placement p) {
		return offsetX(p) < p.range() && offsetZ(p) < p.range();
	}
}

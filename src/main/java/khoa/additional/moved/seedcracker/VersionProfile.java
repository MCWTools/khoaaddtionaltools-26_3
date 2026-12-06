package khoa.additional.moved.seedcracker;

import java.util.ArrayList;
import java.util.List;

/**
 * Game version of the SERVER'S world generation (the client may be newer, e.g. through ViaVersion). Placement numbers per version.
 * VERIFIED = read from the real version jar (structure_set/*.json): 1.19.4, 1.20.1, 1.20.4, 1.21.1, 1.21.4, 1.21.8, 1.21.11, 26.1.2, 26.2, 26.3.
 * UNVERIFIED = written from memory (the older jars have no data files for placement, only obfuscated code): 1.13 - 1.18.
 * Before 1.13 the seed scrambling is different, those versions are not supported.
 */
public enum VersionProfile {
	V1_13("1.13 - 1.15", false),
	V1_16("1.16 - 1.17", false),
	V1_18("1.18", false),
	V1_19("1.19", true),
	V1_20("1.20", true),
	V1_21("1.21 - 26.2", true),
	V26_3("26.3+", true);

	public final String label;
	public final boolean verified;

	VersionProfile(String label, boolean verified) {
		this.label = label;
		this.verified = verified;
	}

	/** Placement of a structure set in this version, or null when it does not exist there yet. */
	public Placement placement(StructureKind kind) {
		int v = ordinal();
		return switch (kind) {
			case DESERT_PYRAMID -> new Placement(32, 8, 14357617, false);
			case IGLOO -> new Placement(32, 8, 14357618, false);
			case JUNGLE_TEMPLE -> new Placement(32, 8, 14357619, false);
			case SWAMP_HUT -> new Placement(32, 8, 14357620, false);
			case PILLAGER_OUTPOST -> new Placement(32, 8, 165745296, false);
			case VILLAGE -> new Placement(v >= V1_18.ordinal() ? 34 : 32, 8, 10387312, false);
			case SHIPWRECK -> new Placement(24, 4, 165745295, false);
			case OCEAN_RUIN -> new Placement(20, 8, 14357621, false);
			case OCEAN_MONUMENT -> new Placement(32, 5, 10387313, true);
			case WOODLAND_MANSION -> new Placement(80, 20, 10387319, true);
			case END_CITY -> new Placement(20, 11, 10387313, true);
			case NETHER_COMPLEX, RUINED_PORTAL -> v >= V1_16.ordinal()
				? (kind == StructureKind.RUINED_PORTAL ? new Placement(40, 15, 34222645, false) : new Placement(27, 4, 30084232, false))
				: null;
			case ANCIENT_CITY -> v >= V1_19.ordinal() ? new Placement(24, 8, 20083232, false) : null;
			case TRAIL_RUINS -> v >= V1_20.ordinal() ? new Placement(34, 8, 83469867, false) : null;
			case TRIAL_CHAMBERS -> v >= V1_21.ordinal() ? new Placement(34, 12, 94251327, false) : null;
			case ABANDONED_CAMP -> v >= V26_3.ordinal() ? new Placement(37, 8, 91231127, false) : null;
		};
	}

	/** Versions in which every observation can exist (structure set known there and the offset inside its range), newest first. */
	public static List<VersionProfile> candidates(List<Observation> observations) {
		List<VersionProfile> out = new ArrayList<>();
		VersionProfile[] all = values();
		for (int i = all.length - 1; i >= 0; i--) {
			boolean ok = true;
			for (Observation o : observations) {
				Placement p = all[i].placement(o.kind());
				if (p == null || !o.possible(p)) {
					ok = false;
					break;
				}
			}
			if (ok) {
				out.add(all[i]);
			}
		}
		return out;
	}
}

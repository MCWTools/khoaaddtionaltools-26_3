package khoa.additional.moved.seedcracker;

import java.util.Arrays;
import java.util.Optional;

/**
 * Structure sets whose start chunk comes from random-spread placement. The numbers (spacing, salt...) depend on the game version of the
 * SERVER'S world generation, so they live in {@link VersionProfile}. {@code dimension}: 0 overworld, 1 nether, 2 end.
 */
public enum StructureKind {
	DESERT_PYRAMID("desert_pyramids", "Desert temple", 0),
	IGLOO("igloos", "Igloo", 0),
	JUNGLE_TEMPLE("jungle_temples", "Jungle temple", 0),
	SWAMP_HUT("swamp_huts", "Swamp hut", 0),
	PILLAGER_OUTPOST("pillager_outposts", "Pillager outpost", 0),
	VILLAGE("villages", "Village", 0),
	TRAIL_RUINS("trail_ruins", "Trail ruins", 0),
	SHIPWRECK("shipwrecks", "Shipwreck", 0),
	OCEAN_RUIN("ocean_ruins", "Ocean ruin", 0),
	TRIAL_CHAMBERS("trial_chambers", "Trial chambers", 0),
	ANCIENT_CITY("ancient_cities", "Ancient city", 0),
	ABANDONED_CAMP("abandoned_camp", "Abandoned camp", 0),
	RUINED_PORTAL("ruined_portals", "Ruined portal", 0),
	OCEAN_MONUMENT("ocean_monuments", "Ocean monument", 0),
	WOODLAND_MANSION("woodland_mansions", "Woodland mansion", 0),
	NETHER_COMPLEX("nether_complexes", "Fortress / Bastion", 1),
	END_CITY("end_cities", "End city", 2);

	public final String id;
	public final String label;
	public final int dimension;

	StructureKind(String id, String label, int dimension) {
		this.id = id;
		this.label = label;
		this.dimension = dimension;
	}

	public static Optional<StructureKind> byId(String id) {
		return Arrays.stream(values()).filter(k -> k.id.equals(id)).findFirst();
	}

	public static String dimensionName(int dimension) {
		return switch (dimension) {
			case 1 -> "the Nether";
			case 2 -> "the End";
			default -> "the Overworld";
		};
	}
}

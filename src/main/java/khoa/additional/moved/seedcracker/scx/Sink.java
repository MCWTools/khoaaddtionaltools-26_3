package khoa.additional.moved.seedcracker.scx;

import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.level.biome.Biome;

import khoa.additional.moved.seedcracker.SeedCrackerFeature;
import khoa.additional.moved.seedcracker.StructureKind;

/** Where the ported SeedcrackerX finders send what they found: straight into the Seed Cracker data of the current server. */
final class Sink {
	record Data(StructureKind kind, int chunkX, int chunkZ) {
	}

	private Sink() {
	}

	static Data at(StructureKind kind, int chunkX, int chunkZ) {
		return new Data(kind, chunkX, chunkZ);
	}

	/** True when the structure was new. Must run on the client thread. */
	static boolean add(Data data) {
		return SeedCrackerFeature.addObservation(data.kind(), data.chunkX(), data.chunkZ());
	}

	/** The block patterns are strict, so only the monument (a tiny pattern) is also checked against the biome: it needs an ocean. */
	static boolean validBiome(StructureKind kind, Biome biome) {
		if (kind != StructureKind.OCEAN_MONUMENT) {
			return true;
		}
		var level = Minecraft.getInstance().level;
		if (level == null) {
			return true;
		}
		var key = level.registryAccess().lookupOrThrow(Registries.BIOME).getKey(biome);
		return key != null && key.getPath().contains("ocean");
	}
}

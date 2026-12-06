package khoa.additional.moved.seedcracker;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;

import khoa.tools.KhoaTools;

/** One JSON file per server in config/khoatools/seedcracker/: structure data, hashed seed, search position, results. */
public final class SeedCrackerStore {
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

	/** What was read from a file. */
	public record Data(List<Observation> observations, boolean hashedKnown, long hashedSeed, SeedCrackerEngine.Checkpoint checkpoint,
		Set<Long> structureSeeds, Set<Long> worldSeeds, VersionProfile forced, VersionProfile found, boolean wasRunning, boolean enoughNotified) {
	}

	private SeedCrackerStore() {
	}

	private static Path dir() {
		return FabricLoader.getInstance().getConfigDir().resolve("khoatools").resolve("seedcracker");
	}

	private static Path file(String serverId) {
		return dir().resolve(serverId.replaceAll("[^A-Za-z0-9._-]", "_") + ".json");
	}

	public static Data load(String serverId) {
		Path path = file(serverId);
		if (!Files.exists(path)) {
			return null;
		}
		try {
			JsonObject root = JsonParser.parseString(Files.readString(path, StandardCharsets.UTF_8)).getAsJsonObject();
			List<Observation> obs = new ArrayList<>();
			for (JsonElement e : root.getAsJsonArray("observations")) {
				JsonObject o = e.getAsJsonObject();
				StructureKind.byId(o.get("kind").getAsString()).ifPresent(k -> obs.add(new Observation(k, o.get("x").getAsInt(), o.get("z").getAsInt())));
			}
			SeedCrackerEngine.Checkpoint cp = null;
			if (root.has("checkpoint") && root.get("checkpoint").isJsonObject()) {
				JsonObject c = root.getAsJsonObject("checkpoint");
				cp = new SeedCrackerEngine.Checkpoint(c.get("profile").getAsInt(), c.get("liftBits").getAsInt(), c.get("low").getAsLong(), c.get("unit").getAsLong());
			}
			return new Data(obs, root.has("hashedSeed"), root.has("hashedSeed") ? root.get("hashedSeed").getAsLong() : 0, cp,
				longs(root, "structureSeeds"), longs(root, "worldSeeds"), version(root, "version"), version(root, "foundVersion"),
				root.has("wasRunning") && root.get("wasRunning").getAsBoolean(), root.has("enoughNotified") && root.get("enoughNotified").getAsBoolean());
		} catch (IOException | RuntimeException e) {
			KhoaTools.LOGGER.error("Could not read {}", path, e);
			return null;
		}
	}

	private static Set<Long> longs(JsonObject root, String key) {
		Set<Long> out = new TreeSet<>();
		if (root.has(key)) {
			for (JsonElement e : root.getAsJsonArray(key)) {
				out.add(e.getAsLong());
			}
		}
		return out;
	}

	private static VersionProfile version(JsonObject root, String key) {
		if (!root.has(key) || root.get(key).isJsonNull()) {
			return null;
		}
		try {
			return VersionProfile.valueOf(root.get(key).getAsString());
		} catch (IllegalArgumentException e) {
			return null;
		}
	}

	public static void save(String serverId, String serverName, SeedCrackerEngine engine, boolean wasRunning, boolean enoughNotified) {
		JsonObject root = new JsonObject();
		root.addProperty("server", serverName);
		root.addProperty("note", "Structure start chunks, the hashed seed the server sent and the seed search position of this server. Delete this file to forget it.");
		VersionProfile forced = engine.forcedVersion();
		root.addProperty("version", forced == null ? "AUTO" : forced.name());
		if (engine.foundVersion() != null) {
			root.addProperty("foundVersion", engine.foundVersion().name());
		}
		if (engine.hashedKnown()) {
			root.addProperty("hashedSeed", engine.hashedSeed());
		}
		JsonArray obs = new JsonArray();
		for (Observation o : engine.observations()) {
			JsonObject j = new JsonObject();
			j.addProperty("kind", o.kind().id);
			j.addProperty("x", o.chunkX());
			j.addProperty("z", o.chunkZ());
			obs.add(j);
		}
		root.add("observations", obs);
		SeedCrackerEngine.Checkpoint cp = engine.livePosition();
		if (cp != null) {
			JsonObject c = new JsonObject();
			c.addProperty("profile", cp.profile());
			c.addProperty("liftBits", cp.liftBits());
			c.addProperty("low", cp.low());
			c.addProperty("unit", cp.unit());
			root.add("checkpoint", c);
		}
		JsonArray structure = new JsonArray();
		engine.structureSeeds().forEach(structure::add);
		root.add("structureSeeds", structure);
		JsonArray world = new JsonArray();
		engine.worldSeeds().forEach(world::add);
		root.add("worldSeeds", world);
		root.addProperty("wasRunning", wasRunning);
		root.addProperty("enoughNotified", enoughNotified);
		try {
			Files.createDirectories(dir());
			Path tmp = file(serverId).resolveSibling(file(serverId).getFileName() + ".tmp");
			Files.writeString(tmp, GSON.toJson(root), StandardCharsets.UTF_8);
			Files.move(tmp, file(serverId), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
		} catch (IOException e) {
			KhoaTools.LOGGER.error("Could not write the seed cracker data of {}", serverName, e);
		}
	}
}

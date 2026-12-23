package khoa.additional.moved.oregen;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * The ore features of one Minecraft version in vanilla generation order, built from the worldgen data of that version's jar by
 * {@code tools/oregen_tables.py} (resources {@code /oregen/<version>.json}). Only {@code ore} / {@code scattered_ore} features are kept;
 * {@link Feature#index()} is the feature's index inside its generation step, which is what the feature seed is derived from.
 */
public final class OreTable {
	/** Versions in the dropdown, newest first. Each one has a table in resources. */
	public static final List<String> VERSIONS = List.of("26.3", "26.2", "26.1.2", "1.21.11");

	public enum Kind {
		COUNT, IN_SQUARE, HEIGHT, RARITY, BIOME
	}

	/** An int that is either constant or uniform between min and max (both inclusive). */
	public record IntRange(int min, int max) {
		int sample(net.minecraft.util.RandomSource random) {
			return max <= min ? min : random.nextInt(max - min + 1) + min;
		}
	}

	/** Vertical anchor: kind 0 = absolute, 1 = above bottom, 2 = below top. */
	public record Anchor(int kind, int value) {
		int resolve(int minY, int height) {
			return switch (kind) {
				case 1 -> minY + value;
				case 2 -> minY + height - 1 - value;
				default -> value;
			};
		}
	}

	public record Modifier(Kind kind, IntRange count, int chance, boolean trapezoid, Anchor min, Anchor max) {
	}

	public record Feature(String id, int step, int index, boolean scattered, int size, float discard, List<String> blocks, List<Modifier> modifiers,
		Set<String> biomes) {
	}

	public record Dimension(List<Feature> features) {
	}

	private static final Map<String, OreTable> CACHE = new HashMap<>();

	private final String version;
	private final Map<String, Dimension> dimensions;

	private OreTable(String version, Map<String, Dimension> dimensions) {
		this.version = version;
		this.dimensions = dimensions;
	}

	public String version() {
		return version;
	}

	/** "overworld" or "nether" (null for the End: it has no ore features). */
	public Dimension dimension(String name) {
		return dimensions.get(name);
	}

	public static synchronized OreTable load(String version) {
		OreTable cached = CACHE.get(version);
		if (cached != null) {
			return cached;
		}
		try (InputStream in = OreTable.class.getResourceAsStream("/oregen/" + version + ".json")) {
			if (in == null) {
				throw new IllegalStateException("No ore table for version " + version);
			}
			JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
			Map<String, Dimension> dims = new HashMap<>();
			for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("dimensions").entrySet()) {
				List<Feature> features = new ArrayList<>();
				for (JsonElement fe : e.getValue().getAsJsonObject().getAsJsonArray("features")) {
					features.add(parseFeature(fe.getAsJsonObject()));
				}
				dims.put(e.getKey(), new Dimension(List.copyOf(features)));
			}
			OreTable table = new OreTable(version, Map.copyOf(dims));
			CACHE.put(version, table);
			return table;
		} catch (IOException e) {
			throw new IllegalStateException("Cannot read ore table " + version, e);
		}
	}

	private static Feature parseFeature(JsonObject o) {
		List<String> blocks = new ArrayList<>();
		for (JsonElement b : o.getAsJsonArray("blocks")) {
			blocks.add(b.getAsString());
		}
		List<Modifier> mods = new ArrayList<>();
		for (JsonElement me : o.getAsJsonArray("placement")) {
			JsonObject m = me.getAsJsonObject();
			String type = m.get("type").getAsString().replace("minecraft:", "");
			switch (type) {
				case "count" -> mods.add(new Modifier(Kind.COUNT, intRange(m.get("count")), 0, false, null, null));
				case "in_square" -> mods.add(new Modifier(Kind.IN_SQUARE, null, 0, false, null, null));
				case "rarity_filter" -> mods.add(new Modifier(Kind.RARITY, null, m.get("chance").getAsInt(), false, null, null));
				case "biome" -> mods.add(new Modifier(Kind.BIOME, null, 0, false, null, null));
				case "height_range" -> {
					JsonObject h = m.getAsJsonObject("height");
					String ht = h.get("type").getAsString().replace("minecraft:", "");
					if (!ht.equals("uniform") && !ht.equals("trapezoid")) {
						throw new IllegalStateException("Unsupported height provider " + ht + " in " + o.get("id"));
					}
					mods.add(new Modifier(Kind.HEIGHT, null, 0, ht.equals("trapezoid"), anchor(h.get("min_inclusive")), anchor(h.get("max_inclusive"))));
				}
				default -> throw new IllegalStateException("Unsupported placement modifier " + type + " in " + o.get("id"));
			}
		}
		Set<String> biomes = null;
		JsonElement be = o.get("biomes");
		if (be != null && be.isJsonArray()) {
			JsonArray arr = be.getAsJsonArray();
			Set<String> set = new java.util.HashSet<>();
			for (JsonElement x : arr) {
				set.add(x.getAsString());
			}
			biomes = Set.copyOf(set);
		}
		return new Feature(o.get("id").getAsString(), o.get("step").getAsInt(), o.get("index").getAsInt(), o.get("type").getAsString().equals("scattered_ore"),
			o.get("size").getAsInt(), o.get("discard").getAsFloat(), List.copyOf(blocks), List.copyOf(mods), biomes);
	}

	private static IntRange intRange(JsonElement e) {
		if (e.isJsonPrimitive()) {
			int v = e.getAsInt();
			return new IntRange(v, v);
		}
		JsonObject o = e.getAsJsonObject();
		String type = o.get("type").getAsString().replace("minecraft:", "");
		if (!type.equals("uniform")) {
			throw new IllegalStateException("Unsupported int provider " + type);
		}
		return new IntRange(o.get("min_inclusive").getAsInt(), o.get("max_inclusive").getAsInt());
	}

	private static Anchor anchor(JsonElement e) {
		JsonObject o = e.getAsJsonObject();
		if (o.has("absolute")) {
			return new Anchor(0, o.get("absolute").getAsInt());
		}
		if (o.has("above_bottom")) {
			return new Anchor(1, o.get("above_bottom").getAsInt());
		}
		return new Anchor(2, o.get("below_top").getAsInt());
	}
}

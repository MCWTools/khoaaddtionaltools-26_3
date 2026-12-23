package khoa.additional.autoenchant;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import khoa.api.util.ServerKey;
import khoa.tools.client.config.KhoaConfig;

/** Saved state of Auto Enchant: the rules, and the positions of the enchanting table and grindstone per server and dimension. */
final class AutoEnchantConfig {
	static final String ID = "autoenchant";

	/** Table and grindstone of one server + dimension. */
	record Spot(String key, BlockPos table, BlockPos grind) {
	}

	private AutoEnchantConfig() {
	}

	static List<EnchantRule> rules() {
		return EnchantRule.parseAll(KhoaConfig.getStringList(ID, "rules"));
	}

	static void saveRules(List<EnchantRule> rules) {
		KhoaConfig.putStringList(ID, "rules", rules.stream().map(EnchantRule::serialize).toList());
	}

	static String itemId() {
		return KhoaConfig.getString(ID, "item", "");
	}

	static void saveItemId(String id) {
		KhoaConfig.put(ID, "item", id);
	}

	static int cameraSpeed() {
		return Math.max(50, Math.min(200, KhoaConfig.getInt(ID, "camera_speed", 100)));
	}

	/** Key of the current server and dimension, or null outside a world. */
	static String currentKey(Minecraft mc) {
		if (mc.level == null) {
			return null;
		}
		return ServerKey.id(mc) + "@" + mc.level.dimension().identifier();
	}

	static Spot load(Minecraft mc) {
		String key = currentKey(mc);
		if (key == null) {
			return null;
		}
		for (String line : KhoaConfig.getStringList(ID, "spots")) {
			String[] p = line.split("\\|");
			if (p.length == 7 && p[0].equals(key)) {
				try {
					return new Spot(key, new BlockPos(Integer.parseInt(p[1]), Integer.parseInt(p[2]), Integer.parseInt(p[3])),
						new BlockPos(Integer.parseInt(p[4]), Integer.parseInt(p[5]), Integer.parseInt(p[6])));
				} catch (NumberFormatException e) {
					return null;
				}
			}
		}
		return null;
	}

	static void save(Spot spot) {
		List<String> lines = new ArrayList<>(KhoaConfig.getStringList(ID, "spots"));
		lines.removeIf(l -> l.startsWith(spot.key() + "|"));
		lines.add(spot.key() + "|" + spot.table().getX() + "|" + spot.table().getY() + "|" + spot.table().getZ() + "|"
			+ spot.grind().getX() + "|" + spot.grind().getY() + "|" + spot.grind().getZ());
		KhoaConfig.putStringList(ID, "spots", lines);
	}

	static void forget(Minecraft mc) {
		String key = currentKey(mc);
		if (key != null) {
			List<String> lines = new ArrayList<>(KhoaConfig.getStringList(ID, "spots"));
			lines.removeIf(l -> l.startsWith(key + "|"));
			KhoaConfig.putStringList(ID, "spots", lines);
		}
	}
}

package khoa.additional.autoenchant;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.core.Holder;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.ItemEnchantments;

/** One line of the enchantment picker: an enchantment that must be on the item (level min..max) or must not be. Stored as {@code id|min|max|W} or {@code id|0|0|X}. */
public record EnchantRule(String id, int min, int max, boolean exclude) {
	public String serialize() {
		return id + "|" + min + "|" + max + "|" + (exclude ? "X" : "W");
	}

	public static EnchantRule parse(String text) {
		String[] p = text.split("\\|");
		if (p.length < 4) {
			return null;
		}
		try {
			return new EnchantRule(p[0], Integer.parseInt(p[1]), Integer.parseInt(p[2]), p[3].equals("X"));
		} catch (NumberFormatException e) {
			return null;
		}
	}

	public static List<EnchantRule> parseAll(List<String> lines) {
		List<EnchantRule> out = new ArrayList<>();
		for (String line : lines) {
			EnchantRule r = parse(line);
			if (r != null) {
				out.add(r);
			}
		}
		return out;
	}

	/** Path of the enchantment id (sharpness, unbreaking...) of a holder, or "" when it has no key. */
	public static String idOf(Holder<Enchantment> holder) {
		return holder.unwrapKey().map(k -> k.identifier().getPath()).orElse("");
	}

	/** True when every wanted enchantment is there with a level in range and no excluded one is. */
	public static boolean satisfied(List<EnchantRule> rules, ItemEnchantments enchants) {
		for (EnchantRule r : rules) {
			int level = 0;
			for (var entry : enchants.entrySet()) {
				if (idOf(entry.getKey()).equals(r.id())) {
					level = entry.getIntValue();
				}
			}
			if (r.exclude() ? level > 0 : level < r.min() || level > r.max()) {
				return false;
			}
		}
		return true;
	}

	/** True when at least one wanted rule exists. */
	public static boolean hasWanted(List<EnchantRule> rules) {
		return rules.stream().anyMatch(r -> !r.exclude());
	}
}

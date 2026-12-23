package khoa.additional.autoenchant;

import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import java.util.stream.Stream;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.EnchantmentInstance;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.EnchantingTableBlock;

/**
 * Finds how many bookshelves around the enchanting table give the best chance that the TOP slot (cost of slot 3) rolls every wanted enchantment in one go.
 * It plays the real vanilla functions (EnchantmentHelper.getEnchantmentCost / selectEnchantment) a few thousand times for each count from 0 to 15, with fixed random
 * seeds so the answer does not jump around. The item matters (enchantability), so the item you enchanted last is used; before the first run an item that can take
 * all wanted enchantments is guessed.
 */
final class BookshelfPlanner {
	record Plan(int bookshelves, double chance) {
	}

	private static final int SAMPLES = 3000;
	private static final Item[] GUESS = { Items.DIAMOND_SWORD, Items.DIAMOND_PICKAXE, Items.DIAMOND_AXE, Items.DIAMOND_SHOVEL, Items.DIAMOND_HOE, Items.DIAMOND_HELMET,
		Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS, Items.BOW, Items.CROSSBOW, Items.TRIDENT, Items.FISHING_ROD, Items.MACE, Items.ELYTRA };

	private static String cachedKey = "";
	private static CompletableFuture<Plan> future;

	private BookshelfPlanner() {
	}

	static int count(Level level, BlockPos table) {
		int n = 0;
		for (BlockPos offset : EnchantingTableBlock.BOOKSHELF_OFFSETS) {
			if (EnchantingTableBlock.isValidBookShelf(level, table, offset)) {
				n++;
			}
		}
		return n;
	}

	/** Text for the config screen line; starts the calculation when the rules or the item changed. */
	static String text() {
		Minecraft mc = Minecraft.getInstance();
		List<EnchantRule> rules = AutoEnchantConfig.rules();
		if (mc.level == null) {
			return "join a world";
		}
		if (!EnchantRule.hasWanted(rules)) {
			return "pick enchantments first";
		}
		Plan plan = planAsync(mc.level.registryAccess(), rules);
		if (plan == null) {
			return "calculating...";
		}
		if (plan.chance() <= 0) {
			return "none (the wanted set cannot appear together)";
		}
		return plan.bookshelves() + String.format(Locale.ROOT, " (%.2f%% per roll)", plan.chance() * 100);
	}

	/** The finished plan for the current rules and item, or null while it is being calculated. Never blocks the game. */
	static Plan planAsync(RegistryAccess access, List<EnchantRule> rules) {
		ItemStack sample = sample(access, rules);
		String key = AutoEnchantConfig.itemId() + "#" + rules.stream().map(EnchantRule::serialize).toList() + "#" + BuiltInRegistries.ITEM.getKey(sample.getItem());
		if (!key.equals(cachedKey)) {
			cachedKey = key;
			future = CompletableFuture.supplyAsync(() -> compute(access, rules, sample));
		}
		return future.isDone() && !future.isCompletedExceptionally() ? future.join() : null;
	}

	/** Same as {@link #planAsync} but waits for the answer (used right before a run, a few hundred ms at most). */
	static Plan planNow(RegistryAccess access, List<EnchantRule> rules, ItemStack item) {
		return compute(access, rules, item);
	}

	private static ItemStack sample(RegistryAccess access, List<EnchantRule> rules) {
		String saved = AutoEnchantConfig.itemId();
		if (!saved.isEmpty()) {
			Identifier id = Identifier.tryParse(saved);
			if (id != null) {
				var item = BuiltInRegistries.ITEM.getOptional(id);
				if (item.isPresent()) {
					return new ItemStack(item.get());
				}
			}
		}
		var lookup = access.lookupOrThrow(Registries.ENCHANTMENT);
		for (Item item : GUESS) {
			ItemStack stack = new ItemStack(item);
			boolean all = true;
			for (EnchantRule r : rules) {
				if (r.exclude()) {
					continue;
				}
				var holder = lookup.get(net.minecraft.resources.ResourceKey.create(Registries.ENCHANTMENT, Identifier.withDefaultNamespace(r.id())));
				if (holder.isEmpty() || !holder.get().value().isSupportedItem(stack)) {
					all = false;
					break;
				}
			}
			if (all) {
				return stack;
			}
		}
		return new ItemStack(Items.BOOK);
	}

	private static Plan compute(RegistryAccess access, List<EnchantRule> rules, ItemStack stack) {
		var lookup = access.lookupOrThrow(Registries.ENCHANTMENT);
		var table = lookup.get(EnchantmentTags.IN_ENCHANTING_TABLE);
		int best = 0;
		double bestChance = -1;
		for (int shelves = 0; shelves <= 15; shelves++) {
			RandomSource random = RandomSource.create(7919L * (shelves + 1));
			int ok = 0;
			for (int i = 0; i < SAMPLES; i++) {
				int cost = EnchantmentHelper.getEnchantmentCost(random, 2, shelves, stack);
				Stream<Holder<Enchantment>> pool = table.map(HolderSet::stream).orElseGet(Stream::empty).map(h -> (Holder<Enchantment>) h);
				List<EnchantmentInstance> result = EnchantmentHelper.selectEnchantment(random, stack, cost, pool);
				if (matches(rules, result)) {
					ok++;
				}
			}
			double chance = ok / (double) SAMPLES;
			if (chance > bestChance + 1e-9) { // ties keep the smaller count
				bestChance = chance;
				best = shelves;
			}
		}
		return new Plan(best, Math.max(0, bestChance));
	}

	static boolean matches(List<EnchantRule> rules, List<EnchantmentInstance> result) {
		for (EnchantRule r : rules) {
			int level = 0;
			for (EnchantmentInstance e : result) {
				if (EnchantRule.idOf(e.enchantment()).equals(r.id())) {
					level = e.level();
				}
			}
			if (r.exclude() ? level > 0 : level < r.min() || level > r.max()) {
				return false;
			}
		}
		return true;
	}
}

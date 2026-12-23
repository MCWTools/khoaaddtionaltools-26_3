package khoa.additional.autoenchant;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.inventory.EnchantmentScreen;
import net.minecraft.client.gui.screens.inventory.GrindstoneScreen;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.EnchantmentMenu;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import khoa.tools.client.config.KhoaConfig;
import khoa.tools.client.feature.KhoaFeature;
import khoa.tools.setting.Setting;

/**
 * Auto Enchant: you save an enchanting table and a grindstone once (right click each), choose the enchantments you want in the picker, then pick the item. The mod turns
 * the camera towards the table, opens it, puts the item and lapis in, reads the three offers and takes the best one that shows a wanted enchantment (top slot first); when none
 * does it takes slot 1 only to reroll. Then it grinds the item clean at the grindstone and repeats until the item has every wanted enchantment, or lapis / XP / tries run out.
 * Everything goes through the normal click packets of the open screens (no packet is forged). The item pick click itself is swallowed and never sent.
 */
public final class AutoEnchantFeature implements KhoaFeature {
	private static final String ID = AutoEnchantConfig.ID;

	private enum Phase { OFF, SETUP_TABLE, SETUP_GRIND, SELECT_ITEM, CONFIRM, RUN }

	private enum Step {
		PLAN, PRE, GO_TABLE, USE_TABLE, T_WAIT_SCREEN, T_PICK_ITEM, T_DROP_ITEM, T_LAPIS, T_WAIT_CLUES, T_DECIDE, T_WAIT_ENCH, T_RET_PICK, T_RET_DROP, T_CLOSE, EVAL,
		GO_GRIND, USE_GRIND, G_WAIT_SCREEN, G_PICK_ITEM, G_DROP_ITEM, G_WAIT_RESULT, G_TAKE, G_PUT_BACK, G_RET_PICK, G_RET_DROP, G_CLOSE
	}

	private static Phase phase = Phase.OFF;
	private static Step step = Step.PRE;
	private static int wait;
	private static int stepTicks;
	private static int retries;
	private static int cycles;
	private static CameraAim aim;
	private static BlockPos pendingTable;
	private static AutoEnchantConfig.Spot spot;
	private static int itemSlot;
	private static boolean needGrind;
	private static List<EnchantRule> rules = List.of();
	private static int plannedShelves;

	private static boolean on() {
		return phase != Phase.OFF;
	}

	private static int maxTries() {
		return Math.max(10, Math.min(1000, KhoaConfig.getInt(ID, "max_tries", 200)));
	}

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Auto Enchant";
	}

	@Override
	public String description() {
		return "Rerolls an item at your enchanting table until it has the enchantments you picked. First time: right click an enchanting table, then a grindstone (saved per server and dimension). "
			+ "Then pick the enchantments (minimum / maximum level, or exclude some) in Config, turn the card on and click the item in your inventory. "
			+ "It needs 3+ lapis, XP levels, both blocks in reach and exactly the calculated number of bookshelves. It reads only the one enchantment each slot shows; slot 3 is preferred, slot 1 is used to reroll.";
	}

	@Override
	public boolean isIllegal() {
		return true;
	}

	@Override
	public boolean isActive() {
		return on();
	}

	@Override
	public List<Setting> settings() {
		return List.of(
			Setting.action("picker", "Enchantment picker", "Choose which enchantments the item must have (with minimum / maximum level) and which it must not have. Only enchantments the table can give are listed.",
				"Open", () -> Minecraft.getInstance().gui.setScreen(new AutoEnchantScreen(Minecraft.getInstance().gui.screen()))),
			Setting.action("shelves", "Calculated best bookshelves amount:", "How many bookshelves around the table give the best chance to roll every wanted enchantment on the top slot. "
				+ "Calculated with the item you enchanted last (or a guess). Auto Enchant only runs with exactly this many bookshelves.", BookshelfPlanner::text, () -> {
				}),
			Setting.slider("camera_speed", "Camera speed", "How fast the camera turns, in percent of normal. Every turn is still a little different.", 50, 200,
				AutoEnchantConfig::cameraSpeed, v -> KhoaConfig.put(ID, "camera_speed", v)),
			Setting.slider("max_tries", "Max rerolls", "Auto Enchant stops after this many enchants.", 10, 1000, AutoEnchantFeature::maxTries, v -> KhoaConfig.put(ID, "max_tries", v)),
			Setting.action("forget", "Saved table and grindstone", "Forgets the saved positions of this server and dimension; the next start asks for them again.", "Forget",
				() -> {
					AutoEnchantConfig.forget(Minecraft.getInstance());
					KhoaFeature.say(Minecraft.getInstance(), "Auto Enchant: saved positions forgotten.");
				}));
	}

	@Override
	public void activate(Minecraft mc) {
		if (on()) {
			stop(mc, "stopped.");
			return;
		}
		if (mc.level == null || mc.player == null) {
			return;
		}
		rules = AutoEnchantConfig.rules();
		if (!EnchantRule.hasWanted(rules)) {
			KhoaFeature.say(mc, "Auto Enchant: pick the enchantments you want first (Config > Enchantment picker).");
			return;
		}
		spot = AutoEnchantConfig.load(mc);
		cycles = 0;
		needGrind = false;
		aim = null;
		if (spot == null) {
			phase = Phase.SETUP_TABLE;
			KhoaFeature.say(mc, "Auto Enchant: Click an enchant table");
			return;
		}
		beginRun(mc);
	}

	// ---- setup ----------------------------------------------------------------------------------------------------------

	private static void beginRun(Minecraft mc) {
		LocalPlayer p = mc.player;
		if (!p.isWithinBlockInteractionRange(spot.table(), 0.0)) {
			stop(mc, "the enchanting table is out of reach.");
			return;
		}
		if (!p.isWithinBlockInteractionRange(spot.grind(), 0.0)) {
			stop(mc, "the grindstone is out of reach.");
			return;
		}
		if (mc.level.getBlockState(spot.table()).getBlock() != Blocks.ENCHANTING_TABLE || mc.level.getBlockState(spot.grind()).getBlock() != Blocks.GRINDSTONE) {
			AutoEnchantConfig.forget(mc);
			stop(mc, "the saved table or grindstone is not there any more. Start again to save them.");
			return;
		}
		phase = Phase.SELECT_ITEM;
		KhoaFeature.say(mc, "Auto Enchant: Click on the item you want to enchant (open your inventory and click it)");
	}

	private static InteractionResult onUseBlock(net.minecraft.world.entity.player.Player player, net.minecraft.world.level.Level level, InteractionHand hand, BlockHitResult hit) {
		if (!level.isClientSide() || hand != InteractionHand.MAIN_HAND) {
			return InteractionResult.PASS;
		}
		Minecraft mc = Minecraft.getInstance();
		var block = level.getBlockState(hit.getBlockPos()).getBlock();
		if (phase == Phase.SETUP_TABLE) {
			if (block == Blocks.ENCHANTING_TABLE) {
				pendingTable = hit.getBlockPos().immutable();
				phase = Phase.SETUP_GRIND;
				KhoaFeature.say(mc, "Auto Enchant: table saved. Click a grindstone");
				return InteractionResult.SUCCESS;
			}
			if (block == Blocks.GRINDSTONE) {
				KhoaFeature.say(mc, "Auto Enchant: that is a grindstone. Click the enchanting table first.");
				return InteractionResult.SUCCESS;
			}
		} else if (phase == Phase.SETUP_GRIND) {
			if (block == Blocks.GRINDSTONE) {
				spot = new AutoEnchantConfig.Spot(AutoEnchantConfig.currentKey(mc), pendingTable, hit.getBlockPos().immutable());
				AutoEnchantConfig.save(spot);
				KhoaFeature.say(mc, "Auto Enchant: positions saved.");
				beginRun(mc);
				return InteractionResult.SUCCESS;
			}
			if (block == Blocks.ENCHANTING_TABLE) {
				KhoaFeature.say(mc, "Auto Enchant: that is the enchanting table. Click a grindstone.");
				return InteractionResult.SUCCESS;
			}
		}
		return InteractionResult.PASS;
	}

	/** Called by the container screen mixin before a slot click is sent. Returns true to swallow the click. */
	public static boolean onSlotClick(Slot slot) {
		if (phase != Phase.SELECT_ITEM || slot == null) {
			return false;
		}
		Minecraft mc = Minecraft.getInstance();
		if (!(slot.container instanceof Inventory) || !slot.hasItem() || slot.getContainerSlot() > 35) {
			KhoaFeature.say(mc, "Auto Enchant: click an item in YOUR inventory (hotbar or main part).");
			return true;
		}
		ItemStack stack = slot.getItem();
		boolean enchanted = !enchantsOf(stack).isEmpty();
		if (!stack.isEnchantable() && !enchanted) {
			KhoaFeature.say(mc, "Auto Enchant: that item cannot be enchanted.");
			return true;
		}
		if (stack.getCount() != 1) {
			KhoaFeature.say(mc, "Auto Enchant: use a single item, not a stack.");
			return true;
		}
		itemSlot = slot.getContainerSlot();
		AutoEnchantConfig.saveItemId(BuiltInRegistries.ITEM.getKey(stack.getItem()).toString());
		if (enchanted) {
			phase = Phase.CONFIRM;
			mc.gui.setScreen(new ConfirmScreen(yes -> {
				if (yes) {
					mc.gui.setScreen(null);
					startRun(mc);
				} else {
					mc.gui.setScreen(null);
					stop(mc, "cancelled.");
				}
			}, Component.literal("Auto Enchant"), Component.literal("Confirm your item already have enchant, proceed?"), Component.literal("Confirm"), Component.literal("Cancel")));
		} else {
			mc.gui.setScreen(null);
			startRun(mc);
		}
		return true;
	}

	private static void startRun(Minecraft mc) {
		LocalPlayer p = mc.player;
		if (!p.hasInfiniteMaterials() && lapis(p) < 3) {
			stop(mc, "not enough lapis lazuli (need at least 3).");
			return;
		}
		ItemStack stack = p.getInventory().getItem(itemSlot);
		needGrind = !enchantsOf(stack).isEmpty();
		phase = Phase.RUN;
		step = Step.PLAN;
		wait = 0;
		stepTicks = 0;
		retries = 0;
		KhoaFeature.say(mc, "Auto Enchant: calculating the bookshelves...");
	}

	// ---- helpers ------------------------------------------------------------------------------------------------------------

	private static ItemEnchantments enchantsOf(ItemStack stack) {
		return EnchantmentHelper.getEnchantmentsForCrafting(stack);
	}

	private static int lapis(LocalPlayer p) {
		int n = 0;
		Inventory inv = p.getInventory();
		for (int i = 0; i < inv.getContainerSize(); i++) {
			ItemStack s = inv.getItem(i);
			if (s.is(Items.LAPIS_LAZULI)) {
				n += s.getCount();
			}
		}
		return n;
	}

	private static Slot menuSlotOfInventory(AbstractContainerMenu menu, Inventory inv, int index) {
		for (Slot s : menu.slots) {
			if (s.container == inv && s.getContainerSlot() == index) {
				return s;
			}
		}
		return null;
	}

	private static int delay() {
		return 3 + ThreadLocalRandom.current().nextInt(6);
	}

	private static void click(Minecraft mc, AbstractContainerMenu menu, Slot slot, ContainerInput input) {
		mc.gameMode.handleContainerInput(menu.containerId, slot.index, 0, input, mc.player);
	}

	private static void stop(Minecraft mc, String reason) {
		boolean was = on();
		phase = Phase.OFF;
		aim = null;
		if (mc.player != null && (mc.gui.screen() instanceof EnchantmentScreen || mc.gui.screen() instanceof GrindstoneScreen)) {
			mc.player.closeContainer();
		}
		if (was) {
			KhoaFeature.say(mc, "Auto Enchant: " + reason + (cycles > 0 ? " (" + cycles + " enchant(s) done)" : ""));
		}
	}

	private static void go(Step next, int ticks) {
		step = next;
		wait = ticks;
		stepTicks = 0;
	}

	// ---- the run ----------------------------------------------------------------------------------------------------------------

	private static void tick(Minecraft mc) {
		if (phase != Phase.RUN) {
			return;
		}
		LocalPlayer p = mc.player;
		if (p == null || mc.level == null || mc.gameMode == null) {
			phase = Phase.OFF;
			return;
		}
		if (wait > 0) {
			wait--;
			return;
		}
		if (aim != null) {
			if (aim.tick(p)) {
				aim = null;
				wait = 2 + ThreadLocalRandom.current().nextInt(4);
			}
			return;
		}
		if (++stepTicks > 160) {
			stop(mc, "timed out at step " + step + ".");
			return;
		}
		try {
			run(mc, p);
		} catch (RuntimeException e) {
			phase = Phase.OFF;
			aim = null;
			KhoaFeature.say(mc, "Auto Enchant: stopped, error " + e);
		}
	}

	private static void run(Minecraft mc, LocalPlayer p) {
		Inventory inv = p.getInventory();
		switch (step) {
			case PLAN -> {
				var plan = BookshelfPlanner.planAsync(mc.level.registryAccess(), rules);
				if (plan == null) {
					return;
				}
				if (plan.chance() <= 0) {
					stop(mc, "the wanted enchantments cannot appear together on this item.");
					return;
				}
				int have = BookshelfPlanner.count(mc.level, spot.table());
				plannedShelves = plan.bookshelves();
				if (have != plannedShelves) {
					stop(mc, "put exactly " + plannedShelves + " bookshelves around the enchanting table (found " + have + ").");
					return;
				}
				KhoaFeature.say(mc, String.format(java.util.Locale.ROOT, "Auto Enchant: %d bookshelves, %.2f%% per roll. Running.", plannedShelves, plan.chance() * 100));
				go(Step.PRE, 0);
			}
			case PRE -> {
				ItemStack stack = inv.getItem(itemSlot);
				if (stack.isEmpty()) {
					stop(mc, "the item is gone from its slot.");
					return;
				}
				if (EnchantRule.satisfied(rules, enchantsOf(stack))) {
					stop(mc, "the item has every wanted enchantment.");
					return;
				}
				if (cycles >= maxTries()) {
					stop(mc, "reached the max rerolls.");
					return;
				}
				if (needGrind) {
					go(Step.GO_GRIND, delay());
					return;
				}
				if (!p.hasInfiniteMaterials() && lapis(p) < 3) {
					stop(mc, "out of lapis lazuli (need at least 3).");
					return;
				}
				if (BookshelfPlanner.count(mc.level, spot.table()) != plannedShelves) {
					stop(mc, "the number of bookshelves changed (need exactly " + plannedShelves + ").");
					return;
				}
				go(Step.GO_TABLE, delay());
			}
			case GO_TABLE -> goTo(mc, p, spot.table(), Step.USE_TABLE);
			case USE_TABLE -> useBlock(mc, p, spot.table(), Step.T_WAIT_SCREEN);
			case T_WAIT_SCREEN -> {
				if (mc.gui.screen() instanceof EnchantmentScreen) {
					go(Step.T_PICK_ITEM, delay());
				}
			}
			case T_PICK_ITEM -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				Slot s = menuSlotOfInventory(menu, inv, itemSlot);
				if (s == null || !s.hasItem()) {
					stop(mc, "cannot find the item in the enchanting screen.");
					return;
				}
				click(mc, menu, s, ContainerInput.PICKUP);
				go(Step.T_DROP_ITEM, delay());
			}
			case T_DROP_ITEM -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menu.getSlot(0), ContainerInput.PICKUP);
				go(Step.T_LAPIS, delay());
			}
			case T_LAPIS -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				if (!menu.getSlot(0).hasItem()) {
					stop(mc, "the item did not go into the enchanting slot.");
					return;
				}
				if (!p.hasInfiniteMaterials()) {
					for (Slot s : menu.slots) {
						if (s.container == inv && s.getItem().is(Items.LAPIS_LAZULI)) {
							click(mc, menu, s, ContainerInput.QUICK_MOVE);
							break;
						}
					}
					if (menu.getSlot(1).getItem().getCount() < 3) {
						stop(mc, "not enough lapis lazuli (need at least 3).");
						return;
					}
				}
				go(Step.T_WAIT_CLUES, delay());
			}
			case T_WAIT_CLUES -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				if (stepTicks > 40) {
					stop(mc, "the table offers nothing for this item.");
					return;
				}
				if (menu.costs[2] > 0 && menu.enchantClue[2] != -1 || menu.costs[0] > 0 && stepTicks > 15) {
					go(Step.T_DECIDE, delay() + 4);
				}
			}
			case T_DECIDE -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				int pick = choose(mc, p, menu);
				if (pick < 0) {
					stop(mc, "not enough XP levels or lapis for even the cheapest slot.");
					return;
				}
				mc.gameMode.handleInventoryButtonClick(menu.containerId, pick);
				cycles++;
				go(Step.T_WAIT_ENCH, 4);
			}
			case T_WAIT_ENCH -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				if (!enchantsOf(menu.getSlot(0).getItem()).isEmpty()) {
					go(Step.T_RET_PICK, delay());
				} else if (stepTicks > 60) {
					stop(mc, "the server did not enchant the item.");
				}
			}
			case T_RET_PICK -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menu.getSlot(0), ContainerInput.PICKUP);
				go(Step.T_RET_DROP, delay());
			}
			case T_RET_DROP -> {
				var menu = ((EnchantmentScreen) mc.gui.screen()).getMenu();
				Slot s = menuSlotOfInventory(menu, inv, itemSlot);
				click(mc, menu, s, ContainerInput.PICKUP);
				go(Step.T_CLOSE, delay());
			}
			case T_CLOSE -> {
				p.closeContainer();
				go(Step.EVAL, delay());
			}
			case EVAL -> {
				ItemStack stack = inv.getItem(itemSlot);
				if (stack.isEmpty()) {
					stop(mc, "the item is not in its slot after enchanting.");
					return;
				}
				needGrind = true;
				go(Step.PRE, 2);
			}
			case GO_GRIND -> goTo(mc, p, spot.grind(), Step.USE_GRIND);
			case USE_GRIND -> useBlock(mc, p, spot.grind(), Step.G_WAIT_SCREEN);
			case G_WAIT_SCREEN -> {
				if (mc.gui.screen() instanceof GrindstoneScreen) {
					go(Step.G_PICK_ITEM, delay());
				}
			}
			case G_PICK_ITEM -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				Slot s = menuSlotOfInventory(menu, inv, itemSlot);
				if (s == null || !s.hasItem()) {
					stop(mc, "cannot find the item in the grindstone screen.");
					return;
				}
				click(mc, menu, s, ContainerInput.PICKUP);
				go(Step.G_DROP_ITEM, delay());
			}
			case G_DROP_ITEM -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menu.getSlot(0), ContainerInput.PICKUP);
				go(Step.G_WAIT_RESULT, delay());
			}
			case G_WAIT_RESULT -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				if (menu.getSlot(2).hasItem()) {
					go(Step.G_TAKE, delay());
				} else if (stepTicks > 25) {
					go(Step.G_RET_PICK, 1); // nothing to remove (only curses): take the item back unchanged
				}
			}
			case G_TAKE -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menu.getSlot(2), ContainerInput.PICKUP);
				go(Step.G_PUT_BACK, delay());
			}
			case G_PUT_BACK -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menuSlotOfInventory(menu, inv, itemSlot), ContainerInput.PICKUP);
				go(Step.G_CLOSE, delay());
			}
			case G_RET_PICK -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menu.getSlot(0), ContainerInput.PICKUP);
				go(Step.G_RET_DROP, delay());
			}
			case G_RET_DROP -> {
				var menu = ((GrindstoneScreen) mc.gui.screen()).getMenu();
				click(mc, menu, menuSlotOfInventory(menu, inv, itemSlot), ContainerInput.PICKUP);
				go(Step.G_CLOSE, delay());
			}
			case G_CLOSE -> {
				p.closeContainer();
				needGrind = false;
				go(Step.PRE, delay());
			}
		}
	}

	private static void goTo(Minecraft mc, LocalPlayer p, BlockPos pos, Step next) {
		if (mc.gui.screen() != null) {
			p.closeContainer();
		}
		if (!p.isWithinBlockInteractionRange(pos, 0.0)) {
			stop(mc, "the " + (pos.equals(spot.table()) ? "enchanting table" : "grindstone") + " is out of reach.");
			return;
		}
		aim = new CameraAim(p, Vec3.atCenterOf(pos), AutoEnchantConfig.cameraSpeed());
		retries = 0;
		go(next, 0);
	}

	private static void useBlock(Minecraft mc, LocalPlayer p, BlockPos pos, Step next) {
		HitResult hit = mc.hitResult;
		if (hit instanceof BlockHitResult bhr && bhr.getBlockPos().equals(pos)) {
			mc.gameMode.useItemOn(p, InteractionHand.MAIN_HAND, bhr);
			go(next, delay());
			return;
		}
		if (++retries > 12) {
			stop(mc, "something is in the way of the " + (pos.equals(spot.table()) ? "enchanting table" : "grindstone") + ".");
			return;
		}
		aim = new CameraAim(p, Vec3.atCenterOf(pos), AutoEnchantConfig.cameraSpeed());
	}

	/** Slot to click: the highest slot whose visible enchantment is wanted (right level, not excluded) and affordable; none = reroll with slot 1. -1 = cannot afford any. */
	private static int choose(Minecraft mc, LocalPlayer p, EnchantmentMenu menu) {
		var lookup = mc.level.registryAccess().lookupOrThrow(Registries.ENCHANTMENT);
		for (int i = 2; i >= 0; i--) {
			if (!affordable(p, menu, i)) {
				continue;
			}
			int clue = menu.enchantClue[i];
			if (clue < 0) {
				continue;
			}
			Optional<? extends Holder<Enchantment>> holder = lookup.get(clue);
			if (holder.isEmpty()) {
				continue;
			}
			String id = EnchantRule.idOf(holder.get());
			int level = menu.levelClue[i];
			for (EnchantRule r : rules) {
				if (r.id().equals(id) && !r.exclude() && level >= r.min() && level <= r.max()) {
					return i;
				}
			}
		}
		return affordable(p, menu, 0) ? 0 : -1;
	}

	private static boolean affordable(LocalPlayer p, EnchantmentMenu menu, int slot) {
		if (menu.costs[slot] <= 0) {
			return false;
		}
		if (p.hasInfiniteMaterials()) {
			return true;
		}
		return p.experienceLevel >= menu.costs[slot] && menu.getSlot(1).getItem().getCount() >= slot + 1;
	}

	@Override
	public void onInit() {
		UseBlockCallback.EVENT.register(AutoEnchantFeature::onUseBlock);
		ClientTickEvents.END_CLIENT_TICK.register(AutoEnchantFeature::tick);
		ClientPlayConnectionEvents.DISCONNECT.register((handler, mc) -> {
			phase = Phase.OFF;
			aim = null;
		});
	}
}

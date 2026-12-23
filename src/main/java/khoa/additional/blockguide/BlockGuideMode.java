package khoa.additional.blockguide;

import java.util.function.Consumer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.EntityTypes;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.PushReaction;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * Everything the Block Texture Guide can show. Each mode looks at one block (and its neighbours) and says, for each of the six
 * faces, "yes" (green), "no" (red, only when the player asks for it) or nothing (face not relevant / not visible).
 */
public enum BlockGuideMode {
	SPIDER_CLIMB("Climbable face (spider)", s -> {
		for (Direction d : Direction.Plane.HORIZONTAL) {
			if (!s.neighbourPassable(d)) {
				continue;
			}
			// the wall plane of the block's collision shape must be (nearly) at the block edge, otherwise the spider cannot hug it
			VoxelShape shape = s.collision(s.state);
			boolean reaches = !shape.isEmpty() && (d.getAxisDirection() == Direction.AxisDirection.POSITIVE
				? shape.max(d.getAxis()) >= 0.6 : shape.min(d.getAxis()) <= 0.4);
			s.face(d, reaches);
		}
	}),
	CLIMBABLE_BLOCK("Climbable block (ladder, vine, scaffolding)", s -> s.block(s.state.is(BlockTags.CLIMBABLE))),
	GLOWING("Glowing (emits light)", s -> s.block(s.state.getLightEmission() > 0)),
	TRANSPARENT("Transparent (light passes freely)", s -> s.block(s.state.getLightDampening() == 0)),
	CONDUCTIVE("Conductive (redstone can power it)", s -> s.block(s.state.isRedstoneConductor(s.level, s.pos))),
	SUFFOCATING("Suffocating (hurts a mob inside)", s -> s.block(s.state.isSuffocating(s.level, s.pos))),
	STURDY_FACE("Sturdy face (torch, lever, dust, button)", s -> {
		for (Direction d : Direction.values()) {
			if (s.exposed(d)) {
				s.face(d, s.state.isFaceSturdy(s.level, s.pos, d));
			}
		}
	}),
	SIGNAL_SOURCE("Redstone signal source", s -> s.block(s.state.isSignalSource())),
	POWERED("Receiving redstone power", s -> s.block(s.level.hasNeighborSignal(s.pos))),
	PISTON("Piston can push it", s -> {
		PushReaction reaction = s.state.getPistonPushReaction();
		boolean pushable = (reaction == PushReaction.PUSH_PULL || reaction == PushReaction.PUSH)
			&& !s.state.hasBlockEntity() && s.state.getDestroySpeed(s.level, s.pos) >= 0;
		s.block(pushable);
	}),
	SPAWN_SURFACE("Mob spawn surface (shape only)", s -> spawn(s, false)),
	SPAWN_DARK("Hostile spawn spot (block light 0)", s -> spawn(s, true)),
	TALL_COLLISION("Blocks mob jumping (collision over 1 block)", s -> s.block(s.collision(s.state).isEmpty() ? false
		: s.collision(s.state).max(Direction.Axis.Y) > 1.0)),
	WALK_THROUGH("Walk through (no collision)", s -> s.block(s.collision(s.state).isEmpty())),
	REPLACEABLE("Replaceable (placing a block overwrites it)", s -> s.block(s.state.canBeReplaced())),
	FLUID("Contains fluid (water, lava)", s -> s.block(!s.state.getFluidState().isEmpty()), true),
	SPECIAL_MOVEMENT("Special movement (ice, soul sand, honey, slime)", s -> s.block(
		s.state.getBlock().getFriction() != 0.6F || s.state.getBlock().getSpeedFactor() != 1.0F
			|| s.state.getBlock().getJumpFactor() != 1.0F));

	/** One block under inspection plus the answer being built. Reused for every block of a scan. */
	public static final class Probe {
		public ClientLevel level;
		public BlockPos pos;
		public BlockState state;
		int yes;
		int no;
		private final BlockPos.MutableBlockPos scratch = new BlockPos.MutableBlockPos();

		void reset(ClientLevel level, BlockPos pos, BlockState state) {
			this.level = level;
			this.pos = pos;
			this.state = state;
			yes = 0;
			no = 0;
		}

		/** Bit mask of the faces answered "yes" (bit = {@link Direction#ordinal()}). */
		public int yes() {
			return yes;
		}

		/** Bit mask of the faces answered "no". */
		public int no() {
			return no;
		}

		VoxelShape collision(BlockState st) {
			return st.getCollisionShape(level, pos);
		}

		BlockState neighbour(Direction d) {
			return level.getBlockState(scratch.setWithOffset(pos, d));
		}

		/** The face is visible from outside: the block next to it does not fill its whole side. */
		boolean exposed(Direction d) {
			return !neighbour(d).isSolidRender();
		}

		/** A mob could stand in the cell next to this face. */
		boolean neighbourPassable(Direction d) {
			scratch.setWithOffset(pos, d);
			BlockState n = level.getBlockState(scratch);
			return n.getCollisionShape(level, scratch).isEmpty() && n.getFluidState().isEmpty();
		}

		void face(Direction d, boolean ok) {
			if (ok) {
				yes |= 1 << d.ordinal();
			} else {
				no |= 1 << d.ordinal();
			}
		}

		/** Whole-block property: every visible face gets the same answer. */
		void block(boolean ok) {
			for (Direction d : Direction.values()) {
				if (exposed(d)) {
					face(d, ok);
				}
			}
		}
	}

	private static void spawn(Probe s, boolean needDark) {
		if (!s.exposed(Direction.UP)) {
			return;
		}
		BlockPos above = s.pos.above();
		BlockState up = s.level.getBlockState(above);
		BlockState up2 = s.level.getBlockState(above.above());
		boolean room = up.getCollisionShape(s.level, above).isEmpty() && up.getFluidState().isEmpty()
			&& !up.is(BlockTags.PREVENT_MOB_SPAWNING_INSIDE)
			&& up2.getCollisionShape(s.level, above.above()).isEmpty() && up2.getFluidState().isEmpty();
		boolean ok = room && s.state.isValidSpawn(s.level, s.pos, EntityTypes.ZOMBIE);
		if (ok && needDark) {
			ok = s.level.getLightEngine().getLayerListener(LightLayer.BLOCK).getLightValue(above) == 0;
		}
		s.face(Direction.UP, ok);
	}

	private final String label;
	private final Consumer<Probe> rule;
	private final boolean includeLiquids;

	BlockGuideMode(String label, Consumer<Probe> rule) {
		this(label, rule, false);
	}

	BlockGuideMode(String label, Consumer<Probe> rule, boolean includeLiquids) {
		this.label = label;
		this.rule = rule;
		this.includeLiquids = includeLiquids;
	}

	public String label() {
		return label;
	}

	/** Fills {@code probe} with the answer for the block it was reset to. Air (and plain fluid blocks, unless this mode is about fluids) is skipped. */
	public void test(Probe probe) {
		BlockState st = probe.state;
		if (st.isAir() || (!includeLiquids && st.getBlock() instanceof LiquidBlock)) {
			return;
		}
		rule.accept(probe);
	}
}

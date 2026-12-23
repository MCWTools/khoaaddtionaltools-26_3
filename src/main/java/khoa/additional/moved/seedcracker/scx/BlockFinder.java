package khoa.additional.moved.seedcracker.scx;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

public abstract class BlockFinder extends Finder {

    private final Set<BlockState> targetBlockStates = new HashSet<>();
    protected List<BlockPos> searchPositions = new ArrayList<>();

    public BlockFinder(Level world, ChunkPos chunkPos, Block block) {
        super(world, chunkPos);
        this.targetBlockStates.addAll(block.getStateDefinition().getPossibleStates());
    }

    public BlockFinder(Level world, ChunkPos chunkPos, BlockState... blockStates) {
        super(world, chunkPos);
        this.targetBlockStates.addAll(Arrays.stream(blockStates).toList());
    }

    @Override
    public List<BlockPos> findInChunk() {
        List<BlockPos> result = new ArrayList<>();
        ChunkAccess chunk = this.world.getChunk(this.chunkPos.getWorldPosition());

        // A 16x16x16 section whose palette has none of the target states cannot hold a hit, so its blocks are never read.
        // Most chunks have no chest at all: they return here after one palette check per section instead of ~98k block reads.
        LevelChunkSection[] sections = chunk.getSections();
        int minY = chunk.getMinY();
        boolean[] possible = new boolean[sections.length];
        boolean any = false;
        for (int i = 0; i < sections.length; i++) {
            possible[i] = sections[i].maybeHas(this.targetBlockStates::contains);
            any |= possible[i];
        }
        if (!any) {
            return result;
        }

        for (BlockPos blockPos : this.searchPositions) {
            int sectionIndex = (blockPos.getY() - minY) >> 4;
            if (sectionIndex < 0 || sectionIndex >= possible.length || !possible[sectionIndex]) {
                continue;
            }
            BlockState currentState = chunk.getBlockState(blockPos);

            if (this.targetBlockStates.contains(currentState)) {
                result.add(this.chunkPos.getWorldPosition().offset(blockPos));
            }
        }

        return result;
    }

}
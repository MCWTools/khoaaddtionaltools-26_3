package khoa.additional.moved.seedcracker.scx;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;

public abstract class Finder {

    protected static final List<BlockPos> CHUNK_POSITIONS = new ArrayList<>();
    protected static final List<BlockPos> SUB_CHUNK_POSITIONS = new ArrayList<>();
    protected static HeightContext heightContext;

    static {
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                for (int y = 0; y < 16; y++) {
                    SUB_CHUNK_POSITIONS.add(new BlockPos(x, y, z));
                }
            }
        }
    }

    protected Minecraft mc = Minecraft.getInstance();
    protected final List<Cuboid> cuboids = new ArrayList<>();
    protected Level world;
    protected ChunkPos chunkPos;

    public Finder(Level world, ChunkPos chunkPos) {
        this.world = world;
        this.chunkPos = chunkPos;
    }

    public static List<BlockPos> buildSearchPositions(List<BlockPos> base, Predicate<BlockPos> removeIf) {
        List<BlockPos> newList = new ArrayList<>();

        for (BlockPos pos : base) {
            if (!removeIf.test(pos)) {
                newList.add(pos);
            }
        }

        return newList;
    }

    /** Pieces that belong to this finder and always look at the same chunk (they are built once and moved with {@link #retarget}). */
    protected List<? extends Finder> children() {
        return List.of();
    }

    /** Points this finder (and its pieces) at another chunk, so the block pattern does not have to be built again for every chunk. */
    public void retarget(Level newWorld, ChunkPos newChunk) {
        this.world = newWorld;
        this.chunkPos = newChunk;
        this.cuboids.clear();
        for (Finder child : children()) {
            child.retarget(newWorld, newChunk);
        }
    }

    public Level getWorld() {
        return this.world;
    }

    public ChunkPos getChunkPos() {
        return this.chunkPos;
    }

    public abstract List<BlockPos> findInChunk();

    public boolean isUseless() {
        return this.cuboids.isEmpty();
    }

    public abstract boolean isValidDimension(DimensionType dimension);

    public boolean isOverworld(DimensionType dimension) {
        return dimension.skybox() == DimensionType.Skybox.OVERWORLD;
    }

    public boolean isNether(DimensionType dimension) {
        return dimension.skybox() == DimensionType.Skybox.NONE;
    }

    public boolean isEnd(DimensionType dimension) {
        return dimension.skybox() == DimensionType.Skybox.END;
    }

    public static String inferDimension(DimensionType dimension) {
        return switch (dimension.skybox()) {
            case OVERWORLD -> "overworld";
            case NONE -> "the_nether";
            case END -> "the_end";
        };
    }
}

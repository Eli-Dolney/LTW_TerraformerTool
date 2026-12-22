package com.github.elidolney.ltwterraformer;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/**
 * What a Terraformer click builds with: a mix of picked blocks, the offhand block, or nothing chosen at all, in
 * which case the clicked block is used and sculpting keeps the look of the ground.
 */
final class Brush {
    private static final List<Block> WILD_PLANTS = List.of(
            Blocks.SHORT_GRASS, Blocks.SHORT_GRASS, Blocks.SHORT_GRASS, Blocks.SHORT_GRASS, Blocks.SHORT_GRASS,
            Blocks.SHORT_GRASS, Blocks.TALL_GRASS, Blocks.FERN, Blocks.DANDELION, Blocks.POPPY, Blocks.OXEYE_DAISY,
            Blocks.CORNFLOWER, Blocks.AZURE_BLUET);

    private final List<BlockState> states;
    private final boolean natural;

    private Brush(List<BlockState> states, boolean natural) {
        this.states = states;
        this.natural = natural;
    }

    static Brush of(ItemStack tool, ServerPlayer player, BlockState clicked) {
        List<BlockState> palette = ToolData.palette(tool);
        if (!palette.isEmpty()) {
            return new Brush(palette, false);
        }
        if (player.getOffhandItem().getItem() instanceof BlockItem blockItem) {
            return new Brush(List.of(blockItem.getBlock().defaultBlockState()), false);
        }
        return new Brush(List.of(clicked.isAir() ? Blocks.DIRT.defaultBlockState() : clicked), true);
    }

    /** True when the player chose no material. */
    boolean natural() {
        return natural;
    }

    BlockState at(BlockPos pos) {
        return states.size() == 1 ? states.getFirst()
                : states.get(TerrainMath.mixIndex(pos.getX(), pos.getY(), pos.getZ(), states.size()));
    }

    /** The block for a position that ends up covered by the brush's own surface. */
    BlockState below(BlockPos pos) {
        return natural ? buried(at(pos)) : at(pos);
    }

    boolean contains(Block block) {
        for (BlockState state : states) {
            if (state.is(block)) {
                return true;
            }
        }
        return false;
    }

    boolean isOnly(Block block) {
        for (BlockState state : states) {
            if (!state.is(block)) {
                return false;
            }
        }
        return true;
    }

    /** What a surface block becomes once something lies on top of it; most blocks stay as they are. */
    static BlockState buried(BlockState state) {
        return state.is(Blocks.GRASS_BLOCK) || state.is(Blocks.PODZOL) || state.is(Blocks.MYCELIUM)
                || state.is(Blocks.DIRT_PATH) || state.is(Blocks.FARMLAND) ? Blocks.DIRT.defaultBlockState() : state;
    }

    static BlockState wildPlant(BlockPos pos, long salt) {
        return WILD_PLANTS.get(TerrainMath.mixIndex(pos.getX() + (int) salt, 0, pos.getZ(), WILD_PLANTS.size()))
                .defaultBlockState();
    }
}

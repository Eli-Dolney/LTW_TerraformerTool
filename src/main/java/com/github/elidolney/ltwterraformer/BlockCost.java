package com.github.elidolney.ltwterraformer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.MultifaceBlock;
import net.minecraft.world.level.block.VineBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.BooleanProperty;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.SlabType;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/** What a block costs a survival player, and which parts of a copied block they do not get for free. */
final class BlockCost {
    /** Growth, stored liquids, charges and contents that took more than the block itself to make. */
    private static final List<IntegerProperty> EARNED = List.of(
            BlockStateProperties.AGE_1, BlockStateProperties.AGE_2, BlockStateProperties.AGE_3,
            BlockStateProperties.AGE_4, BlockStateProperties.AGE_5, BlockStateProperties.AGE_7,
            BlockStateProperties.AGE_15, BlockStateProperties.AGE_25, BlockStateProperties.STAGE,
            BlockStateProperties.LEVEL_COMPOSTER, BlockStateProperties.LEVEL_HONEY,
            BlockStateProperties.RESPAWN_ANCHOR_CHARGES);
    private static final List<BooleanProperty> FILLED = List.of(
            BlockStateProperties.WATERLOGGED, BlockStateProperties.BERRIES, BlockStateProperties.HAS_RECORD,
            BlockStateProperties.HAS_BOOK, BlockStateProperties.HAS_BOTTLE_0, BlockStateProperties.HAS_BOTTLE_1,
            BlockStateProperties.HAS_BOTTLE_2, BlockStateProperties.EXTENDED, BlockStateProperties.EYE,
            BlockStateProperties.CHISELED_BOOKSHELF_SLOT_0_OCCUPIED, BlockStateProperties.CHISELED_BOOKSHELF_SLOT_1_OCCUPIED,
            BlockStateProperties.CHISELED_BOOKSHELF_SLOT_2_OCCUPIED, BlockStateProperties.CHISELED_BOOKSHELF_SLOT_3_OCCUPIED,
            BlockStateProperties.CHISELED_BOOKSHELF_SLOT_4_OCCUPIED, BlockStateProperties.CHISELED_BOOKSHELF_SLOT_5_OCCUPIED);
    private static final List<IntegerProperty> STACKED = List.of(BlockStateProperties.LAYERS, BlockStateProperties.CANDLES,
            BlockStateProperties.PICKLES, BlockStateProperties.EGGS, BlockStateProperties.FLOWER_AMOUNT);

    private BlockCost() {
    }

    /** The item a survival player pays for this block, or null when it has no item or is the free half of a pair. */
    @Nullable
    static Item item(BlockState state) {
        if (state.isAir() || isSecondHalf(state)) {
            return null;
        }
        if (state.is(Blocks.FARMLAND) || state.is(Blocks.DIRT_PATH)) {
            return Items.DIRT;
        }
        Item item = state.getBlock().asItem();
        return item == Items.AIR ? null : item;
    }

    /** How many of {@link #item} the block is worth: two for a double slab, four for a cluster of four candles. */
    static int count(BlockState state) {
        if (state.hasProperty(BlockStateProperties.SLAB_TYPE)) {
            return state.getValue(BlockStateProperties.SLAB_TYPE) == SlabType.DOUBLE ? 2 : 1;
        }
        for (IntegerProperty property : STACKED) {
            if (state.hasProperty(property)) {
                return state.getValue(property);
            }
        }
        if (state.getBlock() instanceof MultifaceBlock) {
            int faces = 0;
            for (Direction direction : Direction.values()) {
                faces += MultifaceBlock.hasFace(state, direction) ? 1 : 0;
            }
            return Math.max(1, faces);
        }
        if (state.getBlock() instanceof VineBlock) {
            int faces = 0;
            for (BooleanProperty property : VineBlock.PROPERTY_BY_DIRECTION.values()) {
                faces += state.getValue(property) ? 1 : 0;
            }
            return Math.max(1, faces);
        }
        return 1;
    }

    /** The version of a copied block the item alone can make: crops as seedlings, cauldrons empty, nothing charged. */
    static BlockState survivalState(BlockState state) {
        Block block = state.getBlock();
        if (block == Blocks.WATER_CAULDRON || block == Blocks.LAVA_CAULDRON || block == Blocks.POWDER_SNOW_CAULDRON) {
            return Blocks.CAULDRON.defaultBlockState();
        }
        if (block == Blocks.TALL_SEAGRASS || block == Blocks.KELP || block == Blocks.KELP_PLANT) {
            return Blocks.AIR.defaultBlockState();
        }
        BlockState plain = state;
        for (IntegerProperty property : EARNED) {
            if (plain.hasProperty(property)) {
                plain = plain.setValue(property, block.defaultBlockState().getValue(property));
            }
        }
        for (BooleanProperty property : FILLED) {
            if (plain.hasProperty(property)) {
                plain = plain.setValue(property, false);
            }
        }
        return plain;
    }

    /** Upper door and plant halves and bed heads come with the item that pays for their other half. */
    static boolean isSecondHalf(BlockState state) {
        return state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)
                && state.getValue(BlockStateProperties.DOUBLE_BLOCK_HALF) == DoubleBlockHalf.UPPER
                || state.hasProperty(BlockStateProperties.BED_PART)
                && state.getValue(BlockStateProperties.BED_PART) == BedPart.HEAD;
    }

    /** Where the paid half of a door, tall plant or bed stands, given the position of its free half. */
    static BlockPos firstHalf(BlockPos pos, BlockState secondHalf) {
        return secondHalf.hasProperty(BlockStateProperties.BED_PART)
                ? pos.relative(secondHalf.getValue(BlockStateProperties.HORIZONTAL_FACING).getOpposite()) : pos.below();
    }
}

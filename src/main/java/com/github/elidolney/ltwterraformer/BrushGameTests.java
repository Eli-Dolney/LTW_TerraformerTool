package com.github.elidolney.ltwterraformer;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;

@GameTestHolder(LTWTerraformerTool.MOD_ID)
@PrefixGameTestTemplate(false)
public final class BrushGameTests {
    private BrushGameTests() {
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void sculptingKeepsGrassOnTopAndTreesStanding(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = SurvivalGameTests.player(level, true);
        BlockPos dirt = SurvivalGameTests.platform(helper, 100, Blocks.DIRT);
        BlockPos grass = SurvivalGameTests.platform(helper, 101, Blocks.GRASS_BLOCK);
        BlockPos center = grass.offset(2, 0, 2);
        BlockPos trunk = grass.offset(1, 1, 2);
        level.setBlock(trunk, Blocks.OAK_LOG.defaultBlockState(), 2);
        level.setBlock(trunk.above(), Blocks.OAK_LOG.defaultBlockState(), 2);
        level.setBlock(center.offset(1, 1, 0), Blocks.POPPY.defaultBlockState(), 2);
        ItemStack tool = tool(player, TerraformMode.RAISE, BrushShape.CUBE, 1);

        SurvivalGameTests.click(player, tool, center, Direction.UP);
        helper.assertTrue(level.getBlockState(center.above()).is(Blocks.GRASS_BLOCK), "Raised ground should be grass on top");
        helper.assertTrue(level.getBlockState(center).is(Blocks.DIRT), "Buried grass should turn to dirt");
        helper.assertTrue(level.getBlockState(center.offset(1, 1, 0)).is(Blocks.GRASS_BLOCK), "A flower blocked the brush");
        helper.assertTrue(level.getBlockState(trunk).is(Blocks.OAK_LOG)
                && level.getBlockState(trunk.above(2)).isAir(), "The brush built on top of a tree");
        UndoManager.undo(player);
        helper.assertTrue(level.getBlockState(center.offset(1, 1, 0)).is(Blocks.POPPY), "Undo lost the flower");

        ToolData.setMode(tool, TerraformMode.LOWER);
        SurvivalGameTests.click(player, tool, center, Direction.UP);
        helper.assertTrue(level.getBlockState(center).isAir()
                && level.getBlockState(center.below()).is(Blocks.GRASS_BLOCK), "Lowered ground should stay grassy");
        helper.assertTrue(level.getBlockState(center.offset(1, 1, 0)).isAir(), "Lower left a flower floating");
        helper.assertTrue(level.getBlockState(trunk.below()).is(Blocks.GRASS_BLOCK), "Lower dug away the ground under a tree");
        helper.assertTrue(level.getBlockState(dirt).is(Blocks.DIRT), "Lower reached outside the brush");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void mixedBrushUndoAndRedo(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = SurvivalGameTests.player(level, true);
        BlockPos center = SurvivalGameTests.platform(helper, 105, Blocks.STONE).offset(2, 0, 2);
        ItemStack tool = tool(player, TerraformMode.PAINT, BrushShape.CUBE, 2);
        BlockState log = Blocks.OAK_LOG.defaultBlockState().setValue(BlockStateProperties.AXIS, Direction.Axis.X);
        ToolData.setPalette(tool, List.of(Blocks.GRAVEL.defaultBlockState(), log));
        helper.assertTrue(ToolData.palette(tool).contains(log), "The mix should keep exact block states");
        // Only the mix may appear, whatever is in the offhand.
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Blocks.GOLD_BLOCK));
        SurvivalGameTests.click(player, tool, center, Direction.UP);
        int gravel = 0;
        int logs = 0;
        for (BlockPos pos : BlockPos.betweenClosed(center.offset(-2, 0, -2), center.offset(2, 0, 2))) {
            gravel += level.getBlockState(pos).is(Blocks.GRAVEL) ? 1 : 0;
            logs += level.getBlockState(pos) == log ? 1 : 0;
        }
        helper.assertTrue(gravel + logs == 25 && gravel > 3 && logs > 3, "Uneven mix: " + gravel + " gravel, " + logs + " logs");
        UndoManager.undo(player);
        helper.assertTrue(level.getBlockState(center).is(Blocks.STONE), "Undo did not restore the floor");
        helper.assertTrue(UndoManager.redo(player) == 25, "Redo should repeat all 25 changes");
        helper.assertTrue(!level.getBlockState(center).is(Blocks.STONE), "Redo did not repaint the floor");
        UndoManager.undo(player);
        helper.assertTrue(level.getBlockState(center).is(Blocks.STONE), "Undo after redo failed");
        SurvivalGameTests.click(player, tool, center, Direction.UP);
        helper.assertTrue(UndoManager.redo(player) == 0, "A new edit should end the redo history");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void naturalizeScatterAndDrain(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = SurvivalGameTests.player(level, true);
        for (int y = 110; y < 116; y++) {
            SurvivalGameTests.platform(helper, y, Blocks.STONE);
        }
        BlockPos top = helper.absolutePos(new BlockPos(3, 115, 3));
        ItemStack tool = tool(player, TerraformMode.NATURALIZE, BrushShape.CUBE, 2);
        SurvivalGameTests.click(player, tool, top, Direction.UP);
        helper.assertTrue(level.getBlockState(top).is(Blocks.GRASS_BLOCK) && level.getBlockState(top.below(3)).is(Blocks.DIRT)
                && level.getBlockState(top.below(4)).is(Blocks.STONE), "Naturalize layers are wrong");

        ToolData.setMode(tool, TerraformMode.SCATTER);
        for (int i = 0; i < 40; i++) {
            SurvivalGameTests.click(player, tool, top, Direction.UP);
        }
        int plants = 0;
        for (BlockPos pos : BlockPos.betweenClosed(top.offset(-2, 1, -2), top.offset(2, 1, 2))) {
            plants += level.getBlockState(pos).isAir() ? 0 : 1;
        }
        helper.assertTrue(plants > 5, "Repeated Scatter should cover much of the ground, planted " + plants);

        BlockPos water = helper.absolutePos(new BlockPos(3, 120, 3));
        level.setBlock(water, Blocks.WATER.defaultBlockState(), 2);
        level.setBlock(water.east(), Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true), 2);
        ToolData.setMode(tool, TerraformMode.DRAIN);
        SurvivalGameTests.click(player, tool, water.east(), Direction.UP);
        helper.assertTrue(level.getBlockState(water).isAir() && level.getBlockState(water.east()).is(Blocks.OAK_STAIRS)
                && level.getFluidState(water.east()).isEmpty(), "Drain left water behind");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void mirroredPasteFlipsPositionsAndDirections(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = SurvivalGameTests.player(level, true);
        BlockPos source = helper.absolutePos(new BlockPos(1, 125, 1));
        level.setBlock(source, Blocks.STONE.defaultBlockState(), 2);
        level.setBlock(source.east(), Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST), 2);
        ItemStack editor = new ItemStack(ModItems.STRUCTURE_EDITOR.get());
        SurvivalGameTests.copy(player, editor, source, source.east());
        ToolData.setPasteMirror(editor, true);
        BlockPos target = helper.absolutePos(new BlockPos(1, 128, 1));
        StructureLibrary.paste(player, editor, target);
        helper.assertTrue(level.getBlockState(target.east()).is(Blocks.STONE), "Mirror did not flip positions");
        helper.assertTrue(level.getBlockState(target).is(Blocks.OAK_STAIRS)
                && level.getBlockState(target).getValue(StairBlock.FACING) == Direction.EAST, "Mirror did not turn the stairs");
        helper.succeed();
    }

    private static ItemStack tool(ServerPlayer player, TerraformMode mode, BrushShape shape, int radius) {
        ItemStack tool = new ItemStack(ModItems.CREATIVE_TERRAFORMER.get());
        ToolData.setMode(tool, mode);
        ToolData.setShape(tool, shape);
        ToolData.setRadius(tool, radius);
        player.setItemInHand(InteractionHand.MAIN_HAND, tool);
        return tool;
    }
}

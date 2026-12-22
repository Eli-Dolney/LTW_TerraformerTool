package com.github.elidolney.ltwterraformer;

import com.mojang.authlib.GameProfile;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.component.ItemContainerContents;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import java.util.List;
import java.util.UUID;

/** Item accounting: nothing may be duplicated or lost by building, undoing, swapping or pasting. */
@GameTestHolder(LTWTerraformerTool.MOD_ID)
@PrefixGameTestTemplate(false)
public final class SurvivalGameTests {
    private SurvivalGameTests() {
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void undoRefundsOnlyBlocksStillStanding(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = player(level, false);
        BlockPos base = platform(helper, 60, Blocks.STONE);
        ItemStack wand = wand(player, WandRestriction.ROW);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.COBBLESTONE, 10));
        click(player, wand, base.offset(2, 0, 2), Direction.UP);
        int placed = 10 - count(player, Items.COBBLESTONE);
        helper.assertTrue(placed == 5, "Row should place five blocks, placed " + placed);
        // One block was mined in the meantime, another was exchanged by hand.
        level.setBlock(base.offset(2, 1, 2), Blocks.AIR.defaultBlockState(), 3);
        BlockPos replaced = level.getBlockState(base.offset(1, 1, 2)).is(Blocks.COBBLESTONE)
                ? base.offset(1, 1, 2) : base.offset(2, 1, 1);
        level.setBlock(replaced, Blocks.GOLD_BLOCK.defaultBlockState(), 3);
        helper.assertTrue(UndoManager.undo(player) == 3, "Only the three standing blocks should be undone");
        helper.assertTrue(count(player, Items.COBBLESTONE) == 8, "Three blocks should come back, have "
                + count(player, Items.COBBLESTONE));
        helper.assertTrue(level.getBlockState(replaced).is(Blocks.GOLD_BLOCK), "Undo removed a block the wand did not place");
        helper.assertTrue(UndoManager.undo(player) == 0 && count(player, Items.COBBLESTONE) == 8, "Undo must not pay twice");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void wandPlacesAndTakesBackWholeDoorsAndBeds(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = player(level, false);
        BlockPos base = platform(helper, 64, Blocks.STONE);
        ItemStack wand = wand(player, WandRestriction.LINE);
        ToolData.stepWandLimit(wand, -1);
        while (ToolData.wandLimit(wand) > 1) {
            ToolData.stepWandLimit(wand, -1);
        }
        for (Item item : List.of(Items.OAK_DOOR, Items.RED_BED)) {
            player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(item));
            BlockPos ground = base.offset(2, 0, 2);
            click(player, wand, ground, Direction.UP);
            Block block = Block.byItem(item);
            int halves = 0;
            for (BlockPos pos : BlockPos.betweenClosed(base.offset(0, 1, 0), base.offset(4, 2, 4))) {
                halves += level.getBlockState(pos).is(block) ? 1 : 0;
            }
            helper.assertTrue(halves == 2, item + " should have two halves, found " + halves);
            helper.assertTrue(count(player, item) == 0, item + " was not paid for");
            UndoManager.undo(player);
            for (BlockPos pos : BlockPos.betweenClosed(base.offset(0, 1, 0), base.offset(4, 2, 4))) {
                helper.assertTrue(level.getBlockState(pos).isAir(), "Undo left part of " + item + " behind");
            }
            helper.assertTrue(count(player, item) == 1, item + " should be refunded once, have " + count(player, item));
            boolean dropped = !level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,
                    new net.minecraft.world.phys.AABB(ground).inflate(4)).isEmpty();
            helper.assertTrue(!dropped, "Undoing " + item + " also dropped an item");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void wandBuildsFromShulkerBoxesButNeverSpendsFilledOnes(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = player(level, false);
        BlockPos base = platform(helper, 68, Blocks.STONE);
        ItemStack box = new ItemStack(Items.SHULKER_BOX);
        box.set(DataComponents.CONTAINER, ItemContainerContents.fromItems(List.of(
                new ItemStack(Items.DIAMOND), new ItemStack(Items.STONE, 30))));
        ItemStack wand = wand(player, WandRestriction.FACE);
        player.getInventory().setItem(9, box);
        click(player, wand, base.offset(2, 0, 2), Direction.UP);
        helper.assertTrue(level.getBlockState(base.offset(4, 1, 4)).is(Blocks.STONE), "Blocks in the box were not used");
        helper.assertTrue(count(player, Items.STONE) == 5, "25 of 30 stone should be used, left " + count(player, Items.STONE));
        helper.assertTrue(count(player, Items.DIAMOND) == 1, "Other contents of the box were touched");

        player.setItemInHand(InteractionHand.OFF_HAND, box.copy());
        ToolData.setRestriction(wand, WandRestriction.LINE);
        click(player, wand, base.offset(0, 1, 0), Direction.UP);
        helper.assertTrue(player.getOffhandItem().is(Items.SHULKER_BOX), "A filled shulker box was placed and emptied");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void swapExchangesBlocksOneForOne(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = player(level, false);
        BlockPos base = platform(helper, 72, Blocks.COBBLESTONE);
        BlockState stairs = Blocks.OAK_STAIRS.defaultBlockState().setValue(StairBlock.FACING, Direction.WEST);
        ItemStack wand = wand(player, WandRestriction.SWAP);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.BRICKS, 20));
        int depth = UndoManager.depth(player);
        click(player, wand, base.offset(2, 0, 2), Direction.UP);
        helper.assertTrue(count(player, Items.BRICKS) == 0 && count(player, Items.COBBLESTONE) == 20,
                "Swap should trade 20 bricks for 20 cobblestone, got " + count(player, Items.COBBLESTONE));
        helper.assertTrue(level.getBlockState(base.offset(2, 0, 2)).is(Blocks.BRICKS), "Swap missed the clicked block");
        helper.assertTrue(UndoManager.depth(player) == depth, "A survival swap must not be undoable");

        BlockPos stair = base.offset(2, 1, 2);
        level.setBlock(stair, stairs, 3);
        player.setItemInHand(InteractionHand.OFF_HAND, new ItemStack(Items.STONE_STAIRS));
        click(player, wand, stair, Direction.UP);
        helper.assertTrue(level.getBlockState(stair).is(Blocks.STONE_STAIRS)
                && level.getBlockState(stair).getValue(StairBlock.FACING) == Direction.WEST, "Swapped stairs lost their direction");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void survivalPasteGivesNothingAwayForFree(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = player(level, true);
        ItemStack editor = new ItemStack(ModItems.STRUCTURE_EDITOR.get());
        BlockPos source = platform(helper, 76, Blocks.STONE).above();
        level.setBlock(source, Blocks.LAVA_CAULDRON.defaultBlockState(), 2);
        level.setBlock(source.east(), Blocks.CANDLE.defaultBlockState().setValue(BlockStateProperties.CANDLES, 4), 2);
        level.setBlock(source.east(2), Blocks.RED_BED.defaultBlockState().setValue(BedBlock.PART, BedPart.HEAD), 2 | 16);
        level.setBlock(source.east(3), Blocks.OAK_STAIRS.defaultBlockState()
                .setValue(BlockStateProperties.WATERLOGGED, true), 2);
        copy(player, editor, source, source.east(3));
        player.getAbilities().instabuild = false;
        player.getInventory().setItem(1, new ItemStack(Items.CAULDRON));
        player.getInventory().setItem(2, new ItemStack(Items.CANDLE, 5));
        player.getInventory().setItem(3, new ItemStack(Items.OAK_STAIRS));
        BlockPos target = platform(helper, 80, Blocks.STONE).above();
        int placed = StructureLibrary.paste(player, editor, target);
        helper.assertTrue(placed == 3, "Cauldron, candles and stairs should be placed, got " + placed);
        helper.assertTrue(level.getBlockState(target).is(Blocks.CAULDRON), "Lava was given away with the cauldron");
        helper.assertTrue(count(player, Items.CANDLE) == 1, "Four candles should cost four, left " + count(player, Items.CANDLE));
        helper.assertTrue(level.getBlockState(target.east(2)).isAir(), "Half a bed was given away");
        helper.assertTrue(level.getFluidState(target.east(3)).isEmpty(), "Water was given away with the stairs");
        UndoManager.undo(player);
        helper.assertTrue(count(player, Items.CANDLE) == 5 && count(player, Items.CAULDRON) == 1,
                "Undoing a survival paste should refund it");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void partialPasteStopsAndCarriesOn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer player = player(level, true);
        ItemStack editor = new ItemStack(ModItems.STRUCTURE_EDITOR.get());
        BlockPos source = platform(helper, 84, Blocks.BRICKS);
        copy(player, editor, source, source.offset(4, 0, 4));
        player.getAbilities().instabuild = false;
        ToolData.setPastePartial(editor, true);
        player.getInventory().setItem(1, new ItemStack(Items.BRICKS, 10));
        BlockPos target = helper.absolutePos(new BlockPos(1, 88, 1));
        helper.assertTrue(StructureLibrary.paste(player, editor, target) == 10, "First step should place ten blocks");
        String dimension = level.dimension().location().toString();
        helper.assertTrue(ToolData.pastePin(editor, dimension).orElseThrow().equals(target), "The site was not remembered");
        player.getInventory().setItem(1, new ItemStack(Items.BRICKS, 20));
        helper.assertTrue(StructureLibrary.paste(player, editor, target) == 15, "Second step should finish the build");
        helper.assertTrue(count(player, Items.BRICKS) == 5, "Only the missing blocks should be paid for");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 100)
    public static void onlyTheAuthorMayDeleteABlueprint(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        ServerPlayer author = player(level, true);
        ServerPlayer stranger = player(level, true);
        ItemStack editor = new ItemStack(ModItems.STRUCTURE_EDITOR.get());
        BlockPos source = platform(helper, 92, Blocks.STONE);
        copy(author, editor, source, source.offset(1, 0, 1));
        helper.assertTrue(StructureLibrary.savePreset(author, editor, "ltw_test_owned"), "Blueprint was not saved");
        helper.assertTrue(!StructureLibrary.deletePreset(stranger, editor.copy(), "ltw_test_owned"), "A stranger deleted it");
        helper.assertTrue(!StructureLibrary.savePreset(stranger, editor.copy(), "ltw_test_owned"), "A stranger overwrote it");
        helper.assertTrue(StructureLibrary.loadPreset(stranger, editor.copy(), "ltw_test_owned"), "Loading should stay open");
        helper.assertTrue(StructureLibrary.deletePreset(author, editor, "ltw_test_owned"), "The author could not delete it");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 40)
    public static void editorGivesNoExtraReach(GameTestHelper helper) {
        ItemAttributeModifiers modifiers = new ItemStack(ModItems.STRUCTURE_EDITOR.get())
                .getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        helper.assertTrue(modifiers.compute(4.5, EquipmentSlot.MAINHAND) == 4.5
                && modifiers.compute(4.5, EquipmentSlot.OFFHAND) == 4.5, "The survival editor must not extend mining reach");
        ItemAttributeModifiers terraformer = new ItemStack(ModItems.CREATIVE_TERRAFORMER.get())
                .getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS, ItemAttributeModifiers.EMPTY);
        helper.assertTrue(terraformer.compute(4.5, EquipmentSlot.OFFHAND) == 4.5, "Offhand Terraformer must not extend reach");
        helper.succeed();
    }

    static void copy(ServerPlayer player, ItemStack editor, BlockPos first, BlockPos second) {
        ToolData.setCornerOne(editor, first, player.level().dimension().location().toString());
        ToolData.setCornerTwo(editor, second);
        StructureLibrary.captureClipboard(player, editor);
    }

    /** A 5x5 floor at the given height inside the test area. Returns its lowest corner. */
    static BlockPos platform(GameTestHelper helper, int y, Block block) {
        BlockPos corner = helper.absolutePos(new BlockPos(1, y, 1));
        for (BlockPos pos : BlockPos.betweenClosed(corner, corner.offset(4, 0, 4))) {
            helper.getLevel().setBlock(pos, block.defaultBlockState(), 2);
        }
        return corner;
    }

    static int count(ServerPlayer player, Item item) {
        return MaterialStock.count(player, item);
    }

    static ItemStack wand(ServerPlayer player, WandRestriction pattern) {
        ItemStack wand = new ItemStack(ModItems.SURVIVAL_BUILDER_WAND.get());
        ToolData.setRestriction(wand, pattern);
        player.setItemInHand(InteractionHand.MAIN_HAND, wand);
        return wand;
    }

    static void click(ServerPlayer player, ItemStack tool, BlockPos target, Direction face) {
        tool.useOn(new UseOnContext(player, InteractionHand.MAIN_HAND,
                new BlockHitResult(Vec3.atCenterOf(target), face, target, false)));
    }

    static ServerPlayer player(ServerLevel level, boolean creative) {
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(new GameProfile(UUID.randomUUID(), "ltw-test"), false);
        ServerPlayer player = new ServerPlayer(level.getServer(), level, cookie.gameProfile(), cookie.clientInformation()) {
            @Override
            public void displayClientMessage(Component message, boolean actionBar) {
                // There is no client connection in a game test.
            }
        };
        player.getAbilities().instabuild = creative;
        player.getAbilities().mayBuild = true;
        return player;
    }
}

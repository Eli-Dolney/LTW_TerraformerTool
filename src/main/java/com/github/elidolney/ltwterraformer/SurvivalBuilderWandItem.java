package com.github.elidolney.ltwterraformer;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.common.CommonHooks;
import net.neoforged.neoforge.common.util.BlockSnapshot;
import net.neoforged.neoforge.event.EventHooks;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SurvivalBuilderWandItem extends Item {
    /** Obsidian and tougher blocks have to be mined properly. */
    private static final float MAX_SWAP_HARDNESS = 25.0F;

    public SurvivalBuilderWandItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }

        ItemStack wand = context.getItemInHand();
        if (player.isShiftKeyDown()) {
            WandRestriction next = ToolData.restriction(wand).next();
            ToolData.setRestriction(wand, next);
            player.displayClientMessage(Component.translatable("message.ltwterraformer.restriction", next.displayName()), true);
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
        }

        if (context.getLevel().isClientSide()) {
            return InteractionResult.SUCCESS;
        }
        if (!(context.getLevel() instanceof ServerLevel level) || !(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.PASS;
        }

        WandMaterialSource material = WandMaterialSource.select(serverPlayer, level.getBlockState(context.getClickedPos()));
        if (material == null) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.no_blocks").withStyle(ChatFormatting.RED), true);
            return InteractionResult.FAIL;
        }

        WandRestriction restriction = ToolData.restriction(wand);
        List<BlockPos> planned;
        Direction placementFace;
        if (restriction.twoPoint()) {
            BlockPos point = context.getClickedPos().relative(context.getClickedFace());
            String dimension = level.dimension().location().toString();
            Optional<BlockPos> corner = ToolData.wandCorner(wand);
            if (corner.isEmpty() || !dimension.equals(ToolData.wandCornerDimension(wand))) {
                ToolData.setWandCorner(wand, point, dimension);
                player.displayClientMessage(Component.translatable("message.ltwterraformer.wand_corner_one",
                        point.getX(), point.getY(), point.getZ()), true);
                return InteractionResult.SUCCESS;
            }
            BlockPos first = corner.get();
            if (Math.abs(point.getX() - first.getX()) >= WandPlacementPlanner.MAX_BOX_SPAN
                    || Math.abs(point.getY() - first.getY()) >= WandPlacementPlanner.MAX_BOX_SPAN
                    || Math.abs(point.getZ() - first.getZ()) >= WandPlacementPlanner.MAX_BOX_SPAN) {
                player.displayClientMessage(Component.translatable("message.ltwterraformer.wand_box_too_large",
                        WandPlacementPlanner.MAX_BOX_SPAN).withStyle(ChatFormatting.RED), true);
                return InteractionResult.FAIL;
            }
            planned = WandPlacementPlanner.planBox(level, first, point, ToolData.wandExtraHeight(wand),
                    restriction == WandRestriction.WALLS);
            placementFace = Direction.UP;
            ToolData.clearWandCorner(wand);
        } else {
            planned = WandPlacementPlanner.plan(level, context.getClickedPos(), context.getClickedFace(),
                    restriction, player.getDirection(), ToolData.wandLimit(wand));
            placementFace = restriction == WandRestriction.HOLE_FILL ? Direction.UP : context.getClickedFace();
        }
        if (restriction == WandRestriction.SWAP && level.getBlockState(context.getClickedPos()).is(material.blockItem().getBlock())) {
            player.displayClientMessage(Component.translatable("message.ltwterraformer.swap_needs_block")
                    .withStyle(ChatFormatting.YELLOW), true);
            return InteractionResult.FAIL;
        }
        int remainingDurability = wand.getMaxDamage() - wand.getDamageValue();
        int placementLimit = Math.min(material.availableCount(serverPlayer), remainingDurability);
        int placed = restriction == WandRestriction.SWAP
                ? swapPattern(level, serverPlayer, context, material, planned, placementLimit)
                : placePattern(level, serverPlayer, context, material, planned, placementFace, placementLimit);
        if (placed > 0) {
            EquipmentSlot slot = context.getHand() == InteractionHand.MAIN_HAND ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND;
            wand.hurtAndBreak(placed, serverPlayer, slot);
            player.displayClientMessage(Component.translatable(restriction == WandRestriction.SWAP
                    ? "message.ltwterraformer.swapped" : "message.ltwterraformer.placed", placed), true);
            return InteractionResult.SUCCESS;
        }
        player.displayClientMessage(Component.translatable(
                placementLimit == 0 ? "message.ltwterraformer.wand_exhausted" : "message.ltwterraformer.no_space"), true);
        return InteractionResult.FAIL;
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack wand = player.getItemInHand(hand);
        if (player.isShiftKeyDown()) {
            WandRestriction next = ToolData.restriction(wand).next();
            ToolData.setRestriction(wand, next);
            player.displayClientMessage(Component.translatable("message.ltwterraformer.restriction", next.displayName()), true);
            return InteractionResultHolder.sidedSuccess(wand, level.isClientSide());
        }
        return InteractionResultHolder.pass(wand);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.ltwterraformer.survival_builder_wand.1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.ltwterraformer.restriction", ToolData.restriction(stack).displayName()).withStyle(ChatFormatting.GOLD));
        tooltip.add(Component.translatable("tooltip.ltwterraformer.survival_builder_wand.2").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable("tooltip.ltwterraformer.survival_builder_wand.3").withStyle(ChatFormatting.DARK_GRAY));
    }

    private static int placePattern(ServerLevel level, ServerPlayer player, UseOnContext context,
                                    WandMaterialSource material, List<BlockPos> planned, Direction placementFace,
                                    int placementLimit) {
        List<UndoManager.Change> changes = new ArrayList<>();
        Block block = material.blockItem().getBlock();
        ItemStack stack = new ItemStack(material.blockItem());
        int placed = 0;

        for (BlockPos target : planned) {
            if (placed >= placementLimit) {
                break;
            }
            BlockState old = level.getBlockState(target);
            if (!mayEdit(level, player, context, target, placementFace) || !old.isAir() && !old.canBeReplaced()) {
                continue;
            }
            BlockState state = placementState(player, context, block, stack, target, placementFace);
            if (state == null || !state.canSurvive(level, target)
                    || !level.isUnobstructed(state, target, CollisionContext.of(player))) {
                continue;
            }
            Map<BlockPos, BlockState> around = new HashMap<>();
            for (Direction direction : Direction.values()) {
                BlockPos neighbour = target.relative(direction);
                around.put(neighbour, level.getBlockState(neighbour));
            }
            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, target, 3);
            if (!level.setBlock(target, state, 3)) {
                continue;
            }
            if (EventHooks.onBlockPlace(player, snapshot, placementFace) || !material.consume(player, 1)) {
                snapshot.restore(3);
                continue;
            }
            // Doors, beds and tall plants place their other half here.
            block.setPlacedBy(level, target, level.getBlockState(target), player, stack);
            boolean paid = !player.getAbilities().instabuild;
            changes.add(new UndoManager.Change(target.immutable(), old, null, state,
                    paid ? material.blockItem() : null, 1));
            around.forEach((pos, before) -> {
                BlockState now = level.getBlockState(pos);
                if (now.is(block) && !before.is(block)) {
                    changes.add(new UndoManager.Change(pos, before, null, now, null, 0));
                }
            });
            placed++;
        }

        if (!changes.isEmpty()) {
            UndoManager.remember(player, level, changes);
            playSound(level, context, block);
        }
        return placed;
    }

    /**
     * Exchanges existing blocks for the chosen material. In survival the old blocks are handed over as if mined with
     * a diamond pickaxe, which is why the exchange cannot be undone there: swapping back costs the same as going on.
     */
    private static int swapPattern(ServerLevel level, ServerPlayer player, UseOnContext context,
                                   WandMaterialSource material, List<BlockPos> planned, int placementLimit) {
        Block block = material.blockItem().getBlock();
        ItemStack stack = new ItemStack(material.blockItem());
        boolean creative = player.getAbilities().instabuild;
        List<UndoManager.Change> changes = new ArrayList<>();
        int swapped = 0;
        for (BlockPos target : planned) {
            if (swapped >= placementLimit) {
                break;
            }
            BlockState old = level.getBlockState(target);
            float hardness = old.getDestroySpeed(level, target);
            if (!mayEdit(level, player, context, target, context.getClickedFace()) || hardness < 0
                    || !creative && hardness >= MAX_SWAP_HARDNESS || old.hasProperty(BlockStateProperties.BED_PART)
                    || old.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF)) {
                continue;
            }
            // Stairs stay facing the same way when swapped for other stairs, and so on.
            BlockState state = block.getClass() == old.getBlock().getClass() ? block.withPropertiesOf(old)
                    : placementState(player, context, block, stack, target, context.getClickedFace());
            if (state != null && !creative) {
                state = BlockCost.survivalState(state);
            }
            if (state == null || state.hasProperty(BlockStateProperties.BED_PART)
                    || state.hasProperty(BlockStateProperties.DOUBLE_BLOCK_HALF) || !state.canSurvive(level, target)
                    || !level.isUnobstructed(state, target, CollisionContext.of(player))) {
                continue;
            }
            int cost = BlockCost.count(state);
            if (!creative && MaterialStock.count(player, material.blockItem()) < cost) {
                break;
            }
            if (CommonHooks.fireBlockBreak(level, player.gameMode.getGameModeForPlayer(), player, target, old).isCanceled()) {
                continue;
            }
            List<ItemStack> drops = creative ? List.of()
                    : Block.getDrops(old, level, target, null, player, new ItemStack(Items.DIAMOND_PICKAXE));
            BlockSnapshot snapshot = BlockSnapshot.create(level.dimension(), level, target, 3);
            if (!level.setBlock(target, state, 3)) {
                continue;
            }
            if (EventHooks.onBlockPlace(player, snapshot, context.getClickedFace())) {
                snapshot.restore(3);
                continue;
            }
            material.consume(player, cost);
            for (ItemStack drop : drops) {
                if (!player.getInventory().add(drop)) {
                    player.drop(drop, false);
                }
            }
            changes.add(new UndoManager.Change(target.immutable(), old));
            swapped++;
        }
        if (swapped > 0) {
            if (creative) {
                UndoManager.remember(player, level, changes);
            }
            playSound(level, context, block);
        }
        return swapped;
    }

    private static boolean mayEdit(ServerLevel level, ServerPlayer player, UseOnContext context, BlockPos target,
                                   Direction face) {
        return level.isLoaded(target) && level.getWorldBorder().isWithinBounds(target) && level.mayInteract(player, target)
                && player.mayUseItemAt(target, face, context.getItemInHand()) && level.getBlockEntity(target) == null;
    }

    @Nullable
    private static BlockState placementState(ServerPlayer player, UseOnContext context, Block block, ItemStack stack,
                                             BlockPos target, Direction face) {
        BlockPos support = target.relative(face.getOpposite());
        BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(support), face, support, false);
        return block.getStateForPlacement(new BlockPlaceContext(player, context.getHand(), stack, hit));
    }

    private static void playSound(ServerLevel level, UseOnContext context, Block block) {
        level.playSound(null, context.getClickedPos(), block.defaultBlockState().getSoundType().getPlaceSound(),
                SoundSource.BLOCKS, 1.0F, 0.9F);
    }

    @Override
    public int getEnchantmentValue(ItemStack stack) {
        return 10;
    }

    @Override
    public boolean isValidRepairItem(ItemStack wand, ItemStack repair) {
        return repair.is(Items.DIAMOND);
    }
}

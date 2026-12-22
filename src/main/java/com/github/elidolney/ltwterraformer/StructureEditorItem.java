package com.github.elidolney.ltwterraformer;

import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Optional;

public final class StructureEditorItem extends Item {
    private static final double SURVIVAL_REACH = 64.0;

    public StructureEditorItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResult useOn(UseOnContext context) {
        Player player = context.getPlayer();
        if (player == null) {
            return InteractionResult.PASS;
        }
        ItemStack stack = context.getItemInHand();
        if (player.isShiftKeyDown()) {
            if (!context.getLevel().isClientSide()) {
                cycleMode(player, stack);
            }
            return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
        }

        if (!(player instanceof ServerPlayer serverPlayer)) {
            return InteractionResult.SUCCESS;
        }

        if (ToolData.editorMode(stack) == StructureEditorMode.SELECT) {
            select(serverPlayer, stack, context.getClickedPos());
        } else {
            StructureLibrary.paste(serverPlayer, stack, pasteOrigin(player.level(), stack,
                    context.getClickedPos(), context.getClickedFace()).orElseThrow());
        }
        return InteractionResult.SUCCESS;
    }

    /** Clicks on blocks beyond arm's reach, and pastes at a pinned spot while looking anywhere. */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        HitResult hit = player.pick(reach(player), 1.0F, false);
        if (hit instanceof BlockHitResult blockHit && hit.getType() == HitResult.Type.BLOCK) {
            useOn(new UseOnContext(player, hand, blockHit));
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        if (player.isShiftKeyDown()) {
            if (!level.isClientSide()) {
                cycleMode(player, stack);
            }
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
        }
        if (ToolData.editorMode(stack) == StructureEditorMode.PASTE) {
            Optional<BlockPos> pin = pasteOrigin(level, stack, null, null);
            if (pin.isPresent()) {
                if (player instanceof ServerPlayer serverPlayer) {
                    StructureLibrary.paste(serverPlayer, stack, pin.get());
                }
                return InteractionResultHolder.sidedSuccess(stack, level.isClientSide());
            }
        }
        return InteractionResultHolder.pass(stack);
    }

    /** How far away the editor can mark, preview and paste. This is separate from the player's normal reach. */
    static double reach(Player player) {
        return player.getAbilities().instabuild ? CreativeTerraformerItem.REMOTE_REACH : SURVIVAL_REACH;
    }

    /** Lowest corner of the paste: the pinned spot, or the space against the aimed face plus the height offset. */
    static Optional<BlockPos> pasteOrigin(Level level, ItemStack stack, @Nullable BlockPos aimed, @Nullable Direction face) {
        Optional<BlockPos> pin = ToolData.pastePin(stack, level.dimension().location().toString());
        if (pin.isPresent() || aimed == null || face == null) {
            return pin;
        }
        return Optional.of(aimed.relative(face).above(ToolData.pasteOffsetY(stack)));
    }

    private static void cycleMode(Player player, ItemStack stack) {
        StructureEditorMode next = ToolData.editorMode(stack).next();
        ToolData.setEditorMode(stack, next);
        player.displayClientMessage(Component.translatable("message.ltwterraformer.structure_mode", next.displayName()), true);
    }

    private static void select(ServerPlayer player, ItemStack stack, BlockPos clicked) {
        if (ToolData.cornerOne(stack).isEmpty() || ToolData.cornerTwo(stack).isPresent()) {
            ToolData.setCornerOne(stack, clicked, player.level().dimension().location().toString());
            player.displayClientMessage(Component.translatable(
                    "message.ltwterraformer.structure_corner_one", clicked.getX(), clicked.getY(), clicked.getZ()), true);
            return;
        }

        if (ToolData.footprintCorner(stack).isEmpty()) {
            ToolData.setFootprintCorner(stack, clicked);
            player.displayClientMessage(Component.translatable(
                    "message.ltwterraformer.structure_footprint", clicked.getX(), clicked.getZ()), true);
            return;
        }

        ToolData.finishThreePointSelection(stack, clicked.getY());
        player.displayClientMessage(Component.translatable(
                "message.ltwterraformer.structure_height", clicked.getY()), true);
        StructureLibrary.captureClipboard(player, stack);
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("tooltip.ltwterraformer.structure_editor.1").withStyle(ChatFormatting.GRAY));
        tooltip.add(Component.translatable("tooltip.ltwterraformer.structure_mode", ToolData.editorMode(stack).displayName())
                .withStyle(ChatFormatting.AQUA));
        String active = ToolData.activeStructure(stack);
        if (!active.isEmpty()) {
            tooltip.add(Component.translatable("tooltip.ltwterraformer.structure_active", StructureLibrary.displayName(active))
                    .withStyle(ChatFormatting.LIGHT_PURPLE));
        }
        tooltip.add(Component.translatable("tooltip.ltwterraformer.structure_editor.2").withStyle(ChatFormatting.DARK_GRAY));
        tooltip.add(Component.translatable("tooltip.ltwterraformer.structure_editor.3").withStyle(ChatFormatting.DARK_AQUA));
        tooltip.add(Component.translatable("tooltip.ltwterraformer.structure_editor.4").withStyle(ChatFormatting.DARK_GRAY));
    }
}

package com.github.elidolney.ltwterraformer;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.RegisterCommandsEvent;

import java.util.ArrayList;
import java.util.List;

@EventBusSubscriber(modid = LTWTerraformerTool.MOD_ID)
public final class ModCommands {
    private ModCommands() {
    }

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("ltwterraformer")
                .then(Commands.literal("undo").executes(context -> undo(context.getSource())))
                .then(Commands.literal("redo").executes(context -> redo(context.getSource())))
                .then(Commands.literal("palette")
                        .then(Commands.literal("pick").executes(context -> pickMaterial(context.getSource(), false)))
                        .then(Commands.literal("add").executes(context -> pickMaterial(context.getSource(), true)))
                        .then(Commands.literal("clear").executes(context -> removeMaterial(context.getSource(), -1)))
                        .then(Commands.literal("remove")
                                .then(Commands.argument("index", IntegerArgumentType.integer(0, ToolData.MAX_PALETTE - 1))
                                        .executes(context -> removeMaterial(context.getSource(),
                                                IntegerArgumentType.getInteger(context, "index"))))))
                .then(Commands.literal("cycle").executes(context -> cycleHeldTool(context.getSource(), true)))
                .then(Commands.literal("cycle_back").executes(context -> cycleHeldTool(context.getSource(), false)))
                .then(Commands.literal("area")
                        .then(Commands.literal("clear").executes(context -> clearArea(context.getSource())))
                        .then(Commands.literal("height")
                                .then(Commands.argument("extra", IntegerArgumentType.integer(0, ToolData.MAX_AREA_EXTRA_HEIGHT))
                                        .executes(ModCommands::setAreaHeight))))
                .then(Commands.literal("mode")
                        .then(Commands.argument("mode", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    for (TerraformMode mode : TerraformMode.values()) {
                                        builder.suggest(mode.id());
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ModCommands::setMode)))
                .then(Commands.literal("shape")
                        .then(Commands.argument("shape", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    builder.suggest("next");
                                    for (BrushShape shape : BrushShape.values()) {
                                        builder.suggest(shape.id());
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ModCommands::setShape)))
                .then(Commands.literal("radius")
                        .then(Commands.argument("radius", IntegerArgumentType.integer(1, TerrainOperations.MAX_RADIUS))
                                .executes(ModCommands::setRadius)))
                .then(Commands.literal("adjust_radius")
                        .then(Commands.argument("amount", IntegerArgumentType.integer(-16, 16))
                                .executes(ModCommands::adjustRadius)))
                .then(Commands.literal("restriction")
                        .then(Commands.argument("restriction", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    for (WandRestriction restriction : WandRestriction.values()) {
                                        builder.suggest(restriction.id());
                                    }
                                    return builder.buildFuture();
                                })
                                .executes(ModCommands::setRestriction)))
                .then(Commands.literal("structure")
                        .then(Commands.literal("save")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .executes(ModCommands::saveStructure)))
                        .then(Commands.literal("load")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .suggests((context, builder) -> suggestStructures(context.getSource(), builder).buildFuture())
                                        .executes(ModCommands::loadStructure)))
                        .then(Commands.literal("delete")
                                .then(Commands.argument("name", StringArgumentType.word())
                                        .suggests((context, builder) -> suggestStructures(context.getSource(), builder).buildFuture())
                                        .executes(ModCommands::deleteStructure)))
                        .then(Commands.literal("adjust_height")
                                .then(Commands.argument("amount", IntegerArgumentType.integer(-16, 16))
                                        .executes(ModCommands::adjustStructureHeight)))
                        .then(Commands.literal("refresh").executes(context -> refreshStructures(context.getSource())))
                        .then(Commands.literal("rotate").executes(context -> rotateStructure(context.getSource())))
                        .then(Commands.literal("mirror").executes(context -> toggleMirror(context.getSource())))
                        .then(Commands.literal("partial").executes(context -> togglePartial(context.getSource())))
                        .then(Commands.literal("pin").executes(context -> togglePin(context.getSource())))
                        .then(Commands.literal("nudge")
                                .then(Commands.argument("x", IntegerArgumentType.integer(-64, 64))
                                        .then(Commands.argument("y", IntegerArgumentType.integer(-64, 64))
                                                .then(Commands.argument("z", IntegerArgumentType.integer(-64, 64))
                                                        .executes(ModCommands::nudge)))))
                        .then(Commands.literal("air").executes(context -> toggleStructureAir(context.getSource())))
                        .then(Commands.literal("clear").executes(context -> clearStructureSelection(context.getSource())))
                        .then(Commands.literal("list").executes(context -> listStructures(context.getSource())))));
    }

    private static int undo(CommandSourceStack source) {
        ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (Exception exception) {
            source.sendFailure(Component.translatable("command.ltwterraformer.players_only"));
            return 0;
        }
        int restored = UndoManager.undo(player);
        if (restored == 0) {
            source.sendFailure(Component.translatable("command.ltwterraformer.nothing_to_undo"));
            return 0;
        }
        tell(source, Component.translatable("command.ltwterraformer.undone", restored));
        return restored;
    }

    private static int redo(CommandSourceStack source) {
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        int repeated = UndoManager.redo(player);
        if (repeated == 0) {
            source.sendFailure(Component.translatable("command.ltwterraformer.nothing_to_redo"));
            return 0;
        }
        tell(source, Component.translatable("command.ltwterraformer.redone", repeated));
        return repeated;
    }

    private static int pickMaterial(CommandSourceStack source, boolean add) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : creativeTool(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_creative"));
            return 0;
        }
        return CreativeTerraformerItem.pickMaterial(player, stack, add) ? 1 : 0;
    }

    /** Takes one material out of the brush, or all of them when {@code index} is negative. */
    private static int removeMaterial(CommandSourceStack source, int index) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : creativeTool(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_creative"));
            return 0;
        }
        List<BlockState> palette = new ArrayList<>(ToolData.palette(stack));
        if (index >= palette.size()) {
            return 0;
        }
        if (index < 0) {
            palette.clear();
        } else {
            palette.remove(index);
        }
        ToolData.setPalette(stack, palette);
        tell(source, Component.translatable("message.ltwterraformer.palette_size", palette.size()));
        return 1;
    }

    private static int toggleMirror(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        boolean mirror = !ToolData.pasteMirror(stack);
        ToolData.setPasteMirror(stack, mirror);
        tell(source, Component.translatable(mirror
                ? "message.ltwterraformer.structure_mirror_on" : "message.ltwterraformer.structure_mirror_off"));
        return 1;
    }

    private static int togglePartial(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        boolean partial = !ToolData.pastePartial(stack);
        ToolData.setPastePartial(stack, partial);
        tell(source, Component.translatable(partial
                ? "message.ltwterraformer.structure_partial_on" : "message.ltwterraformer.structure_partial_off"));
        return 1;
    }

    /** Locks the paste to the spot being aimed at, or lets it follow the crosshair again. */
    private static int togglePin(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        String dimension = player.level().dimension().location().toString();
        if (ToolData.pastePin(stack, dimension).isPresent()) {
            ToolData.clearPastePin(stack);
            tell(source, Component.translatable("message.ltwterraformer.structure_unpinned"));
            return 1;
        }
        HitResult hit = player.pick(StructureEditorItem.reach(player), 1.0F, false);
        if (!(hit instanceof BlockHitResult blockHit) || hit.getType() != HitResult.Type.BLOCK) {
            source.sendFailure(Component.translatable("message.ltwterraformer.structure_pin_nothing"));
            return 0;
        }
        ToolData.setPastePin(stack, StructureEditorItem.pasteOrigin(player.level(), stack, blockHit.getBlockPos(),
                blockHit.getDirection()).orElseThrow(), dimension);
        tell(source, Component.translatable("message.ltwterraformer.structure_pinned"));
        return 1;
    }

    /** Moves a pinned paste; an unpinned one only takes the height, as an offset from the aimed block. */
    private static int nudge(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        int x = IntegerArgumentType.getInteger(context, "x");
        int y = IntegerArgumentType.getInteger(context, "y");
        int z = IntegerArgumentType.getInteger(context, "z");
        String dimension = player.level().dimension().location().toString();
        var pin = ToolData.pastePin(stack, dimension);
        if (pin.isPresent()) {
            ToolData.setPastePin(stack, pin.get().offset(x, y, z), dimension);
        } else {
            ToolData.setPasteOffsetY(stack, ToolData.pasteOffsetY(stack) + y);
        }
        return 1;
    }

    /** Tool feedback goes above the hotbar: it follows key presses and would otherwise flood the chat. */
    private static void tell(CommandSourceStack source, Component message) {
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            player.displayClientMessage(message, true);
        }
    }

    private static int cycleHeldTool(CommandSourceStack source, boolean forward) {
        ServerPlayer player = player(source);
        if (player == null) {
            return 0;
        }
        ItemStack stack = heldTool(player);
        if (stack.is(ModItems.CREATIVE_TERRAFORMER.get())) {
            TerraformMode next = forward ? ToolData.mode(stack).next() : ToolData.mode(stack).previous();
            ToolData.setMode(stack, next);
            tell(source, Component.translatable("message.ltwterraformer.mode", next.displayName()));
            return 1;
        }
        if (stack.is(ModItems.SURVIVAL_BUILDER_WAND.get())) {
            WandRestriction next = forward
                    ? ToolData.restriction(stack).next() : ToolData.restriction(stack).previous();
            ToolData.setRestriction(stack, next);
            tell(source, Component.translatable("message.ltwterraformer.restriction", next.displayName()));
            return 1;
        }
        if (stack.is(ModItems.STRUCTURE_EDITOR.get())) {
            StructureEditorMode next = ToolData.editorMode(stack).next();
            ToolData.setEditorMode(stack, next);
            tell(source, Component.translatable("message.ltwterraformer.structure_mode", next.displayName()));
            return 1;
        }
        source.sendFailure(Component.translatable("command.ltwterraformer.hold_tool"));
        return 0;
    }

    private static int setMode(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : creativeTool(player);
        String id = StringArgumentType.getString(context, "mode");
        TerraformMode mode = findMode(id);
        if (stack.isEmpty() || mode == null) {
            context.getSource().sendFailure(Component.translatable(
                    stack.isEmpty() ? "command.ltwterraformer.hold_creative" : "command.ltwterraformer.invalid_mode", id));
            return 0;
        }
        ToolData.setMode(stack, mode);
        tell(context.getSource(), Component.translatable("message.ltwterraformer.mode", mode.displayName()));
        return 1;
    }

    private static int setShape(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : creativeTool(player);
        String id = StringArgumentType.getString(context, "shape");
        BrushShape shape = id.equals("next") ? (stack.isEmpty() ? null : ToolData.shape(stack).next()) : findShape(id);
        if (stack.isEmpty() || shape == null) {
            context.getSource().sendFailure(Component.translatable(
                    stack.isEmpty() ? "command.ltwterraformer.hold_creative" : "command.ltwterraformer.invalid_shape", id));
            return 0;
        }
        ToolData.setShape(stack, shape);
        tell(context.getSource(), Component.translatable("message.ltwterraformer.shape", shape.displayName()));
        return 1;
    }

    private static int setRadius(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : creativeTool(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_creative"));
            return 0;
        }
        int radius = IntegerArgumentType.getInteger(context, "radius");
        ToolData.setRadius(stack, radius);
        tell(context.getSource(), Component.translatable("message.ltwterraformer.radius", radius));
        return radius;
    }

    private static int adjustRadius(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack held = player == null ? ItemStack.EMPTY : heldTool(player);
        int amount = IntegerArgumentType.getInteger(context, "amount");
        if (held.is(ModItems.SURVIVAL_BUILDER_WAND.get()) && ToolData.restriction(held).twoPoint()) {
            int extra = Math.clamp(ToolData.wandExtraHeight(held) + amount, 0, ToolData.MAX_WAND_EXTRA_HEIGHT);
            ToolData.setWandExtraHeight(held, extra);
            tell(context.getSource(), Component.translatable("message.ltwterraformer.extra_height", extra));
            return 1;
        }
        if (held.is(ModItems.SURVIVAL_BUILDER_WAND.get()) && ToolData.restriction(held).limited()) {
            int limit = ToolData.stepWandLimit(held, amount);
            tell(context.getSource(), Component.translatable("message.ltwterraformer.wand_limit", limit));
            return limit;
        }
        ItemStack stack = held.is(ModItems.CREATIVE_TERRAFORMER.get()) ? held : ItemStack.EMPTY;
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_creative"));
            return 0;
        }
        if (ToolData.shape(stack) == BrushShape.SELECTION) {
            int extra = Math.clamp(ToolData.areaExtraHeight(stack) + amount, 0, ToolData.MAX_AREA_EXTRA_HEIGHT);
            ToolData.setAreaExtraHeight(stack, extra);
            tell(context.getSource(), Component.translatable("message.ltwterraformer.extra_height", extra));
            return 1;
        }
        int radius = Math.clamp(ToolData.radius(stack) + amount, 1, TerrainOperations.MAX_RADIUS);
        ToolData.setRadius(stack, radius);
        tell(context.getSource(), Component.translatable("message.ltwterraformer.radius", radius));
        return radius;
    }

    private static int clearArea(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack held = player == null ? ItemStack.EMPTY : heldTool(player);
        if (held.is(ModItems.CREATIVE_TERRAFORMER.get())) {
            ToolData.clearArea(held);
        } else if (held.is(ModItems.SURVIVAL_BUILDER_WAND.get())) {
            ToolData.clearWandCorner(held);
            ToolData.setWandExtraHeight(held, 0);
        } else {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_tool"));
            return 0;
        }
        tell(source, Component.translatable("message.ltwterraformer.area_cleared"));
        return 1;
    }

    private static int setAreaHeight(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : creativeTool(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_creative"));
            return 0;
        }
        int extra = IntegerArgumentType.getInteger(context, "extra");
        ToolData.setAreaExtraHeight(stack, extra);
        tell(context.getSource(), Component.translatable("message.ltwterraformer.extra_height", extra));
        return 1;
    }

    private static int setRestriction(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : wand(player);
        String id = StringArgumentType.getString(context, "restriction");
        WandRestriction restriction = findRestriction(id);
        if (stack.isEmpty() || restriction == null) {
            context.getSource().sendFailure(Component.translatable(
                    stack.isEmpty() ? "command.ltwterraformer.hold_wand" : "command.ltwterraformer.invalid_restriction", id));
            return 0;
        }
        ToolData.setRestriction(stack, restriction);
        tell(context.getSource(), Component.translatable(
                "message.ltwterraformer.restriction", restriction.displayName()));
        return 1;
    }

    private static int saveStructure(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        return StructureLibrary.savePreset(player, stack, StringArgumentType.getString(context, "name")) ? 1 : 0;
    }

    private static int loadStructure(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        return StructureLibrary.loadPreset(player, stack, StringArgumentType.getString(context, "name")) ? 1 : 0;
    }

    private static int deleteStructure(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        return StructureLibrary.deletePreset(player, stack, StringArgumentType.getString(context, "name")) ? 1 : 0;
    }

    private static int adjustStructureHeight(CommandContext<CommandSourceStack> context) {
        ServerPlayer player = player(context.getSource());
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        int amount = IntegerArgumentType.getInteger(context, "amount");
        var ceiling = ToolData.adjustSelectionCeiling(stack, amount);
        if (ceiling.isEmpty()) {
            context.getSource().sendFailure(Component.translatable("message.ltwterraformer.structure_select_two"));
            return 0;
        }
        int height = Math.abs(ToolData.cornerOne(stack).orElseThrow().getY()
                - ToolData.cornerTwo(stack).orElseThrow().getY()) + 1;
        if (!StructureLibrary.captureClipboard(player, stack)) {
            ToolData.adjustSelectionCeiling(stack, -amount);
            return 0;
        }
        tell(context.getSource(), Component.translatable(
                "message.ltwterraformer.structure_ceiling", ceiling.getAsInt(), height));
        return 1;
    }

    private static int refreshStructures(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        return StructureLibrary.refreshNames(player, stack);
    }

    private static int rotateStructure(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        int rotation = (ToolData.pasteRotation(stack) + 1) & 3;
        ToolData.setPasteRotation(stack, rotation);
        tell(source, Component.translatable("message.ltwterraformer.structure_rotation", rotation * 90));
        return 1;
    }

    private static int toggleStructureAir(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        boolean skipAir = !ToolData.pasteSkipAir(stack);
        ToolData.setPasteSkipAir(stack, skipAir);
        tell(source, Component.translatable(skipAir
                ? "message.ltwterraformer.structure_air_keep" : "message.ltwterraformer.structure_air_replace"));
        return 1;
    }

    private static int clearStructureSelection(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        ToolData.clearSelection(stack);
        ToolData.setEditorMode(stack, StructureEditorMode.SELECT);
        tell(source, Component.translatable("message.ltwterraformer.structure_selection_cleared"));
        return 1;
    }

    private static int listStructures(CommandSourceStack source) {
        ServerPlayer player = player(source);
        ItemStack stack = player == null ? ItemStack.EMPTY : structureEditor(player);
        if (stack.isEmpty()) {
            source.sendFailure(Component.translatable("command.ltwterraformer.hold_structure_editor"));
            return 0;
        }
        java.util.List<String> names = ToolData.structureNames(stack);
        source.sendSuccess(() -> names.isEmpty()
                ? Component.translatable("message.ltwterraformer.structure_library_empty")
                : Component.translatable("message.ltwterraformer.structure_library_list", String.join(", ", names)), false);
        return names.size();
    }

    private static com.mojang.brigadier.suggestion.SuggestionsBuilder suggestStructures(
            CommandSourceStack source, com.mojang.brigadier.suggestion.SuggestionsBuilder builder) {
        ServerPlayer player;
        try {
            player = source.getPlayerOrException();
        } catch (Exception exception) {
            return builder;
        }
        for (String name : ToolData.structureNames(structureEditor(player))) {
            builder.suggest(name);
        }
        return builder;
    }

    private static ServerPlayer player(CommandSourceStack source) {
        try {
            return source.getPlayerOrException();
        } catch (Exception exception) {
            source.sendFailure(Component.translatable("command.ltwterraformer.players_only"));
            return null;
        }
    }

    private static ItemStack heldTool(ServerPlayer player) {
        ItemStack main = player.getMainHandItem();
        if (main.is(ModItems.CREATIVE_TERRAFORMER.get()) || main.is(ModItems.SURVIVAL_BUILDER_WAND.get())
                || main.is(ModItems.STRUCTURE_EDITOR.get())) {
            return main;
        }
        ItemStack offhand = player.getOffhandItem();
        return offhand.is(ModItems.CREATIVE_TERRAFORMER.get()) || offhand.is(ModItems.SURVIVAL_BUILDER_WAND.get())
                || offhand.is(ModItems.STRUCTURE_EDITOR.get())
                ? offhand : ItemStack.EMPTY;
    }

    private static ItemStack creativeTool(ServerPlayer player) {
        ItemStack stack = heldTool(player);
        return stack.is(ModItems.CREATIVE_TERRAFORMER.get()) ? stack : ItemStack.EMPTY;
    }

    private static ItemStack wand(ServerPlayer player) {
        ItemStack stack = heldTool(player);
        return stack.is(ModItems.SURVIVAL_BUILDER_WAND.get()) ? stack : ItemStack.EMPTY;
    }

    private static ItemStack structureEditor(ServerPlayer player) {
        ItemStack stack = heldTool(player);
        return stack.is(ModItems.STRUCTURE_EDITOR.get()) ? stack : ItemStack.EMPTY;
    }

    private static TerraformMode findMode(String id) {
        for (TerraformMode mode : TerraformMode.values()) {
            if (mode.id().equals(id)) {
                return mode;
            }
        }
        return null;
    }

    private static BrushShape findShape(String id) {
        for (BrushShape shape : BrushShape.values()) {
            if (shape.id().equals(id)) {
                return shape;
            }
        }
        return null;
    }

    private static WandRestriction findRestriction(String id) {
        for (WandRestriction restriction : WandRestriction.values()) {
            if (restriction.id().equals(id)) {
                return restriction;
            }
        }
        return null;
    }
}

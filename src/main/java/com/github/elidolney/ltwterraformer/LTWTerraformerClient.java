package com.github.elidolney.ltwterraformer;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.event.RenderGuiEvent;
import net.neoforged.neoforge.client.settings.IKeyConflictContext;
import net.neoforged.neoforge.common.NeoForge;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** Keys, mouse shortcuts and the HUD. World previews are in {@link ToolPreviews}. */
@Mod(value = LTWTerraformerTool.MOD_ID, dist = Dist.CLIENT)
public final class LTWTerraformerClient {
    private static final String KEY_CATEGORY = "key.categories.ltwterraformer";
    /** The keys only exist while a tool is held, so they do not get in the way of the same keys in other mods. */
    private static final IKeyConflictContext TOOL_HELD = new IKeyConflictContext() {
        @Override
        public boolean isActive() {
            Minecraft minecraft = Minecraft.getInstance();
            return minecraft.screen == null && minecraft.player != null && !heldTool(minecraft).isEmpty();
        }

        @Override
        public boolean conflicts(IKeyConflictContext other) {
            return other == this;
        }
    };
    private static final List<KeyMapping> KEYS = new ArrayList<>();
    private static final KeyMapping MENU = key("structure_library", GLFW.GLFW_KEY_G);
    private static final KeyMapping CYCLE_MODE = key("cycle_mode", GLFW.GLFW_KEY_V);
    private static final KeyMapping CYCLE_SHAPE = key("cycle_shape", GLFW.GLFW_KEY_B);
    private static final KeyMapping RADIUS_DOWN = key("radius_down", GLFW.GLFW_KEY_LEFT_BRACKET);
    private static final KeyMapping RADIUS_UP = key("radius_up", GLFW.GLFW_KEY_RIGHT_BRACKET);
    private static final KeyMapping CLEAR_AREA = key("clear_area", GLFW.GLFW_KEY_X);
    private static final KeyMapping ROTATE = key("structure_rotate", GLFW.GLFW_KEY_R);
    private static final KeyMapping MIRROR = key("structure_mirror", GLFW.GLFW_KEY_M);
    private static final KeyMapping UNDO = key("undo", GLFW.GLFW_KEY_Z);
    private static final KeyMapping REDO = key("redo", GLFW.GLFW_KEY_Y);
    private static final KeyMapping NUDGE_FORWARD = key("nudge_forward", GLFW.GLFW_KEY_UP);
    private static final KeyMapping NUDGE_BACK = key("nudge_back", GLFW.GLFW_KEY_DOWN);
    private static final KeyMapping NUDGE_LEFT = key("nudge_left", GLFW.GLFW_KEY_LEFT);
    private static final KeyMapping NUDGE_RIGHT = key("nudge_right", GLFW.GLFW_KEY_RIGHT);
    /** Radius or height change per key press while sneaking. */
    private static final int FAST_STEP = 5;

    private static final int HUD_BACKGROUND = 0xB0181C20;
    private static final int HUD_ACCENT = 0xFF3CCFEA;
    private static final int HUD_PRIMARY = 0xFFF4F8FA;
    private static final int HUD_SECONDARY = 0xFF9EABB3;
    private static final int HUD_GOOD = 0xFF7CE08A;
    private static final int HUD_SHORT = 0xFFFF7A7A;

    private static boolean pickedThisPress;

    public LTWTerraformerClient(IEventBus modBus) {
        BlueprintPreview.receiver = GhostPreview::receive;
        modBus.addListener((RegisterKeyMappingsEvent event) -> KEYS.forEach(event::register));
        NeoForge.EVENT_BUS.addListener(LTWTerraformerClient::clientTick);
        NeoForge.EVENT_BUS.addListener(LTWTerraformerClient::mouseScrolled);
        NeoForge.EVENT_BUS.addListener(LTWTerraformerClient::mouseClicked);
        NeoForge.EVENT_BUS.addListener(LTWTerraformerClient::renderHud);
        NeoForge.EVENT_BUS.addListener((ClientPlayerNetworkEvent.LoggingOut event) -> GhostPreview.forget());
        ToolPreviews.register(NeoForge.EVENT_BUS);
    }

    private static void clientTick(ClientTickEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!minecraft.options.keyAttack.isDown()) {
            pickedThisPress = false;
        }
        ItemStack held = minecraft.player == null ? ItemStack.EMPTY : heldTool(minecraft);
        if (held.isEmpty() || minecraft.screen != null) {
            // Presses made without a tool must not take effect when one is picked up later.
            for (KeyMapping key : KEYS) {
                while (key.consumeClick()) {
                }
            }
            return;
        }
        boolean editor = held.is(ModItems.STRUCTURE_EDITOR.get());
        boolean terraformer = held.is(ModItems.CREATIVE_TERRAFORMER.get());
        boolean pasting = editor && ToolData.editorMode(held) == StructureEditorMode.PASTE;
        boolean sneaking = minecraft.player.isShiftKeyDown();
        while (CYCLE_MODE.consumeClick()) {
            send(sneaking ? "cycle_back" : "cycle");
        }
        while (CYCLE_SHAPE.consumeClick()) {
            if (terraformer) {
                send("shape next");
            }
        }
        int step = 0;
        while (RADIUS_DOWN.consumeClick()) {
            step--;
        }
        while (RADIUS_UP.consumeClick()) {
            step++;
        }
        resize(held, step * (sneaking ? FAST_STEP : 1));
        while (CLEAR_AREA.consumeClick()) {
            send(pasting ? "structure pin" : editor ? "structure clear" : "area clear");
        }
        while (UNDO.consumeClick()) {
            send("undo");
        }
        while (REDO.consumeClick()) {
            send("redo");
        }
        while (ROTATE.consumeClick()) {
            if (editor) {
                send("structure rotate");
            }
        }
        while (MIRROR.consumeClick()) {
            if (editor) {
                send("structure mirror");
            }
        }
        Direction facing = minecraft.player.getDirection();
        nudge(NUDGE_FORWARD, pasting, facing);
        nudge(NUDGE_BACK, pasting, facing.getOpposite());
        nudge(NUDGE_LEFT, pasting, facing.getCounterClockWise());
        nudge(NUDGE_RIGHT, pasting, facing.getClockWise());
        if (MENU.consumeClick()) {
            if (editor) {
                // Ask the server to rescan the blueprint folder so files dropped in by hand appear in the list.
                send("structure refresh");
                minecraft.setScreen(new StructurePresetScreen());
            } else {
                minecraft.setScreen(new ToolMenuScreen());
            }
        }
    }

    private static void nudge(KeyMapping key, boolean pasting, Direction direction) {
        while (key.consumeClick()) {
            if (pasting) {
                send("structure nudge " + direction.getStepX() + " 0 " + direction.getStepZ());
            }
        }
    }

    /** Brush radius, box height, wand size, selection ceiling or paste height, whichever the held tool has. */
    private static void resize(ItemStack held, int amount) {
        if (amount == 0) {
            return;
        }
        int step = Math.clamp(amount, -16, 16);
        if (!held.is(ModItems.STRUCTURE_EDITOR.get())) {
            send("adjust_radius " + step);
        } else if (ToolData.editorMode(held) == StructureEditorMode.PASTE) {
            send("structure nudge 0 " + step + " 0");
        } else {
            send("structure adjust_height " + step);
        }
    }

    /** Alt + mouse wheel does the same as the size keys. */
    private static void mouseScrolled(InputEvent.MouseScrollingEvent event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.screen != null || event.getScrollDeltaY() == 0
                || !InputConstants.isKeyDown(minecraft.getWindow().getWindow(), GLFW.GLFW_KEY_LEFT_ALT)) {
            return;
        }
        ItemStack held = heldTool(minecraft);
        if (!held.isEmpty()) {
            resize(held, event.getScrollDeltaY() > 0 ? 1 : -1);
            event.setCanceled(true);
        }
    }

    /** With the Terraformer, left-click picks the brush material instead of breaking the block. */
    private static void mouseClicked(InputEvent.InteractionKeyMappingTriggered event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (!event.isAttack() || minecraft.player == null
                || !minecraft.player.getMainHandItem().is(ModItems.CREATIVE_TERRAFORMER.get())) {
            return;
        }
        event.setCanceled(true);
        event.setSwingHand(false);
        if (!pickedThisPress) {
            pickedThisPress = true;
            send(minecraft.player.isShiftKeyDown() ? "palette add" : "palette pick");
        }
    }

    static void send(String command) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player != null) {
            minecraft.player.connection.sendCommand("ltwterraformer " + command);
        }
    }

    private static void renderHud(RenderGuiEvent.Post event) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.player == null || minecraft.options.hideGui || minecraft.getDebugOverlay().showDebugScreen()) {
            return;
        }
        ItemStack held = heldTool(minecraft);
        if (held.isEmpty()) {
            return;
        }
        Hud hud = held.is(ModItems.CREATIVE_TERRAFORMER.get()) ? terraformerHud(minecraft, held)
                : held.is(ModItems.SURVIVAL_BUILDER_WAND.get()) ? wandHud(minecraft, held) : editorHud(minecraft, held);
        hud.draw(event.getGuiGraphics(), minecraft.font);
    }

    private static Hud terraformerHud(Minecraft minecraft, ItemStack held) {
        Hud hud = new Hud();
        TerraformMode mode = ToolData.mode(held);
        List<BlockState> palette = ToolData.palette(held);
        if (!palette.isEmpty()) {
            Map<Item, Integer> weights = new LinkedHashMap<>();
            palette.forEach(state -> weights.merge(state.getBlock().asItem(), 1, Integer::sum));
            weights.forEach((item, weight) -> hud.icons.add(new ItemStack(item, weight)));
        } else if (minecraft.player.getOffhandItem().getItem() instanceof net.minecraft.world.item.BlockItem item) {
            hud.icons.add(new ItemStack(item));
        }
        if (ToolData.shape(held) == BrushShape.SELECTION) {
            Optional<BlockPos> first = ToolData.areaOne(held);
            Optional<BlockPos> second = ToolData.areaTwo(held);
            if (first.isEmpty() || second.isEmpty()) {
                hud.title = Component.translatable("hud.ltwterraformer.terraformer_selecting", mode.displayName());
                hud.lines.add(Component.translatable(first.isEmpty() ? "hud.ltwterraformer.terraformer_area_point_one"
                        : "hud.ltwterraformer.terraformer_area_point_two"));
            } else {
                hud.title = Component.translatable("hud.ltwterraformer.terraformer_area", mode.displayName(),
                        Math.abs(first.get().getX() - second.get().getX()) + 1,
                        Math.abs(first.get().getY() - second.get().getY()) + 1 + ToolData.areaExtraHeight(held),
                        Math.abs(first.get().getZ() - second.get().getZ()) + 1);
                hud.lines.add(Component.translatable("hud.ltwterraformer.terraformer_area_hint",
                        name(RADIUS_DOWN), name(RADIUS_UP), name(CLEAR_AREA)));
            }
        } else {
            hud.title = Component.translatable("hud.ltwterraformer.terraformer", mode.displayName(),
                    ToolData.shape(held).displayName(), ToolData.radius(held));
            hud.lines.add(Component.translatable("hud.ltwterraformer.terraformer_hint",
                    name(CYCLE_SHAPE), name(RADIUS_DOWN), name(RADIUS_UP)));
        }
        hud.lines.add(Component.translatable("hud.ltwterraformer.common_hint",
                name(MENU), name(CYCLE_MODE), name(UNDO), name(REDO)));
        return hud;
    }

    private static Hud wandHud(Minecraft minecraft, ItemStack held) {
        Hud hud = new Hud();
        WandRestriction pattern = ToolData.restriction(held);
        ToolPreviews.WandPlan plan = ToolPreviews.wandPlan(minecraft, held);
        if (plan != null && plan.material() != null) {
            hud.icons.add(new ItemStack(plan.material().blockItem()));
            if (minecraft.player.getAbilities().instabuild) {
                hud.note = Component.literal("x " + plan.targets().size());
            } else {
                hud.note = Component.literal(plan.available() + " / " + plan.targets().size());
                hud.noteColor = plan.available() >= plan.targets().size() ? HUD_GOOD : HUD_SHORT;
            }
        } else if (plan != null) {
            hud.note = Component.translatable("hud.ltwterraformer.wand_no_material");
            hud.noteColor = HUD_SHORT;
        }
        if (pattern.twoPoint()) {
            hud.title = Component.translatable("hud.ltwterraformer.wand_box", pattern.displayName(),
                    ToolData.wandExtraHeight(held));
            hud.lines.add(Component.translatable(ToolData.wandCorner(held).isEmpty()
                            ? "hud.ltwterraformer.wand_box_point_one" : "hud.ltwterraformer.wand_box_point_two",
                    name(RADIUS_DOWN), name(RADIUS_UP), name(CLEAR_AREA)));
        } else if (pattern.limited()) {
            hud.title = Component.translatable("hud.ltwterraformer.wand_limited", pattern.displayName(),
                    ToolData.wandLimit(held));
            hud.lines.add(Component.translatable("hud.ltwterraformer.wand_size_hint",
                    name(RADIUS_DOWN), name(RADIUS_UP)));
        } else {
            hud.title = Component.translatable("hud.ltwterraformer.wand", pattern.displayName());
        }
        hud.lines.add(Component.translatable("hud.ltwterraformer.wand_hint", name(MENU), name(CYCLE_MODE), name(UNDO)));
        return hud;
    }

    private static Hud editorHud(Minecraft minecraft, ItemStack stack) {
        Hud hud = new Hud();
        String active = ToolData.activeStructure(stack);
        hud.title = Component.translatable("hud.ltwterraformer.structure_editor",
                ToolData.editorMode(stack).displayName(), active.isEmpty()
                        ? Component.translatable("screen.ltwterraformer.none") : StructureLibrary.displayName(active));
        if (ToolData.editorMode(stack) == StructureEditorMode.PASTE) {
            boolean pinned = ToolData.pastePin(stack, minecraft.level.dimension().location().toString()).isPresent();
            hud.lines.add(Component.translatable(pinned ? "hud.ltwterraformer.structure_editor_pinned"
                            : "hud.ltwterraformer.structure_editor_paste", name(CLEAR_AREA),
                    name(RADIUS_DOWN), name(RADIUS_UP)));
            hud.lines.add(Component.translatable("hud.ltwterraformer.structure_editor_turn", name(ROTATE),
                    ToolData.pasteRotation(stack) * 90, name(MIRROR),
                    Component.translatable(ToolData.pasteMirror(stack) ? "options.on" : "options.off")));
        } else if (ToolData.cornerTwo(stack).isPresent()) {
            hud.lines.add(Component.translatable("hud.ltwterraformer.structure_editor_ready",
                    name(RADIUS_DOWN), name(RADIUS_UP), name(CLEAR_AREA)));
        } else {
            hud.lines.add(Component.translatable(ToolData.cornerOne(stack).isEmpty()
                    ? "hud.ltwterraformer.structure_editor_point_one" : ToolData.footprintCorner(stack).isEmpty()
                    ? "hud.ltwterraformer.structure_editor_point_two" : "hud.ltwterraformer.structure_editor_point_three"));
        }
        hud.lines.add(Component.translatable("hud.ltwterraformer.structure_editor_common",
                name(MENU), name(CYCLE_MODE), name(UNDO)));
        return hud;
    }

    private static final class Hud {
        private Component title = Component.empty();
        private Component note;
        private int noteColor = HUD_SECONDARY;
        private final List<ItemStack> icons = new ArrayList<>();
        private final List<Component> lines = new ArrayList<>();

        private void draw(GuiGraphics graphics, Font font) {
            boolean materials = !icons.isEmpty() || note != null;
            int width = Math.max(font.width(title), icons.size() * 18 + (note == null ? 0 : font.width(note) + 4));
            for (Component line : lines) {
                width = Math.max(width, font.width(line));
            }
            int height = 18 + lines.size() * 11 + (materials ? 20 : 0);
            graphics.fill(6, 6, 6 + width + 14, 6 + height, HUD_BACKGROUND);
            graphics.fill(6, 6, 8, 6 + height, HUD_ACCENT);
            graphics.drawString(font, title, 14, 11, HUD_PRIMARY, true);
            int y = 23;
            if (materials) {
                int x = 14;
                for (ItemStack icon : icons) {
                    graphics.renderItem(icon, x, y);
                    graphics.renderItemDecorations(font, icon, x, y);
                    x += 18;
                }
                if (note != null) {
                    graphics.drawString(font, note, icons.isEmpty() ? x : x + 4, y + 4, noteColor, true);
                }
                y += 20;
            }
            for (Component line : lines) {
                graphics.drawString(font, line, 14, y, HUD_SECONDARY, false);
                y += 11;
            }
        }
    }

    static ItemStack heldTool(Minecraft minecraft) {
        ItemStack main = minecraft.player.getMainHandItem();
        if (isTool(main)) {
            return main;
        }
        ItemStack offhand = minecraft.player.getOffhandItem();
        return isTool(offhand) ? offhand : ItemStack.EMPTY;
    }

    private static boolean isTool(ItemStack stack) {
        return stack.is(ModItems.CREATIVE_TERRAFORMER.get()) || stack.is(ModItems.SURVIVAL_BUILDER_WAND.get())
                || stack.is(ModItems.STRUCTURE_EDITOR.get());
    }

    static Component name(KeyMapping key) {
        return key.getTranslatedKeyMessage();
    }

    private static KeyMapping key(String id, int keyCode) {
        KeyMapping key = new KeyMapping("key.ltwterraformer." + id, TOOL_HELD, InputConstants.Type.KEYSYM, keyCode,
                KEY_CATEGORY);
        KEYS.add(key);
        return key;
    }
}

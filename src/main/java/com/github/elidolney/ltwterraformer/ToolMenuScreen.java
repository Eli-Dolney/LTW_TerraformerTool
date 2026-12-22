package com.github.elidolney.ltwterraformer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.state.BlockState;

import java.util.List;

/** Every setting of the Terraformer or the Builder Wand on one page, with an explanation on each button. */
public final class ToolMenuScreen extends FittedScreen {
    private static final int PANEL_WIDTH = 352;
    private static final int COLUMNS = 4;
    private static final int BUTTON_WIDTH = 80;
    private static final int GAP = 4;

    private String shownState = "";
    private int panelHeight;
    private int paletteY;
    private int left;
    private int top;

    public ToolMenuScreen() {
        super(Component.translatable("screen.ltwterraformer.tool_menu"));
    }

    @Override
    int panelWidth() {
        return PANEL_WIDTH;
    }

    @Override
    int panelHeight() {
        return tool().is(ModItems.CREATIVE_TERRAFORMER.get()) ? 218 : 146;
    }

    @Override
    void layout() {
        ItemStack tool = tool();
        shownState = state(tool);
        boolean terraformer = tool.is(ModItems.CREATIVE_TERRAFORMER.get());
        panelHeight = panelHeight();
        left = (width - PANEL_WIDTH) / 2;
        top = Math.max(2, (height - panelHeight) / 2);
        int y = top + 24;
        if (terraformer) {
            TerraformMode[] modes = TerraformMode.values();
            for (int i = 0; i < modes.length; i++) {
                TerraformMode mode = modes[i];
                option(i, y, mode.displayName(), "mode.ltwterraformer." + mode.id() + ".desc",
                        mode == ToolData.mode(tool), "mode " + mode.id());
            }
            y += rows(modes.length) * 22 + 4;
            BrushShape[] shapes = BrushShape.values();
            for (int i = 0; i < shapes.length; i++) {
                option(i, y, shapes[i].displayName(), "shape.ltwterraformer." + shapes[i].id() + ".desc",
                        shapes[i] == ToolData.shape(tool), "shape " + shapes[i].id());
            }
            y += 26;
            addRenderableWidget(new RadiusSlider(column(0), y, PANEL_WIDTH - 20, ToolData.radius(tool)));
            y += 24;
            paletteY = y;
            Button clear = Button.builder(Component.translatable("screen.ltwterraformer.palette_clear"),
                    button -> LTWTerraformerClient.send("palette clear")).bounds(column(3), y, BUTTON_WIDTH, 20).build();
            clear.active = !ToolData.palette(tool).isEmpty();
            addRenderableWidget(clear);
            y += 24;
        } else {
            WandRestriction[] patterns = WandRestriction.values();
            for (int i = 0; i < patterns.length; i++) {
                WandRestriction pattern = patterns[i];
                option(i, y, pattern.displayName(), "restriction.ltwterraformer." + pattern.id() + ".desc",
                        pattern == ToolData.restriction(tool), "restriction " + pattern.id());
            }
            y += rows(patterns.length) * 22 + 4;
            WandRestriction current = ToolData.restriction(tool);
            boolean sized = current != WandRestriction.HOLE_FILL;
            step(column(0), y, "-", -1, sized);
            step(column(3) + BUTTON_WIDTH - 20, y, "+", 1, sized);
            paletteY = y;
            y += 24;
        }
        action(0, y, "undo");
        if (terraformer) {
            action(1, y, "redo");
        }
        addRenderableWidget(Button.builder(Component.translatable("screen.ltwterraformer.done"), button -> onClose())
                .bounds(column(3), y, BUTTON_WIDTH, 20).build());
    }

    private void option(int index, int y, Component label, String description, boolean selected, String command) {
        Button button = Button.builder(selected ? Component.literal("» ").append(label).withColor(0x3CCFEA) : label,
                        pressed -> LTWTerraformerClient.send(command))
                .bounds(column(index % COLUMNS), y + index / COLUMNS * 22, BUTTON_WIDTH, 20)
                .tooltip(Tooltip.create(Component.translatable(description))).build();
        addRenderableWidget(button);
    }

    private void step(int x, int y, String label, int amount, boolean active) {
        Button button = Button.builder(Component.literal(label),
                pressed -> LTWTerraformerClient.send("adjust_radius " + amount)).bounds(x, y, 20, 20).build();
        button.active = active;
        addRenderableWidget(button);
    }

    private void action(int column, int y, String id) {
        addRenderableWidget(Button.builder(Component.translatable("screen.ltwterraformer." + id),
                button -> LTWTerraformerClient.send(id)).bounds(column(column), y, BUTTON_WIDTH, 20).build());
    }

    private int column(int index) {
        return left + 10 + index * (BUTTON_WIDTH + GAP);
    }

    private static int rows(int count) {
        return (count + COLUMNS - 1) / COLUMNS;
    }

    @Override
    public void tick() {
        ItemStack tool = tool();
        if (tool.isEmpty()) {
            onClose();
        } else if (!isDragging() && !state(tool).equals(shownState)) {
            // The server answers each button by updating the held tool.
            rebuildWidgets();
        }
    }

    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(left, top, left + PANEL_WIDTH, top + panelHeight, 0xDC10161D);
        graphics.renderOutline(left, top, PANEL_WIDTH, panelHeight, 0xFF3CCFEA);
    }

    @Override
    void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.renderContent(graphics, mouseX, mouseY, partialTick);
        ItemStack tool = tool();
        graphics.drawCenteredString(font, tool.getHoverName(), width / 2, top + 9, 0xFFF4F8FA);
        if (tool.is(ModItems.SURVIVAL_BUILDER_WAND.get())) {
            WandRestriction pattern = ToolData.restriction(tool);
            Component size = pattern.twoPoint()
                    ? Component.translatable("message.ltwterraformer.extra_height", ToolData.wandExtraHeight(tool))
                    : pattern.limited() ? Component.translatable("message.ltwterraformer.wand_limit", ToolData.wandLimit(tool))
                    : Component.translatable("screen.ltwterraformer.fixed_size");
            graphics.drawCenteredString(font, size, width / 2, paletteY + 6, 0xFFA8BAC4);
            return;
        }
        List<BlockState> palette = ToolData.palette(tool);
        if (palette.isEmpty()) {
            graphics.drawString(font, Component.translatable("screen.ltwterraformer.palette_empty"),
                    column(0), paletteY + 6, 0xFFA8BAC4, false);
        }
        for (int i = 0; i < palette.size(); i++) {
            int x = column(0) + i * 15;
            graphics.renderItem(new ItemStack(palette.get(i).getBlock()), x, paletteY + 2);
            if (paletteIndex(mouseX, mouseY, palette.size()) == i) {
                graphics.renderTooltip(font, List.of(palette.get(i).getBlock().getName(),
                        Component.translatable("screen.ltwterraformer.palette_remove").withColor(0x9EABB3)),
                        java.util.Optional.empty(), mouseX, mouseY);
            }
        }
    }

    private int paletteIndex(double mouseX, double mouseY, int size) {
        int index = (int) Math.floor((mouseX - column(0)) / 15.0);
        return mouseY >= paletteY && mouseY < paletteY + 20 && index >= 0 && index < size ? index : -1;
    }

    @Override
    boolean clicked(double mouseX, double mouseY, int button) {
        ItemStack tool = tool();
        int index = tool.is(ModItems.CREATIVE_TERRAFORMER.get())
                ? paletteIndex(mouseX, mouseY, ToolData.palette(tool).size()) : -1;
        if (index >= 0) {
            LTWTerraformerClient.send("palette remove " + index);
            return true;
        }
        return super.clicked(mouseX, mouseY, button);
    }

    private static ItemStack tool() {
        Minecraft minecraft = Minecraft.getInstance();
        ItemStack held = minecraft.player == null ? ItemStack.EMPTY : LTWTerraformerClient.heldTool(minecraft);
        return held.is(ModItems.STRUCTURE_EDITOR.get()) ? ItemStack.EMPTY : held;
    }

    private static String state(ItemStack tool) {
        return tool.getItem() + "|" + ToolData.mode(tool) + ToolData.shape(tool) + ToolData.radius(tool)
                + ToolData.restriction(tool) + ToolData.palette(tool);
    }

    private static final class RadiusSlider extends AbstractSliderButton {
        private RadiusSlider(int x, int y, int width, int radius) {
            super(x, y, width, 20, Component.empty(), (radius - 1) / (double) (TerrainOperations.MAX_RADIUS - 1));
            updateMessage();
        }

        private int radius() {
            return 1 + (int) Math.round(value * (TerrainOperations.MAX_RADIUS - 1));
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.translatable("message.ltwterraformer.radius", radius()));
        }

        /** Sent once the slider is let go, not for every step on the way. */
        @Override
        protected void applyValue() {
        }

        @Override
        public void onRelease(double mouseX, double mouseY) {
            super.onRelease(mouseX, mouseY);
            LTWTerraformerClient.send("radius " + radius());
        }

        @Override
        public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
            int before = radius();
            boolean handled = super.keyPressed(keyCode, scanCode, modifiers);
            if (radius() != before) {
                LTWTerraformerClient.send("radius " + radius());
            }
            return handled;
        }
    }
}

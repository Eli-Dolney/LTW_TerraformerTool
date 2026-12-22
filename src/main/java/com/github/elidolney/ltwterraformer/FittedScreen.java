package com.github.elidolney.ltwterraformer;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** A fixed-size panel that shrinks to fit when the window is too small or the GUI scale too large for it. */
abstract class FittedScreen extends Screen {
    private float scale = 1.0F;

    FittedScreen(Component title) {
        super(title);
    }

    abstract int panelWidth();

    abstract int panelHeight();

    abstract void layout();

    void renderContent(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    @Override
    protected final void init() {
        // Also runs when the widgets are rebuilt, so always start from the real window size.
        int realWidth = Minecraft.getInstance().getWindow().getGuiScaledWidth();
        int realHeight = Minecraft.getInstance().getWindow().getGuiScaledHeight();
        scale = Math.min(1.0F, Math.min(realWidth / (panelWidth() + 4.0F), realHeight / (panelHeight() + 4.0F)));
        width = (int) (realWidth / scale);
        height = (int) (realHeight / scale);
        layout();
    }

    @Override
    public final void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.pose().pushPose();
        graphics.pose().scale(scale, scale, 1.0F);
        renderContent(graphics, (int) (mouseX / scale), (int) (mouseY / scale), partialTick);
        graphics.pose().popPose();
    }

    boolean clicked(double mouseX, double mouseY, int button) {
        return super.mouseClicked(mouseX, mouseY, button);
    }

    @Override
    public final boolean mouseClicked(double mouseX, double mouseY, int button) {
        return clicked(mouseX / scale, mouseY / scale, button);
    }

    @Override
    public final boolean mouseReleased(double mouseX, double mouseY, int button) {
        return super.mouseReleased(mouseX / scale, mouseY / scale, button);
    }

    @Override
    public final boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        return super.mouseDragged(mouseX / scale, mouseY / scale, button, dragX / scale, dragY / scale);
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}

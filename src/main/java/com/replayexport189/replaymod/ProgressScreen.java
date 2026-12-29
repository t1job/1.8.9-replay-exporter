package com.replayexport189.replaymod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.input.Keyboard;
import org.lwjgl.opengl.Display;
import org.lwjgl.opengl.GL11;

/** What the window shows during an export. The export blocks the game loop, so it draws this screen itself. */
final class ProgressScreen extends GuiScreen {
    /** Thrown out of the export when the user cancels it. */
    static final class Cancelled extends RuntimeException {
        Cancelled() {
            super("The export was cancelled");
        }
    }

    private static final long REDRAW = 200, CONFIRM = 4000;
    private final Minecraft game = Minecraft.getMinecraft();
    private String stage = "", detail = "";
    private double fraction;
    private long stageStart, drawn, asked;
    private boolean cancelled;

    void cancel() {
        cancelled = true;
    }

    void check() {
        if (cancelled) throw new Cancelled();
    }

    /** @param fraction how much of this stage is done, or below 0 if unknown */
    void show(String stage, String detail, double fraction) {
        long now = System.currentTimeMillis();
        boolean fresh = !stage.equals(this.stage);
        if (fresh) stageStart = now;
        this.stage = stage;
        this.detail = detail;
        this.fraction = fraction;
        if (fresh || now - drawn > REDRAW) {
            drawn = now;
            draw();
        }
        check();
    }

    private void draw() {
        game.getFramebuffer().bindFramebuffer(true);
        GlStateManager.clear(GL11.GL_DEPTH_BUFFER_BIT);
        game.entityRenderer.setupOverlayRendering();
        drawScreen(0, 0, 0);
        game.getFramebuffer().unbindFramebuffer();
        game.getFramebuffer().framebufferRender(game.displayWidth, game.displayHeight);
        game.updateDisplay(); // also keeps Windows from calling the game unresponsive
        while (Keyboard.isCreated() && Keyboard.next())
            if (Keyboard.getEventKeyState() && Keyboard.getEventKey() == Keyboard.KEY_ESCAPE) escape();
        if (Display.isCloseRequested()) {
            cancel();
            game.shutdown();
        }
    }

    private void escape() {
        long now = System.currentTimeMillis();
        if (now - asked < CONFIRM) cancel();
        asked = now;
    }

    private String left() {
        double seconds = (System.currentTimeMillis() - stageStart) / 1000.0;
        if (fraction < 0.03 || seconds < 2) return "";
        int s = (int) Math.ceil(seconds / fraction - seconds);
        return s < 60 ? "about " + s + " s left" : "about " + (s + 59) / 60 + " min left";
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        Gui.drawRect(0, 0, width, height, 0xFF202020);
        int y = height / 2 - 30, x = width / 2 - 100;
        drawCenteredString(fontRendererObj, stage, width / 2, y, 0xFFFFFF);
        Gui.drawRect(x - 1, y + 15, x + 201, y + 25, 0xFF808080);
        Gui.drawRect(x, y + 16, x + 200, y + 24, 0xFF000000);
        if (fraction > 0) Gui.drawRect(x, y + 16, x + (int) (200 * Math.min(1, fraction)), y + 24, 0xFF50A050);
        drawCenteredString(fontRendererObj, detail, width / 2, y + 32, 0xC0C0C0);
        drawCenteredString(fontRendererObj, left(), width / 2, y + 44, 0xC0C0C0);
        boolean asking = System.currentTimeMillis() - asked < CONFIRM;
        drawCenteredString(fontRendererObj, asking ? "Press Esc again to cancel the export" : "Esc: cancel",
                width / 2, y + 66, asking ? 0xFFD060 : 0x808080);
    }

    /** Key presses arrive here while the exporter runs game ticks. */
    @Override
    protected void keyTyped(char typedChar, int keyCode) {
        if (keyCode == Keyboard.KEY_ESCAPE) escape();
    }
}

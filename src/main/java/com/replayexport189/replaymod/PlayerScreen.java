package com.replayexport189.replaymod;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiSlot;

import java.io.IOException;
import java.util.List;

/** Picks the player for the first-person camera, or nobody. */
final class PlayerScreen extends GuiScreen {
    private final ExportScreen back;
    private final List<ReplayPlayers.Entry> players;
    private GuiSlot list;

    PlayerScreen(ExportScreen back, List<ReplayPlayers.Entry> players) {
        this.back = back;
        this.players = players;
    }

    @Override
    public void initGui() {
        list = new GuiSlot(mc, width, height, 44, height - 40, 16) {
            @Override
            protected int getSize() {
                return players.size() + 1;
            }

            @Override
            protected void elementClicked(int i, boolean twice, int mouseX, int mouseY) {
                pick(i);
                if (twice) mc.displayGuiScreen(back);
            }

            @Override
            protected boolean isSelected(int i) {
                return i == 0 ? back.player() == null : players.get(i - 1) == back.player();
            }

            @Override
            protected void drawBackground() {
            }

            @Override
            protected void drawSlot(int i, int x, int y, int h, int mouseX, int mouseY) {
                drawCenteredString(fontRendererObj, i == 0 ? "Off" : players.get(i - 1).label(), width / 2, y + 1, 0xFFFFFF);
            }
        };
        buttonList.clear();
        buttonList.add(new GuiButton(0, width / 2 - 75, height - 30, 150, 20, "Done"));
    }

    /** @param i 0 for nobody, then the players in the order shown */
    void pick(int i) {
        back.choose(i == 0 ? null : players.get(i - 1));
    }

    GuiButton button(int id) {
        return buttonList.get(id);
    }

    @Override
    public void handleMouseInput() throws IOException {
        super.handleMouseInput();
        list.handleMouseInput();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        list.drawScreen(mouseX, mouseY, partialTicks);
        drawCenteredString(fontRendererObj, "First-person camera", width / 2, 10, 0xFFFFFF);
        drawCenteredString(fontRendererObj, players.isEmpty() ? "There are no players in this recording" : "Whose view should be exported as a second camera?",
                width / 2, 24, 0xA0A0A0);
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    protected void keyTyped(char c, int key) {
        if (key == org.lwjgl.input.Keyboard.KEY_ESCAPE || key == org.lwjgl.input.Keyboard.KEY_RETURN) mc.displayGuiScreen(back);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        mc.displayGuiScreen(back);
    }
}

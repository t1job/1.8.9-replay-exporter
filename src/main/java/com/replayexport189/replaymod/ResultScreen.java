package com.replayexport189.replaymod;

import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;

import java.io.File;
import java.util.List;

/** Says how an export went and what to do next. */
final class ResultScreen extends GuiScreen {
    private final String title;
    private final int color;
    private final List<String> lines;
    private final File folder;
    private final GuiScreen back;

    /** @param back the dialog, to try again, or null */
    ResultScreen(String title, int color, List<String> lines, File folder, GuiScreen back) {
        this.title = title;
        this.color = color;
        this.lines = lines;
        this.folder = folder;
        this.back = back;
    }

    @Override
    public void initGui() {
        int x = width / 2, y = height - 32;
        buttonList.add(new GuiButton(0, x - 152, y, 148, 20, back == null ? "Open folder" : "Back to the export dialog"));
        buttonList.add(new GuiButton(1, x + 4, y, 148, 20, "Done"));
    }

    GuiButton button(int id) {
        return buttonList.get(id);
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawRect(0, 0, width, height, 0xE0101010); // darker than usual: ReplayMod's own controls are behind it
        drawCenteredString(fontRendererObj, title, width / 2, 14, color);
        int y = 32;
        for (String line : lines) {
            for (String part : fontRendererObj.listFormattedStringToWidth(line.isEmpty() ? " " : line, Math.min(width - 20, 380))) {
                if (y > height - 44) break;
                drawString(fontRendererObj, part, Math.max(10, width / 2 - 190), y, 0xE0E0E0);
                y += line.isEmpty() ? 5 : 10;
            }
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id == 1) mc.displayGuiScreen(null);
        else if (back != null) mc.displayGuiScreen(back);
        else ExportScreen.open(folder);
    }

    @Override
    public boolean doesGuiPauseGame() {
        return false;
    }
}

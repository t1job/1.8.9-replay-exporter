package com.replayexport189.replaymod;

import com.replayexport189.ReplayExportMod;
import com.replayexport189.capture.ParticleCapture;
import com.replayexport189.format.ReplayArchive;
import com.replaymod.core.ReplayMod;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.simplepathing.SPTimeline;
import net.minecraft.client.gui.GuiButton;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.gui.GuiTextField;
import org.lwjgl.Sys;
import org.lwjgl.input.Keyboard;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;

/** Asks for a file name and the options, then exports the current ReplayMod camera path. */
public final class ExportScreen extends GuiScreen {
    static final int EXPORT = 0, CANCEL = 1, SHADING = 2, MOTION = 3, FOLDER = 4, FIRST_PERSON = 5, ARMS = 6, ITEMS = 7, PARTICLES = 8, WORLD = 9;
    private static final int GREY = 0xA0A0A0, RED = 0xFF7070;

    private final ReplayHandler handler;
    private final ExportSettings settings;
    private final File folder;
    private GuiTextField name;
    private GuiTextField radius;
    private String typedName = new SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(new Date());
    private String typedRadius;
    private String message = "";
    /** The existing file that the user has agreed to replace. */
    private String replace;
    private int top;
    private List<ReplayPlayers.Entry> players;
    private ReplayPlayers.Entry player;

    public ExportScreen(ReplayHandler handler) {
        this.handler = handler;
        settings = ExportSettings.load(settingsFile());
        typedRadius = "" + settings.radius;
        File dir = new File(settings.folder);
        if (!settings.firstPerson.isEmpty()) // chosen last time; this may be another recording without that player
            for (ReplayPlayers.Entry e : players()) if (e.id.toString().equals(settings.firstPerson)) player = e;
        folder = dir.isAbsolute() ? dir : new File(net.minecraft.client.Minecraft.getMinecraft().mcDataDir, settings.folder);
    }

    private static File settingsFile() {
        return new File(net.minecraft.client.Minecraft.getMinecraft().mcDataDir, "config/replayexport189.properties");
    }

    /** Also called when the window changes size, so everything typed is kept in fields. */
    @Override
    public void initGui() {
        Keyboard.enableRepeatEvents(true);
        int x = width / 2 - 150;
        top = Math.max(4, height / 2 - 116);
        name = new GuiTextField(0, fontRendererObj, x + 62, top + 32, 236, 16);
        name.setMaxStringLength(110);
        name.setText(typedName);
        name.setFocused(true);
        radius = new GuiTextField(1, fontRendererObj, x + 62, top + 54, 30, 16);
        radius.setMaxStringLength(3);
        radius.setText(typedRadius);
        buttonList.clear();
        buttonList.add(new GuiButton(EXPORT, x, top + 208, 98, 20, "Export"));
        buttonList.add(new GuiButton(CANCEL, x + 202, top + 208, 98, 20, "Cancel"));
        buttonList.add(new GuiButton(SHADING, x, top + 76, 148, 20, ""));
        buttonList.add(new GuiButton(MOTION, x + 152, top + 76, 148, 20, ""));
        buttonList.add(new GuiButton(FOLDER, x + 101, top + 208, 98, 20, "Open folder"));
        buttonList.add(new GuiButton(FIRST_PERSON, x, top + 133, 112, 20, ""));
        buttonList.add(new GuiButton(ARMS, x + 115, top + 133, 58, 20, ""));
        buttonList.add(new GuiButton(ITEMS, x + 176, top + 133, 61, 20, ""));
        buttonList.add(new GuiButton(PARTICLES, x + 176, top + 52, 124, 20, ""));
        buttonList.add(new GuiButton(WORLD, x + 240, top + 133, 60, 20, ""));
        labels();
    }

    GuiButton button(int id) {
        return buttonList.get(id);
    }

    void type(String file, String area) {
        name.setText(typedName = file);
        radius.setText(typedRadius = area);
    }

    String message() {
        return message;
    }

    private void labels() {
        buttonList.get(SHADING).displayString = "Shading: " + (settings.shaded ? "as in Minecraft" : "none");
        buttonList.get(MOTION).displayString = "Motion: " + (settings.smooth ? "60 poses/second" : "20 poses/second");
        buttonList.get(PARTICLES).displayString = "Particles: " + (settings.particles == 0 ? "off" : settings.particles + " blocks");
        buttonList.get(FIRST_PERSON).displayString = player == null ? "First person: off"
                : fontRendererObj.trimStringToWidth("View: " + player.name, 104);
        buttonList.get(ARMS).displayString = "Arms: " + (settings.arms ? "on" : "off");
        buttonList.get(ITEMS).displayString = "Items: " + (settings.items ? "on" : "off");
        buttonList.get(WORLD).displayString = "World: " + (settings.around ? "on" : "off");
        buttonList.get(ARMS).enabled = buttonList.get(ITEMS).enabled = buttonList.get(WORLD).enabled = player != null;
        buttonList.get(EXPORT).displayString = replace == null ? "Export" : "Replace file";
    }

    @Override
    public void onGuiClosed() {
        Keyboard.enableRepeatEvents(false);
    }

    @Override
    public void updateScreen() {
        name.updateCursorCounter();
        radius.updateCursorCounter();
    }

    @Override
    public void drawScreen(int mouseX, int mouseY, float partialTicks) {
        drawRect(0, 0, width, height, 0xE0101010); // darker than usual: ReplayMod's own controls are behind it
        int x = width / 2 - 150;
        drawCenteredString(fontRendererObj, "Export to Blender (.replay)", width / 2, top, 0xFFFFFF);
        drawCenteredString(fontRendererObj, pathInfo(), width / 2, top + 14, GREY);
        drawString(fontRendererObj, "File name", x, top + 36, GREY);
        drawString(fontRendererObj, "World area", x, top + 58, GREY);
        drawString(fontRendererObj, "chunks (0-" + ExportSettings.MAX_RADIUS + ")", x + 98, top + 58, GREY);
        name.drawTextBox();
        radius.drawTextBox();
        drawString(fontRendererObj, settings.shaded ? "The game's own light. Blender needs no lamps."
                : "Plain textures. You light the scene in Blender.", x, top + 100, GREY);
        drawString(fontRendererObj, settings.smooth ? "Smoothest motion, but needs the Blender helper:"
                : "Smaller and faster. Blender fills in between poses.", x, top + 110, GREY);
        drawString(fontRendererObj, settings.smooth ? "without it, Blender shows 20 poses per second."
                : "The Blender helper is still needed for camera and light.", x, top + 120, GREY);
        drawString(fontRendererObj, player == null ? "Can add what one player sees as a second camera."
                : "Adds this player's " + added(settings.arms, settings.items, settings.around) + ".", x, top + 156, GREY);
        drawString(fontRendererObj, "Saves to:", x, top + 168, GREY);
        String path = folder.getAbsoluteFile().toPath().normalize().toString();
        drawString(fontRendererObj, shorten(path, 248), x + 52, top + 168, 0xE0E0E0);
        int y = top + 180;
        for (String line : fontRendererObj.listFormattedStringToWidth(message.isEmpty() ? " " : message, 300)) {
            drawCenteredString(fontRendererObj, line, width / 2, y, RED);
            y += 10;
        }
        super.drawScreen(mouseX, mouseY, partialTicks);
    }

    static String added(boolean arms, boolean items, boolean world) {
        String s = "view" + (arms ? ", arms" : "") + (items ? ", items" : "") + (world ? ", world" : "");
        int last = s.lastIndexOf(", ");
        return last < 0 ? s : s.substring(0, last) + " and" + s.substring(last + 1);
    }

    /** Keeps the end of a long path, which says more than its beginning. */
    private String shorten(String s, int w) {
        return fontRendererObj.getStringWidth(s) <= w ? s
                : "..." + fontRendererObj.trimStringToWidth(s, w - fontRendererObj.getStringWidth("..."), true);
    }

    private String pathInfo() {
        SPTimeline t = ReplayModSimplePathing.instance.getCurrentTimeline();
        String problem = pathProblem(t);
        return problem != null ? problem : "Camera path of " + clock(TimelineExporter.duration(t.getTimeline()))
                + ", starting at " + clock(TimelineExporter.start(t.getTimeline())) + " in the recording";
    }

    static String clock(long ms) {
        return ms / 60000 + ":" + String.format("%02d", ms / 1000 % 60);
    }

    private static String pathProblem(SPTimeline t) {
        int time = t.getTimePath().getKeyframes().size(), position = t.getPositionPath().getKeyframes().size();
        if (time >= 2 && position >= 2) return null;
        return "The camera path needs 2 time and 2 position keyframes (now " + time + " and " + position + ")";
    }

    @Override
    protected void keyTyped(char c, int key) throws IOException {
        if (key == Keyboard.KEY_TAB) {
            name.setFocused(!name.isFocused());
            radius.setFocused(!name.isFocused());
        } else if (key == Keyboard.KEY_RETURN || key == Keyboard.KEY_NUMPADENTER) {
            actionPerformed(buttonList.get(EXPORT));
        } else if (name.textboxKeyTyped(c, key) || radius.textboxKeyTyped(c, key)) {
            typedName = name.getText();
            typedRadius = radius.getText();
            message = "";
            replace = null;
            labels();
        } else {
            super.keyTyped(c, key);
        }
    }

    @Override
    protected void mouseClicked(int x, int y, int button) throws IOException {
        super.mouseClicked(x, y, button);
        name.mouseClicked(x, y, button);
        radius.mouseClicked(x, y, button);
    }

    @Override
    protected void actionPerformed(GuiButton button) {
        if (button.id == SHADING) settings.shaded = !settings.shaded;
        if (button.id == MOTION) settings.smooth = !settings.smooth;
        if (button.id == CANCEL) mc.displayGuiScreen(null);
        if (button.id == FOLDER) open(folder);
        if (button.id == ARMS) settings.arms = !settings.arms;
        if (button.id == ITEMS) settings.items = !settings.items;
        if (button.id == WORLD) settings.around = !settings.around;
        if (button.id == PARTICLES) settings.particles = settings.particles == 0 ? ParticleCapture.NEAR : settings.particles == ParticleCapture.NEAR ? ParticleCapture.WIDE : 0;
        if (button.id == FIRST_PERSON) mc.displayGuiScreen(new PlayerScreen(this, players()));
        if (button.id == EXPORT) export();
        labels();
    }

    private List<ReplayPlayers.Entry> players() {
        return players != null ? players : (players = ReplayPlayers.read(handler.getReplayFile()));
    }

    ReplayPlayers.Entry player() {
        return player;
    }

    void choose(ReplayPlayers.Entry p) {
        player = p;
    }

    static void open(File folder) {
        if (!folder.isDirectory() && !folder.mkdirs()) return;
        Sys.openURL(folder.getAbsoluteFile().toURI().toString().replaceFirst("^file:/(?!/)", "file:///"));
    }

    private void export() {
        final SPTimeline timeline = ReplayModSimplePathing.instance.getCurrentTimeline();
        String file = ExportSettings.cleanName(name.getText());
        Integer area = ExportSettings.radius(radius.getText());
        message = "";
        if (pathProblem(timeline) != null) message = pathProblem(timeline);
        else if (ExportSettings.nameProblem(file) != null) message = ExportSettings.nameProblem(file);
        else if (area == null) message = "The world area must be a number from 0 to " + ExportSettings.MAX_RADIUS;
        if (!message.isEmpty()) return;
        final File out = new File(folder, file + ".replay");
        if (out.exists() && !file.equals(replace)) {
            message = file + ".replay already exists. Press \"Replace file\" to overwrite it, or type another name.";
            replace = file;
            return;
        }
        replace = null;
        settings.radius = area;
        settings.firstPerson = player == null ? "" : player.id.toString();
        try {
            settings.save(settingsFile());
        } catch (IOException e) {
            ReplayExportMod.LOGGER.warn("Could not remember the export settings", e);
        }
        mc.displayGuiScreen(null);
        // Outside the scheduled-task lock, as ReplayMod does for its own renders
        ReplayMod.instance.runLaterWithoutLock(new Runnable() {
            @Override
            public void run() {
                PlaybackState before = new PlaybackState(handler);
                GuiScreen result;
                try {
                    TimelineExporter exporter = new TimelineExporter(handler, timeline.getTimeline(), out, settings.radius, settings.shaded);
                    exporter.steps = settings.smooth ? 3 : 1;
                    exporter.firstPerson = player == null ? null : player.id;
                    exporter.arms = settings.arms;
                    exporter.items = settings.items;
                    exporter.around = settings.around;
                    exporter.particles = settings.particles;
                    result = done(exporter.run());
                } catch (ProgressScreen.Cancelled e) {
                    ReplayExportMod.LOGGER.info("Export cancelled");
                    result = new ResultScreen("Export cancelled", 0xFFD060, Arrays.asList("Nothing was saved."), folder, ExportScreen.this);
                } catch (Throwable e) { // an OutOfMemoryError too: everything it was about is released by now
                    ReplayExportMod.LOGGER.error("Export failed", e);
                    result = new ResultScreen("Export failed", RED, failure(e), folder, ExportScreen.this);
                }
                before.restore();
                mc.displayGuiScreen(result);
            }
        });
    }

    private ResultScreen done(TimelineExporter.Result r) {
        List<String> lines = new ArrayList<String>();
        lines.add(r.file.getName() + " (" + ReplayArchive.megabytes(r.file.length()) + ")");
        lines.add("");
        if (r.warnings.isEmpty()) {
            lines.add("Everything this version supports was exported.");
        } else {
            lines.add(r.warnings.size() + (r.warnings.size() == 1 ? " thing" : " things") + " to check:");
            for (String w : r.warnings.subList(0, Math.min(4, r.warnings.size()))) lines.add("- " + w);
        }
        if (r.leftOut > 0) lines.add(r.leftOut + (r.leftOut == 1 ? " kind" : " kinds") + " of content could not be exported, see the .log.txt file.");
        lines.add("");
        lines.add("Next, in Blender (with the World Export add-on and the helper installed):");
        lines.add("File > Import > Minecraft 1.8.9 Replay, ready to render");
        lines.add("The helper adds the camera and the light" + (settings.smooth ? ", and it is needed to see 60 poses per second." : "."));
        return new ResultScreen(r.warnings.isEmpty() ? "Export finished" : "Export finished, please check", r.warnings.isEmpty() ? 0x80FF80 : 0xFFD060,
                lines, r.file.getParentFile(), null);
    }

    static List<String> failure(Throwable e) {
        List<String> lines = new ArrayList<String>();
        if (e instanceof OutOfMemoryError) {
            lines.add("Minecraft ran out of memory. It may use " + (Runtime.getRuntime().maxMemory() >> 20) + " MB.");
            lines.add("");
            lines.add("Give the game more memory in your launcher (Java argument -Xmx3G), choose a smaller world area, or export a shorter path.");
        } else {
            lines.add(e instanceof IOException && e.getMessage() != null ? e.getMessage() : "Unexpected problem: " + e);
        }
        lines.add("");
        lines.add("No export file was written or changed. Details are in logs/latest.log in the game folder.");
        return lines;
    }
}

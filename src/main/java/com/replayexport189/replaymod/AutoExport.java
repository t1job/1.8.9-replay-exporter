package com.replayexport189.replaymod;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.replayexport189.ReplayExportMod;
import com.replayexport189.capture.FirstPersonCapture;
import com.replayexport189.capture.ParticleReference;
import com.replaymod.core.ReplayMod;
import com.replaymod.core.events.KeyBindingEventCallback;
import com.replaymod.render.hooks.ForceChunkLoadingHook;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplayModReplay;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.simplepathing.ReplayModSimplePathing;
import com.replaymod.replaystudio.util.EntityPositionTracker;
import com.replaymod.simplepathing.SPTimeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.ScreenShotHelper;
import net.minecraftforge.client.event.RenderLivingEvent;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.input.Keyboard;

import java.io.File;
import java.io.FileReader;
import java.util.HashSet;
import java.util.Set;

/**
 * Unattended export for testing, enabled with -Dreplayexport.auto=config.json. Opens a replay, exports, takes in-game
 * reference screenshots and exits (code 0 on success). It drives ReplayMod's normal timeline.
 */
public final class AutoExport {
    private final JsonObject config;
    private final Minecraft mc = Minecraft.getMinecraft();
    private boolean opened;
    private int settle;
    private boolean started;
    private int uiTick;
    private int resumedAt;

    public AutoExport(String path) throws Exception {
        FileReader r = new FileReader(path);
        try {
            config = new JsonParser().parse(r).getAsJsonObject();
        } finally {
            r.close();
        }
    }

    @SubscribeEvent
    public void onTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || started) return;
        try {
            if (!opened) {
                if (!(mc.currentScreen instanceof GuiMainMenu)) return;
                opened = true;
                File replay = new File(config.get("replay").getAsString());
                ReplayModReplay.instance.startReplay(ReplayMod.instance.files.open(replay.toPath()), false, true);
                return;
            }
            final ReplayHandler handler = ReplayModReplay.instance.getReplayHandler();
            if (handler == null || mc.theWorld == null || !(mc.thePlayer instanceof CameraEntity) || ++settle < 20) return;
            if (config.has("ui")) return; // see onRender
            started = true;
            ReplayMod.instance.runLaterWithoutLock(new Runnable() {
                @Override
                public void run() {
                    int code = 1;
                    try {
                        export(handler);
                        code = 0;
                    } catch (Throwable t) {
                        ReplayExportMod.LOGGER.error("Auto export failed", t);
                    }
                    ReplayExportMod.LOGGER.info("Auto export finished with code " + code);
                    FMLCommonHandler.instance().exitJava(code, true);
                }
            });
        } catch (Throwable t) {
            ReplayExportMod.LOGGER.error("Auto export failed", t);
            FMLCommonHandler.instance().exitJava(1, true);
        }
    }

    /** The dialog test counts frames: ReplayMod stops game ticks while paused, and the exporter runs ticks itself. */
    @SubscribeEvent
    public void onRender(TickEvent.RenderTickEvent event) {
        if (event.phase != TickEvent.Phase.END || !config.has("ui") || settle < 20) return;
        try {
            driveUi(ReplayModReplay.instance.getReplayHandler());
        } catch (Throwable t) {
            ReplayExportMod.LOGGER.error("UI test failed", t);
            FMLCommonHandler.instance().exitJava(1, true);
        }
    }

    /**
     * Exercises the real workflow with real clicks: go somewhere in the replay, export key, wrong input, Export button
     * ("ui": "cancel" cancels it halfway, "replace" exports twice), result screen, and playback as it was before.
     */
    private void driveUi(ReplayHandler handler) throws Exception {
        String mode = config.get("ui").getAsString();
        uiTick++;
        if (uiTick == 1) {
            handler.doJump(config.get("uiTime").getAsInt(), false);
            handler.getReplaySender().setReplaySpeed(0);
        } else if (uiTick == 120) {
            handler.spectateCamera();
            handler.getCameraEntity().setCameraPosition(12.5, 40, -7.25);
            handler.getCameraEntity().setCameraRotation(33, 12, 5);
            if (config.has("uiSpectate")) handler.spectateEntity(mc.theWorld.getEntityByID(config.get("uiSpectate").getAsInt()));
            timeline(handler);
            resumedAt = handler.getReplaySender().currentTimeStamp();
            view = mc.getRenderViewEntity().getEntityId();
            openDialog();
        } else if (uiTick == 140) {
            ExportScreen dialog = (ExportScreen) mc.currentScreen;
            shot("ui");
            for (String[] wrong : new String[][]{{"", "2"}, {"a:b", "2"}, {"con", "2"}, {"good", "99"}, {"good", "two"}, {"good", ""}}) {
                dialog.type(wrong[0], wrong[1]);
                click(dialog.button(ExportScreen.EXPORT));
                if (mc.currentScreen != dialog || dialog.message().isEmpty()) throw new IllegalStateException("Accepted " + wrong[0] + ", " + wrong[1]);
                ReplayExportMod.LOGGER.info("UI test: \"" + wrong[0] + "\", \"" + wrong[1] + "\" gives: " + dialog.message());
            }
            click(dialog.button(ExportScreen.MOTION));
        } else if (uiTick == 142 && config.has("pov")) {
            click(((ExportScreen) mc.currentScreen).button(ExportScreen.FIRST_PERSON));
        } else if (uiTick == 144 && config.has("pov")) {
            shot("ui_players");
            PlayerScreen players = (PlayerScreen) mc.currentScreen;
            players.pick(1);
            click(players.button(0));
            ExportScreen dialog = (ExportScreen) mc.currentScreen;
            ReplayExportMod.LOGGER.info("UI test: first in the list is " + dialog.player().label());
        } else if (uiTick == 147 && config.has("pov")) {
            shot("ui_first_person");
            if (config.has("particles")) {
                ExportScreen dialog = (ExportScreen) mc.currentScreen;
                for (int i = 0; i < 6 && !dialog.button(ExportScreen.PARTICLES).displayString.contains(" " + config.get("particles").getAsInt() + " "); i++)
                    click(dialog.button(ExportScreen.PARTICLES));
                ReplayExportMod.LOGGER.info("UI test: " + dialog.button(ExportScreen.PARTICLES).displayString);
            }
            if (config.has("uiWithoutWorld")) click(((ExportScreen) mc.currentScreen).button(ExportScreen.WORLD));
            if (config.has("uiWithoutItems")) click(((ExportScreen) mc.currentScreen).button(ExportScreen.ITEMS));
        } else if (uiTick == 150) {
            shot("ui_20");
            ExportScreen dialog = (ExportScreen) mc.currentScreen;
            click(dialog.button(ExportScreen.MOTION));
            dialog.type(config.get("uiName").getAsString(), "2");
            final boolean cancel = mode.equals("cancel");
            TimelineExporter.testListener = new TimelineExporter.SampleListener() {
                @Override
                public void onSample(int sample, float partial) throws Exception {
                    if (sample == 90) shot("progress");
                    if (sample != 100 && sample != 101 || !cancel) return; // Esc, and Esc again to confirm
                    ReflectionHelper.findMethod(GuiScreen.class, null, new String[]{"keyTyped", "func_73869_a"}, char.class, int.class)
                            .invoke(mc.currentScreen, (char) 27, Keyboard.KEY_ESCAPE);
                    if (sample == 101) Thread.sleep(250); // so that the next redraw is due
                }
            };
            click(dialog.button(ExportScreen.EXPORT));
        } else if (uiTick == 170) { // the export ran between two frames
            shot("result");
            TimelineExporter.testListener = null;
            if (!(mc.currentScreen instanceof ResultScreen)) throw new IllegalStateException("No result screen but " + mc.currentScreen);
            if (mode.equals("cancel") || mode.equals("fail")) { // back to the dialog, everything still typed in
                click(((ResultScreen) mc.currentScreen).button(0));
                if (!(mc.currentScreen instanceof ExportScreen)) throw new IllegalStateException("Not back in the dialog");
                mc.displayGuiScreen(null);
            } else {
                click(((ResultScreen) mc.currentScreen).button(1));
            }
            if (mode.equals("replace")) openDialog();
        } else if (uiTick == 180 && mode.equals("replace")) {
            ExportScreen dialog = (ExportScreen) mc.currentScreen;
            dialog.type(config.get("uiName").getAsString(), "1");
            click(dialog.button(ExportScreen.EXPORT));
            ReplayExportMod.LOGGER.info("UI test: existing file gives: " + dialog.message());
        } else if (uiTick == 185 && mode.equals("replace")) {
            shot("ui_replace");
            click(((ExportScreen) mc.currentScreen).button(ExportScreen.EXPORT));
        } else if (uiTick == 205 && mode.equals("replace")) {
            shot("result2");
            click(((ResultScreen) mc.currentScreen).button(1));
        } else if (uiTick == 210) {
            int now = handler.getReplaySender().currentTimeStamp();
            CameraEntity c = handler.getCameraEntity();
            boolean ok = Math.abs(now - resumedAt) <= 50 && mc.getRenderViewEntity().getEntityId() == view && (config.has("uiSpectate")
                    || Math.abs(c.posX - 12.5) + Math.abs(c.posY - 40) + Math.abs(c.posZ + 7.25) + Math.abs(c.rotationYaw - 33) + Math.abs(c.roll - 5) < 0.01)
                    && handler.getReplaySender().getReplaySpeed() == 0;
            ReplayExportMod.LOGGER.info("UI test: back at the same moment and camera=" + ok + " (" + resumedAt + " and " + now + " ms, camera "
                    + c.posX + " " + c.posY + " " + c.posZ + " " + c.rotationYaw + " " + c.roll + ")");
            shot("after");
            handler.getReplaySender().setReplaySpeed(1);
            resumedAt = ok ? now : Integer.MAX_VALUE;
        } else if (uiTick == 370) {
            int now = handler.getReplaySender().currentTimeStamp();
            boolean ok = now > resumedAt && mc.currentScreen == null;
            ReplayExportMod.LOGGER.info("UI test: playback resumed=" + ok + " from " + resumedAt + " to " + now);
            FMLCommonHandler.instance().exitJava(ok ? 0 : 1, true);
        }
    }

    private int view;

    private void openDialog() {
        KeyBinding.onTick(Keyboard.KEY_G);
        KeyBindingEventCallback.EVENT.invoker().onKeybindingEvent(); // ReplayMod fires this after each real key press
    }

    private void shot(String name) {
        ScreenShotHelper.saveScreenshot(mc.mcDataDir, name + ".png", mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }

    private void click(net.minecraft.client.gui.GuiButton b) throws Exception {
        ReflectionHelper.findMethod(GuiScreen.class, null, new String[]{"mouseClicked", "func_73864_a"}, int.class, int.class, int.class)
                .invoke(mc.currentScreen, b.xPosition + b.width / 2, b.yPosition + b.height / 2, 0);
    }

    private SPTimeline timeline(ReplayHandler handler) throws Exception {
        SPTimeline timeline = ReplayModSimplePathing.instance.getCurrentTimeline();
        if (config.has("path")) {
            // Set up the way ReplayMod's own path editor does it
            timeline = new SPTimeline();
            ReplayModSimplePathing.instance.setCurrentTimeline(timeline);
            boolean spectate = false; // the tracker is only for keyframes that follow an entity
            for (JsonElement e : config.getAsJsonArray("path")) spectate |= e.getAsJsonObject().has("spectate");
            EntityPositionTracker tracker = new EntityPositionTracker(handler.getReplayFile());
            if (spectate) tracker.load(new java.util.function.Consumer<Double>() {
                @Override
                public void accept(Double progress) {
                }
            });
            timeline.setEntityTracker(tracker);
            for (JsonElement e : config.getAsJsonArray("path")) {
                JsonObject k = e.getAsJsonObject();
                long at = k.get("at").getAsLong();
                if (k.has("replayTime")) timeline.addTimeKeyframe(at, k.get("replayTime").getAsInt());
                if (k.has("spectate")) {
                    timeline.addPositionKeyframe(at, 0, 0, 0, 0, 0, 0, k.get("spectate").getAsInt());
                } else if (k.has("x")) {
                    timeline.addPositionKeyframe(at, k.get("x").getAsDouble(), k.get("y").getAsDouble(),
                            k.get("z").getAsDouble(), k.get("yaw").getAsFloat(), k.get("pitch").getAsFloat(),
                            k.get("roll").getAsFloat(), -1);
                }
            }
            for (JsonElement e : config.getAsJsonArray("path")) { // the stretch after this keyframe
                if (e.getAsJsonObject().has("linear")) timeline.setInterpolator(e.getAsJsonObject().get("at").getAsLong(),
                        new com.replaymod.replaystudio.pathing.interpolation.LinearInterpolator());
            }
        }
        return timeline;
    }

    /** @param name a player's name, or "recorder" */
    private static ReplayPlayers.Entry player(ReplayHandler handler, String name) {
        for (ReplayPlayers.Entry e : ReplayPlayers.read(handler.getReplayFile()))
            if (name.equals("recorder") ? e.recorder : e.name.equals(name)) return e;
        throw new IllegalArgumentException("No player " + name);
    }

    private void export(ReplayHandler handler) throws Exception {
        SPTimeline timeline = timeline(handler);
        final File out = new File(config.get("out").getAsString());
        final TimelineExporter exporter = new TimelineExporter(handler, timeline.getTimeline(), out,
                config.get("radius").getAsInt(),
                !config.has("shaded") || config.get("shaded").getAsBoolean());
        if (config.has("rate")) exporter.rate = config.get("rate").getAsInt();
        if (config.has("fov")) Minecraft.getMinecraft().gameSettings.fovSetting = config.get("fov").getAsFloat();
        if (config.has("bob")) Minecraft.getMinecraft().gameSettings.viewBobbing = config.get("bob").getAsBoolean();
        if (config.has("steps")) exporter.steps = config.get("steps").getAsInt();
        if (config.has("pov")) exporter.firstPerson = player(handler, config.get("pov").getAsString()).id;
        exporter.arms = config.has("arms") && config.get("arms").getAsBoolean();
        exporter.items = config.has("items") && config.get("items").getAsBoolean();
        exporter.around = config.has("around") && config.get("around").getAsBoolean();
        if (config.has("particles")) exporter.particles = config.get("particles").getAsInt();
        if (config.has("particleSetting")) mc.gameSettings.particleSetting = config.get("particleSetting").getAsInt();
        final int every = config.has("particleReference") ? config.get("particleReference").getAsInt() : 0;
        final ParticleReference[] game = {null};
        final Set<Integer> shots = new HashSet<Integer>();
        if (config.has("screenshots")) {
            for (JsonElement e : config.getAsJsonArray("screenshots")) shots.add(e.getAsInt());
        }
        mc.gameSettings.hideGUI = true;
        final StringBuilder reference = config.has("handReference") ? new StringBuilder() : null; // the path has to spectate a player
        exporter.listener = new TimelineExporter.SampleListener() {
            @Override
            public void onSample(int sample, float partial) throws Exception {
                if (reference != null) {
                    if (sample == 0) draw(partial, true, 3); // ReplayMod starts the arm's sway anew the first time it draws a player's hand
                    reference.append(sample);
                    for (double[] box : FirstPersonCapture.reference(mc, exporter.entities, partial))
                        for (double v : box) reference.append(' ').append(v);
                    reference.append('\n');
                }
                if (every > 0 && sample % every == 0) {
                    if (game[0] == null) game[0] = new ParticleReference(exporter.effects, new File(out.getPath() + ".particles.gz"));
                    final float p = partial;
                    game[0].sample(sample, partial, exporter.origin, exporter.entities.lightmap, new Runnable() {
                        @Override
                        public void run() {
                            draw(p, false, 1);
                        }
                    }, sample % (every * 5) == 0);
                }
                if (shots.contains(sample)) screenshot(out, sample, partial, reference != null);
            }
        };
        exporter.run();
        if (game[0] != null) {
            game[0].close();
            ReplayExportMod.LOGGER.info("Particle pictures: " + game[0].compared + " compared, " + game[0].covered + " pixels with particles, largest difference "
                    + game[0].worst + " of 255, pixels over 0 1 2 3 4 5 6 7: " + java.util.Arrays.toString(game[0].different));
        }
        if (reference != null) java.nio.file.Files.write(new File(out.getPath() + ".hand.txt").toPath(), reference.toString().getBytes("UTF-8"));
    }

    /** Names over players are switched off in pictures that show the hand. */
    @SubscribeEvent
    public void onName(RenderLivingEvent.Specials.Pre<?> event) {
        event.setCanceled(true);
    }

    private void screenshot(File out, int sample, float partial, boolean hand) {
        draw(partial, hand, 3); // chunk visibility lags one frame behind the camera
        ScreenShotHelper.saveScreenshot(out.getParentFile(), "ingame_" + sample + ".png",
                mc.displayWidth, mc.displayHeight, mc.getFramebuffer());
    }

    private void draw(float partial, boolean hand, int frames) {
        if (hand) {
            mc.gameSettings.hideGUI = false;
            mc.objectMouseOver = null; // no frame around a block
        }
        ForceChunkLoadingHook hook = new ForceChunkLoadingHook(mc.renderGlobal);
        try {
            for (int i = 0; i < frames; i++) {
                mc.getFramebuffer().bindFramebuffer(true);
                mc.entityRenderer.renderWorld(partial, 0);
            }
            mc.getFramebuffer().unbindFramebuffer();
        } finally {
            hook.uninstall();
            mc.gameSettings.hideGUI = true;
        }
    }
}

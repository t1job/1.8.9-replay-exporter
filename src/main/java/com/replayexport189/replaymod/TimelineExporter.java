package com.replayexport189.replaymod;

import com.google.common.collect.Iterables;
import com.replayexport189.ReplayExportMod;
import com.replayexport189.capture.CameraCapture;
import com.replayexport189.capture.EntityCapture;
import com.replayexport189.capture.EntityWriter;
import com.replayexport189.capture.FirstPersonCapture;
import com.replayexport189.capture.FixedRandom;
import com.replayexport189.capture.ParticleCapture;
import com.replayexport189.capture.WorldMesher;
import com.replayexport189.capture.WorldRecorder;
import com.replayexport189.core.Dice;
import com.replayexport189.format.FirstPersonFile;
import com.replayexport189.format.RecordingCheck;
import com.replayexport189.format.ReplayArchive;
import com.replaymod.core.mixin.MinecraftAccessor;
import com.replaymod.pathing.player.AbstractTimelinePlayer;
import com.replaymod.lib.org.apache.commons.lang3.tuple.Triple;
import com.replaymod.pathing.properties.CameraProperties;
import com.replaymod.pathing.properties.TimestampProperty;
import com.replaymod.replay.ReplayHandler;
import com.replaymod.replay.ReplaySender;
import com.replaymod.replay.camera.CameraEntity;
import com.replaymod.replaystudio.pathing.path.Path;
import com.replaymod.replaystudio.pathing.path.Timeline;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import net.minecraft.util.BlockPos;
import net.minecraft.util.Timer;
import net.minecraftforge.fml.common.Loader;
import net.minecraftforge.fml.common.ModContainer;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Queue;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.FutureTask;

/**
 * Plays a ReplayMod timeline at a fixed sample rate and captures every sample. The stepping follows ReplayMod's own
 * VideoRenderer (GPL-3.0), so the game state at each sample is the one a ReplayMod render would show.
 */
public final class TimelineExporter {
    /** Format ticks per second; the add-on maps 20 ticks to one second. */
    public static final int RATE = 20;
    /** Milliseconds per game tick. */
    private static final int TICK = 50;

    public interface SampleListener {
        void onSample(int sample, float partialTicks) throws Exception;
    }

    private final Minecraft mc = Minecraft.getMinecraft();
    private final ReplayHandler handler;
    private final Timeline timeline;
    private final File output;
    private final int radius;
    private final boolean shaded;
    /** Capture steps per sample. The extra ones record the motion between two samples, for 60 poses per second. */
    public int steps = 3;
    /** The player whose view is captured as a second camera, or null. The path's own camera is not affected. */
    public UUID firstPerson;
    /** Also capture that player's own arms and held items, as separate objects. */
    public boolean arms, items;
    /** Export the world around that player too, not only around the path's camera. */
    public boolean around;
    /** Up to how many blocks from the camera particles are captured: {@link ParticleCapture#NEAR}, {@link ParticleCapture#WIDE} or 0 for none. */
    public int particles;
    /** Only during the capture. Tests also look at it. */
    ParticleCapture effects;
    /** Game ticks run since the preroll began, and the replay time where that was. */
    private int run, runStart;
    private FirstPersonCapture eyes;
    /** Only during the capture. Tests also look at it. */
    EntityCapture entities;
    /** Block position that the exported coordinates count from. */
    int[] origin;
    private int step;
    /** Only tests change this: more samples show what the game draws between the exported ones. */
    public int rate = RATE;
    private final FixedRandom random = new FixedRandom();
    /** Replay time in ms: now, and where counting ticks began. */
    private int clock, first;
    /** Game ticks run since then. */
    private int ticks;
    /** Samples that fall between two game ticks. */
    private int between;
    private final ProgressScreen progress = new ProgressScreen();
    private final List<String> notes = new ArrayList<String>();
    public SampleListener listener;
    /** Only the dialog test sets this. */
    static SampleListener testListener;

    /**
     * @param radius chunks to export around the camera path
     * @param shaded bake Minecraft's light, ambient occlusion and face shading into the world's vertex colours
     */
    public TimelineExporter(ReplayHandler handler, Timeline timeline, File output, int radius, boolean shaded) {
        this.handler = handler;
        this.timeline = timeline;
        this.output = output;
        this.radius = radius;
        this.shaded = shaded;
    }

    private final class Player extends AbstractTimelinePlayer {
        Player() {
            super(handler);
        }

        @Override
        public long getTimePassed() {
            return (long) exactTime();
        }
    }

    /** What came out of an export. */
    public static final class Result {
        public final File file;
        /** Things that went wrong or that the user should look at. */
        public final List<String> warnings = new ArrayList<String>();
        /** Kinds of content that were seen but cannot be exported. */
        public int leftOut;

        Result(File file) {
            this.file = file;
        }
    }

    /** @return length of the camera path in ms */
    static long duration(Timeline timeline) {
        long duration = 0;
        for (Path path : timeline.getPaths()) {
            if (path.isActive() && !path.getKeyframes().isEmpty())
                duration = Math.max(duration, Iterables.getLast(path.getKeyframes()).getTime());
        }
        return duration;
    }

    /** @return where in the recording the camera path starts, in ms */
    static int start(Timeline timeline) {
        for (Path path : timeline.getPaths()) {
            if (!path.isActive() || path.getKeyframes().isEmpty()) continue;
            Integer t = path.getKeyframes().iterator().next().getValue(TimestampProperty.PROPERTY).orElse(null);
            if (t != null) return t;
        }
        return 0;
    }

    /** Also writes a log next to the output, as .log.txt. If this fails or is cancelled, no file is written or changed. */
    public Result run() throws Exception {
        long started = System.currentTimeMillis();
        for (Path path : timeline.getPaths()) if (path.isActive()) path.updateAll();
        int total = (int) (duration(timeline) * rate / 1000);
        if (total < 1) throw new IOException("The camera path is empty. Add time and position keyframes first.");
        ReplayArchive.prepare(output, total * 10000L);
        if (handler.isQuickMode()) handler.setQuickMode(false);

        GuiScreen previous = mc.currentScreen;
        mc.displayGuiScreen(progress);
        try {
            checkRecording(total);
        } catch (IOException e) {
            mc.displayGuiScreen(previous);
            throw e;
        }
        if (firstPerson != null) eyes = new FirstPersonCapture(firstPerson, arms, items, 20.0 / (RATE * steps));
        effects = null;
        if (particles > 0 && Dice.ready()) effects = new ParticleCapture(particles, eyes);
        else if (particles > 0) notes.add("Particles were not exported: the part of this mod that Forge loads at the start is missing, or another mod has replaced the game's particle code.");
        Player player = new Player();
        player.start(timeline);
        WorldRecorder world = null;
        entities = null;
        try {
            Timer timer = ((MinecraftAccessor) mc).getTimer();
            preroll(timer);
            int begin = clock;
            CameraCapture camera = new CameraCapture();
            WorldClient level = null;
            origin = null;
            for (step = 0; step <= (total - 1) * steps; step++) {
                int sample = step / steps;
                boolean between = step % steps != 0;
                step(timer);
                float partial = timer.renderPartialTicks;
                if (world == null) {
                    level = mc.theWorld;
                    Entity view = mc.getRenderViewEntity();
                    int cx = floorChunk(view.posX), cz = floorChunk(view.posZ);
                    world = new WorldRecorder(level, radius, shaded, partial);
                    camera.sky(level, view, partial);
                    entities = new EntityCapture(mc, partial, steps);
                    entities.pickups = effects != null;
                    origin = new int[]{cx << 4, 0, cz << 4};
                } else if (mc.theWorld != level) {
                    throw new IOException("The recording changes to another world " + sample / (double) rate + " s into the camera path "
                            + "(at " + ExportScreen.clock(clock) + " in the recording). Make one camera path for each world and export them separately.");
                }
                double[] at = camera.sample(mc, origin, step, steps, partial);
                BlockPos cell = eyes == null ? null : eyes.sample(mc, origin, partial);
                if (!between) {
                    world.sample(sample, mc.getRenderViewEntity(), at[0] + origin[0], at[1] + origin[1], at[2] + origin[2], around ? cell : null, partial);
                    Integer n = world.firstPersonCells.get(cell);
                    if (cell != null) world.firstPersonCells.put(cell, n == null ? 1 : n + 1);
                }
                entities.sample(mc, origin, step, partial, eyes == null ? null : eyes.player(mc));
                if (eyes != null) eyes.hand(mc, entities, world, step, partial);
                if (effects != null) effects.sample(origin, step, partial, entities.lightmap);
                if (testListener != null && !between) testListener.onSample(sample, partial);
                if (listener != null && !between) listener.onSample(sample, partial);
                progress.show("Step 2 of 3: Capturing the replay", ExportScreen.clock(sample * 1000L / rate) + " of "
                        + ExportScreen.clock(total * 1000L / rate), sample / (double) total);
            }
            return write(camera, entities, world, origin, total, started, begin);
        } finally {
            if (effects != null) effects.stop();
            if (world != null) world.stop();
            if (entities != null) entities.stop();
            if (!player.getFuture().isDone()) player.getFuture().cancel(false);
            player.onTick(); // restores the game timer, see VideoRenderer.finish
            mc.displayGuiScreen(previous);
        }
    }

    private static int floorChunk(double v) {
        return (int) Math.floor(v) >> 4;
    }

    /**
     * Plays the recording from its first tick up to the start. Walk cycles, capes and other movement build up over time,
     * so this gives every export the state a player who watched from the beginning would see, whatever was open before.
     */
    private void preroll(Timer timer) throws Exception {
        Integer start = timeline.getValue(TimestampProperty.PROPERTY, 0).orElse(null);
        if (start == null) return;
        timer.elapsedPartialTicks = timer.renderPartialTicks = 0;
        timer.timerSpeed = 1;
        ReplaySender sender = handler.getReplaySender();
        runStart = start % TICK;
        run = 0;
        if (sender.currentTimeStamp() <= 0) sender.sendPacketsTill(1);
        sender.sendPacketsTill(0); // going back makes ReplayMod reload the recording
        if (effects != null) {
            effects.start();
            effects.tick(run, runStart);
        }
        for (int t = start % TICK; t <= start; t += TICK) {
            if (effects != null) effects.lead = start - t <= ParticleCapture.LEAD * TICK;
            sender.sendPacketsTill(t);
            settle();
            tick();
            progress.show("Step 1 of 3: Going to the start of the camera path", ExportScreen.clock(t) + " of " + ExportScreen.clock(start), t / (double) Math.max(1, start));
        }
        clock = first = start;
        ticks = 0;
    }

    /** Finishes what the packets have scheduled. */
    private void settle() throws Exception {
        Queue<FutureTask<?>> tasks = ((MinecraftAccessor) mc).getScheduledTasks();
        synchronized (tasks) {
            while (!tasks.isEmpty()) tasks.poll().run();
        }
        mc.currentScreen = progress;
        if (mc.theWorld != null) random.newEntities(mc.theWorld);
    }

    private void step(Timer timer) throws Exception {
        // A path faster than real time runs several ticks per step. Each gets only the packets that came before it.
        Integer target = timeline.getValue(TimestampProperty.PROPERTY, (long) exactTime()).orElse(null);
        while (target != null && first + (ticks + 1) * TICK < target) {
            ticks++;
            handler.getReplaySender().sendPacketsTill(first + ticks * TICK);
            settle();
            tick();
        }
        timer.updateTimer(); // ReplayTimer: applies the timeline and sends the replay's packets
        // It adds up rounded fractions of a tick, which can move a tick to the next sample. Count from the start instead.
        int now = handler.getReplaySender().currentTimeStamp();
        if (now < clock) { // the path runs backwards; ReplayMod has reloaded the recording
            first = now;
            ticks = 0;
        }
        clock = now;
        int due = (now - first) / TICK;
        timer.elapsedTicks = due - ticks;
        ticks = due;
        double rest = exactTime() - (long) exactTime(); // ReplayMod counts whole milliseconds, 1/60 s is not one
        timer.renderPartialTicks = timer.elapsedPartialTicks = (float) (((now - first) % TICK + rest * speed()) / TICK);
        if (step % steps == 0 && timer.renderPartialTicks != 0) between++;
        if (rest > 0) exactCamera(rest);
        settle();
        for (int i = timer.elapsedTicks; i > 0; i--) tick();
    }

    private void tick() throws Exception {
        if (eyes != null) eyes.tick(mc);
        mc.runTick();
        run++;
        if (effects != null) effects.tick(run, runStart + run * TICK);
    }

    private double exactTime() {
        return step * 1000.0 / (rate * steps);
    }

    /** Replay milliseconds per millisecond of the camera path, now. */
    private double speed() {
        long t = (long) exactTime();
        Integer a = timeline.getValue(TimestampProperty.PROPERTY, t).orElse(null);
        Integer b = timeline.getValue(TimestampProperty.PROPERTY, t + 100).orElse(null);
        if (b == null && t >= 100) {
            b = a;
            a = timeline.getValue(TimestampProperty.PROPERTY, t - 100).orElse(null);
        }
        return a == null || b == null ? 0 : Math.max(0, Math.min(1, (b - a) / 100.0));
    }

    /** Moves the free camera on by a fraction of a millisecond, along its path. */
    private void exactCamera(double rest) {
        if (!(mc.getRenderViewEntity() instanceof CameraEntity)) return;
        CameraEntity camera = (CameraEntity) mc.getRenderViewEntity();
        long t = (long) exactTime();
        Triple<Double, Double, Double> p = timeline.getValue(CameraProperties.POSITION, t).orElse(null),
                q = timeline.getValue(CameraProperties.POSITION, t + 1).orElse(null);
        if (p != null && q != null) camera.setCameraPosition(mix(p.getLeft(), q.getLeft(), rest),
                mix(p.getMiddle(), q.getMiddle(), rest), mix(p.getRight(), q.getRight(), rest));
        Triple<Float, Float, Float> r = timeline.getValue(CameraProperties.ROTATION, t).orElse(null),
                s = timeline.getValue(CameraProperties.ROTATION, t + 1).orElse(null);
        if (r != null && s != null) camera.setCameraRotation((float) mix(r.getLeft(), s.getLeft(), rest),
                (float) mix(r.getMiddle(), s.getMiddle(), rest), (float) mix(r.getRight(), s.getRight(), rest));
    }

    private static double mix(double a, double b, double f) {
        return a + (b - a) * f;
    }

    /** ReplayMod plays damaged recordings without complaint, but the result must not pass as a good export. */
    private void checkRecording(int total) throws IOException {
        progress.show("Checking the recording", "", -1);
        com.replaymod.replaystudio.lib.guava.base.Optional<InputStream> packets = handler.getReplayFile().get("recording.tmcpr"),
                stored = handler.getReplayFile().get("recording.tmcpr.crc32");
        if (!packets.isPresent()) throw new IOException("The recording contains no packets");
        RecordingCheck check = RecordingCheck.read(packets.get());
        int end = 0;
        for (int i = 0; i < total; i++) end = Math.max(end, timeline.getValue(TimestampProperty.PROPERTY, i * 1000L / rate).orElse(0));
        String until = ExportScreen.clock(check.last);
        if (end >= check.last) throw new IOException("The camera path runs to " + ExportScreen.clock(end) + " in the recording, but the recording "
                + (check.damaged ? "is damaged and can only be read up to " : "ends at ") + until + ". Move the last time keyframe before that.");
        if (check.damaged) {
            notes.add("The recording is damaged after " + until + ". This camera path ends before that.");
        } else if (stored.isPresent()) {
            BufferedReader in = new BufferedReader(new InputStreamReader(stored.get(), "UTF-8"));
            try {
                String line = in.readLine();
                if (line != null && !line.trim().equals("" + check.checksum))
                    notes.add("The recording does not match its own checksum, so it may be damaged. Compare the result with the replay.");
            } finally {
                in.close();
            }
        }
    }

    private Result write(CameraCapture camera, EntityCapture entities, WorldRecorder world, int[] origin,
                               int total, long started, int begin) throws Exception {
        Map<String, String> mods = new TreeMap<String, String>();
        for (ModContainer m : Loader.instance().getActiveModList()) mods.put(m.getModId(), m.getDisplayVersion());
        ReplayArchive archive = new ReplayArchive(origin, mods);
        archive.progress = progress();
        archive.putEntity("Camera", camera.entity);
        archive.putJson("camera_info.json", camera.info(RATE, steps, shaded));
        EntityWriter rigs = new EntityWriter(entities, world);
        rigs.write(archive);
        if (effects != null) effects.finish(world);
        WorldMesher mesher = new WorldMesher(world);
        mesher.write(archive, origin);
        if (eyes != null) firstPerson(archive, rigs, mesher, total);
        String hand = eyes == null || eyes.poses() == 0 ? null : eyes.writeHand(archive, entities, world, RATE, steps);
        String dust = effects == null ? null : effects.write(archive, RATE, steps, (total - 1) * steps + 1, notes);
        if (effects != null) entities.unsupported.addAll(effects.unsupported);
        Result r = new Result(archive.save(output));
        if (!r.file.equals(output)) r.warnings.add(output.getName() + " is in use by another program, so this export was saved as " + r.file.getName() + ".");
        for (String f : mesher.failures()) r.warnings.add("A block could not be exported: " + f);
        r.warnings.addAll(entities.warnings);
        r.warnings.addAll(notes);
        List<String> out = new ArrayList<String>(entities.unsupported);
        for (Map.Entry<String, Integer> e : mesher.skipped.entrySet()) out.add(e.getValue() + " x " + e.getKey());
        r.leftOut = out.size();

        List<String> log = new ArrayList<String>();
        log.add("Exported " + r.file.getName() + " (format " + ReplayArchive.VERSION + ") in "
                + (System.currentTimeMillis() - started) / 1000.0 + " s, " + ReplayArchive.megabytes(r.file.length()));
        log.add("Replay Export 1.8.9 version " + mods.get(ReplayExportMod.MODID) + ", ReplayMod " + mods.get("replaymod"));
        section(log, "PLEASE CHECK", r.warnings, "Nothing went wrong.");
        section(log, "LEFT OUT: found in this recording, but cannot be exported", out, "Nothing.");
        section(log, "NEVER EXPORTED by this version", Arrays.asList("name tags and the health number under them",
                hand != null ? "water, fire and pumpkins over the whole first-person view" : "the first-person arm and held item of a spectated player", (effects == null ? "particles, " : "") + "block-breaking cracks, sky, clouds, fog",
                "lightning's flash on the world, changes in the time of day, sounds"), "");
        List<String> details = new ArrayList<String>(Arrays.asList(
                total + " samples at " + RATE + " per second, " + archive.betweenPoses + " part poses between them"
                        + (steps > 1 ? " (shown only with the Blender helper)" : ""),
                "recording from " + begin + " to " + clock + " ms; " + between + " samples lie between two game ticks",
                "world: " + mesher.regions + " meshes, " + mesher.quads + " faces, light " + (shaded ? "as in Minecraft" : "none"),
                "area: " + mesher.missing + " of " + mesher.chunks + " chunks near the camera" + (around && eyes != null ? " and the first-person player" : "") + " are not in the recording",
                mesher.specialBlocks + " special blocks, " + mesher.animatedTextures() + " animated textures",
                world.changes + " block changes in " + mesher.timedMeshes + " timed meshes, " + mesher.lightMeshes + " meshes for changing light",
                mesher.sealedBlocks + " blocks skipped because other blocks hide them completely, " + mesher.barriers + " because they are barriers",
                "entities: " + rigs.counts + " with " + rigs.parts + " parts, captured in " + entities.nanos / 1000000 + " ms"));
        if (eyes != null && eyes.poses() > 0) details.add("first-person camera: " + eyes.name() + ", " + eyes.poses() + " poses, captured in "
                + eyes.nanos / 1000000 + " ms");
        if (hand != null) details.add(hand);
        if (effects != null) details.add(dust == null ? "particles: none within " + particles + " blocks" : dust);
        section(log, "DETAILS", details, "");
        for (String line : log) if (!line.isEmpty()) ReplayExportMod.LOGGER.info(line);
        try {
            StringBuilder text = new StringBuilder();
            for (String line : log) text.append(line).append(System.lineSeparator()); // for Notepad
            Files.write(new File(r.file.getPath() + ".log.txt").toPath(), text.toString().getBytes("UTF-8"));
        } catch (IOException e) { // the export itself is safe
            r.warnings.add("The log file could not be written: " + e.getMessage());
        }
        return r;
    }

    /** The second camera goes into files of its own. Its limits are told instead of hidden. */
    private void firstPerson(ReplayArchive archive, EntityWriter rigs, WorldMesher mesher, int total) {
        if (eyes.poses() == 0) {
            notes.add("The chosen first-person player is never there during this camera path, so there is no first-person camera.");
            return;
        }
        archive.putExtra("firstPerson", 1);
        com.google.gson.JsonObject info = eyes.info(RATE, steps, rigs.names(firstPerson));
        rigs.firstPerson(info);
        archive.putJson(FirstPersonFile.JSON, info);
        archive.putFile(FirstPersonFile.DATA, eyes.data());
        String who = "First-person camera: ";
        double away = eyes.missing() / (double) steps;
        if (away >= 1) notes.add(who + eyes.name() + " is not there for " + seconds(away) + ". The camera waits where it was.");
        if (mesher.firstPersonOutside > 0) notes.add(who + "it is outside the exported world for " + seconds(mesher.firstPersonOutside)
                + ", where it sees no blocks. Switch \"World\" on in the export window, or choose a larger world area.");
        if (mesher.firstPersonUnrecorded > 0) notes.add(who + "for " + seconds(mesher.firstPersonUnrecorded)
                + " it is where the recording has no blocks at all, so it sees none.");
        if (mesher.firstPersonClosed > 0) notes.add(who + "for " + seconds(mesher.firstPersonClosed)
                + " it is in a closed room that the other camera cannot see into. The walls of that room are missing. \"World\" in the export window adds them.");
        int[] over = eyes.overlays();
        String[] what = {"under water", "on fire", "inside a block"};
        for (int i = 0; i < 3; i++) if (over[i] > 0) notes.add(who + eyes.name() + " is " + what[i] + " for " + seconds(over[i] / (double) steps)
                + ". What the game lays over the whole view then is not exported.");
    }

    private String seconds(double samples) {
        return String.format(java.util.Locale.ROOT, "%.1f s", samples / rate);
    }

    private static void section(List<String> log, String title, List<String> lines, String none) {
        log.add("");
        log.add(title);
        if (lines.isEmpty()) log.add("- " + none);
        for (String line : lines) log.add("- " + line);
    }

    private ReplayArchive.Progress progress() {
        return new ReplayArchive.Progress() {
            @Override
            public void at(String stage, double fraction) {
                progress.show("Step 3 of 3: " + stage, output.getName(), fraction);
            }
        };
    }
}

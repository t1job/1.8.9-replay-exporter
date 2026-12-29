package com.replayexport189.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.replayexport189.format.FirstPersonFile;
import com.replayexport189.format.Quat;
import com.replayexport189.format.ReplayArchive;
import com.replaymod.replay.camera.CameraEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BlockPos;
import net.minecraft.util.Vec3;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Captures what one player sees, beside the normal camera. For a moment the game is told to look through that player, as
 * ReplayMod does when spectating, and its own camera setup runs. Everything is put back before anything else can notice.
 */
public final class FirstPersonCapture {
    private static final Field VIEW = ReflectionHelper.findField(Minecraft.class, "renderViewEntity", "field_175622_Z");
    private static final Field ZOOM = ReflectionHelper.findField(EntityRenderer.class, "fovModifierHand", "field_78507_R");
    private static final Field LAST_ZOOM = ReflectionHelper.findField(EntityRenderer.class, "fovModifierHandPrev", "field_78506_S");
    private static final Field EYES = ReflectionHelper.findField(ActiveRenderInfo.class, "position", "field_178811_e");
    private static final Method HAND_FOV = ReflectionHelper.findMethod(EntityRenderer.class, null,
            new String[]{"getFOVModifier", "func_78481_a"}, float.class, boolean.class);
    private static final Method UPDATE_ZOOM = ReflectionHelper.findMethod(EntityRenderer.class, null,
            new String[]{"updateFovModifierHand", "func_78477_e"});

    private final UUID player;
    /** The game changes the field of view (sprinting, speed, bow) gradually, so this view needs a state of its own. */
    private float zoom = 1, lastZoom = 1;
    private boolean there;
    /** Where the last frame was drawn from, relative to the player's feet. The game looks for water there. */
    private Vec3 eyes;
    private String name;
    private final FirstPersonFile file = new FirstPersonFile();
    public long nanos;

    /** Null unless arms or held items are wanted. */
    private final HandCapture hand;
    private float handFov;

    /** @param ticksPerStep game ticks between two steps of the exported scene */
    public FirstPersonCapture(UUID player, boolean arms, boolean items, double ticksPerStep) {
        this.player = player;
        hand = arms || items ? new HandCapture(arms, items, ticksPerStep) : null;
    }

    private interface Look {
        void run() throws Exception;
    }

    /** Same choice as in EntityCapture, so the view always belongs to the body that is hidden from it. */
    private EntityPlayer find(Minecraft mc) {
        if (mc.theWorld != null) for (Entity e : mc.theWorld.loadedEntityList)
            if (e instanceof EntityPlayer && !(e instanceof CameraEntity) && !e.isDead && e.getUniqueID().equals(player)) return (EntityPlayer) e;
        return null;
    }

    /** @return the player at this moment, or null */
    public EntityPlayer player(Minecraft mc) {
        return find(mc);
    }

    private void lookThrough(Minecraft mc, EntityPlayer p, Look look) throws Exception {
        long started = System.nanoTime();
        Object view = VIEW.get(mc); // not setRenderViewEntity, which also reloads the spectator shaders
        float a = ZOOM.getFloat(mc.entityRenderer), b = LAST_ZOOM.getFloat(mc.entityRenderer);
        int perspective = mc.gameSettings.thirdPersonView;
        try {
            VIEW.set(mc, p);
            ZOOM.setFloat(mc.entityRenderer, zoom);
            LAST_ZOOM.setFloat(mc.entityRenderer, lastZoom);
            mc.gameSettings.thirdPersonView = 0;
            look.run();
            zoom = ZOOM.getFloat(mc.entityRenderer);
            lastZoom = LAST_ZOOM.getFloat(mc.entityRenderer);
        } finally {
            VIEW.set(mc, view);
            ZOOM.setFloat(mc.entityRenderer, a);
            LAST_ZOOM.setFloat(mc.entityRenderer, b);
            mc.gameSettings.thirdPersonView = perspective;
        }
        nanos += System.nanoTime() - started;
    }

    /**
     * Call right before every game tick, also on the way to the start: the game updates its zoom first in a tick.
     * Somebody who just appeared has been running or not for a while, so their zoom does not start from nothing.
     */
    public void tick(final Minecraft mc) throws Exception {
        final EntityPlayer p = find(mc);
        final boolean appeared = !there;
        final int updates = there ? 1 : 32; // it closes half of the gap each time
        there = p != null;
        if (p != null) lookThrough(mc, p, new Look() {
            @Override
            public void run() throws Exception {
                for (int i = 0; i < updates; i++) UPDATE_ZOOM.invoke(mc.entityRenderer);
                if (hand != null) hand.tick(mc, p, appeared);
            }
        });
    }

    /** @return the block the camera is in, or null while the player is not there */
    public BlockPos sample(final Minecraft mc, final int[] origin, final float partial) throws Exception {
        EntityPlayer p = find(mc);
        if (p == null) {
            file.add(null);
            eyes = null;
            return null;
        }
        name = p.getName();
        final double[][] pose = new double[1][];
        final double[] feet = {p.prevPosX + (p.posX - p.prevPosX) * partial - origin[0], p.prevPosY + (p.posY - p.prevPosY) * partial - origin[1],
                p.prevPosZ + (p.posZ - p.prevPosZ) * partial - origin[2]};
        lookThrough(mc, p, new Look() {
            @Override
            public void run() throws Exception {
                Object before = EYES.get(null);
                try {
                    if (eyes == null) eyes = eyes(CameraCapture.pose(mc, origin, partial), feet);
                    EYES.set(null, eyes);
                    pose[0] = CameraCapture.pose(mc, origin, partial);
                    if (hand != null) handFov = (Float) HAND_FOV.invoke(mc.entityRenderer, partial, false);
                } finally {
                    EYES.set(null, before);
                }
            }
        });
        eyes = eyes(pose[0], feet);
        file.add(pose[0]);
        return new BlockPos(pose[0][0] + origin[0], pose[0][1] + origin[1], pose[0][2] + origin[2]);
    }

    /** Call after {@link #sample} and after the entities, whose capture waits for skins to load. */
    public void hand(final Minecraft mc, final EntityCapture entities, final WorldRecorder world, final int step, final float partial) throws Exception {
        if (hand == null) return;
        final EntityPlayer p = find(mc);
        if (p == null) hand.nothing();
        else lookThrough(mc, p, new Look() {
            @Override
            public void run() throws Exception {
                hand.sample(mc, p, entities, world.textures, step, partial, handFov);
            }
        });
    }

    /** Writes the arms and items, if there are any. @return a line for the log, or null */
    public String writeHand(ReplayArchive archive, EntityCapture entities, WorldRecorder world, int samplesPerSecond, int steps) throws Exception {
        if (hand == null) return null;
        if (hand.empty()) return "first-person hand: never visible";
        hand.write(archive, entities.recorder, world.textures, samplesPerSecond, steps, entities.warnings);
        entities.unsupported.addAll(hand.unsupported);
        return "first-person hand: " + hand.objects() + " objects, captured in " + hand.nanos / 1000000 + " ms";
    }

    /** @return steps in which the game would have shown water, fire or the inside of a block over the whole view */
    public int[] overlays() {
        return hand == null ? new int[3] : new int[]{hand.underWater, hand.burning, hand.insideBlock};
    }

    /**
     * For tests: what the unchanged game draws as the hand while ReplayMod itself spectates a player. Needs a camera path that
     * looks through that player. @return per object its number of quads and the corners of the box around it, seen from the eye
     */
    public static List<double[]> reference(Minecraft mc, EntityCapture entities, float partial) throws Exception {
        DrawRecorder recorder = entities.recorder;
        List<double[]> out = new ArrayList<double[]>();
        ((CameraEntity) mc.thePlayer).setCameraPosRot(mc.getRenderViewEntity()); // what ReplayMod does before every frame
        ReflectionHelper.findMethod(CameraEntity.class, null, new String[]{"syncInventory"}).invoke(mc.thePlayer);
        boolean hideGui = mc.gameSettings.hideGUI;
        mc.gameSettings.hideGUI = false;
        GlState.pushAll();
        GL11.glEnable(GL30.GL_RASTERIZER_DISCARD);
        recorder.begin();
        try {
            ReflectionHelper.findMethod(EntityRenderer.class, null, new String[]{"renderHand", "func_78476_b"}, float.class, int.class)
                    .invoke(mc.entityRenderer, partial, 2);
        } finally {
            recorder.end();
            GL11.glDisable(GL30.GL_RASTERIZER_DISCARD);
            GlState.popAll();
            mc.gameSettings.hideGUI = hideGui;
        }
        for (Draw d : recorder.draws) {
            EntityCapture.Piece shape = new EntityCapture.Piece();
            shape.first = d;
            double[] box = {0, 1e9, 1e9, 1e9, -1e9, -1e9, -1e9};
            for (float[][] q : EntityWriter.quads(shape, new double[3])) {
                box[0]++;
                for (int i = 0; i < 4; i++) {
                    double[] v = Affine.apply(d.matrix, q[0][i * 3], q[0][i * 3 + 1], q[0][i * 3 + 2]);
                    for (int k = 0; k < 3; k++) {
                        box[1 + k] = Math.min(box[1 + k], v[k]);
                        box[4 + k] = Math.max(box[4 + k], v[k]);
                    }
                }
            }
            out.add(box);
        }
        return out;
    }

    /** As ActiveRenderInfo.updateRenderInfo does after drawing: the middle of the near plane, 0.05 blocks in front of the camera. */
    private static Vec3 eyes(double[] pose, double[] feet) {
        double[] front = Quat.rotate(new double[]{pose[3], pose[4], pose[5], pose[6]}, 0, -1, 0); // the stored camera looks along -y
        return new Vec3(pose[0] - feet[0] + 0.05 * front[0], pose[1] - feet[1] + 0.05 * front[1], pose[2] - feet[2] + 0.05 * front[2]);
    }

    /** Name of the player, or null if they were never there. */
    public String name() {
        return name;
    }

    public int poses() {
        return file.count - file.missing;
    }

    /** Steps in which the player was not there. */
    public int missing() {
        return file.missing;
    }

    public byte[] data() {
        return file.bytes();
    }

    /** @param objects the exported entities that show this player, which the player does not see */
    public JsonObject info(int samplesPerSecond, int steps, Iterable<String> objects) {
        JsonObject o = new JsonObject();
        o.addProperty("player", name);
        o.addProperty("samplesPerSecond", samplesPerSecond);
        o.addProperty("betweenSteps", steps);
        o.addProperty("poses", file.count);
        JsonArray a = new JsonArray();
        for (String s : objects) a.add(new JsonPrimitive(s));
        o.add("hide", a);
        return o;
    }
}

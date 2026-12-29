package com.replayexport189.capture;

import com.google.gson.JsonArray;
import com.google.gson.JsonNull;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import com.replayexport189.format.CapturedEntity;
import com.replayexport189.format.Quat;
import com.replaymod.replay.camera.CameraEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.Vec3;
import net.minecraft.world.World;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.opengl.GL11;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Captures the pose Minecraft itself would render from, by running its camera setup and reading the matrices back.
 * That includes eye height, roll, spectated players and field-of-view effects.
 */
public final class CameraCapture {
    /**
     * The add-on converts rotations as C*q*C^-1, but a Blender camera needs C*q (C = +90 degrees about X).
     * Storing q*C makes the imported Empty's axes equal those of a Blender camera.
     */
    private static final double[] BLENDER_CAMERA = Quat.axis(Math.PI / 2, 1, 0, 0);

    private static final Method SETUP = ReflectionHelper.findMethod(EntityRenderer.class, null,
            new String[]{"setupCameraTransform", "func_78479_a"}, float.class, int.class);

    public final CapturedEntity entity = new CapturedEntity();
    private double[] sky = {0, 0, 0};
    private float celestialAngle;
    private final List<Double> fov = new ArrayList<Double>();
    /** Name of the player whose eyes the camera looks through, or null, per sample. */
    private final List<String> spectating = new ArrayList<String>();

    /** @return camera position relative to origin */
    public double[] sample(Minecraft mc, int[] origin, int step, int steps, float partial) throws ReflectiveOperationException {
        double[] p = pose(mc, origin, partial);
        Entity e = mc.getRenderViewEntity();
        if (step % steps == 0) spectating.add(e instanceof EntityPlayer && !(e instanceof CameraEntity) ? e.getName() : null);
        entity.step(CapturedEntity.ROOT, step, steps, p[0], p[1], p[2], p[3], p[4], p[5], p[6]);
        if (step % steps == 0) fov.add(p[7]);
        return new double[]{p[0], p[1], p[2]};
    }

    /** @return where the game would draw from now: x y z relative to origin, rotation w x y z, vertical field of view in degrees */
    static double[] pose(Minecraft mc, int[] origin, float partial) throws ReflectiveOperationException {
        double[][] view;
        double[][] projection;
        GlState.pushAll();
        try {
            SETUP.invoke(mc.entityRenderer, partial, 2);
            view = GlState.matrix(GL11.GL_MODELVIEW_MATRIX);
            projection = GlState.matrix(GL11.GL_PROJECTION_MATRIX);
        } finally {
            GlState.popAll();
        }
        Entity e = mc.getRenderViewEntity();
        double[] base = {
                e.lastTickPosX + (e.posX - e.lastTickPosX) * partial - origin[0],
                e.lastTickPosY + (e.posY - e.lastTickPosY) * partial - origin[1],
                e.lastTickPosZ + (e.posZ - e.lastTickPosZ) * partial - origin[2]};
        // view = R*p + t is a rigid transform, so camera position = -R^T*t and orientation = R^T.
        double[][] inverse = new double[3][3];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) inverse[r][c] = view[c][r];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 3; c++) base[r] -= inverse[r][c] * view[c][3];
        double[] q = Quat.mul(Quat.fromMatrix(inverse), BLENDER_CAMERA);
        return new double[]{base[0], base[1], base[2], q[0], q[1], q[2], q[3], Math.toDegrees(2 * Math.atan(1 / projection[1][1]))};
    }

    /** Remembers the sky colour at the start, for the helper script's background. */
    public void sky(World world, Entity view, float partial) {
        Vec3 v = world.getSkyColor(view, partial);
        sky = new double[]{v.xCoord, v.yCoord, v.zCoord};
        celestialAngle = world.getCelestialAngle(partial);
    }

    /** Extra file for data the format has no field for. The add-on ignores it; the helper script reads it. */
    public JsonObject info(int samplesPerSecond, int steps, boolean shaded) {
        JsonObject o = new JsonObject();
        o.addProperty("minecraftShading", shaded);
        JsonArray c = new JsonArray();
        for (double d : sky) c.add(new JsonPrimitive(Math.round(d * 1e4) / 1e4));
        o.add("skyColor", c);
        o.addProperty("celestialAngle", celestialAngle);
        o.addProperty("samplesPerSecond", samplesPerSecond);
        o.addProperty("betweenSteps", steps);
        JsonArray a = new JsonArray();
        for (double d : fov) a.add(new JsonPrimitive(Math.round(d * 1e4) / 1e4));
        o.add("verticalFovDegrees", a);
        // The game does not draw the spectated player; the helper script hides it for the same samples
        JsonArray s = new JsonArray();
        for (String n : spectating) s.add(n == null ? JsonNull.INSTANCE : new JsonPrimitive(n));
        o.add("spectating", s);
        return o;
    }
}

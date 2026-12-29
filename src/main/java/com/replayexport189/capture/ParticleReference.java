package com.replayexport189.capture;

import com.replayexport189.core.Dice;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.ActiveRenderInfo;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.particle.EntityFX;
import net.minecraft.client.particle.MobAppearance;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;

/**
 * Only for tests: writes down what the unchanged game sends to the graphics card for its particles in a real frame, and
 * compares its picture of them with one drawn from the captured values alone.
 */
public final class ParticleReference {
    private static final String[] UPLOADER = {"vboUploader", "field_178182_b"};
    private static final Method CAMERA = ReflectionHelper.findMethod(EntityRenderer.class, null, new String[]{"setupCameraTransform", "func_78479_a"}, float.class, int.class);

    private final Minecraft mc = Minecraft.getMinecraft();
    private final ParticleCapture capture;
    private final DataOutputStream out;
    private final File file;
    private boolean saved;
    private final StringBuilder pickups = new StringBuilder();
    private int kept, sample;
    private int[] origin;
    private final List<Object[]> quads = new ArrayList<Object[]>();
    /** Pixels that differ by more than 1, 2 and so on up to 8 of 255 steps; compared pixels with particles; samples. */
    public final long[] different = new long[8];
    public long covered, compared;
    public int worst;

    public ParticleReference(ParticleCapture capture, File file) throws IOException {
        this.capture = capture;
        this.file = file;
        out = new DataOutputStream(new java.io.BufferedOutputStream(new GZIPOutputStream(new FileOutputStream(file), 1 << 16), 1 << 16));
    }

    public void close() throws IOException {
        out.close();
        java.nio.file.Files.write(new File(file.getPath() + ".pickups.txt").toPath(), pickups.toString().getBytes("UTF-8"));
    }

    /** @param frame draws a whole frame the way the game does */
    public void sample(int sample, float partial, int[] origin, Lightmap lightmap, Runnable frame, boolean picture) throws Exception {
        quads.clear();
        this.sample = sample;
        this.origin = origin;
        Object real = ReflectionHelper.getPrivateValue(Tessellator.class, Tessellator.getInstance(), UPLOADER);
        ReflectionHelper.setPrivateValue(Tessellator.class, Tessellator.getInstance(), new Watch((WorldVertexBufferUploader) real), UPLOADER);
        Dice.enter(2); // drawing must not change what happens next
        try {
            frame.run(); // the game places large explosions and footprints by where the camera was one frame before
            quads.clear();
            pickups.setLength(kept);
            frame.run();
            kept = pickups.length();
        } finally {
            Dice.leave();
            ReflectionHelper.setPrivateValue(Tessellator.class, Tessellator.getInstance(), (WorldVertexBufferUploader) real, UPLOADER);
        }
        out.writeInt(sample);
        out.writeDouble(EntityFX.interpPosX - origin[0]);
        out.writeDouble(EntityFX.interpPosY - origin[1]);
        out.writeDouble(EntityFX.interpPosZ - origin[2]);
        for (float f : new float[]{ActiveRenderInfo.getRotationX(), ActiveRenderInfo.getRotationXZ(), ActiveRenderInfo.getRotationZ(),
                ActiveRenderInfo.getRotationYZ(), ActiveRenderInfo.getRotationXY()}) out.writeFloat(f);
        out.writeInt(quads.size());
        for (Object[] q : quads) {
            out.writeInt((Integer) q[0]);
            float[] v = (float[]) q[1];
            for (float f : v) out.writeFloat(f);
            int color = (Integer) q[2], light = (Integer) q[3], full = 255;
            if (light >= 0) {
                double inside = ParticleCapture.inside(light >> 16) * ParticleCapture.inside(light & 0xFFFF); // shown to be right by the pictures
                color = color & ~255 | (int) Math.round((color & 255) * inside);
                full = (int) Math.round(255 * inside);
            }
            out.writeInt(color);
            out.writeInt(light < 0 ? 0xFFFFFF : lightmap.apply(full, full, full, light >> 16, light & 0xFFFF) & 0xFFFFFF);
        }
        if (picture) picture(partial, origin);
    }

    private final class Watch extends WorldVertexBufferUploader {
        private final WorldVertexBufferUploader real;

        Watch(WorldVertexBufferUploader real) {
            this.real = real;
        }

        @Override
        public void draw(WorldRenderer w) {
            if (w.getVertexCount() > 0 && w.getDrawMode() == 7) {
                boolean effects = false;
                for (StackTraceElement e : new Throwable().getStackTrace()) effects |= e.getClassName().equals("net.minecraft.client.particle.EffectRenderer");
                if (effects && w.getVertexFormat() == DefaultVertexFormats.ITEM) pickup(w);
                else if (effects) keep(w);
            }
            real.draw(w);
        }
    }

    private void keep(WorldRenderer w) {
        VertexFormat f = w.getVertexFormat();
        int bound = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D), texture = -1;
        for (int i = 0; i < ParticleCapture.TEXTURES.length; i++) if (id(ParticleCapture.TEXTURES[i]) == bound) texture = i;
        if (bound == mc.getTextureMapBlocks().getGlTextureId()) texture = ParticleCapture.BLOCKS;
        if (texture < 0 || !f.hasColor() || f.getColorOffset() != 20) return; // something that is picked up
        ByteBuffer b = w.getByteBuffer();
        int stride = f.getNextOffset();
        for (int i = 0; i + 3 < w.getVertexCount(); i += 4) {
            float[] v = new float[20];
            for (int k = 0; k < 4; k++) for (int c = 0; c < 5; c++) v[k * 5 + c] = b.getFloat((i + k) * stride + c * 4);
            int color = f.getColorOffset() + i * stride, light = f.hasUvOffset(1) ? f.getUvOffsetById(1) + i * stride : -1;
            quads.add(new Object[]{texture, v, (b.get(color) & 255) << 24 | (b.get(color + 1) & 255) << 16 | (b.get(color + 2) & 255) << 8 | b.get(color + 3) & 255,
                    light < 0 ? -1 : (b.getShort(light) & 0xFFFF) << 16 | b.getShort(light + 2) & 0xFFFF});
        }
    }

    /** The middle of an item that flies to whoever picks it up, in the world. */
    private void pickup(WorldRenderer w) {
        java.nio.FloatBuffer eye = ReflectionHelper.getPrivateValue(ActiveRenderInfo.class, null, "MODELVIEW", "field_178812_b");
        double[][] m = GlState.matrix(GL11.GL_MODELVIEW_MATRIX);
        double[] low = {1e9, 1e9, 1e9}, high = {-1e9, -1e9, -1e9};
        for (int i = 0; i < w.getVertexCount(); i++) for (int k = 0; k < 3; k++) {
            float v = w.getByteBuffer().getFloat(i * w.getVertexFormat().getNextOffset() + k * 4);
            low[k] = Math.min(low[k], v);
            high[k] = Math.max(high[k], v);
        }
        double[] p = new double[3], out = new double[3];
        for (int k = 0; k < 3; k++) p[k] = m[k][0] * (low[0] + high[0]) / 2 + m[k][1] * (low[1] + high[1]) / 2 + m[k][2] * (low[2] + high[2]) / 2 + m[k][3] - eye.get(12 + k);
        for (int k = 0; k < 3; k++) out[k] = eye.get(k * 4) * p[0] + eye.get(k * 4 + 1) * p[1] + eye.get(k * 4 + 2) * p[2]; // back from the camera's rotation
        pickups.append(sample).append(' ').append(out[0] + EntityFX.interpPosX - origin[0]).append(' ').append(out[1] + EntityFX.interpPosY - origin[1])
                .append(' ').append(out[2] + EntityFX.interpPosZ - origin[2]).append('\n');
    }

    private int id(String texture) {
        ResourceLocation r = new ResourceLocation(texture);
        return mc.getTextureManager().getTexture(r) == null ? -2 : mc.getTextureManager().getTexture(r).getGlTextureId();
    }

    // Pictures of the particles alone, without fog, on a plain background

    private void picture(float partial, int[] origin) throws Exception {
        long before = different[4];
        List<EntityFX> ghosts = new ArrayList<EntityFX>(); // the elder guardian fills the view and is not exported
        for (EntityFX fx : ParticleCapture.layers(mc)[3][1]) if (fx instanceof MobAppearance) ghosts.add(fx);
        ParticleCapture.layers(mc)[3][1].removeAll(ghosts);
        int[] game = draw(partial, null), ours = draw(partial, origin), empty = draw(partial, new int[0]);
        ParticleCapture.layers(mc)[3][1].addAll(0, ghosts);
        for (int i = 0; i < game.length; i++) {
            if (game[i] != empty[i] || ours[i] != empty[i]) covered++;
            int d = 0;
            for (int s = 0; s < 24; s += 8) d = Math.max(d, Math.abs((game[i] >> s & 255) - (ours[i] >> s & 255)));
            worst = Math.max(worst, d);
            for (int k = 0; k < different.length; k++) if (d > k) different[k]++;
        }
        if (different[4] > before) com.replayexport189.ReplayExportMod.LOGGER.info("Particle picture " + compared + ": " + (different[4] - before) + " pixels differ by more than 4");
        if (++compared == 3 || worst > 8 && !saved) {
            saved = worst > 8;
            for (int k = 0; k < 2; k++) {
                int[] argb = (k == 0 ? game : ours).clone();
                for (int i = 0; i < argb.length; i++) argb[i] = 0xFF000000 | (argb[i] & 255) << 16 | argb[i] & 0xFF00 | argb[i] >> 16 & 255;
                java.nio.file.Files.write(new File(file.getPath() + (k == 0 ? ".game.png" : ".ours.png")).toPath(), GlState.png(argb, mc.displayWidth, mc.displayHeight));
            }
        }
    }

    private int[] draw(float partial, int[] origin) throws Exception {
        Entity view = mc.getRenderViewEntity();
        mc.getFramebuffer().bindFramebuffer(true);
        GlState.pushAll();
        try {
            CAMERA.invoke(mc.entityRenderer, partial, 2);
            GlStateManager.clearColor(0.5F, 0.6F, 0.4F, 1);
            GlStateManager.clear(GL11.GL_COLOR_BUFFER_BIT | GL11.GL_DEPTH_BUFFER_BIT);
            GlStateManager.disableFog();
            GlStateManager.enableTexture2D();
            GlStateManager.enableDepth();
            if (origin == null) {
                mc.entityRenderer.enableLightmap();
                net.minecraft.client.renderer.RenderHelper.disableStandardItemLighting();
                mc.effectRenderer.renderLitParticles(view, partial);
                net.minecraft.client.renderer.RenderHelper.disableStandardItemLighting();
                mc.effectRenderer.renderParticles(view, partial);
                mc.entityRenderer.disableLightmap();
            } else if (origin.length > 0) {
                ours(origin);
            }
            IntBuffer buf = BufferUtils.createIntBuffer(mc.displayWidth * mc.displayHeight);
            GL11.glReadPixels(0, 0, mc.displayWidth, mc.displayHeight, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, buf);
            int[] pixels = new int[buf.capacity()];
            buf.get(pixels);
            return pixels;
        } finally {
            GlState.popAll();
        }
    }

    private void ours(int[] origin) {
        List<IntBuffer> sprites = new ArrayList<IntBuffer>(capture.sprites.keySet());
        float rx = ActiveRenderInfo.getRotationX(), ry = ActiveRenderInfo.getRotationXZ(), rz = ActiveRenderInfo.getRotationZ(),
                ux = ActiveRenderInfo.getRotationYZ(), uz = ActiveRenderInfo.getRotationXY();
        WorldRenderer w = Tessellator.getInstance().getWorldRenderer();
        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlStateManager.alphaFunc(GL11.GL_GREATER, 0.003921569F);
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i < capture.latest.size(); i++) {
            int[] r = capture.latest.get(i);
            IntBuffer s = sprites.get(r[6]);
            boolean flat = capture.latestFlat.get(i), self = s.get(0) == ParticleCapture.EXPLOSION || s.get(0) == ParticleCapture.FOOTPRINT;
            if (self != (pass == 0)) continue; // the game draws these first
            if (s.get(0) == ParticleCapture.BLOCKS) mc.getTextureManager().bindTexture(net.minecraft.client.renderer.texture.TextureMap.locationBlocksTexture);
            else mc.getTextureManager().bindTexture(new ResourceLocation(ParticleCapture.TEXTURES[s.get(0)]));
            GlStateManager.depthMask(self || (r[4] & 255) == 255);
            double x = Float.intBitsToFloat(r[0]) + origin[0] - EntityFX.interpPosX, y = Float.intBitsToFloat(r[1]) + origin[1] - EntityFX.interpPosY,
                    z = Float.intBitsToFloat(r[2]) + origin[2] - EntityFX.interpPosZ, h = Float.intBitsToFloat(r[3]);
            float u0 = Float.intBitsToFloat(s.get(1)), v0 = Float.intBitsToFloat(s.get(2)), u1 = Float.intBitsToFloat(s.get(3)), v1 = Float.intBitsToFloat(s.get(4));
            float[] c = new float[4];
            for (int k = 0; k < 4; k++) c[k] = (r[4] >>> 24 - 8 * k & 255) / 255F * (k == 3 ? 1 : (r[5] >>> 16 - 8 * k & 255) / 255F);
            w.begin(7, DefaultVertexFormats.POSITION_TEX_COLOR);
            for (int k = 0; k < 4; k++) {
                double a = k < 2 ? -h : h, b = k == 1 || k == 2 ? h : -h; // to the left, up
                if (flat) w.pos(x + a, y, z - b).tex(k < 2 ? u0 : u1, k == 1 || k == 2 ? v0 : v1);
                else w.pos(x + a * rx + b * ux, y + b * ry, z + a * rz + b * uz).tex(k < 2 ? u1 : u0, k == 1 || k == 2 ? v0 : v1);
                w.color(c[0], c[1], c[2], c[3]).endVertex();
            }
            Tessellator.getInstance().draw();
        }
        GlStateManager.depthMask(true);
        GlStateManager.disableBlend();
        GlStateManager.enableCull();
    }
}

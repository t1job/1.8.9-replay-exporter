package com.replayexport189.capture;

import com.replayexport189.format.Quat;
import net.minecraft.client.renderer.GlStateManager;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

/** Reads matrices and textures back from OpenGL. Client thread only. */
final class GlState {
    private GlState() {
    }

    /** @return m[row][column] of the given 4x4 matrix */
    static double[][] matrix(int which) {
        FloatBuffer buf = BufferUtils.createFloatBuffer(16);
        GL11.glGetFloat(which, buf);
        double[][] m = new double[4][4];
        for (int c = 0; c < 4; c++) for (int r = 0; r < 4; r++) m[r][c] = buf.get(c * 4 + r);
        return m;
    }

    /** Position, rotation and uniform scale of an affine matrix as px py pz qw qx qy qz sx sy sz. */
    static double[] decompose(double[][] m) {
        double[] s = new double[3];
        double[][] r = new double[3][3];
        for (int c = 0; c < 3; c++) {
            s[c] = Math.sqrt(m[0][c] * m[0][c] + m[1][c] * m[1][c] + m[2][c] * m[2][c]);
            for (int row = 0; row < 3; row++) r[row][c] = m[row][c] / s[c];
        }
        double[] q = Quat.fromMatrix(r);
        return new double[]{m[0][3], m[1][3], m[2][3], q[0], q[1], q[2], q[3], s[0], s[1], s[2]};
    }

    /** PNG of mip level 0 of the texture currently bound. */
    static byte[] boundTexturePng() throws IOException {
        int[] size = new int[2];
        int[] argb = boundTexture(size);
        return png(argb, size[0], size[1]);
    }

    /** ARGB pixels of mip level 0 of the texture currently bound; its width and height go to size. */
    static int[] boundTexture(int[] size) {
        int w = size[0] = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int h = size[1] = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (w <= 0 || h <= 0) throw new IllegalStateException("Texture is not loaded");
        IntBuffer buf = BufferUtils.createIntBuffer(w * h);
        GL11.glPixelStorei(GL11.GL_PACK_ALIGNMENT, 1);
        GL11.glGetTexImage(GL11.GL_TEXTURE_2D, 0, GL12.GL_BGRA, GL12.GL_UNSIGNED_INT_8_8_8_8_REV, buf);
        int[] argb = new int[w * h];
        buf.get(argb);
        return argb;
    }

    static byte[] png(int[] argb, int w, int h) throws IOException {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        img.setRGB(0, 0, w, h, argb, 0, w);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    static void pushAll() {
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.pushMatrix();
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.pushMatrix();
    }

    static void popAll() {
        GlStateManager.matrixMode(GL11.GL_PROJECTION);
        GlStateManager.popMatrix();
        GlStateManager.matrixMode(GL11.GL_MODELVIEW);
        GlStateManager.popMatrix();
    }
}

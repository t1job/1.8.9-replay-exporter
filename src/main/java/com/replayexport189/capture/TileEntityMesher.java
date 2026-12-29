package com.replayexport189.capture;

import com.google.common.collect.ImmutableSet;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.ThreadDownloadImageData;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.entity.Entity;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.tileentity.TileEntityBeacon;
import net.minecraft.tileentity.TileEntityChest;
import net.minecraft.tileentity.TileEntityEndPortal;
import net.minecraft.tileentity.TileEntityEnderChest;
import net.minecraft.tileentity.TileEntityMobSpawner;
import net.minecraft.tileentity.TileEntityPiston;
import net.minecraft.tileentity.TileEntitySign;
import net.minecraft.util.IChatComponent;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * Meshes blocks that Minecraft draws with a special renderer: chests, signs with their text, skulls, banners.
 * The original renderer runs in OpenGL feedback mode, which returns the polygons instead of drawing them.
 */
final class TileEntityMesher {
    /** Effects rather than geometry: a beam, a spinning mob, a screen-space portal. */
    private static final Set<Class<?>> UNSUPPORTED = ImmutableSet.<Class<?>>of(
            TileEntityBeacon.class, TileEntityMobSpawner.class, TileEntityEndPortal.class);
    /** The captured cube reaches from MIN to MAX blocks around the block's corner. */
    private static final double MIN = -4, MAX = 5;
    private static final int VIEW = 4096;
    private static final int GL_4D_COLOR_TEXTURE = 0x0604;
    private static final int FLOATS = 12;

    private final Minecraft mc = Minecraft.getMinecraft();
    private final WorldTextures textures;
    private final Lightmap light;
    private final FloatBuffer feedback = BufferUtils.createFloatBuffer(1 << 20);
    private final List<ResourceLocation> bound = new ArrayList<ResourceLocation>();
    private final TextureManager recordingTextures;
    private final FontRenderer recordingFont;
    private long waitBudgetMs = 15000;

    TileEntityMesher(WorldTextures textures, Lightmap light) {
        this.textures = textures;
        this.light = light;
        final TextureManager real = mc.getTextureManager();
        recordingTextures = new TextureManager(mc.getResourceManager()) {
            @Override
            public void bindTexture(ResourceLocation location) {
                real.bindTexture(location);
                mark(location);
            }

            @Override
            public ITextureObject getTexture(ResourceLocation location) {
                return real.getTexture(location);
            }

            @Override
            public boolean loadTexture(ResourceLocation location, ITextureObject texture) {
                return real.loadTexture(location, texture);
            }
        };
        recordingFont = new FontRenderer(mc.gameSettings, new ResourceLocation("textures/font/ascii.png"), real,
                mc.fontRendererObj.getUnicodeFlag()) {
            @Override
            protected void bindTexture(ResourceLocation location) {
                super.bindTexture(location);
                if (bound != null) mark(location); // null while the super constructor runs
            }
        };
        recordingFont.onResourceManagerReload(mc.getResourceManager());
    }

    /** Leaves a token in the feedback stream saying which texture the next polygons use. */
    private void mark(ResourceLocation location) {
        int id = bound.indexOf(location);
        if (id < 0) {
            id = bound.size();
            bound.add(location);
        }
        GL11.glPassThrough(id);
    }

    boolean supports(TileEntity te) {
        return te != null && !UNSUPPORTED.contains(te.getClass())
                && TileEntityRendererDispatcher.instance.getSpecialRenderer(te) != null;
    }

    /** Changes exactly when the block needs a new mesh. */
    static String key(TileEntity te, float partial) {
        if (te instanceof TileEntityChest) {
            TileEntityChest c = (TileEntityChest) te;
            // Lids of double chests are drawn by one half and follow whichever half is open
            c.checkForAdjacentChests();
            return lid(c, partial) + "," + lid(c.adjacentChestXNeg, partial) + "," + lid(c.adjacentChestZNeg, partial) + ","
                    + (c.adjacentChestXPos != null) + "," + (c.adjacentChestZPos != null);
        }
        if (te instanceof TileEntityEnderChest) {
            TileEntityEnderChest c = (TileEntityEnderChest) te;
            return "" + round(c.prevLidAngle + (c.lidAngle - c.prevLidAngle) * partial);
        }
        if (te instanceof TileEntityPiston) return "" + round(((TileEntityPiston) te).getProgress(partial));
        if (te instanceof TileEntitySign) {
            StringBuilder s = new StringBuilder();
            for (IChatComponent c : ((TileEntitySign) te).signText) s.append(c == null ? "" : c.getFormattedText()).append('\n');
            return s.toString();
        }
        NBTTagCompound tag = new NBTTagCompound();
        te.writeToNBT(tag);
        return tag.toString();
    }

    private static float lid(TileEntityChest c, float partial) {
        return c == null ? -1 : round(c.prevLidAngle + (c.lidAngle - c.prevLidAngle) * partial);
    }

    private static float round(float v) {
        return Math.round(v * 1000) / 1000F;
    }

    <T extends TileEntity> List<Quad> mesh(T te, Entity view, float partial) throws Exception {
        TileEntityRendererDispatcher dispatcher = TileEntityRendererDispatcher.instance;
        TileEntitySpecialRenderer<T> renderer = dispatcher.getSpecialRenderer(te);
        IntBuffer viewport = BufferUtils.createIntBuffer(16);
        GL11.glGetInteger(GL11.GL_VIEWPORT, viewport);
        boolean downloaded = false;
        int count;
        while (true) {
            bound.clear();
            feedback.clear();
            GL11.glFeedbackBuffer(GL_4D_COLOR_TEXTURE, feedback);
            GL11.glRenderMode(GL11.GL_FEEDBACK);
            GlState.pushAll();
            try {
                GL11.glViewport(0, 0, VIEW, VIEW);
                GlStateManager.matrixMode(GL11.GL_PROJECTION);
                GlStateManager.loadIdentity();
                GlStateManager.ortho(MIN, MAX, MIN, MAX, -MAX, -MIN);
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
                GlStateManager.loadIdentity();
                GlStateManager.disableCull();
                GlStateManager.enableTexture2D();
                GlStateManager.color(1, 1, 1, 1);
                if (light != null) RenderHelper.enableStandardItemLighting();
                else RenderHelper.disableStandardItemLighting();
                dispatcher.cacheActiveRenderInfo(te.getWorld(), recordingTextures, recordingFont, view, partial);
                renderer.renderTileEntityAt(te, 0, 0, 0, partial, -1);
            } finally {
                dispatcher.cacheActiveRenderInfo(te.getWorld(), mc.getTextureManager(), mc.fontRendererObj, view, partial);
                RenderHelper.disableStandardItemLighting();
                GlStateManager.enableCull();
                GlStateManager.color(1, 1, 1, 1);
                GlState.popAll();
                GL11.glViewport(viewport.get(0), viewport.get(1), viewport.get(2), viewport.get(3));
                count = GL11.glRenderMode(GL11.GL_RENDER);
            }
            if (count < 0) throw new IOException("Special block has too many polygons");
            if (downloaded || !waitForDownloads()) break;
            downloaded = true; // draw again, a downloaded skull skin changes the binding
        }
        return parse(count, te);
    }

    /** @return whether a skin had to be downloaded */
    private boolean waitForDownloads() throws InterruptedException {
        boolean any = false;
        for (ResourceLocation l : bound) {
            ITextureObject t = mc.getTextureManager().getTexture(l);
            if (!(t instanceof ThreadDownloadImageData)) continue;
            long start = System.currentTimeMillis(), end = start + Math.min(4000, waitBudgetMs);
            while (ReflectionHelper.getPrivateValue(ThreadDownloadImageData.class, (ThreadDownloadImageData) t,
                    "bufferedImage", "field_110560_d") == null && System.currentTimeMillis() < end) {
                any = true;
                Thread.sleep(10);
            }
            waitBudgetMs -= System.currentTimeMillis() - start;
        }
        return any;
    }

    private List<Quad> parse(int count, TileEntity te) throws IOException {
        int packed = te.getWorld().getCombinedLight(te.getPos(), 0);
        String[] names = new String[bound.size()];
        List<Quad> out = new ArrayList<Quad>();
        int texture = -1;
        for (int i = 0; i < count; ) {
            int token = (int) feedback.get(i++);
            if (token == GL11.GL_PASS_THROUGH_TOKEN) {
                texture = (int) feedback.get(i++);
            } else if (token == GL11.GL_POLYGON_TOKEN) {
                int n = (int) feedback.get(i++);
                if (texture >= 0 && feedback.get(i + 7) > 0.05F) {
                    if (names[texture] == null) names[texture] = textures.special(bound.get(texture));
                    Quad q = polygon(names[texture], i, n, packed);
                    if (!merge(out, q)) out.add(q);
                }
                i += n * FLOATS;
            } else if (token == GL11.GL_LINE_TOKEN || token == GL11.GL_LINE_RESET_TOKEN) {
                i += 2 * FLOATS;
            } else {
                i += FLOATS;
            }
        }
        return out.isEmpty() ? Collections.<Quad>emptyList() : out;
    }

    private Quad polygon(String material, int at, int n, int packed) {
        float[] xyz = new float[n * 3];
        float[] uv = new float[n * 2];
        int[] rgb = new int[n];
        double scale = (MAX - MIN) / VIEW;
        for (int k = 0; k < n; k++, at += FLOATS) {
            xyz[k * 3] = (float) (feedback.get(at) * scale + MIN);
            xyz[k * 3 + 1] = (float) (feedback.get(at + 1) * scale + MIN);
            xyz[k * 3 + 2] = (float) (MAX - feedback.get(at + 2) * (MAX - MIN));
            int r = channel(at + 4), g = channel(at + 5), b = channel(at + 6);
            rgb[k] = light == null ? r << 16 | g << 8 | b : light.apply(r, g, b, packed & 0xFFFF, packed >> 16 & 0xFFFF);
            uv[k * 2] = feedback.get(at + 8);
            uv[k * 2 + 1] = feedback.get(at + 9);
        }
        return new Quad(material, xyz, uv, rgb);
    }

    private int channel(int at) {
        return Math.max(0, Math.min(255, Math.round(feedback.get(at) * 255)));
    }

    /** Some drivers return a quad as two triangles (a b c)(a c d); join them again. */
    private static boolean merge(List<Quad> out, Quad q) {
        if (out.isEmpty() || q.rgb.length != 3) return false;
        Quad p = out.get(out.size() - 1);
        if (p.rgb.length != 3 || !p.material.equals(q.material)) return false;
        for (int shared = 0; shared < 3; shared++) {
            for (int o = 0; o < 3; o++) {
                // p has edge s->s+1; q has the same edge reversed
                int s1 = (shared + 1) % 3, o1 = (o + 1) % 3;
                if (!same(p, shared, q, o1) || !same(p, s1, q, o)) continue;
                int[] from = {shared, -1, s1, (s1 + 1) % 3};
                float[] xyz = new float[12], uv = new float[8];
                int[] rgb = new int[4];
                for (int k = 0; k < 4; k++) {
                    Quad src = from[k] < 0 ? q : p;
                    int i = from[k] < 0 ? (o + 2) % 3 : from[k];
                    System.arraycopy(src.xyz, i * 3, xyz, k * 3, 3);
                    System.arraycopy(src.uv, i * 2, uv, k * 2, 2);
                    rgb[k] = src.rgb[i];
                }
                out.set(out.size() - 1, new Quad(p.material, xyz, uv, rgb));
                return true;
            }
        }
        return false;
    }

    private static boolean same(Quad a, int i, Quad b, int k) {
        for (int c = 0; c < 3; c++) if (Math.abs(a.xyz[i * 3 + c] - b.xyz[k * 3 + c]) > 1e-4F) return false;
        for (int c = 0; c < 2; c++) if (Math.abs(a.uv[i * 2 + c] - b.uv[k * 2 + c]) > 1e-4F) return false;
        return true;
    }
}

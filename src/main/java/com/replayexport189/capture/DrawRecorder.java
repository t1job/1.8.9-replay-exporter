package com.replayexport189.capture;

import net.minecraft.client.Minecraft;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.WorldVertexBufferUploader;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.ITextureObject;
import net.minecraft.client.renderer.texture.TextureManager;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.fml.relauncher.ReflectionHelper;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.FloatBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Collects what Minecraft's entity renderers draw: model parts through {@link ModelHooks}, the rest from the Tessellator. */
final class DrawRecorder extends WorldVertexBufferUploader implements ModelHooks.Listener {
    private static final String[] UPLOADER = {"vboUploader", "field_178182_b"};
    private static final double LINE = 0.01, LEASH = 0.03;
    /** A cube of one block along +y, stretched and turned to draw a line. */
    private static final Draw.Geometry BAR = bar();

    final ModelHooks hooks;
    final List<Draw> draws = new ArrayList<Draw>();
    /** Reasons why something of the current entity was not recorded. */
    final Set<String> skipped = new TreeSet<String>();
    /** Colour laid over the whole entity by an untextured second pass, as on primed TNT; null if none. */
    float[] flash;
    private final WorldVertexBufferUploader real;
    private final FloatBuffer buffer = BufferUtils.createFloatBuffer(16);
    private final Map<Integer, String> textures = new HashMap<Integer, String>();
    private final Map<String, ResourceLocation> locations = new HashMap<String, ResourceLocation>();
    private LayerRenderer<?> layer;
    private final Lightmap lightmap;
    private boolean active;
    /** Note whether the game hides faces seen from behind, and the normals. Only the first-person hand asks for it. */
    boolean culling;

    DrawRecorder(RenderManager manager, Lightmap lightmap) throws IOException, IllegalAccessException {
        this.lightmap = lightmap;
        real = ReflectionHelper.getPrivateValue(Tessellator.class, Tessellator.getInstance(), UPLOADER);
        hooks = new ModelHooks(manager, this);
        ReflectionHelper.setPrivateValue(Tessellator.class, Tessellator.getInstance(), this, UPLOADER);
    }

    void uninstall() throws IllegalAccessException {
        ReflectionHelper.setPrivateValue(Tessellator.class, Tessellator.getInstance(), real, UPLOADER);
        hooks.uninstall();
    }

    void begin() {
        draws.clear();
        skipped.clear();
        hooks.reset();
        flash = null;
        shadow = null;
        layer = null;
        active = true;
    }

    void end() {
        active = false;
    }

    ResourceLocation location(String texture) {
        return locations.get(texture);
    }

    @Override
    public boolean active() {
        return active;
    }

    @Override
    public void layer(LayerRenderer<?> l) {
        layer = l;
    }

    @Override
    public void part(ModelRenderer part, ModelRenderer parent) {
        Draw d = state(false);
        if (d == null) return;
        d.part = part;
        d.parent = parent;
        if (d.surface.has(Draw.Surface.GLINT)) {
            for (int i = draws.size() - 1; i >= 0; i--) {
                if (draws.get(i).part == part) {
                    addGlint(draws.get(i));
                    return;
                }
            }
            return;
        }
        for (Draw o : draws) {
            if (o.part == part && Affine.maxDifference(o.matrix, d.matrix) < 1e-6) d.stacked++;
        }
        draws.add(d);
    }

    private static void addGlint(Draw d) {
        d.surface = new Draw.Surface(d.surface.texture, d.surface.flags | Draw.Surface.GLINT);
    }

    /** @return the current OpenGL state, or null if nothing visible would be drawn */
    private Draw state(boolean ownColor) {
        Draw d = new Draw();
        buffer.clear();
        GL11.glGetFloat(GL11.GL_MODELVIEW_MATRIX, buffer);
        d.matrix = new double[12];
        for (int r = 0; r < 3; r++) for (int c = 0; c < 4; c++) d.matrix[r * 4 + c] = buffer.get(c * 4 + r);
        d.layer = layer;
        if (culling) d.cull = GL11.glIsEnabled(GL11.GL_CULL_FACE);
        if (!ownColor) {
            buffer.clear();
            GL11.glGetFloat(GL11.GL_CURRENT_COLOR, buffer);
            if (buffer.get(3) <= 0.5F && GL11.glIsEnabled(GL11.GL_BLEND)) {
                skipped.add("see-through body of an invisible entity");
                return null;
            }
            d.rgb = channel(buffer.get(0)) << 16 | channel(buffer.get(1)) << 8 | channel(buffer.get(2));
        }
        String texture = GL11.glIsEnabled(GL11.GL_TEXTURE_2D) ? texture(GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)) : Draw.PLAIN;
        int flags = 0;
        if (texture.contains("enchanted_item_glint")) {
            d.surface = new Draw.Surface(texture, Draw.Surface.GLINT);
            return d;
        }
        if (!GL11.glIsEnabled(GL11.GL_LIGHTING)) flags |= Draw.Surface.FLAT;
        else if (!GL11.glIsEnabled(GL12.GL_RESCALE_NORMAL) && !GL11.glIsEnabled(GL11.GL_NORMALIZE) && Affine.det(d.matrix) > 4)
            flags |= Draw.Surface.HALF; // enlarging without rescaling normals weakens the lamps: ender crystals
        if (OpenGlHelper.lastBrightnessX > 240) flags |= Draw.Surface.GLOW;
        if (layer != null && !layer.shouldCombineTextures()) flags |= Draw.Surface.NO_TINT;
        if (GL11.glIsEnabled(GL11.GL_BLEND)) {
            boolean add = GL11.glGetInteger(GL11.GL_BLEND_DST) == GL11.GL_ONE;
            flags |= add ? Draw.Surface.ADDITIVE : Draw.Surface.BLEND;
        }
        d.surface = new Draw.Surface(texture, flags);
        return d;
    }

    private static int channel(float v) {
        return Math.max(0, Math.min(255, Math.round(v * 255)));
    }

    /** Asking the texture itself would upload pending downloads and change what is bound. */
    private static int number(ITextureObject t) {
        return t instanceof AbstractTexture ? ReflectionHelper.<Integer, AbstractTexture>getPrivateValue(AbstractTexture.class,
                (AbstractTexture) t, "glTextureId", "field_110553_a") : t == null ? -1 : t.getGlTextureId();
    }

    private String texture(int id) {
        // Downloaded skins get new numbers and free their old ones, so a remembered name may belong to another texture
        String name = textures.get(id);
        if (name != null && number(Minecraft.getMinecraft().getTextureManager().getTexture(locations.get(name))) == id) return name;
        Map<ResourceLocation, ITextureObject> all = ReflectionHelper.getPrivateValue(TextureManager.class,
                Minecraft.getMinecraft().getTextureManager(), "mapTextureObjects", "field_110585_a");
        for (Map.Entry<ResourceLocation, ITextureObject> e : all.entrySet()) {
            if (number(e.getValue()) != id) continue;
            name = e.getKey().equals(TextureMap.locationBlocksTexture) ? Draw.ATLAS : e.getKey().toString();
            locations.put(name, e.getKey());
            textures.put(id, name);
            return name;
        }
        return "unknown_" + id;
    }

    /** Called by Tessellator.draw instead of the original uploader. */
    @Override
    public void draw(WorldRenderer w) {
        if (!active || GL11.glGetInteger(GL11.GL_LIST_INDEX) != 0) { // a model part being compiled is not a draw
            real.draw(w);
            return;
        }
        if (w.getVertexCount() > 0) read(w);
        w.reset();
    }

    private void read(WorldRenderer w) {
        VertexFormat format = w.getVertexFormat();
        ByteBuffer data = w.getByteBuffer();
        int n = w.getVertexCount(), stride = format.getNextOffset(), mode = w.getDrawMode();
        int color = -1, uv = -1, light = -1, normal = -1;
        for (int i = 0; i < format.getElementCount(); i++) {
            VertexFormatElement e = format.getElement(i);
            if (e.getUsage() == VertexFormatElement.EnumUsage.COLOR) color = format.getOffset(i);
            if (e.getUsage() == VertexFormatElement.EnumUsage.NORMAL) normal = format.getOffset(i);
            if (e.getUsage() == VertexFormatElement.EnumUsage.UV) {
                if (e.getIndex() == 0) uv = format.getOffset(i);
                else light = format.getOffset(i);
            }
        }
        Draw d = state(color >= 0);
        if (d == null) return;
        if (d.surface.has(Draw.Surface.GLINT)) {
            for (int i = draws.size() - 1; i >= 0; i--) {
                if (draws.get(i).geometry != null) {
                    addGlint(draws.get(i));
                    return;
                }
            }
            return;
        }
        float[] xyz = new float[n * 3], st = new float[n * 2];
        int[] rgb = new int[n];
        float alpha = 0;
        for (int i = 0; i < n; i++) {
            for (int k = 0; k < 3; k++) xyz[i * 3 + k] = data.getFloat(i * stride + k * 4);
            if (uv >= 0) for (int k = 0; k < 2; k++) st[i * 2 + k] = data.getFloat(i * stride + uv + k * 4);
            rgb[i] = d.rgb;
            alpha = 1;
            if (color >= 0) {
                rgb[i] = (data.get(i * stride + color) & 255) << 16 | (data.get(i * stride + color + 1) & 255) << 8
                        | data.get(i * stride + color + 2) & 255;
                alpha = (data.get(i * stride + color + 3) & 255) / 255F;
            }
        }
        d.rgb = 0xFFFFFF;
        if (d.surface.texture.equals("minecraft:textures/misc/shadow.png")) {
            shadow(xyz, st, data, stride, color, n);
        } else if (d.surface.texture.equals(Draw.PLAIN) && mode == GL11.GL_LINE_STRIP) {
            for (int i = 0; i + 1 < n; i++) line(d, xyz, i * 3, xyz, i * 3 + 3, LINE, rgb[i]);
        } else if (d.surface.texture.equals(Draw.PLAIN) && mode == GL11.GL_TRIANGLE_STRIP && d.surface.has(Draw.Surface.ADDITIVE)) {
            for (int i = 0; i < n; i++) rgb[i] = channel((rgb[i] >> 16 & 255) / 255F * alpha) << 16
                    | channel((rgb[i] >> 8 & 255) / 255F * alpha) << 8 | channel((rgb[i] & 255) / 255F * alpha);
            if (n >= 4) add(d, strip(xyz, rgb)); // lightning
        } else if (d.surface.texture.equals(Draw.PLAIN) && mode == GL11.GL_TRIANGLE_STRIP && layer == null) {
            leash(d, xyz, rgb, n);
        } else if (mode != GL11.GL_QUADS) {
            skipped.add("effect drawn without quads (" + d.surface.texture + ")");
        } else if (d.surface.texture.equals(Draw.PLAIN)) {
            if (GL11.glIsEnabled(GL11.GL_BLEND)) flash = new float[]{(rgb[0] >> 16 & 255) / 255F, (rgb[0] >> 8 & 255) / 255F, (rgb[0] & 255) / 255F, alpha};
            else skipped.add("untextured polygons");
        } else {
            if (light >= 0) { // falling blocks bring their own light and shading
                for (int i = 0; i < n; i++)
                    rgb[i] = lightmap.apply(rgb[i] >> 16 & 255, rgb[i] >> 8 & 255, rgb[i] & 255,
                            data.getShort(i * stride + light) & 0xFFFF, data.getShort(i * stride + light + 2) & 0xFFFF);
                d.surface = new Draw.Surface(d.surface.texture, d.surface.flags | Draw.Surface.GLOW | Draw.Surface.FLAT);
            }
            Draw.Geometry g = new Draw.Geometry(xyz, st, rgb);
            if (culling && normal >= 0) {
                g.normals = new float[n / 4 * 3];
                for (int i = 0; i < g.normals.length; i++) g.normals[i] = data.get(i / 3 * 4 * stride + normal + i % 3) / 127F;
            }
            add(d, g);
        }
    }

    private static Draw.Geometry strip(float[] xyz, int[] rgb) {
        int quads = rgb.length / 2 - 1;
        float[] p = new float[quads * 12];
        int[] c = new int[quads * 4];
        for (int q = 0; q < quads; q++) {
            int[] corners = {q * 2, q * 2 + 1, q * 2 + 3, q * 2 + 2};
            for (int i = 0; i < 4; i++) {
                System.arraycopy(xyz, corners[i] * 3, p, q * 12 + i * 3, 3);
                c[q * 4 + i] = rgb[corners[i]];
            }
        }
        return new Draw.Geometry(p, new float[quads * 8], c);
    }

    /** Blocks are drawn one face at a time; faces that move together become one object. */
    private void add(Draw d, Draw.Geometry g) {
        Draw last = draws.isEmpty() ? null : draws.get(draws.size() - 1);
        if (last != null && last.geometry != null && last.geometry != BAR && last.layer == d.layer && last.surface.equals(d.surface)
                && Arrays.equals(last.matrix, d.matrix) && !last.geometry.equals(g)) {
            last.geometry = last.geometry.plus(g);
            return;
        }
        d.geometry = g;
        draws.add(d);
    }

    /** Fishing line: every segment becomes a thin bar, so the line can bend. */
    private void line(Draw d, float[] a, int i, float[] b, int j, double width, int rgb) {
        double x = b[j] - a[i], y = b[j + 1] - a[i + 1], z = b[j + 2] - a[i + 2], length = Math.sqrt(x * x + y * y + z * z);
        if (length < 1e-6) return;
        x /= length;
        y /= length;
        z /= length;
        // Any two directions across the line will do
        double[] u = Math.abs(y) < 0.9 ? new double[]{-z, 0, x} : new double[]{0, z, -y};
        double l = Math.sqrt(u[0] * u[0] + u[1] * u[1] + u[2] * u[2]);
        for (int k = 0; k < 3; k++) u[k] /= l;
        double[] v = {u[1] * z - u[2] * y, u[2] * x - u[0] * z, u[0] * y - u[1] * x};
        double[] m = {u[0] * width, x * length, v[0] * width, a[i], u[1] * width, y * length, v[1] * width, a[i + 1],
                u[2] * width, z * length, v[2] * width, a[i + 2]};
        if (Affine.det(m) < 0) for (int k = 0; k < 3; k++) m[k * 4] = -m[k * 4];
        Draw s = new Draw();
        s.layer = d.layer;
        s.surface = d.surface;
        s.matrix = Affine.mul(d.matrix, m);
        s.geometry = BAR;
        s.rgb = rgb;
        draws.add(s);
    }

    /** A leash is two crossed ribbons; the first one's middle line gives its shape. */
    private void leash(Draw d, float[] xyz, int[] rgb, int n) {
        for (Draw o : draws) if (o.geometry == BAR) return;
        float[] mid = new float[n / 2 * 3];
        for (int i = 0; i < mid.length; i++) mid[i] = (xyz[i / 3 * 6 + i % 3] + xyz[i / 3 * 6 + 3 + i % 3]) / 2;
        for (int i = 0; i + 1 < n / 2; i++) line(d, mid, i * 3, mid, i * 3 + 3, LEASH, rgb[i * 2]);
    }

    /** Shadow as size, height and strength; null if the entity casts none here. */
    double[] shadow;

    /** The game cuts the round shadow at block borders. The strongest piece says where the whole circle belongs. */
    private void shadow(float[] xyz, float[] uv, ByteBuffer data, int stride, int color, int n) {
        for (int q = 0; q + 3 < n; q += 4) {
            float alpha = (data.get(q * stride + color + 3) & 255) / 255F;
            if (shadow != null && shadow[2] >= alpha) continue;
            for (int i = q; i < q + 4; i++) {
                double fraction = uv[i * 2] - 0.5;
                if (Math.abs(fraction) > 0.05) {
                    shadow = new double[]{Math.abs(xyz[i * 3] / (2 * fraction)), xyz[i * 3 + 1], alpha};
                    break;
                }
            }
        }
    }

    private static Draw.Geometry bar() {
        int[][] faces = {{0, 1, 3, 2}, {4, 6, 7, 5}, {0, 4, 5, 1}, {2, 3, 7, 6}, {0, 2, 6, 4}, {1, 5, 7, 3}};
        float[] xyz = new float[72];
        int at = 0;
        for (int[] f : faces) {
            for (int c : f) {
                xyz[at++] = (c >> 2 & 1) - 0.5F;
                xyz[at++] = c >> 1 & 1;
                xyz[at++] = (c & 1) - 0.5F;
            }
        }
        int[] white = new int[24];
        Arrays.fill(white, 0xFFFFFF);
        return new Draw.Geometry(xyz, new float[48], white);
    }
}

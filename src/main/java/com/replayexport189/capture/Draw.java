package com.replayexport189.capture;

import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.entity.layers.LayerRenderer;

import java.util.Arrays;

/** One thing Minecraft drew for an entity: a model part, or a batch of item or block polygons. */
final class Draw {
    /** Uses the block atlas, whose pixels {@link WorldTextures} provides. */
    static final String ATLAS = "atlas";
    static final String PLAIN = "plain";

    /** Null for polygons. */
    ModelRenderer part;
    ModelRenderer parent;
    Geometry geometry;
    /** To the entity's position, in blocks and world axes. */
    double[] matrix;
    LayerRenderer<?> layer;
    Surface surface;
    int rgb = 0xFFFFFF;
    /** Only noted while {@link DrawRecorder#culling}: faces seen from behind are not drawn. */
    boolean cull;
    /** How many times the same part was already drawn in the same place, as with dyed leather and its trim. */
    int stacked;
    /** The game turns it to the viewer: 0 no, 1 completely (snowballs, orbs), 2 only around the vertical axis (flames). */
    int turning;

    /** Texture and the render state that changes how it looks. */
    static final class Surface {
        final String texture;
        final int flags;
        static final int GLINT = 1;
        /** Ignores the light level: spider and enderman eyes. */
        static final int GLOW = 2;
        /** No directional shading. */
        static final int FLAT = 4;
        /** Not reddened when the entity is hurt: armour and held items. */
        static final int NO_TINT = 8;
        static final int ADDITIVE = 16;
        static final int BLEND = 32;
        /** The two lamps count half. */
        static final int HALF = 64;
        private static final String[] NAMES = {"glint", "glow", "flat", "nt", "add", "blend", "half"};

        Surface(String texture, int flags) {
            this.texture = texture;
            this.flags = flags;
        }

        boolean has(int flag) {
            return (flags & flag) != 0;
        }

        String suffix() {
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < NAMES.length; i++) if (has(1 << i)) s.append('_').append(NAMES[i]);
            return s.toString();
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Surface && ((Surface) o).texture.equals(texture) && ((Surface) o).flags == flags;
        }

        @Override
        public int hashCode() {
            return texture.hashCode() * 31 + flags;
        }
    }

    /** Quads in their own space. Two are equal if shape and texture coordinates match; colours may differ. */
    static final class Geometry {
        final float[] xyz;
        final float[] uv;
        final int[] rgb;
        /** What the lamps shine on, one direction per quad. Some edges of flat items point elsewhere than they look. Null if not noted. */
        float[] normals;
        private final int hash;

        Geometry(float[] xyz, float[] uv, int[] rgb) {
            this.xyz = xyz;
            this.uv = uv;
            this.rgb = rgb;
            int h = 1;
            for (float f : xyz) h = h * 31 + Math.round(f * 1000);
            for (float f : uv) h = h * 31 + Math.round(f * 10000);
            hash = h;
        }

        Geometry plus(Geometry o) {
            float[] p = Arrays.copyOf(xyz, xyz.length + o.xyz.length), t = Arrays.copyOf(uv, uv.length + o.uv.length);
            int[] c = Arrays.copyOf(rgb, rgb.length + o.rgb.length);
            System.arraycopy(o.xyz, 0, p, xyz.length, o.xyz.length);
            System.arraycopy(o.uv, 0, t, uv.length, o.uv.length);
            System.arraycopy(o.rgb, 0, c, rgb.length, o.rgb.length);
            Geometry sum = new Geometry(p, t, c);
            if (normals != null && o.normals != null) {
                sum.normals = Arrays.copyOf(normals, normals.length + o.normals.length);
                System.arraycopy(o.normals, 0, sum.normals, normals.length, o.normals.length);
            }
            return sum;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Geometry && Arrays.equals(((Geometry) o).xyz, xyz) && Arrays.equals(((Geometry) o).uv, uv);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }
}

package com.replayexport189.capture;

import java.util.Arrays;

/** One polygon relative to its block, with the material it uses and a colour per corner (0xRRGGBB). */
final class Quad {
    final String material;
    final float[] xyz;
    final float[] uv;
    final int[] rgb;
    /** Atlas coordinates before any remapping, and whether the face stands for a front and a back; block faces only. */
    final float[] sourceUv;
    final boolean twoSided;

    Quad(String material, float[] xyz, float[] uv, int[] rgb) {
        this(material, xyz, uv, rgb, uv, false);
    }

    Quad(String material, float[] xyz, float[] uv, int[] rgb, float[] sourceUv, boolean twoSided) {
        this.material = material;
        this.xyz = xyz;
        this.uv = uv;
        this.rgb = rgb;
        this.sourceUv = sourceUv;
        this.twoSided = twoSided;
    }

    /** Whether one could see the difference: another shape, or clearly another light. */
    static boolean differ(java.util.List<Quad> a, java.util.List<Quad> b) {
        if (a == b) return false;
        if (a.size() != b.size()) return true;
        for (int i = 0; i < a.size(); i++) {
            Quad p = a.get(i), q = b.get(i);
            if (!p.material.equals(q.material) || !java.util.Arrays.equals(p.xyz, q.xyz) || !java.util.Arrays.equals(p.uv, q.uv)) return true;
            for (int k = 0; k < p.rgb.length; k++) for (int s = 0; s < 24; s += 8)
                if (Math.abs((p.rgb[k] >> s & 255) - (q.rgb[k] >> s & 255)) > 10) return true;
        }
        return false;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof Quad)) return false;
        Quad q = (Quad) o;
        return material.equals(q.material) && Arrays.equals(xyz, q.xyz) && Arrays.equals(uv, q.uv) && Arrays.equals(rgb, q.rgb);
    }

    @Override
    public int hashCode() {
        return Arrays.hashCode(xyz);
    }
}

package com.replayexport189.format;

import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Builds OBJ text from polygons. Vertices are Minecraft-space (right-handed, y up). Repeated vertices are shared. */
public final class ObjMesh {
    private final StringBuilder out = new StringBuilder();
    private int vertices;
    private int uvs;
    private final Map<Key, Integer> vertexIds = new HashMap<Key, Integer>();
    private final Map<Key, Integer> uvIds = new HashMap<Key, Integer>();
    private final Set<Key> faces = new HashSet<Key>();
    private int quads;
    private String material;

    public ObjMesh(String mtlLib, String objectName) {
        out.append("mtllib ").append(mtlLib).append("\no ").append(objectName).append('\n');
    }

    public int quads() {
        return quads;
    }

    /** Start a model part; becomes a vertex group on import. */
    public void group(String name) {
        out.append("g ").append(name).append('\n');
        material = null;
        vertexIds.clear(); // a vertex shared by two parts would follow both bones
    }

    /**
     * @param xyz 12 floats, four corners
     * @param uv  8 floats, v pointing down as in Minecraft
     * @param rgb vertex colour 0xRRGGBB, or -1 to write none
     */
    public void quad(String mat, float[] xyz, float[] uv, int rgb) {
        int[] colors = rgb == -1 ? null : new int[]{rgb, rgb, rgb, rgb};
        face(mat, xyz, 0, 0, 0, uv, colors);
    }

    /** A polygon with an optional colour (0xRRGGBB) per corner; rgb may be null. */
    public void face(String mat, float[] xyz, int dx, int dy, int dz, float[] uv, int[] rgb) {
        if (!mat.equals(material)) {
            out.append("usemtl ").append(mat).append('\n');
            material = mat;
        }
        int n = uv.length / 2;
        int[] v = new int[n];
        for (int i = 0; i < n; i++)
            v[i] = vertex(vertexIds, xyz[i * 3] + dx, xyz[i * 3 + 1] + dy, xyz[i * 3 + 2] + dz, rgb == null ? -1 : rgb[i]);
        // Blender drops a second face on the same vertices, so give stacked or two-sided faces their own
        int[] sorted = v.clone();
        Arrays.sort(sorted);
        if (!faces.add(new Key(sorted))) {
            for (int i = 0; i < n; i++)
                v[i] = vertex(null, xyz[i * 3] + dx, xyz[i * 3 + 1] + dy, xyz[i * 3 + 2] + dz, rgb == null ? -1 : rgb[i]);
        }
        int[] vt = new int[n];
        for (int i = 0; i < n; i++) {
            Key key = new Key(Float.floatToIntBits(uv[i * 2]), Float.floatToIntBits(uv[i * 2 + 1]));
            Integer id = uvIds.get(key);
            if (id == null) {
                num(out.append("vt "), uv[i * 2]);
                num(out.append(' '), 1.0 - uv[i * 2 + 1]);
                out.append('\n');
                uvIds.put(key, id = ++uvs);
            }
            vt[i] = id;
        }
        out.append('f');
        for (int i = 0; i < n; i++) out.append(' ').append(v[i]).append('/').append(vt[i]);
        out.append('\n');
        quads++;
    }

    private int vertex(Map<Key, Integer> ids, float x, float y, float z, int rgb) {
        Key key = new Key(Float.floatToIntBits(x), Float.floatToIntBits(y), Float.floatToIntBits(z), rgb);
        Integer id = ids == null ? null : ids.get(key);
        if (id != null) return id;
        num(out.append("v "), x);
        num(out.append(' '), y);
        num(out.append(' '), z);
        if (rgb != -1) {
            for (int shift = 16; shift >= 0; shift -= 8) num(out.append(' '), Math.round((rgb >> shift & 255) / 255.0 * 1e4) / 1e4);
        }
        out.append('\n');
        vertices++;
        if (ids != null) ids.put(key, vertices);
        return vertices;
    }

    private static final class Key {
        private final int[] v;
        private final int hash;

        Key(int... v) {
            this.v = v;
            int h = Arrays.hashCode(v) * 0x9E3779B9;
            hash = h ^ h >>> 15;
        }

        @Override
        public boolean equals(Object o) {
            return o instanceof Key && Arrays.equals(v, ((Key) o).v);
        }

        @Override
        public int hashCode() {
            return hash;
        }
    }

    /** Locale-independent, no exponent, at most six decimals. */
    static void num(StringBuilder sb, double v) {
        long n = Math.round(v * 1e6);
        if (n < 0) {
            sb.append('-');
            n = -n;
        }
        sb.append(n / 1000000);
        long f = n % 1000000;
        if (f == 0) return;
        String s = Long.toString(1000000 + f);
        int end = s.length();
        while (s.charAt(end - 1) == '0') end--;
        sb.append('.').append(s, 1, end);
    }

    @Override
    public String toString() {
        return out.toString();
    }
}

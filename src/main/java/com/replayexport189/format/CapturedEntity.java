package com.replayexport189.format;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Animation and mesh of one entity. An entity with only the {@link #ROOT} curve imports as an Empty. */
public final class CapturedEntity {
    public static final String ROOT = "transform";

    final Map<String, List<AnimCurve>> curves = new LinkedHashMap<String, List<AnimCurve>>();
    final Map<String, String> parents = new LinkedHashMap<String, String>();
    /** Blocks, or parts of a quaternion: about one millimetre at the end of an arm. */
    private static final float STRAIGHT = 0.001F;
    /** Null for a mesh-less entity. */
    ObjMesh mesh;

    public void setParent(String child, String parent) {
        parents.put(child, parent);
    }

    public void setMesh(ObjMesh mesh) {
        this.mesh = mesh;
    }

    public boolean hasPart(String part) {
        return curves.containsKey(part);
    }

    /**
     * Append a sample. The number of values (3, 7 or 10) selects position, +rotation (wxyz), +scale.
     * A gap since the previous sample starts a new curve, which hides the part in between.
     */
    public void sample(String part, int tick, double... values) {
        int format = values.length == 3 ? 1 : values.length == 7 ? 2 : values.length == 10 ? 3 : -1;
        if (format < 0) throw new IllegalArgumentException("Bad channel count " + values.length);
        float[] v = new float[values.length];
        for (int i = 0; i < v.length; i++) {
            v[i] = (float) values[i];
            if (Float.isNaN(v[i]) || Float.isInfinite(v[i]))
                throw new IllegalArgumentException("Non-finite value for " + part + " at sample " + tick);
        }
        List<AnimCurve> list = curves.get(part);
        if (list == null) curves.put(part, list = new ArrayList<AnimCurve>());
        AnimCurve last = list.isEmpty() ? null : list.get(list.size() - 1);
        if (last != null && last.end() > tick) throw new IllegalStateException(part + " already sampled at " + tick);
        // Blender interpolates each quaternion channel separately, so q and -q must not alternate.
        if (format >= 2 && last != null && last.format >= 2) {
            float[] p = last.samples.get(last.samples.size() - 1);
            if (p[3] * v[3] + p[4] * v[4] + p[5] * v[5] + p[6] * v[6] < 0) {
                for (int i = 3; i < 7; i++) v[i] = -v[i];
            }
        }
        if (last == null || last.end() != tick || last.format != format) list.add(last = new AnimCurve(format, tick));
        last.samples.add(v);
    }

    /**
     * Like {@link #sample}, for a time in steps of which every {@code steps}-th is a sample. The ones in between do not
     * fit the format's time grid. They are kept apart, and only where a straight line between the samples would be off.
     */
    public void step(String part, int step, int steps, double... values) {
        List<float[]> held = waiting.get(part);
        if (step % steps != 0) {
            if (held == null) waiting.put(part, held = new ArrayList<float[]>());
            float[] row = new float[values.length + 1];
            row[0] = step;
            for (int k = 0; k < values.length; k++) row[k + 1] = (float) values[k];
            held.add(row);
            return;
        }
        int tick = step / steps;
        sample(part, tick, values);
        List<AnimCurve> list = curves.get(part);
        AnimCurve c = list.get(list.size() - 1);
        int n = c.samples.size();
        if (held == null) return;
        if (n >= 2) between(part, held, tick - 1, steps, c, n - 2, n - 1);
        else if (list.size() > 1) tail(part, held, steps, list.get(list.size() - 2));
        held.clear();
    }

    /** Rows of step, values since the last sample. */
    private final Map<String, List<float[]>> waiting = new LinkedHashMap<String, List<float[]>>();
    /** Per part: rows of step, values. */
    final Map<String, List<float[]>> between = new LinkedHashMap<String, List<float[]>>();

    /** Call after the last step: keeps what was captured after a part's last sample, while it is still shown. */
    public void finishSteps(int steps) {
        for (Map.Entry<String, List<float[]>> w : waiting.entrySet()) {
            List<AnimCurve> list = curves.get(w.getKey());
            if (list != null && !w.getValue().isEmpty()) tail(w.getKey(), w.getValue(), steps, list.get(list.size() - 1));
        }
        waiting.clear();
    }

    private void tail(String part, List<float[]> held, int steps, AnimCurve c) {
        int last = c.samples.size() - 1;
        between(part, held, c.start + last, steps, c, last, last);
    }

    private void between(String part, List<float[]> held, int tick, int steps, AnimCurve c, int from, int to) {
        float[] a = c.samples.get(from), b = c.samples.get(to);
        List<float[]> rows = new ArrayList<float[]>();
        boolean off = false;
        for (float[] row : held) {
            if (row[0] <= tick * steps || row[0] >= (tick + 1) * steps || row.length != a.length + 1) continue; // left over from before a gap
            float f = (row[0] - tick * steps) / steps;
            boolean turn = a.length > 3 && a[3] * row[4] + a[4] * row[5] + a[5] * row[6] + a[6] * row[7] < 0;
            for (int k = 0; k < a.length; k++) {
                if (turn && k > 2 && k < 7) row[k + 1] = -row[k + 1];
                off |= Math.abs(a[k] + (b[k] - a[k]) * f - row[k + 1]) > STRAIGHT;
            }
            rows.add(row);
        }
        if (!off) return;
        c.needed.set(from, to + 1);
        List<float[]> all = between.get(part);
        if (all == null) between.put(part, all = new ArrayList<float[]>());
        all.addAll(rows);
    }

    byte[] animBytes() throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        Map<String, List<AnimCurve>> compact = new LinkedHashMap<String, List<AnimCurve>>();
        int n = 0;
        for (Map.Entry<String, List<AnimCurve>> e : curves.entrySet()) {
            List<AnimCurve> l = new ArrayList<AnimCurve>();
            for (AnimCurve c : e.getValue()) l.addAll(c.compact());
            compact.put(e.getKey(), l);
            n += l.size();
        }
        out.writeInt(n);
        for (Map.Entry<String, List<AnimCurve>> e : compact.entrySet()) {
            for (AnimCurve c : e.getValue()) {
                out.writeUTF(e.getKey());
                c.write(out);
            }
        }
        return bytes.toByteArray();
    }
}

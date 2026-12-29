package com.replayexport189.format;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.List;
import java.util.Set;

/**
 * first_person_hand.bin, big-endian. First one row of five doubles per capture step: vertical field of view of the hand in
 * degrees, light r g b, replay time in ms; all NaN while there is no hand. Then for every piece in first_person_hand.json
 * its rows: the step as int and ten floats, position x y z, rotation w x y z, scale x y z, as seen from the eye (x right, y up,
 * z backwards). A piece is only visible in the steps it has rows for.
 */
public final class HandFile {
    public static final String JSON = "first_person_hand.json", DATA = "first_person_hand.bin", GLINT = "first_person/glint.png";
    static final int COLUMNS = 5, PIECE_BYTES = 44;

    /** One piece's steps, so that this package does not depend on how they are captured. */
    public interface Steps {
        int step(int i);
    }

    private final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    private final DataOutputStream out = new DataOutputStream(bytes);

    /** @param rows five values each, or null */
    public HandFile(List<double[]> rows) throws IOException {
        for (double[] r : rows) for (int i = 0; i < COLUMNS; i++) out.writeDouble(r == null ? Double.NaN : r[i]);
    }

    /** @param trs per row position, rotation and scale */
    public void piece(Steps steps, List<double[]> trs) throws IOException {
        double[] last = null;
        for (int i = 0; i < trs.size(); i++) {
            double[] v = trs.get(i).clone();
            // q and -q are the same rotation; one side only, so that straight lines between two poses work
            if (last != null && last[3] * v[3] + last[4] * v[4] + last[5] * v[5] + last[6] * v[6] < 0) for (int k = 3; k < 7; k++) v[k] = -v[k];
            last = v;
            out.writeInt(steps.step(i));
            for (double d : v) out.writeFloat((float) d);
        }
    }

    public byte[] bytes() {
        return bytes.toByteArray();
    }

    /** @return why these are not good, or null */
    static String problem(JsonObject o, byte[] data, Set<String> files) {
        int poses = o.get("poses").getAsInt();
        if (poses < 1 || o.get("samplesPerSecond").getAsInt() < 1 || o.get("betweenSteps").getAsInt() < 1) return "rate or number of poses";
        long length = poses * COLUMNS * 8L;
        JsonArray pieces = o.getAsJsonArray("pieces"), textures = o.getAsJsonArray("textures");
        for (JsonElement e : pieces) length += e.getAsJsonObject().get("rows").getAsInt() * (long) PIECE_BYTES;
        if (data.length != length) return "wrong length";
        for (JsonElement e : textures) {
            JsonObject t = e.getAsJsonObject();
            if (!files.contains(t.get("file").getAsString())) return "missing picture " + t.get("file");
            int frames = t.get("frames").getAsInt();
            if (frames < 1) return "picture without frames";
            if (t.has("changes")) for (JsonElement c : t.getAsJsonArray("changes")) {
                int frame = c.getAsJsonArray().get(1).getAsInt();
                if (frame < 0 || frame >= frames) return "frame " + frame + " of " + t.get("file");
            }
        }
        if (o.has("glint") && !files.contains(o.get("glint").getAsString())) return "missing glint";
        ByteBuffer in = ByteBuffer.wrap(data);
        boolean[] there = new boolean[poses];
        for (int row = 0; row < poses; row++) {
            int nan = 0;
            for (int i = 0; i < COLUMNS; i++) {
                double v = in.getDouble();
                if (Double.isNaN(v)) nan++;
                else if (Double.isInfinite(v) || i == 0 && (v <= 0 || v >= 180)) return "value in row " + row;
            }
            if (nan > 0 && nan < COLUMNS) return "half a row " + row;
            there[row] = nan == 0;
        }
        for (JsonElement e : pieces) {
            JsonObject p = e.getAsJsonObject();
            String name = p.get("name").getAsString();
            if (p.has("models")) {
                for (java.util.Map.Entry<String, JsonElement> m : p.getAsJsonObject("models").entrySet())
                    if (!mesh(m.getValue().getAsJsonObject(), textures.size())) return "mesh of " + name;
                if (!p.getAsJsonObject("models").has(o.get("model").getAsString())) return "arm model of " + name;
            } else if (!mesh(p, textures.size())) return "mesh of " + name;
            int last = -1;
            for (int i = p.get("rows").getAsInt(); i > 0; i--) {
                int step = in.getInt();
                if (step <= last || step >= poses || !there[step]) return "step " + step + " of " + name;
                last = step;
                double q = 0;
                for (int k = 0; k < 10; k++) {
                    float v = in.getFloat();
                    if (Float.isNaN(v) || Float.isInfinite(v)) return "value of " + name;
                    if (k >= 3 && k < 7) q += (double) v * v;
                }
                if (Math.abs(q - 1) > 1e-4) return "rotation of " + name;
            }
        }
        return null;
    }

    private static boolean mesh(JsonObject m, int textures) {
        int quads = m.getAsJsonArray("texture").size();
        if (quads == 0 || m.getAsJsonArray("xyz").size() != quads * 12 || m.getAsJsonArray("uv").size() != quads * 8
                || m.getAsJsonArray("rgb").size() != quads * 4 || m.has("glintUv") && m.getAsJsonArray("glintUv").size() != quads * 8
                || m.has("normal") && m.getAsJsonArray("normal").size() != quads * 3) return false;
        for (JsonElement t : m.getAsJsonArray("texture")) if (t.getAsInt() < 0 || t.getAsInt() >= textures) return false;
        return true;
    }

    /**
     * The game's own counter for moving blocks depends on how long the game has been running. They follow the time of the
     * scene instead, exactly like the same blocks in the exported world.
     */
    public static int frame(int tick, int[] times, int[] frames) {
        int all = 0;
        for (int t : times) all += t;
        int at = all < 1 ? 0 : tick % all, i = 0;
        while (i < times.length - 1 && at >= times[i]) at -= times[i++];
        return frames[i];
    }
}

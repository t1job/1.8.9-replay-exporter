package com.replayexport189.format;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.io.DataInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Set;

/**
 * particles.bin: three tables of 32-bit values, one column after the other. A column of n values is stored as n highest
 * bytes, then n second bytes and so on, which packs much better. Floats are stored by their bits.
 * <ol>
 * <li>sprites: number of the picture; left, top, right, bottom as fractions of it (float), top being 0
 * <li>particles: type; first step; number of rows; replay time of the game tick that made it, in ms; lifetime the game planned,
 * in game ticks; near: 1 if the game shows it to the normal camera, 2 if it is within reach of the first-person player;
 * velocity x y z when it appeared, in blocks per game tick (float)
 * <li>rows, particle by particle, one for each step: middle x y z in blocks relative to the origin (float); half its width
 * (float), 0 while it is invisible; colour as red green blue alpha bytes; the light on it as 0 red green blue bytes; sprite
 * </ol>
 * The game multiplies picture, colour and light. particles.json has the numbers of entries, the types and the pictures.
 */
public final class ParticleFile {
    public static final String JSON = "particles.json", DATA = "particles.bin";
    public static final int SPRITE = 5, PARTICLE = 9, ROW = 7;

    private ParticleFile() {
    }

    public static void column(OutputStream out, int[] values) throws IOException {
        byte[] plane = new byte[values.length];
        for (int shift = 24; shift >= 0; shift -= 8) {
            for (int i = 0; i < plane.length; i++) plane[i] = (byte) (values[i] >>> shift);
            out.write(plane);
        }
    }

    static int[] column(DataInputStream in, int count) throws IOException {
        int[] values = new int[count];
        byte[] plane = new byte[count];
        for (int shift = 24; shift >= 0; shift -= 8) {
            in.readFully(plane);
            for (int i = 0; i < count; i++) values[i] |= (plane[i] & 255) << shift;
        }
        return values;
    }

    private static boolean finite(int[] bits, float min, float max) {
        for (int b : bits) {
            float v = Float.intBitsToFloat(b);
            if (!(v >= min && v <= max)) return false;
        }
        return true;
    }

    private static boolean within(int[] values, int min, int end) {
        for (int v : values) if (v < min || v >= end) return false;
        return true;
    }

    /** @return why these are not good, or null */
    static String problem(JsonObject o, InputStream data, Set<String> files) throws IOException {
        int poses = o.get("poses").getAsInt(), sprites = o.get("sprites").getAsInt(), particles = o.get("particles").getAsInt(), rows = o.get("rows").getAsInt();
        if (poses < 1 || o.get("samplesPerSecond").getAsInt() < 1 || o.get("betweenSteps").getAsInt() < 1) return "rate or number of poses";
        if (sprites < 1 || particles < 1 || rows < particles) return "numbers of entries";
        JsonArray types = o.getAsJsonArray("types"), textures = o.getAsJsonArray("textures");
        for (JsonElement e : types) if (e.getAsJsonObject().get("name").getAsString().isEmpty() || !e.getAsJsonObject().has("flat")) return "types";
        for (JsonElement e : textures) if (!files.contains(e.getAsString())) return "missing picture " + e;
        DataInputStream in = new DataInputStream(new java.io.BufferedInputStream(data, 1 << 16));
        if (!within(column(in, sprites), 0, textures.size())) return "picture of a sprite";
        for (int i = 1; i < SPRITE; i++) if (!finite(column(in, sprites), -0.001F, 1.001F)) return "place of a sprite";
        if (!within(column(in, particles), 0, types.size())) return "type of a particle";
        int[] first = column(in, particles), count = column(in, particles);
        long sum = 0;
        for (int i = 0; i < particles; i++) {
            if (first[i] < 0 || count[i] < 1 || (long) first[i] + count[i] > poses) return "time of particle " + i;
            sum += count[i];
        }
        if (sum != rows) return "number of rows";
        column(in, particles);
        column(in, particles);
        if (!within(column(in, particles), 0, 4)) return "reach of a particle";
        for (int i = 0; i < 3; i++) if (!finite(column(in, particles), -1e6F, 1e6F)) return "velocity of a particle";
        for (int i = 0; i < 3; i++) if (!finite(column(in, rows), -1e8F, 1e8F)) return "position of a particle";
        if (!finite(column(in, rows), 0, 1e4F)) return "size of a particle";
        column(in, rows);
        if (!within(column(in, rows), 0, 1 << 24)) return "light on a particle";
        if (!within(column(in, rows), 0, sprites)) return "sprite of a particle";
        return in.read() < 0 ? null : "wrong length";
    }
}

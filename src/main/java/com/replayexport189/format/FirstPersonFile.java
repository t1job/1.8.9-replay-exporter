package com.replayexport189.format;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;

/**
 * first_person.bin: one row of eight big-endian doubles per capture step. x y z in blocks relative to the origin,
 * rotation w x y z in the convention of the Camera entity, vertical field of view in degrees. All NaN: the player is not there.
 */
public final class FirstPersonFile {
    public static final String JSON = "first_person.json", DATA = "first_person.bin";
    static final int COLUMNS = 8;

    private final ByteArrayOutputStream rows = new ByteArrayOutputStream();
    private double[] last;
    public int count;
    public int missing;

    /** @param pose the eight values, or null while the player is not there */
    public void add(double[] pose) {
        count++;
        if (pose == null) missing++;
        double sign = 1;
        if (pose != null) { // q and -q are the same rotation; one side only, so that straight lines between two poses work
            if (last != null && last[3] * pose[3] + last[4] * pose[4] + last[5] * pose[5] + last[6] * pose[6] < 0) sign = -1;
            last = pose.clone();
            for (int i = 3; i < 7; i++) last[i] *= sign;
        }
        try {
            DataOutputStream out = new DataOutputStream(rows);
            for (int i = 0; i < COLUMNS; i++) out.writeDouble(pose == null ? Double.NaN : last[i]);
        } catch (IOException e) {
            throw new AssertionError(e); // memory only
        }
    }

    public byte[] bytes() {
        return rows.toByteArray();
    }

    /** @return why these bytes are not a good file, or null */
    static String problem(byte[] data, int poses) {
        if (poses < 1 || data.length != poses * COLUMNS * 8L) return "wrong length";
        ByteBuffer in = ByteBuffer.wrap(data);
        boolean any = false;
        for (int row = 0; row < poses; row++) {
            double[] v = new double[COLUMNS];
            int nan = 0;
            for (int i = 0; i < COLUMNS; i++) {
                v[i] = in.getDouble();
                if (Double.isInfinite(v[i])) return "infinite value in row " + row;
                if (Double.isNaN(v[i])) nan++;
            }
            if (nan == COLUMNS) continue;
            if (nan > 0) return "half a pose in row " + row;
            if (Math.abs(v[3] * v[3] + v[4] * v[4] + v[5] * v[5] + v[6] * v[6] - 1) > 1e-6) return "no rotation in row " + row;
            if (v[7] <= 0 || v[7] >= 180) return "field of view in row " + row;
            any = true;
        }
        return any ? null : "no poses";
    }
}

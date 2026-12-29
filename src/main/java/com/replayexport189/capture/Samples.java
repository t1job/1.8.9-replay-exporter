package com.replayexport189.capture;

import com.replayexport189.format.HandFile;

import java.util.Arrays;

/** Values over time in plain arrays. A whole recording holds millions of matrices, too many for a map of objects. */
final class Samples implements HandFile.Steps {
    private final int width;
    private int[] at = new int[16];
    private float[] values;
    private int size;

    Samples(int width) {
        this.width = width;
        values = new float[16 * width];
    }

    /** Steps must not go back. The same step again replaces its value. */
    void put(int step, double[] v) {
        if (size > 0 && at[size - 1] > step) throw new IllegalStateException("Step " + step + " after " + at[size - 1]);
        if (size == 0 || at[size - 1] != step) {
            if (size == at.length) {
                at = Arrays.copyOf(at, size + size / 2);
                values = Arrays.copyOf(values, at.length * width);
            }
            at[size++] = step;
        }
        for (int i = 0; i < width; i++) values[(size - 1) * width + i] = (float) v[i];
    }

    int size() {
        return size;
    }

    @Override
    public int step(int i) {
        return at[i];
    }

    double[] value(int i) {
        double[] r = new double[width];
        for (int k = 0; k < width; k++) r[k] = values[i * width + k];
        return r;
    }

    boolean has(int step) {
        return Arrays.binarySearch(at, 0, size, step) >= 0;
    }

    /** @return null if there is nothing at this step */
    double[] get(int step) {
        int i = Arrays.binarySearch(at, 0, size, step);
        return i < 0 ? null : value(i);
    }

    boolean covers(Samples o) {
        int i = 0;
        for (int k = 0; k < o.size; k++) {
            while (i < size && at[i] < o.at[k]) i++;
            if (i == size || at[i] != o.at[k]) return false;
        }
        return true;
    }

    /** The values at the steps the other one has too, or at those it does not have. */
    Samples split(Samples o, boolean common) {
        Samples r = new Samples(width);
        for (int i = 0, k = 0; i < size; i++) {
            while (k < o.size && o.at[k] < at[i]) k++;
            if ((k < o.size && o.at[k] == at[i]) == common) r.put(at[i], value(i));
        }
        return r;
    }

    /** Whether any step is a multiple of n. */
    boolean anyWhole(int n) {
        for (int i = 0; i < size; i++) if (at[i] % n == 0) return true;
        return false;
    }
}
